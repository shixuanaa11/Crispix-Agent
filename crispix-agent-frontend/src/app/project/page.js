"use client";

import React, { Suspense, useEffect, useRef, useState, useCallback } from "react";
import { Layout, Space, Button, Typography, Splitter, Modal, App } from "antd";
import AuthGuard from '@/components/layout/AuthGuard';
import { 
  EyeOutlined, 
  LoadingOutlined,
  PictureOutlined,
  BgColorsOutlined,
  ThunderboltOutlined
} from "@ant-design/icons";
import { Welcome,Prompts  } from '@ant-design/x';

import TopNavBar from "../../components/agent/TopNavBar";
import ProjectChatInput from "../../components/agent/input/ProjectChatInput";
import MessageList from "../../components/agent/MessageList";
import WorkspacePanel from "../../components/agent/WorkspacePanel";
import ImageInfoModal from "../../components/agent/modals/ImageInfoModal";
import GradientText from "../../components/providers/GradientText";
import { downloadImage, getSessionId, getUniqId } from "@/utils";
import querySSE from "@/utils/querySSE";
import { useSearchParams } from "next/navigation";
import { combineData, handleTaskData } from "@/utils/chat";
import { getProjectDetail } from "@/api/app";
import { HistoryMessageTransformer } from "@/utils/history";

const { Text } = Typography;
const { Sider } = Layout;

