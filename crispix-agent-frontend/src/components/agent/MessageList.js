// 顶部 import 修改
import React, { useRef, useEffect, useState } from "react";
import { Bubble, FileCard, Think } from "@ant-design/x";
import { XMarkdown } from "@ant-design/x-markdown";
import {
  Card,
  Typography,
  Space,
  Button,
  Spin,
  Collapse,
  theme,
  Image as AntImage,
  Skeleton,
  Radio,
  Checkbox,
  Input,
  Tag,
  Divider,
} from "antd";
import { CaretRightOutlined, LoadingOutlined, CloseCircleOutlined } from "@ant-design/icons";
import {
  FileTextOutlined,
  ReloadOutlined,
  CopyOutlined,
  LikeOutlined,
  DislikeOutlined,
  ProjectOutlined,
  ToolOutlined,
  BookOutlined,
  CheckCircleOutlined,
  UnorderedListOutlined,
  PictureOutlined,
  FileTextOutlined as ReportOutlined,
  QuestionCircleOutlined,
  BulbOutlined,
  FileImageFilled,
} from "@ant-design/icons";
// 注意：用户消息里的图片预览建议使用 antd Image（支持 blob/url + 预览）
// import Image from 'next/image';
import { buildAction } from "@/utils/chat";
import { HistoryMessageTransformer } from "@/utils/history";

const { Text } = Typography;

// ======================== 用户附件渲染（图片/文件） ========================
const withExtraQuery = (url, extra) => {
  if (!url) return "";
  return url.includes("?") ? `${url}&${extra}` : `${url}?${extra}`;
};

