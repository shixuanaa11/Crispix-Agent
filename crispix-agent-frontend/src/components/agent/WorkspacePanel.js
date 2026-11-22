import React, {
  useState,
  useCallback,
  forwardRef,
  useImperativeHandle,
} from "react";
import { Card, Button, Space, Typography, Image, Empty, message } from "antd";
import {
  DownloadOutlined,
  ExpandOutlined,
  MessageOutlined,
  SettingOutlined,
  ClearOutlined,
  UpOutlined,
  LoadingOutlined,
  CheckCircleOutlined,
  InfoCircleOutlined,
  EyeOutlined,
} from "@ant-design/icons";
import { ThoughtChain } from "@ant-design/x";

const { Text } = Typography;

const WorkspacePanel = React.forwardRef(
  (
    {
      taskList = [], // 任务列表（思维链数据）
      activeTask = {}, // 当前活动任务
      plan = null, // 任务计划数据
      selectedImage = null, // 当前选中的图片对象 {url, name, picSize, picWidth, picHeight, picScale, picFormat, picColor}
      onImageSelect = null, // 外部组件传入图片的回调函数
      onClose,
    },
    ref
  ) => {
    // 解构plan参数
    const { stages, stepStatus, steps } = plan || {};

    // ThoughtChain 状态管理
    const [expandedKeys, setExpandedKeys] = useState(["item-1"]);
    const [showComplete, setShowComplete] = useState(false);
    const [localSelectedImage, setLocalSelectedImage] = useState(null);

    // 添加历史记录状态 - 存储图片对象数组
    const [imageHistory, setImageHistory] = useState([]);
    
    // 当前所有图片列表（支持多张图片）
    const [allImages, setAllImages] = useState([]);

    // 使用 useImperativeHandle 暴露方法给父组件
    useImperativeHandle(
      ref,
      () => ({
        handleImageUpload: (tool) => {
          console.log("plan", plan);
          console.log("handleImageUpload", tool);
          
          if (!tool.resultMap) {
            return;
          }

          // 支持图片数组：如果 resultMap 有 images 数组，使用数组；否则使用单个图片对象
          let imageList = [];
          if (Array.isArray(tool.resultMap.images)) {
            // 如果 resultMap.images 是数组，直接使用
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

          if (imageList.length === 0) {
            return;
          }

          // 更新所有图片列表
          setAllImages(imageList);
          
          // 默认选中第一张图片
          const firstImage = imageList[0];
          setLocalSelectedImage(firstImage);

          // 添加到历史记录（去重，基于 URL）
          setImageHistory((prev) => {
            const existingUrls = new Set(prev.map(img => img.url));
            const newImages = imageList.filter(img => !existingUrls.has(img.url));
            const newHistory = [...newImages, ...prev];
            return newHistory.slice(0, 10); // 最多保存10张历史图片
          });

          if (onImageSelect) {
            onImageSelect(firstImage);
          }
        },
        // 获取所有图片列表
        getAllImages: () => {
          return allImages;
        },
        // 获取历史记录
        getImageHistory: () => {
          return imageHistory;
        },
      }),
      [onImageSelect, plan, allImages, imageHistory]
    );

    // 当前显示的图片（优先使用外部传入的selectedImage）
    // selectedImage 可能是对象或 URL（兼容旧格式）
    const currentImage = selectedImage 
      ? (typeof selectedImage === 'string' ? selectedImage : selectedImage.url)
      : (localSelectedImage?.url || null);
    
    // 当前选中的图片对象
    const currentImageObj = typeof selectedImage === 'object' && selectedImage !== null
      ? selectedImage
      : localSelectedImage;

    // 状态转换函数：将后端状态转换为思维链组件状态
    const convertStatus = (backendStatus) => {
      const statusMap = {
        not_started: "wait",
        in_progress: "pending",
        completed: "success",
      };
      return statusMap[backendStatus] || "wait";
    };

    // 状态模板映射
    const statusTemplates = {
      wait: {
        status: "wait",
        icon: <InfoCircleOutlined style={{ color: "#1890ff" }} />,
      },
      pending: {
        status: "pending",
        icon: <LoadingOutlined />,
      },
      success: {
        status: "success",
        icon: <CheckCircleOutlined />,
      },
      error: {
        status: "error",
        icon: <InfoCircleOutlined />,
      },
    };

    // 根据 plan props 生成 ThoughtChain 数据
    const thoughtItems =
      steps && Array.isArray(steps)
        ? steps.map((step, index) => {
            console.log("plan step", step, "status:", stepStatus?.[index]);

            const backendStatus = stepStatus?.[index] || "not_started";
            const convertedStatus = convertStatus(backendStatus);
            const template =
              statusTemplates[convertedStatus] || statusTemplates.wait;

            return {
              title: step || `步骤 ${index + 1}`,
              description: stages?.[index] || "",
              status: template.status,
              icon: template.icon,
            };
          })
        : [];
    // 思维链完成的个数
    const showStageIndex =
      stages?.reduce((pre, _cur, index, arr) => {
        const curStatus = stepStatus?.[index];
        console.log("curStatus", curStatus);
        console.log("stepStatus", stepStatus);

        if (curStatus === "completed") {
          return Math.min(index + 1, arr.length - 1);
        }
        return pre;
      }, 0) || 0;

    // 图片操作函数 - 使用完整的图片对象
    const handleDownload = () => {
      if (currentImageObj?.url) {
        const link = document.createElement("a");
        link.href = currentImageObj.url;
        link.download = currentImageObj.name || "image.png";
        link.click();
      }
    };

    const handleEnhance = () => {
      if (currentImageObj) {
        console.log("变清功能", currentImageObj);
        message.info("该功能正在开发中，敬请期待～");
        // 可以访问 currentImageObj 的所有属性：url, name, picSize, picWidth, picHeight, picScale, picFormat, picColor
      } else {
        message.warning("请先生成或选择一张图片");
      }
    };

    const handleImageExpand = () => {
      if (currentImageObj) {
        console.log("扩图功能", currentImageObj);
        message.info("该功能正在开发中，敬请期待～");
        // 可以访问 currentImageObj 的所有属性
      } else {
        message.warning("请先生成或选择一张图片");
      }
    };

    const handleAddToChat = () => {
      if (currentImageObj) {
        console.log("加入对话功能", currentImageObj);
        message.info("该功能正在开发中，敬请期待～");
        // 可以访问 currentImageObj 的所有属性
      } else {
        message.warning("请先生成或选择一张图片");
      }
    };

    const handlePreview = () => {
      if (currentImageObj) {
        console.log("图片信息", currentImageObj);
        // 可以显示图片的完整信息：name, picSize, picWidth, picHeight, picScale, picFormat, picColor
      }
    };

    // 历史记录图片点击处理 - 使用图片对象
    const handleHistoryImageClick = (imageObj) => {
      setLocalSelectedImage(imageObj);
      if (onImageSelect) {
        onImageSelect(imageObj);
      }
    };

    // 只显示正在处理的任务
    const visibleItems = thoughtItems.filter(
      (item) => stepStatus?.[thoughtItems.indexOf(item)] === "in_progress"
    );
    const displayItems = showComplete ? thoughtItems : visibleItems;

    const handleThoughtExpand = useCallback((keys) => {
      setExpandedKeys(keys);
    }, []);

    return (
      <div className="h-full bg-white">
        {/* 主要内容区域 - 占满高度 */}
        <div className="flex flex-col h-full min-h-0 p-4">
          {/* 图片与历史记录区域 - 弹性占满 */}
          <div className="flex-1 min-h-0 flex flex-col rounded-xl border border-gray-200/80 bg-gradient-to-b from-gray-50/80 to-white shadow-sm overflow-hidden">
            <div className="flex-1 min-h-0 p-4 flex flex-col">
              {/* 主图片展示 - 占满剩余空间 */}
              <div className="flex-1 min-h-0 flex items-center justify-center">
                <div className="w-full h-full min-h-[200px] flex items-center justify-center rounded-lg overflow-hidden bg-[#f8f9fa] border border-gray-100">
                  {currentImage ? (
                    <div className="w-full h-full flex items-center justify-center p-1">
                      <Image
                        src={currentImage}
                        alt="Generated Image"
                        className="max-w-full max-h-full object-contain"
                        style={{ borderRadius: "6px" }}
                      />
                    </div>
                  ) : (
                    <div className="w-full h-full flex flex-col items-center justify-center text-gray-400">
                      <Empty
                        description="暂无图片"
                        image={Empty.PRESENTED_IMAGE_SIMPLE}
                        styles={{ image: { height: 64 } }}
                      />
                    </div>
                  )}
                </div>
              </div>

              {/* 历史记录缩略图 */}
              {imageHistory.length > 0 && (
                <div className="flex-shrink-0 pt-3 mt-3 border-t border-gray-100">
                  <div className="flex flex-wrap justify-center gap-2">
                    {imageHistory.slice(0, 10).map((imageObj, index) => (
                      <button
                        type="button"
                        key={imageObj.url || index}
                        className="relative w-12 h-10 rounded-lg overflow-hidden border-2 transition-all duration-200 hover:border-blue-400 hover:shadow-md focus:outline-none focus:ring-2 focus:ring-blue-400/30"
                        style={{
                          borderColor:
                            currentImageObj?.url === imageObj.url
                              ? "rgb(59 130 246)"
                              : "transparent",
                        }}
                        onClick={() => handleHistoryImageClick(imageObj)}
                        title={imageObj.name || `历史图片 ${index + 1}`}
                      >
                        <Image
                          src={imageObj.url}
                          alt={imageObj.name || `历史图片 ${index + 1}`}
                          className="w-full h-full object-cover"
                          preview={false}
                        />
                        {currentImageObj?.url === imageObj.url && (
                          <div className="absolute inset-0 bg-blue-500/25 flex items-center justify-center">
                            <CheckCircleOutlined className="text-blue-500 text-sm drop-shadow-sm" />
                          </div>
                        )}
                      </button>
                    ))}
                  </div>
                </div>
              )}
            </div>
          </div>
        </div>
      </div>
    );
  }
);
WorkspacePanel.displayName = "WorkspacePanel";
export default WorkspacePanel;