const ProjectPageContent = ({ inputInfo }) => {
  // 使用 App.useApp() 获取 message API，支持动态主题
  const { message } = App.useApp();

  // 获取页面参数（URL 只携带 projectId）
  const searchParams = useSearchParams();
  const projectId = searchParams.get("projectId") || "";

  // 项目详情（由后端返回：initQuery/initFileIds/imageUrl/initStatus/historyMessages...）
  const [projectDetail, setProjectDetail] = useState(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [contextUsage, setContextUsage] = useState(null);
  const autoInitSentRef = useRef(false);

  // 1) 进入 project 页后：先用 projectId 拉取项目详情/历史
  useEffect(() => {
    if (!projectId) return;

    let cancelled = false;
    autoInitSentRef.current = false;
    (async () => {
      try {
        setDetailLoading(true);
        const resp = await getProjectDetail(projectId);
        // 兼容后端 BaseResponse<AppDetailVo>：{ code, message, data }
        const data = resp?.data ?? resp;

        if (cancelled) return;

        setProjectDetail(data);

        // 历史回显：与 SSE context_usage 同结构，初始化上下文窗口面板
        if (data?.contextUsage) {
          setContextUsage(data.contextUsage);
        }

        // 注意：按当前需求不使用“封面图/首图”作为默认展示；
        // 用户上传的图片将通过“用户消息附件”在消息列表中渲染。
      } catch (e) {
        console.error("getProjectDetail 失败:", e);
        message.error("获取项目详情失败，请稍后重试");
      } finally {
        if (!cancelled) setDetailLoading(false);
      }
    })();

    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [projectId]); // message 是稳定的，不需要添加到依赖数组

  // 2) 如果有历史记录（后端返回了可用结构），先渲染历史并恢复标题、计划与右侧画布图片
  useEffect(() => {
    if (!projectDetail) return;

    const rawTitle = projectDetail?.title || projectDetail?.appName;
    const resolvedTitle =
      (rawTitle && rawTitle !== "test" ? rawTitle : null) ||
      projectDetail?.init?.query ||
      projectDetail?.initQuery ||
      projectDetail?.query ||
      rawTitle;
    if (resolvedTitle && typeof resolvedTitle === "string") {
      setChatTitle(resolvedTitle.slice(0, 40));
    }

    // 新：messageSegments[].messages[]；旧：messages[]
    const chats = HistoryMessageTransformer.appDetailToChats(projectDetail, { projectId });
    if (chats.length > 0) {
      chatList.current = chats;
      setConversations([...chats]);

      // 恢复最近一次计划与生成图片到右侧工作区
      let latestPlan = null;
      let latestImageTool = null;
      for (const c of chats) {
        if (c?.plan) {
          latestPlan = c.plan;
        }
        for (const group of c?.tasks || []) {
          for (const task of group || []) {
            for (const child of task?.children || []) {
              const hasImg =
                Array.isArray(child?.resultMap?.images) && child.resultMap.images.length > 0
                  ? true
                  : Boolean(child?.resultMap?.url || child?.resultMap?.imageUrl);
              if (hasImg && (child?.messageType === "image" || child?.toolType === "image")) {
                latestImageTool = child;
              }
            }
          }
        }
      }

      if (latestPlan) {
        setPlan(latestPlan);
      }
      if (latestImageTool) {
        const imgUrl =
          latestImageTool.resultMap?.images?.[0]?.url ||
          latestImageTool.resultMap?.url ||
          latestImageTool.resultMap?.imageUrl;
        if (imgUrl) {
          actionViewRef.current?.handleImageUpload?.(latestImageTool);
          setSelectedImage(
            latestImageTool.resultMap?.images?.[0] || {
              url: imgUrl,
              name: latestImageTool.resultMap?.name || "生成图片",
              picSize: latestImageTool.resultMap?.picSize || 0,
            }
          );
        }
      }
    }
  }, [projectDetail, projectId]);

  // 3) 仅在"首次从 agent 创建项目进入 project"时，需要自动触发一次初始化 SSE
  //    由后端 initStatus 控制：NOT_STARTED 才自动触发，避免重复。
  useEffect(() => {
    if (!projectId || !projectDetail) return;
    if (autoInitSentRef.current) return;

    const initStatus = projectDetail?.initStatus || projectDetail?.status || "NOT_STARTED";
    // 兼容你最新的 AppDetailVo：init.query / init.fileIds
    const initQuery = projectDetail?.init?.query || projectDetail?.initQuery || projectDetail?.query;
    const initFileId = projectDetail?.init?.fileIds || projectDetail?.initFileIds || projectDetail?.fileId;

    if (initStatus !== "NOT_STARTED") return;
    if (!initQuery || typeof initQuery !== "string") return;

    autoInitSentRef.current = true;

    // 初始化发送：使用后端返回的 initQuery/initFileId
    sendMessage({
      message: initQuery,
      fileId: initFileId,
      deepThink: projectDetail?.deepThink || 0,
      projectId,
      extraData: projectDetail,
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [projectId, projectDetail]); // sendMessage 依赖多个状态，使用 ref 避免重复执行

  // 消息和输入状态
  const [conversations, setConversations] = useState([]);
  const [loading, setLoading] = useState(false);
  const [value, setValue] = useState("");
  // 聊天相关状态

  const [sessionId] = useState(() => getUniqId());
  const [chatTitle, setChatTitle] = useState("图像创作对话");
  const chatList = useRef([]);
  const chatRef = useRef(null);
  const sseAbortRef = useRef(null);
  // 任务和工作空间状态
  const [taskList, setTaskList] = useState([]);
  const [actionStatus, setActionStatus] = useState(false);
  const [plan, setPlan] = useState(null);
  const [tool, setTool] = useState(null);
  const actionViewRef = useRef(null);
  const [selectedImage, setSelectedImage] = useState(null);
  const [deepThink, setDeepThink] = useState(1);
  const [imageInfoModalOpen, setImageInfoModalOpen] = useState(false);

  // 新增：Splitter宽度状态
  const [leftPanelWidth, setLeftPanelWidth] = useState("40%");
  const updatePlan = (plan) => {
    console.log("updatePlan", plan);

    setPlan(plan);
  };

  useEffect(() => {
    return () => {
      sseAbortRef.current?.();
    };
  }, []);

  const clearLoadingState = useCallback(() => {
    setLoading(false);
    const list = chatList.current;
    if (list.length > 0) {
      const last = list[list.length - 1];
      if (last?.loading) {
        last.loading = false;
        const next = [...list];
        next[next.length - 1] = { ...last };
        chatList.current = next;
        setConversations(next);
      }
    }
    sseAbortRef.current = null;
  }, []);

  // 合并当前聊天项
  const combineCurrentChat = (inputInfo, sessionId, requestId) => {
    return {
      query: inputInfo.message,
      // 用户侧附件（用于渲染缩略图/文件卡片）
      attachments: inputInfo.attachments || [],
      responseType: "txt",
      sessionId,
      requestId,
      loading: true,
      forceStop: false,
      tasks: [],
      thought: "",
      response: "",
      taskStatus: 0,
      tip: "已接收到你的任务，将立即开始处理...",
      multiAgent: {
        tasks: [],
        plan_thought: "",
      },
    };
  };

  // 辅助函数
  const scrollToTop = (element) => {
    if (element) {
      element.scrollTop = element.scrollHeight;
    }
  };


  // 总体处理消息发送
  const sendMessage = async (messageInfo) => {
    console.log("sendMessage事件", messageInfo);
    // 构建唯一请求id
    const requestId = getUniqId();
    const currentSessionId = getSessionId();
    // 构建当前聊天项
 
    // 获取附件：优先 messageInfo.attachments，其次从 extraData.init.attachments 中获取
    const attachments = messageInfo.attachments 
      || messageInfo.extraData?.init?.attachments 
      || [];
    const messageInputInfo = inputInfo || {
      message: messageInfo.message,
      attachments,
    };
    console.log("messageInfo", messageInfo);
    let currentChat = combineCurrentChat(
      messageInputInfo,
      currentSessionId,
      requestId
    );
    // 拼接历史上下文
    chatList.current = [...chatList.current, currentChat];
    setConversations([...chatList.current]);
    // 这张标题
    if (!chatTitle) {
      setChatTitle(messageInfo.message);
    }
   
    setLoading(true);
    
    // 提取 fileId：优先从 messageInfo.fileId，其次从 attachments 中提取
    let fileId = messageInfo.fileId;
    if (!fileId || (Array.isArray(fileId) && fileId.length === 0)) {
      // 如果 fileId 不存在或为空，尝试从 attachments 中提取
      if (Array.isArray(attachments) && attachments.length > 0) {
        fileId = attachments
          .filter(item => item.fileId) // 过滤出有 fileId 的附件
          .map(item => item.fileId);  // 提取 fileId 数组
      }
    }
    // 确保 fileId 是数组格式（如果后端需要数组）
    if (fileId && !Array.isArray(fileId)) {
      fileId = [fileId];
    }
    
    // 调试日志：检查 fileId 提取情况
    if (process.env.NODE_ENV === 'development') {
      console.log('附件处理调试:', {
        'messageInfo.fileId': messageInfo.fileId,
        'attachments': attachments,
        '提取后的 fileId': fileId,
      });
    }
    
    // 构建精简请求参数（切勿将 projectDetail 整包 spread 覆盖 query/sessionId 或携带历史 messageSegments）
    const resolvedProjectId = messageInfo.projectId || projectId;
    const params = {
      appId: resolvedProjectId,
      projectId: resolvedProjectId,
      sessionId: currentSessionId,
      requestId: requestId,
      query: messageInfo.message,
      outputStyle: "html",
      deepThink: messageInfo.deepThink ?? projectDetail?.deepThink ?? 0,
      fileId: fileId || [], // 确保至少是空数组，避免 undefined
      toolIds: messageInfo?.modelPreference?.toolIds ?? messageInfo?.toolIds ?? projectDetail?.toolIds,
    };
    
    // 调试日志：检查最终请求参数
    if (process.env.NODE_ENV === 'development') {
      console.log('SSE 请求参数:', {
        ...params,
        // 不打印整个 extraData/projectDetail，避免日志过长
        extraData: params.extraData ? '[已包含]' : undefined,
      });
    }
    // 处理消息函数
    const handleMessage = (data) => {
      // 第一层结构出数据
      const { finished, resultMap, packageType, status } = data;
      console.log("接口返回数据", data);

      // 如果是token用完
      if (status === "tokenUseUp") {
        Modal.info({
          title: "您的试用次数已用尽",
          content: "如需额外申请，请联系 管理员",
        });

        
        const taskData = handleTaskData(
          currentChat,
          deepThink,
          currentChat.multiAgent
        );
        currentChat.loading = false;
        setLoading(false);

        setTaskList(taskData.taskList);
        return;
      }
      // 正常心脏跳动
      if (packageType !== "heartbeat") {
        requestAnimationFrame(() => {
          if (resultMap?.eventData) {
            // 识别 context_usage：messageType 在 eventData.resultMap 里
            const innerResultMap = resultMap.eventData?.resultMap;
            if (innerResultMap?.messageType === "context_usage") {
              setContextUsage(innerResultMap.resultMap);
              return;
            }

            console.log("sse消息解构resultMap", resultMap);
            console.log("sse消息解构resultMap.eventData", resultMap.eventData);
            console.log("currentChat", currentChat);

            // 根据 agentType 设置 isReactType
            // agentType 为 3 时，isReactType 为 false
            // agentType 为 5 时，isReactType 为 true
            console.log("resultMap.agentType", resultMap.agentType);
            const agentType = resultMap?.agentType;
            const isReactType = String(agentType) === '5';
            currentChat.isReactType = isReactType;
            

            // 第二层解构 处理resultMap
            currentChat = combineData(resultMap.eventData || {}, currentChat);
            console.log("处理完的currentChat", currentChat);
            const taskData = handleTaskData(
              currentChat,
              !isReactType,
              currentChat.multiAgent
            );
            // 设置任务列表
            setTaskList(taskData.taskList);
            console.log("任务列表", taskData.taskList);
            console.log("计划",taskData.plan );
            
            // 计划更新
            updatePlan(taskData.plan);
            if (finished) {
              currentChat.loading = false;
              setLoading(false);
            }
            const newChatList = [...chatList.current];
            newChatList.splice(newChatList.length - 1, 1, currentChat);
            chatList.current = newChatList;
            setConversations([...newChatList]);
            console.log("chatList.current", chatList.current);
          } else if (finished) {
            currentChat.loading = false;
            setLoading(false);
            const newChatList = [...chatList.current];
            newChatList.splice(newChatList.length - 1, 1, { ...currentChat });
            chatList.current = newChatList;
            setConversations([...newChatList]);
          }
        });
        scrollToTop(chatRef.current);
      }
    };

    const handleError = (error) => {
      console.error("SSE 错误:", error);
      clearLoadingState();
      const msg = error?.message || String(error);
      if (msg && !msg.includes("abort")) {
        message.error("请求异常，请稍后重试");
      }
    };

    const handleClose = () => {
      clearLoadingState();
    };

    if (sseAbortRef.current) {
      sseAbortRef.current();
    }
    const { abort } = querySSE({
      body: params,
      handleMessage,
      handleError,
      handleClose,
    });
    sseAbortRef.current = abort;
  };

  // 处理输入发送
  const handleSendMessage = (inputInfo) => {
    if (inputInfo.message && inputInfo.message.trim().length > 0) {
      // project 页面内的再次发送：只发送输入框内容（同时带上 projectId）
      sendMessage({ ...inputInfo, projectId });
    }
  };

  const changeActionStatus = (status) => {
    setActionStatus(status);
  };

  const changeTool = (tool) => {
    console.log("changeTool", tool);
    setTool(tool);
    if (actionViewRef.current && tool.resultMap) {
      // 支持图片数组
      let imageList = [];
      if (Array.isArray(tool.resultMap.images)) {
        imageList = tool.resultMap.images;
      } else if (tool.resultMap.url) {
        // 兼容旧格式：单个图片对象
        imageList = [{
          url: tool.resultMap.url,
          name: tool.resultMap.name || "image",
          picSize: tool.resultMap.picSize || 0,
          picWidth: tool.resultMap.picWidth || null,
          picHeight: tool.resultMap.picHeight || null,
          picScale: tool.resultMap.picScale || null,
          picFormat: tool.resultMap.picFormat || null,
          picColor: tool.resultMap.picColor || null,
        }];
      }
      
      if (imageList.length > 0) {
        actionViewRef.current.handleImageUpload(tool);
        // 默认选中第一张图片
        setSelectedImage(imageList[0]);
      }
    }
  };

  const changePlan = (plan) => {
    console.log("changePlan", plan);
    setPlan(plan);
  };

  // 顶部导航栏的事件处理函数 - 接收图片对象
  const handleDownload = () => {
    if (!selectedImage) {
      message.info("请先选择或生成一张图片");
      return;
    }
    downloadImage(selectedImage.url, selectedImage.name);
    message.success("图片下载成功");
  };

  const handleEnhance = () => {
    if (!selectedImage) {
      message.info("请先选择或生成一张图片");
      return;
    }
    
    const imageObj = typeof selectedImage === 'object' ? selectedImage : { url: selectedImage };
    console.log("变清功能", imageObj);
    // 可以访问 imageObj 的所有属性：url, name, picSize, picWidth, picHeight, picScale, picFormat, picColor
    // 这里可以添加具体的变清功能实现
  };

  const handleExpand = () => {
    if (!selectedImage) {
      message.info("请先选择或生成一张图片");
      return;
    }
    
    const imageObj = typeof selectedImage === 'object' ? selectedImage : { url: selectedImage };
    console.log("扩图功能", imageObj);
    // 可以访问 imageObj 的所有属性
    // 这里可以添加具体的扩图功能实现
  };

  const handleAddToChat = () => {
    if (!selectedImage) {
      message.info("请先选择或生成一张图片");
      return;
    }
    
    const imageObj = typeof selectedImage === 'object' ? selectedImage : { url: selectedImage };
    console.log("加入对话功能", imageObj);
    // 可以访问 imageObj 的所有属性
    // 这里可以添加具体的加入对话功能实现
  };

  const handleHistory = () => {
    console.log("历史记录功能");
  };

  const handlePreview = () => {
    if (!selectedImage) {
      message.info("请先选择或生成一张图片");
      return;
    }
    setImageInfoModalOpen(true);
  };

  const handleSettings = () => {
    console.log("设置功能");
  };

  // Splitter尺寸变化处理
  const handleSplitterResize = (sizes) => {
    if (sizes && sizes.length > 0) {
      setLeftPanelWidth(`${sizes[0]}%`);
    }
  };

  return (
    <AuthGuard>
      <div style={{ height: "100vh", display: "flex", flexDirection: "column" }}>
        {/* 顶部导航栏 */}
        <TopNavBar
        chatTitle={chatTitle}
        hasImage={!!selectedImage}
        leftPanelWidth={leftPanelWidth}
        onDownload={() => handleDownload()}
        onEnhance={() => handleEnhance()}
        onExpand={() => handleExpand()}
        onAddToChat={() => handleAddToChat()}
        onHistory={handleHistory}
        onPreview={() => handlePreview()}
        onSettings={handleSettings}
      />

      {/* 主要内容区域 */}
      <Splitter
        style={{
          height: "calc(100vh - 60px)",
          boxShadow: "0 0 10px rgba(0, 0, 0, 0.1)",
        }}
        onResize={handleSplitterResize}
      >
        {/* 左侧消息区域 */}
        <Splitter.Panel defaultSize="40%" min="20%" max="70%">
          <div
            style={{
              display: "flex",
              flexDirection: "column",
              // 仅使用渐变背景（参考 PreMessageInterface 的配色）
              background: 'linear-gradient(135deg, #E0F4FF 0%, #FFFFFF 50%, #E6FCF8 100%)',
              height: "100%",
              position: "relative",
              overflow: "hidden",
            }}
          >
            {/* 顶部渐变遮罩（消息列表顶部，导航栏下面） */}
            <div
              className="absolute top-0 left-0 right-[12px] z-10 h-[50px] w-full pointer-events-none transition-opacity duration-300 ease-in-out opacity-100"
              style={{
                background:
                  "linear-gradient(rgb(255, 255, 255) 0%, rgba(255, 255, 255, 0) 100%)",
              }}
            />
            {/* 底部输入框上方渐变遮罩 */}
            <div
              className="absolute left-0 right-[12px] z-10 h-[50px] w-full pointer-events-none transition-opacity duration-300 ease-in-out"
              style={{
                background:
                  "linear-gradient(to top, rgb(255, 255, 255) 0%, rgba(255, 255, 255, 0) 100%)",
                bottom: "151px",
                opacity: 1,
              }}
            />
            {/* 消息列表 */}
            <div
              style={{
                flex: 1,
                padding: "20px",
                overflowY: "auto",
                // 透明以展示外层渐变
                background: "transparent",
              }}
            >
              {conversations.length === 0 ? (
                <div className="h-full flex flex-col items-center justify-center pb-24 gap-10">
                  <Welcome
                    variant="borderless"
                    title={
                      <GradientText
                        colors={['#2563eb', '#0ea5e9', '#06b6d4', '#2563eb']}
                        animationSpeed={5}
                        className="text-3xl font-bold tracking-tight leading-normal py-1"
                      >
                        你好，我是 Crispix Agent
                      </GradientText>
                    }
                    description={
                      <div className="text-slate-500 text-base mt-3 font-medium tracking-wide">
                        我可以帮你创作图片、增强图片质量，或者进行图片风格迁移。
                      </div>
                    }
                    style={{ background: 'transparent' }}
                  />
                  
                  <div className="w-full max-w-4xl px-8">
                    <Typography.Title level={5} className="!text-gray-400 !mb-6 !font-normal pl-1 tracking-wide">
                      你可以试着问我：
                    </Typography.Title>
                    <div className="grid grid-cols-1 md:grid-cols-3 gap-6">
                      {[
                        {
                          icon: <BgColorsOutlined />,
                          title: '风格迁移',
                          desc: '生成一张赛博朋克风格的猫咪图片',
                          theme: {
                            defaultBg: 'bg-gradient-to-br from-violet-50/80 to-purple-50/60',
                            hoverBg: 'hover:from-violet-100/90 hover:to-purple-100/70',
                            defaultBorder: 'border-violet-100/80',
                            hoverBorder: 'hover:border-violet-200',
                            defaultIconBg: 'bg-gradient-to-br from-violet-100 to-purple-100',
                            defaultIconColor: 'text-violet-500',
                            iconBg: 'group-hover:from-violet-500 group-hover:to-purple-600',
                            iconShadow: 'group-hover:shadow-violet-200',
                            titleGradient: 'from-violet-600 via-purple-600 to-fuchsia-500',
                            lineColor: 'via-violet-400'
                          }
                        },
                        {
                          icon: <ThunderboltOutlined />,
                          title: '画质增强',
                          desc: '帮我把这张图片变清晰',
                          theme: {
                            defaultBg: 'bg-gradient-to-br from-blue-50/80 to-cyan-50/60',
                            hoverBg: 'hover:from-blue-100/90 hover:to-cyan-100/70',
                            defaultBorder: 'border-blue-100/80',
                            hoverBorder: 'hover:border-blue-200',
                            defaultIconBg: 'bg-gradient-to-br from-blue-100 to-cyan-100',
                            defaultIconColor: 'text-blue-500',
                            iconBg: 'group-hover:from-blue-500 group-hover:to-cyan-600',
                            iconShadow: 'group-hover:shadow-blue-200',
                            titleGradient: 'from-blue-600 via-cyan-600 to-teal-500',
                            lineColor: 'via-blue-400'
                          }
                        },
                        {
                          icon: <PictureOutlined />,
                          title: '图像创作',
                          desc: '将这张风景照转为油画风格',
                          theme: {
                            defaultBg: 'bg-gradient-to-br from-amber-50/80 to-orange-50/60',
                            hoverBg: 'hover:from-amber-100/90 hover:to-orange-100/70',
                            defaultBorder: 'border-amber-100/80',
                            hoverBorder: 'hover:border-amber-200',
                            defaultIconBg: 'bg-gradient-to-br from-amber-100 to-orange-100',
                            defaultIconColor: 'text-amber-500',
                            iconBg: 'group-hover:from-amber-500 group-hover:to-orange-600',
                            iconShadow: 'group-hover:shadow-amber-200',
                            titleGradient: 'from-amber-600 via-orange-500 to-rose-500',
                            lineColor: 'via-amber-400'
                          }
                        },
                      ].map((item, index) => (
                        <div
                          key={index}
                          onClick={() => handleSendMessage({ message: item.desc })}
                          className={`group relative flex flex-col gap-4 p-6 ${item.theme.defaultBg} ${item.theme.hoverBg} border ${item.theme.defaultBorder} ${item.theme.hoverBorder} rounded-[24px] transition-all duration-300 cursor-pointer shadow-[0_2px_12px_rgba(0,0,0,0.04)] hover:shadow-[0_16px_32px_rgba(0,0,0,0.08)] hover:-translate-y-1`}
                        >
                          <div className={`w-14 h-14 flex items-center justify-center ${item.theme.defaultIconBg} ${item.theme.defaultIconColor} rounded-2xl bg-gradient-to-br ${item.theme.iconBg} group-hover:text-white transition-all duration-300 shadow-sm ${item.theme.iconShadow}`}>
                            {React.cloneElement(item.icon, { 
                              style: { fontSize: 26, color: 'inherit' } 
                            })}
                          </div>
                          <div>
                            <div className={`font-bold mb-2 text-lg bg-gradient-to-r ${item.theme.titleGradient} bg-clip-text text-transparent transition-all`}>
                              {item.title}
                            </div>
                            <div className="text-sm text-gray-500 leading-relaxed group-hover:text-gray-600 font-medium">
                              {item.desc}
                            </div>
                          </div>
                          {/* 底部装饰线条 */}
                          <div className={`absolute bottom-0 left-10 right-10 h-[3px] rounded-full bg-gradient-to-r from-transparent ${item.theme.lineColor} to-transparent opacity-0 group-hover:opacity-100 transition-all duration-500 translate-y-2 group-hover:translate-y-0`} />
                        </div>
                      ))}
                    </div>
                  </div>
                </div>
              ) : (
                conversations.map((chat) => {
                  return (
                    <div key={chat.requestId}>
                      <MessageList
                        chat={chat}
                        changeTool={changeTool}
                        changePlan={changePlan}
                        onSubmitAnswer={(text) => handleSendMessage({ message: text })}
                      />
                    </div>
                  );
                })
              )}
            </div>

            {/* 底部输入框 */}
            <div
              style={{
                padding: "20px",
                background: "white",
                borderTop: "1px solid #d9d9d9",
                flexShrink: 0,
              }}
            >
              <ProjectChatInput
                placeholder="继续对话..."
                send={handleSendMessage}
                loading={loading}
                contextUsage={contextUsage}
                onStop={() => {
                sseAbortRef.current?.();
                clearLoadingState();
              }}
              />
            </div>
          </div>
        </Splitter.Panel>

        {/* 右侧工作空间面板 */}
        <Splitter.Panel>
          <div
            style={{
              background: "white",
              height: "100%",
              overflow: "hidden",
              position: "relative",
            }}
          >
            <WorkspacePanel
              taskList={taskList}
              plan={plan}
              selectedImage={selectedImage}
              onImageSelect={setSelectedImage}
              ref={actionViewRef}
              onClose={() => changeActionStatus(false)}
              showCloseButton={false}
            />
          </div>
        </Splitter.Panel>
      </Splitter>

      {/* 图片信息弹窗 */}
      <ImageInfoModal
        open={imageInfoModalOpen}
        onClose={() => setImageInfoModalOpen(false)}
        imageObj={
          selectedImage
            ? typeof selectedImage === "object"
              ? selectedImage
              : { url: selectedImage }
            : null
        }
      />
      </div>
    </AuthGuard>
  );
};

const ProjectPage = (props) => (
  <Suspense fallback={
    <div className="min-h-screen flex items-center justify-center bg-white">
      <LoadingOutlined className="text-4xl text-blue-500" />
    </div>
  }>
    <ProjectPageContent {...props} />
  </Suspense>
);

const ProjectPageWithApp = (props) => {
  return (
    <App>
      <ProjectPage {...props} />
    </App>
  );
};

export default ProjectPageWithApp;