const UserAttachments = ({ attachments = [] }) => {
  // MOCK: 强制注入多张测试图片，验证排列效果
  // TODO: 验证完毕后请删除以下 mockData 及合并逻辑

  const combinedAttachments = attachments || [];

  if (!Array.isArray(combinedAttachments) || combinedAttachments.length === 0)
    return null;

  const isImageLike = (a) => {
    // 1) 有 thumbUrl -> 认为是图片
    if (a.thumbUrl) return true;

    // 2) type 检查
    const t = typeof a?.type === "string" ? a.type.toLowerCase() : "";
    if (
      t.startsWith("image/") ||
      ["jpeg", "jpg", "png", "webp", "gif", "bmp", "svg"].includes(t)
    )
      return true;

    // 3) fileType 检查
    const ft = typeof a?.fileType === "string" ? a.fileType.toLowerCase() : "";
    if (ft === "image" || ft.startsWith("image")) return true;

    // 4) url 检查
    const u = typeof a?.url === "string" ? a.url.toLowerCase() : "";
    return /\.(png|jpg|jpeg|webp|gif|bmp|svg)(\?.*)?$/.test(u);
  };

  const normalized = combinedAttachments
    .map((a) => ({
      ...a,
      previewSrc: a.thumbUrl || a.url,
      isImage: isImageLike(a),
      displayName: a.name || a.fileName || "文件",
    }))
    .filter((a) => !!a.previewSrc);

  const imageItems = normalized.filter((a) => a.isImage);
  const otherItems = normalized.filter((a) => !a.isImage);

  return (
    <div className={imageItems.length > 0 ? "mt-3" : "mt-2"}>
      {imageItems.length > 0 && (
        <div className="flex flex-wrap gap-2 justify-start">
          <AntImage.PreviewGroup>
            {imageItems.map((a) => (
              <div
                key={a.uid || a.fileId || a.displayName}
                className="rounded-xl overflow-hidden"
              >
                <AntImage
                  src={a.previewSrc}
                  alt={a.displayName}
                  width={120}
                  height={120}
                  className="object-cover"
                />
              </div>
            ))}
          </AntImage.PreviewGroup>
        </div>
      )}

      {otherItems.length > 0 && (
        <div
          className={`flex flex-col gap-1.5 ${
            imageItems.length > 0 ? "mt-2" : ""
          }`}
        >
          {otherItems.map((a) => (
            <div
              key={a.uid || a.fileId || a.name}
              className="max-w-[360px] px-3 py-2.5 rounded-xl bg-white/10 border border-white/20 flex items-center gap-2"
            >
              <FileTextOutlined className="text-xl opacity-90" />
              <div className="text-xs opacity-95 break-all">
                {a.displayName}
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
};

// ======================== 用户消息整体样式（文本 + 附件） ========================
const UserMessageBubble = ({ text, attachments }) => {
  return (
    <div className="max-w-[560px] px-4 py-3 rounded-[20px] rounded-tr-[4px] bg-slate-800/80 backdrop-blur-md border border-white/10 text-white shadow-sm">
      <div className="text-[15px] leading-relaxed whitespace-pre-wrap break-words font-normal tracking-wide">
        {text}
      </div>
      <UserAttachments attachments={attachments} />
    </div>
  );
};

// ======================== 历史消息渲染（assistant/tool） ========================

const ImageSkeleton = () => (
  <Skeleton.Image active style={{ width: 60, height: 60 }} />
);

// 自定义图片组件：使用原生 img 标签，限制图片大小
const CustomImage = ({ src, alt, domNode, node, streamStatus, children, ...props }) => {
  // 过滤掉不应该传递给原生 DOM 元素的 props
  // domNode、node 和 streamStatus 是 XMarkdown 传递的特殊属性，不应该传递给原生 img
  return (
    <img
      src={src}
      alt={alt || "图片"}
      style={{
        maxWidth: "300px",
        maxHeight: "200px",
        borderRadius: "8px",
        objectFit: "contain",
        display: "block",
        margin: "8px 0",
      }}
      {...props}
    />
  );
};
// 任务渲染
const PlanSection = ({ plan }) => (
  <div>
    <div className="text-[16px] font-[600] mb-[8px]">任务计划</div>
    {plan.map((p, i) => (
      <div key={i} className="mb-[8px]">
        {/* 只有当name不为空时才显示stage名称 */}
        {p.name && p.name.trim() !== '' && (
          <div className="h-[22px] text-[#2029459E] text-[15px] font-[500] flex items-center mb-[5px]">
            <div className="w-[6px] h-[6px] rounded-[50%] bg-[#27272a] mx-4"></div>
            {p.name}
          </div>
        )}
        <div className={p.name && p.name.trim() !== '' ? "ml-[22px] text-[15px]" : "text-[15px]"}>
          {p.list.map((step, j) => (
            <div key={j} className="leading-[22px]">
              {j + 1}.{step}
            </div>
          ))}
        </div>
      </div>
    ))}
  </div>
);
// 结论渲染
const ConclusionSection = ({ chat }) => {
  const displayText =
    chat.conclusion?.resultMap?.taskSummary ||
    chat.conclusion?.result ||
    "结论";
  return (
    <>
      <CheckCircleOutlined className="text-[#10B981] mr-2 text-[16px]" />
      <span className="text-[16px] font-semibold text-[#1E293B]">结论</span>
      <XMarkdown
        content={displayText}
        className="text-[15px] text-[#475569] leading-6"
        components={{
          "incomplete-image": ImageSkeleton,
          img: CustomImage,
        }}
        streaming={{ hasNextChunk: false }}
      />
    </>
  );
};

const TimeLine = ({ chat, changeActiveChat, changePlan, onSubmitAnswer }) => (
  <>
    {console.log("时间轴内容渲染chat", chat)}
    {chat.tasks.map((t, i) => {
      const lastTask = i === chat.tasks.length - 1;
      const isReactType = chat.isReactType; // 从chat中获取isReactType

      return (
        <div className="w-full flex" key={i}>
          {/* 时间轴装饰：!isReactType 时显示左侧图标和连接线 */}
          {!isReactType ? (
            <div className="w-[30px] mt-[2px] mb-[8px] relative shrink-0 overflow-hidden">
              {lastTask && chat.loading ? (
                <LoadingOutlined style={{ fontSize: '16px', color: '#0958d9', position: 'absolute', top: '0px', left: '0' }} />
              ) :  (
                <CheckCircleOutlined style={{ fontSize: '16px', color: '#0958d9', position: 'absolute', top: '0px', left: '0' }} />
              )}
              <div className="h-full w-[1px] border-dashed border-l-[1px] border-[#c0c0c0] ml-[7px]"></div>
              </div>
          ) : null}
  
          <div className="flex-1 mb-2 overflow-hidden">
            <TimeLineContent
              tasks={t}
              changeActiveChat={changeActiveChat}
              changePlan={changePlan}
              isReactType={isReactType}
              onSubmitAnswer={onSubmitAnswer}
            />
          </div>
        </div>
      );
    })}
  </>
);

// 时间轴内容渲染
const TimeLineContent = ({
  tasks,
  changeActiveChat,
  changePlan,
  isReactType,
  onSubmitAnswer,
}) => (
  <>
    {console.log("时间轴内容渲染tasks", tasks)}
    {console.log("时间轴内容渲染tasks。children", tasks.children)}
    {tasks.map((t, i) => (
      <div key={i} className="overflow-hidden">
        {/* 任务标题显示：!isReactType 时显示任务名称 */}
        {!isReactType ? <div className="font-medium">{t.task}</div> : null}
        {(t.children || []).map((tool, j) => (
          <div key={j}>
            <ToolItem
              tool={tool}
              changePlan={changePlan}
              changeActiveChat={changeActiveChat}
              onSubmitAnswer={onSubmitAnswer}
            />
          </div>
        ))}
      </div>
    ))}
  </>
);
// 长文本（Skill / 工具长输出）默认折叠组件，避免刷屏占满聊天框
const CollapsibleSkillContent = ({ content, label = "Skill 规范内容" }) => {
  const [expanded, setExpanded] = useState(false);
  const text = typeof content === "string" ? content : String(content ?? "");
  if (!text) return null;

  return (
    <div className="mt-2">
      <button
        type="button"
        onClick={() => setExpanded((prev) => !prev)}
        className="inline-flex items-center gap-1.5 text-xs font-medium text-emerald-700 hover:text-emerald-900 bg-white/80 hover:bg-white border border-emerald-200/80 rounded-lg px-2.5 py-1 transition-colors cursor-pointer"
      >
        <CaretRightOutlined
          rotate={expanded ? 90 : 0}
          style={{ fontSize: 11, transition: "transform 0.2s" }}
        />
        <span>{expanded ? `收起${label}` : `查看${label}（${text.length} 字）`}</span>
      </button>

      {expanded && (
        <div className="mt-2 text-gray-600 text-xs leading-5 whitespace-pre-wrap break-words max-h-64 overflow-y-auto bg-white/90 rounded-lg px-3 py-2.5 border border-emerald-100">
          {text}
        </div>
      )}
    </div>
  );
};

// 结构化提问确认卡片（Human-in-the-Loop，基于 Ant Design）
const AskUserQuestionCard = ({ title, questions, onSubmitAnswer }) => {
  const [answers, setAnswers] = useState(() => {
    const init = {};
    (questions || []).forEach((q, idx) => {
      const qid = q.id || `q_${idx + 1}`;
      init[qid] = q.multiSelect ? [] : (q.options?.[0] || "");
    });
    return init;
  });
  const [customNote, setCustomNote] = useState("");
  const [submitted, setSubmitted] = useState(false);

  if (!Array.isArray(questions) || questions.length === 0) return null;

  const handleSingleChange = (qid, value) => {
    if (submitted) return;
    setAnswers((prev) => ({ ...prev, [qid]: value }));
  };

  const handleMultiChange = (qid, checkedValues) => {
    if (submitted) return;
    setAnswers((prev) => ({ ...prev, [qid]: checkedValues }));
  };

  const handleConfirm = () => {
    if (submitted || !onSubmitAnswer) return;
    const lines = questions.map((q, idx) => {
      const qid = q.id || `q_${idx + 1}`;
      const val = answers[qid];
      const text = Array.isArray(val)
        ? (val.length > 0 ? val.join("、") : (q.options?.[0] || "默认"))
        : (val || q.options?.[0] || "默认");
      return `${idx + 1}. ${q.question}：${text}`;
    });
    if (customNote.trim()) {
      lines.push(`补充说明：${customNote.trim()}`);
    }
    setSubmitted(true);
    onSubmitAnswer(`我已确认以下方案，请按此继续执行：\n${lines.join("\n")}`);
  };

  return (
    <Card
      size="small"
      className="mt-2.5"
      styles={{
        header: { minHeight: 38, padding: "6px 14px" },
        body: { padding: "12px 14px" },
      }}
      title={
        <Space size={8}>
          <QuestionCircleOutlined style={{ color: "#1677ff" }} />
          <Text strong style={{ fontSize: 13 }}>
            {title || "请确认以下选项"}
          </Text>
        </Space>
      }
      extra={
        submitted ? (
          <Tag color="success" icon={<CheckCircleOutlined />} style={{ marginInlineEnd: 0 }}>
            已提交
          </Tag>
        ) : (
          <Tag color="processing" style={{ marginInlineEnd: 0 }}>
            待确认
          </Tag>
        )
      }
    >
      <Space direction="vertical" size={12} style={{ width: "100%" }}>
        {questions.map((q, idx) => {
          const qid = q.id || `q_${idx + 1}`;
          const current = answers[qid];
          return (
            <div key={qid}>
              <div style={{ marginBottom: 8 }}>
                <Text strong style={{ fontSize: 13 }}>
                  {idx + 1}. {q.question}
                </Text>
                {q.multiSelect && (
                  <Tag color="blue" style={{ marginLeft: 8, fontSize: 11 }}>
                    多选
                  </Tag>
                )}
              </div>

              {q.multiSelect ? (
                <Checkbox.Group
                  disabled={submitted}
                  value={Array.isArray(current) ? current : []}
                  onChange={(vals) => handleMultiChange(qid, vals)}
                  style={{ width: "100%" }}
                >
                  <Space wrap size={[8, 8]}>
                    {(q.options || []).map((opt) => (
                      <Checkbox key={opt} value={opt}>
                        <span style={{ fontSize: 12.5 }}>{opt}</span>
                      </Checkbox>
                    ))}
                  </Space>
                </Checkbox.Group>
              ) : (
                <Radio.Group
                  disabled={submitted}
                  value={current}
                  onChange={(e) => handleSingleChange(qid, e.target.value)}
                  style={{ width: "100%" }}
                >
                  <Space wrap size={[8, 8]}>
                    {(q.options || []).map((opt) => (
                      <Radio key={opt} value={opt}>
                        <span style={{ fontSize: 12.5 }}>{opt}</span>
                      </Radio>
                    ))}
                  </Space>
                </Radio.Group>
              )}
            </div>
          );
        })}

        {!submitted && (
          <>
            <Divider style={{ margin: "4px 0" }} />
            <Space.Compact style={{ width: "100%" }}>
              <Input
                size="middle"
                allowClear
                value={customNote}
                onChange={(e) => setCustomNote(e.target.value)}
                onPressEnter={handleConfirm}
                placeholder="可选：补充其他要求（留空则按所选执行）"
              />
              <Button
                type="primary"
                icon={<CheckCircleOutlined />}
                onClick={handleConfirm}
              >
                确认并继续
              </Button>
            </Space.Compact>
          </>
        )}
      </Space>
    </Card>
  );
};

// 工具产物区域（success 后填充，历史回放直接展示）
const ToolProductContent = ({ tool, changeActiveChat, onSubmitAnswer }) => {
  const productType = tool.messageType === "tool_status" ? tool.toolType : tool.messageType;

  if (productType === "ask_user_question" && Array.isArray(tool.resultMap?.questions)) {
    return (
      <AskUserQuestionCard
        title={tool.resultMap?.title}
        questions={tool.resultMap.questions}
        onSubmitAnswer={onSubmitAnswer}
      />
    );
  }

  if (productType === "image" && tool.resultMap?.url) {
    return (
      <div className="mt-2">
        <FileCard
          name={tool.resultMap.name}
          byte={tool.resultMap.picSize}
          icon={
            <FileImageFilled
              style={{ fontSize: "36px", color: "rgb(22, 119, 255)" }}
            />
          }
          onClick={() => changeActiveChat?.(tool)}
        />
      </div>
    );
  }

  if (productType === "image_ocr" && tool.resultMap?.content) {
    return (
      <div className="rounded-xl bg-gray-50 px-3 py-2 mt-2">
        <div className="text-gray-500 text-sm leading-5 whitespace-pre-wrap">
          {tool.resultMap.content}
        </div>
      </div>
    );
  }

  if (productType === "prompt_opt_tool") {
    const optText =
      tool.resultMap?.optimizedPrompt ||
      tool.resultMap?.data ||
      tool.resultMap?.codeOutput ||
      tool.resultMap?.toolResultText;
    if (!optText) return null;
    if (String(optText).length > 200) {
      return <CollapsibleSkillContent content={optText} label="优化后提示词" />;
    }
    return (
      <div className="text-gray-600 text-xs leading-5 whitespace-pre-wrap mt-2 bg-white/90 rounded-lg px-3 py-2 border border-emerald-100">
        {optText}
      </div>
    );
  }

  if (productType === "skill") {
    const skillContent =
      tool.resultMap?.content ||
      tool.skillPayload?.content ||
      tool.toolResult?.toolResult ||
      tool.resultMap?.toolResultText;
    if (!skillContent) return null;
    return <CollapsibleSkillContent content={skillContent} label="Skill 规范内容" />;
  }

  if (productType === "tool_result" && (tool.toolResult?.toolResult || tool.resultMap?.toolResultText)) {
    const resultText = tool.toolResult?.toolResult || tool.resultMap?.toolResultText;
    if (String(resultText).length > 260) {
      return <CollapsibleSkillContent content={resultText} label="工具返回详情" />;
    }
    return (
      <div className="text-gray-500 text-sm leading-5 whitespace-pre-wrap mt-2">
        {resultText}
      </div>
    );
  }

  return null;
};

/** 解析被调用的 skill 名称（非工具名 skill_read_tool） */
const resolveSkillName = (tool) =>
  tool.resultMap?.skillName ||
  tool.paramSummary?.skill_name ||
  tool.toolPayload?.skillKey ||
  tool.toolPayload?.skillName ||
  null;

// 按 toolType 渲染 RUNNING / success 过渡态骨架
const ToolTypeSkeleton = ({ toolType }) => {
  switch (toolType) {
    case "image":
      return <ImageSkeleton />;
    case "image_ocr":
    case "prompt_opt_tool":
    case "skill":
      return <Skeleton active paragraph={{ rows: 3 }} title={false} />;
    case "file":
      return (
        <div className="flex items-center gap-2 text-gray-400 text-sm mt-2">
          <FileTextOutlined />
          <span>文件处理中...</span>
        </div>
      );
    default:
      return (
        <div className="flex items-center gap-2 text-gray-400 text-sm mt-2">
          <Spin size="small" />
          <span>工具执行中...</span>
        </div>
      );
  }
};

// tool_status 状态卡片：RUNNING → success（占位）→ 产物填充
const ToolStatusItem = ({ tool, changeActiveChat, onSubmitAnswer }) => {
  const toolStatus = tool.toolStatus || tool.resultMap?.status || "success";
  const toolType = tool.toolType || tool.resultMap?.toolType || tool.messageType;
  const isSkill = toolType === "skill" || tool.messageType === "skill";
  const skillName = isSkill ? resolveSkillName(tool) : null;
  const displayName = isSkill
    ? "Skill 调用"
    : tool.displayName ||
      tool.resultMap?.displayName ||
      tool.toolPayload?.displayName ||
      "工具";
  const toolName =
    tool.toolResult?.toolName ||
    tool.toolPayload?.toolName ||
    tool.resultMap?.toolName ||
    null;
  const statusMessage =
    tool.statusMessage || tool.resultMap?.message || null;
  const errorMessage = tool.errorMessage || tool.resultMap?.errorMessage;
  const paramSummary = tool.paramSummary || tool.resultMap?.paramSummary;
  const cardSubtitle = isSkill
    ? toolStatus === "failed"
      ? [skillName, "执行失败"].filter(Boolean).join(" ")
      : skillName || statusMessage || ""
    : [toolName, toolStatus === "failed" ? "执行失败" : statusMessage]
        .filter(Boolean)
        .join(" ");
  const hasProduct =
    !!tool.resultMap?.url ||
    !!tool.resultMap?.questions ||
    !!tool.resultMap?.optimizedPrompt ||
    !!tool.resultMap?.content ||
    !!tool.resultMap?.toolResultText ||
    !!tool.skillPayload?.content ||
    !!tool.resultMap?.data ||
    !!tool.resultMap?.codeOutput ||
    !!tool.toolResult?.toolResult;

  const lastTriggeredUrlRef = useRef(null);
  useEffect(() => {
    const url = tool?.resultMap?.url;
    if (url && toolStatus === "success" && lastTriggeredUrlRef.current !== url) {
      lastTriggeredUrlRef.current = url;
      changeActiveChat?.(tool);
    }
  }, [tool?.resultMap?.url, changeActiveChat, tool, toolStatus]);

  const statusIcon =
    toolStatus === "RUNNING" ? (
      <Spin indicator={<LoadingOutlined spin />} size="small" />
    ) : toolStatus === "failed" ? (
      <CloseCircleOutlined style={{ color: "#ef4444", fontSize: 16 }} />
    ) : (
      <CheckCircleOutlined style={{ color: "#10b981", fontSize: 16 }} />
    );

  const headerBg =
    toolStatus === "failed"
      ? "bg-red-50 border-red-100"
      : toolStatus === "RUNNING"
        ? "bg-blue-50/60 border-blue-100"
        : "bg-emerald-50/60 border-emerald-100";

  return (
    <div className="mt-2">
      <div className={`rounded-2xl border px-4 py-3 ${headerBg}`}>
        <div className="flex items-center gap-2 min-w-0">
          {statusIcon}
          <span className="font-medium text-[14px] text-gray-800 truncate">
            {displayName}
          </span>
          {cardSubtitle && (
            <span className="text-[12px] text-gray-500 truncate flex-1">
              {cardSubtitle}
            </span>
          )}
        </div>

        {toolStatus === "RUNNING" && !isSkill && paramSummary?.prompt && (
          <div className="text-[12px] text-gray-400 mt-2 truncate">
            prompt: {String(paramSummary.prompt)}
          </div>
        )}

        {toolStatus === "RUNNING" && isSkill && paramSummary?.skill_name && (
          <div className="text-[12px] text-gray-400 mt-2 truncate">
            skill: {String(paramSummary.skill_name)}
          </div>
        )}

        {toolStatus === "RUNNING" && (
          <div className="mt-3">
            <ToolTypeSkeleton toolType={toolType} />
          </div>
        )}

        {toolStatus === "success" && !hasProduct && (
          <div className="mt-3 text-[12px] text-gray-400">内容加载中...</div>
        )}

        {toolStatus === "success" && hasProduct && (
          <ToolProductContent
            tool={tool}
            changeActiveChat={changeActiveChat}
            onSubmitAnswer={onSubmitAnswer}
          />
        )}

        {toolStatus === "failed" && errorMessage && (
          <div className="mt-2 text-[13px] text-red-600 leading-5">{errorMessage}</div>
        )}
      </div>
    </div>
  );
};

// 具体工具项渲染
// ToolItem：当 tool.resultMap.url 存在时自动切换工作区图片
const ToolItem = ({ tool, changePlan, changeActiveChat, onSubmitAnswer }) => {
  const actionInfo = buildAction(tool);
  console.log("具体工具项渲染actionInfo", actionInfo);
  const lastTriggeredUrlRef = useRef(null);

  useEffect(() => {
    const url = tool?.resultMap?.url;
    if (url && lastTriggeredUrlRef.current !== url) {
      lastTriggeredUrlRef.current = url;
      changeActiveChat?.(tool);
    }
  }, [tool?.resultMap?.url, changeActiveChat, tool]);

  const toolStatus =
    tool.toolStatus ||
    tool.resultMap?.status ||
    (["image", "image_ocr", "skill", "file", "prompt_opt_tool", "ask_user_question"].includes(
      tool.messageType
    ) && tool.resultMap?.isFinal !== false
      ? "success"
      : undefined);

  if (tool.messageType === "tool_status" || toolStatus) {
    return (
      <ToolStatusItem
        tool={{ ...tool, toolStatus: toolStatus || tool.toolStatus }}
        changeActiveChat={changeActiveChat}
        onSubmitAnswer={onSubmitAnswer}
      />
    );
  }

  switch (tool.messageType) {
    case "plan": {
      const completedIndex =
        tool.plan?.stepStatus.lastIndexOf("completed") || 0;
      return (
        <div
          className="mt-2 flex items-center px-4 py-2 bg-gray-100 w-fit rounded-2xl cursor-pointer overflow-hidden max-w-full"
          onClick={() => changePlan?.()}
        >
          {React.createElement(getIcon(tool.messageType), {
            style: { fontSize: "16px", color: "#4040ff" },
          })}
          <div className="px-2 flex items-center overflow-hidden">
            <div className="flex-shrink">已完成</div>
            <div className="text-gray-500 text-sm flex-1 overflow-hidden whitespace-nowrap text-ellipsis ml-2">
              {tool.plan?.steps[completedIndex]}
            </div>
          </div>
        </div>
      );
    }
    case "tool_thought": {
      console.log("具体工具项渲染tool_thought", tool.toolThought);
      return (
        <div className="mt-2">
          <Think title={"思考过程"}>{tool.toolThought}</Think>
        </div>
      );
    }
    case "task_summary": {
      return (
        <div className="mt-2">
          <div className="mb-2">{tool.resultMap.taskSummary}</div>
        </div>
      );
    }
    case "prompt_opt_tool": {
      return (
        <div className="mt-2">
          <div className="rounded-xl bg-gray-100 px-3 py-2">
            <div className="mb-1 flex items-center">
              {React.createElement(BulbOutlined, {
                style: { fontSize: "16px", color: "#4040ff" },
              })}
              <span className="ml-1 font-medium">提示词优化</span>
              {!tool.resultMap?.isFinal && (
                <Spin size="small" className="ml-2" />
              )}
            </div>
            <div className="text-gray-500 text-sm leading-5 whitespace-pre-wrap max-h-48 overflow-y-auto">
              {tool.resultMap?.data || ""}
            </div>
          </div>
        </div>
      );
    }

    default: {
      const loadingType = ["html", "markdown", "prompt_opt_tool"];
      const loading =
        !tool.resultMap?.isFinal &&
        ((tool.messageType === "deep_search" &&
          (tool.resultMap.messageType === "extend" ||
            tool.resultMap.messageType === "report")) ||
          loadingType.includes(tool.messageType));
      return (
        <div>
          <div
            className="mt-[8px] flex items-center  py-4 bg-[#F2F3F7] w-fit rounded-[16px] cursor-pointer overflow-hidden max-w-full"
            onClick={() => {
              console.log("当前点击的tool:", tool);
            }}
          >
            {loading ? (
              <Spin indicator={<LoadingOutlined spin />} size="small" />
            ) : (
              <i
                className={`font_family ${getIcon(
                  tool.messageType === "deep_search" &&
                    tool.resultMap.messageType === "report"
                    ? "file"
                    : tool.messageType
                )}`}
              ></i>
            )}
            <div className="px-4 flex items-center overflow-hidden">
              <ToolOutlined className="shrink-0 mr-2 text-[14px]" />
              <div className="shrink-0">调用工具</div>
              <div className="text-[#2029459E] text-[13px] overflow-hidden whitespace-nowrap text-ellipsis flex-1 ml-[8px]">
                {actionInfo.name}
              </div>
            </div>
          </div>

          {tool.messageType === "image" && (
            <div className="mt-2">
              <FileCard
                name={tool.resultMap.name}
                byte={tool.resultMap.picSize}
                icon={
                  <FileImageFilled
                    style={{ fontSize: "36px", color: "rgb(22, 119, 255)" }}
                  />
                }
                onClick={() => changeActiveChat(tool)}
              />
            </div>
          )}

          {tool.messageType === "image_ocr" &&
            (() => {
              return (
                <div className="rounded-xl bg-gray-100 px-3 py-2 mt-2">
                  <div className="mb-1">
                    {React.createElement(BulbOutlined, {
                      style: { fontSize: "16px", color: "#4040ff" },
                    })}
                    <span className="ml-1 font-medium">图片视觉理解</span>
                  </div>
                  <div className="text-gray-500 text-sm leading-5">
                    {tool.resultMap.content}
                  </div>
                </div>
              );
            })()}
        </div>
      );
    }
  }
};

const getIcon = (messageType) => {
  const iconMap = {
    plan: ProjectOutlined,
    tool_result: ToolOutlined,
    knowledge: BookOutlined,
    result: CheckCircleOutlined,
    task_summary: UnorderedListOutlined,
    image: PictureOutlined,
    report: ReportOutlined,
  };
  return iconMap[messageType] || QuestionCircleOutlined;
};

// 常量定义
const AGENT_PLACEHOLDER = "AI正在思考中...";

//props定义chat
const MessageList = ({ chat, changeTool, changePlan, onSubmitAnswer }) => {
  // 时间轴工具项的点击，往上传参
  const changeActiveChat = (tool) => {
    changeTool?.(tool);
  };

  const chatRef = useRef(null);

  // 构建消息项目数组
  const buildMessageItems = () => {
    const items = [];
    // 添加用户查询消息
    if (chat.query) {
      items.push({
        key: "user-query",
        role: "user",
        // 让 Bubble 外壳不干涉我们内部的美术布局
        classNames: { content: "!bg-transparent !p-0" },
        content: (
          <UserMessageBubble text={chat.query} attachments={chat.attachments} />
        ),
        placement: "end",
      });
    }

    // 添加提醒
    if (chat.tip) {
      items.push({
        key: "tip",
        role: "tip",
        content: chat.tip,
      });
    }
    // 添加思考过程：!isReactType 时显示所有 plan_thought 消息
    if (!chat.isReactType) {
      // 优先使用 thoughts 数组（SSE 实时消息或历史消息）
      if (Array.isArray(chat.thoughts) && chat.thoughts.length > 0) {
        chat.thoughts.forEach((thought, index) => {
          const thoughtContent = typeof thought === 'string' 
            ? thought 
            : (thought?.content || '');
          if (thoughtContent) {
            const thoughtId = typeof thought === 'object' && thought?.id
              ? thought.id
              : `thought-${index}`;
            items.push({
              key: thoughtId,
              role: "thought",
              classNames: { content: "!bg-transparent !p-0" },
              content: (
                <div className="mt-2">
                  <Think title={"思考过程"}>{thoughtContent}</Think>
                </div>
              ),
            });
          }
        });
      }
      // 从 historyMessages 中提取所有 plan_thought 消息（历史消息）
      else {
        const planThoughtMessages = (chat.historyMessages || []).filter(
          (msg) => msg?.messageType === "plan_thought"
        );

        if (planThoughtMessages.length > 0) {
          planThoughtMessages.forEach((msg, index) => {
            const thoughtText =
              msg?.planThoughtPayload?.thoughtText || msg?.content || "";
            if (thoughtText) {
              items.push({
                key: `thought-${msg?.id || msg?.messageId || `thought-${index}`}`,
                role: "thought",
                classNames: { content: "!bg-transparent !p-0" },
                content: (
                  <div className="mt-2">
                    <Think title={"思考过程"}>{thoughtText}</Think>
                  </div>
                ),
              });
            }
          });
        }
        // 兼容旧格式的单个 thought（向后兼容）
        else if (chat.thought) {
          items.push({
            key: `thought-${Date.now()}`,
            role: "thought",
            classNames: { content: "!bg-transparent !p-0" },
            content: (
              <div className="mt-2">
                <Think title={"思考过程"}>{chat.thought}</Think>
              </div>
            ),
          });
        }
      }
    }
    // 添加计划：!isReactType 时显示 chat.planList
    if (chat.plan && !chat.isReactType) {
      items.push({
        key: "plan",
        role: "plan",
        content: <PlanSection plan={chat.planList || []} />,
      });
    }

    if (chat.tasks.length) {
      items.push({
        key: "tasks",
        role: "tasks",
        content: (
          <TimeLine
            chat={chat}
            changeActiveChat={changeActiveChat}
            changePlan={changePlan}
            onSubmitAnswer={onSubmitAnswer}
          />
        ),
      });
    }

    // 添加结论
    if (chat.conclusion) {
      items.push({
        key: "conclusion",
        role: "conclusion",
        classNames: { content: "bg-gray-orange-gradient" },
        content: <ConclusionSection chat={chat} />,
      });
    }

    console.log("buildMessageItems", items);

    return items;
  };

  const roles = {
    user: {
      placement: "end",
    },
    assistant: {
      placement: "start",
    },
    thought: {
      placement: "start",
      variant: "borderless",
    },
    plan: {
      placement: "start",
    },
    tasks: {
      placement: "start",
    },
    conclusion: {
      placement: "start",
      classNames: { content: "bg-gray-orange-gradient" },
    },
    tip: {
      placement: "start",
    },
  };

  // 转换消息格式以适配 Bubble.List 组件
  const messages = buildMessageItems();

  // 聊天列表组件 - 直接显示消息列表，无welcome界面
  const chatList = (
    <div style={{ height: "100%" }}>
      <Bubble.List
        style={{ height: "100%", paddingInline: 16 }}
        items={messages || []}
        role={{
          ...roles,
          assistant: {
            ...roles.assistant,
            footer: (
              <div style={{ display: "flex" }}>
                <Button type="text" size="small" icon={<ReloadOutlined />} />
                <Button type="text" size="small" icon={<CopyOutlined />} />
                <Button type="text" size="small" icon={<LikeOutlined />} />
                <Button type="text" size="small" icon={<DislikeOutlined />} />
              </div>
            ),
            loadingRender: () => (
              <Space>
                <Spin size="small" />
                {AGENT_PLACEHOLDER}
              </Space>
            ),
          },
        }}
      />
    </div>
  );

  return (
    <div
      ref={chatRef}
      style={{
        flex: 1,
        overflowY: "auto",
        background: "transparent",
      }}
    >
      {chatList}
    </div>
  );
};

export default MessageList;
