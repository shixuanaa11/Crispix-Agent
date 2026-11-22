"use client";

import { Upload, message, Image } from "antd";
import { UploadOutlined, InboxOutlined } from "@ant-design/icons";
import { useCallback, useState, useRef, useEffect } from "react";
import { uploadImage } from "@/api/upload";
import {
  createBlobURL,
  revokeFileBlobURLs,
  createFileListPreviewURLs,
} from "@/utils/blob";

/**
 * 多图上传组件
 *
 * @param {Object} props - 组件属性
 * @param {string} props.label - 标签文本
 * @param {string} props.accept - 接受的文件类型，默认 'image/*'
 * @param {number} props.maxSize - 最大文件大小（字节）
 * @param {number} props.maxCount - 最大上传数量，默认 10
 * @param {Function} props.onChange - 值变化回调，参数为 fileId 数组
 * @param {Array<{ fileId: string, url?: string }>} [props.initialValue] - 初始图片列表（详情回填时带 fileId 和 url 用于预览）
 */
export default function MultiFileUpload({
  label,
  accept = "image/*",
  maxSize,
  maxCount = 5,
  onChange,
  initialValue,
}) {
  const [fileList, setFileList] = useState([]);
  // 维护 fileIds 数组，与上传组件状态绑定
  const [fileIds, setFileIds] = useState([]);
  const previewImagesRef = useRef([]);
  const [previewVisible, setPreviewVisible] = useState(false);
  const [previewIndex, setPreviewIndex] = useState(0);
  // 使用 ref 存储 onChange 回调，避免作为 useEffect 依赖项
  const onChangeRef = useRef(onChange);
  const initialValueAppliedRef = useRef(false);

  // 更新 onChange ref
  useEffect(() => {
    onChangeRef.current = onChange;
  }, [onChange]);

  // 从详情回填：有 initialValue（[{ fileId, url }, ...]）时初始化展示并通知父组件
  useEffect(() => {
    if (!Array.isArray(initialValue) || initialValue.length === 0 || initialValueAppliedRef.current) return;
    const list = initialValue.map((item, i) => ({
      uid: `initial-${item.fileId}-${i}`,
      name: item.fileId,
      status: "done",
      url: item.url || "",
      thumbUrl: item.url || "",
      fileId: item.fileId,
    }));
    setFileList(list);
    setFileIds(list.map((x) => x.fileId));
    previewImagesRef.current = list
      .filter((item) => item.url || item.thumbUrl)
      .map((item) => item.url || item.thumbUrl);
    const ids = list.map((x) => x.fileId);
    setTimeout(() => {
      onChangeRef.current?.(ids);
    }, 0);
    initialValueAppliedRef.current = true;
  }, [initialValue]);

  // 通知父组件 fileIds 变化
  const notifyChange = useCallback((newFileIds) => {
    setFileIds(newFileIds);
    setTimeout(() => {
      onChangeRef.current?.(newFileIds);
    }, 0);
  }, []);

  // 更新预览图片列表
  const updatePreviewImages = useCallback((list) => {
    previewImagesRef.current = list
      .filter((item) => item.url || item.thumbUrl)
      .map((item) => item.url || item.thumbUrl);
  }, []);

  // 处理文件列表变化
  const handleChange = useCallback(
    ({ fileList: newFileList }) => {
      setFileList((currentList) => {
        // 保留原有 fileList 中的 fileId，合并到新列表中
        const updatedList = createFileListPreviewURLs(newFileList).map((newItem) => {
          // 查找原列表中是否有相同的文件（通过 uid 匹配）
          const existingItem = currentList.find(
            (item) => item.uid === newItem.uid ||
            (item.originFileObj && item.originFileObj.uid === newItem.uid) ||
            (newItem.originFileObj && item.uid === newItem.originFileObj.uid)
          );
          // 如果找到原有文件且原有文件有 fileId，保留 fileId
          if (existingItem && existingItem.fileId) {
            return {
              ...newItem,
              fileId: existingItem.fileId,
            };
          }
          return newItem;
        });
        updatePreviewImages(updatedList);
        return updatedList;
      });
    },
    [updatePreviewImages]
  );

  // 自定义上传请求
  const customRequest = useCallback(
    async ({ file, onProgress, onSuccess, onError }) => {
      const previewUrl = createBlobURL(file);

      // 初始化文件状态
      setFileList((currentList) =>
        currentList.map((item) =>
          item.uid === file.uid
            ? {
                ...item,
                thumbUrl: previewUrl,
                url: previewUrl,
                status: "uploading",
                percent: 0,
              }
            : item
        )
      );

      try {
        const res = await uploadImage(file, (progressData) => {
          const { percent, status } = progressData;

          setFileList((currentList) =>
            currentList.map((item) =>
              item.uid === file.uid
                ? {
                    ...item,
                    status: status === "error" ? "error" : "uploading",
                    percent: percent || 0,
                  }
                : item
            )
          );

          onProgress?.({ percent: percent || 0 });

          if (status === "error") {
            throw progressData.error || new Error("上传失败");
          }
        });

        if (res.code == 0 && res.data) {
          const fileId = res?.data?.fileId;

          setFileList((currentList) => {
            const updatedList = currentList.map((item) =>
              item.uid === file.uid
                ? {
                    ...item,
                    status: "done",
                    percent: 100,
                    fileId: fileId,
                    thumbUrl: previewUrl,
                    url: previewUrl,
                  }
                : item
            );
            updatePreviewImages(updatedList);
            return updatedList;
          });

          // 上传成功，将 fileId push 到数组中
          setFileIds((currentFileIds) => {
            const newFileIds = [...currentFileIds, fileId];
            notifyChange(newFileIds);
            return newFileIds;
          });

          message.success(`${file.name} 上传成功`);
          onSuccess?.(res);
        } else {
          const errorMsg = res.description || res.message;
          message.error(errorMsg);
          throw new Error(errorMsg);
        }
      } catch (error) {
        setFileList((currentList) => {
          const updatedList = currentList.map((item) =>
            item.uid === file.uid ? { ...item, status: "error" } : item
          );
          updatePreviewImages(updatedList);
          return updatedList;
        });
        
        // 上传失败，不需要更新 fileIds（因为文件没有成功上传）

        if (previewUrl) {
          revokeFileBlobURLs({ thumbUrl: previewUrl, url: previewUrl });
        }

        message.error(`${file.name} 上传失败: ${error.message}`);
        onError?.(error);
      }
    },
    [updatePreviewImages, notifyChange]
  );

  // 文件上传前的校验
  const beforeUpload = useCallback(
    (file) => {
      if (!file.type.startsWith("image/")) {
        message.error("只能上传图片文件");
        return Upload.LIST_IGNORE;
      }

      if (maxSize && file.size > maxSize) {
        const maxSizeMB = (maxSize / 1024 / 1024).toFixed(2);
        message.error(`文件大小不能超过 ${maxSizeMB}MB`);
        return Upload.LIST_IGNORE;
      }

      if (fileList.length >= maxCount) {
        message.error(`最多只能上传 ${maxCount} 个文件`);
        return Upload.LIST_IGNORE;
      }

      return true;
    },
    [maxSize, fileList.length, maxCount]
  );

  // 处理文件删除
  const handleRemove = useCallback(
    (file) => {
      revokeFileBlobURLs(file);
     console.log(file);
     console.log(fileList);
     
      // 先从 fileList 中查找要删除的文件，获取其 fileId
      setFileList((currentList) => {
        // 找到要删除的文件，获取其 fileId
        const fileToRemove = currentList.find(
          (item) => item.uid === file.uid || 
          (item.originFileObj && item.originFileObj.uid === file.uid) ||
          (file.originFileObj && item.uid === file.originFileObj.uid)
        );
        
        // 优先使用 file 对象中的 fileId，如果没有则从 fileList 中查找
        const fileIdToRemove = file.fileId || fileToRemove?.fileId;

        // 从 fileIds 数组中移除对应的 fileId
        if (fileIdToRemove) {
          setFileIds((currentFileIds) => {
            const newFileIds = currentFileIds.filter((id) => id !== fileIdToRemove);
            notifyChange(newFileIds);
            return newFileIds;
          });
        }

        const remainingList = currentList.filter(
          (item) => item.uid !== file.uid &&
          !(item.originFileObj && item.originFileObj.uid === file.uid) &&
          !(file.originFileObj && item.uid === file.originFileObj.uid)
        );
        updatePreviewImages(remainingList);
        return remainingList;
      });

      return true;
    },
    [updatePreviewImages, notifyChange]
  );

  // 自定义预览功能
  const handlePreview = useCallback(
    (file) => {
      const currentIndex = fileList.findIndex(
        (item) =>
          item.uid === file.uid ||
          (item.originFileObj && item.originFileObj.uid === file.uid)
      );

      if (currentIndex !== -1) {
        setPreviewIndex(currentIndex);
        setPreviewVisible(true);
      }
    },
    [fileList]
  );

  const hasFiles = fileList.length > 0;
  const shouldHideUpload = fileList.length >= maxCount;
  const showLargeUpload = !hasFiles && !shouldHideUpload;
  const showSmallUpload = hasFiles && !shouldHideUpload;

  return (
    <>
      <Image.PreviewGroup
        preview={{
          open: previewVisible,
          current: previewIndex,
          onOpenChange: (open) => {
            if (!open) {
              setPreviewVisible(false);
            }
          },
        }}
      >
        <Upload
          accept={accept}
          multiple={true}
          maxCount={maxCount}
          listType="picture"
          fileList={fileList}
          onChange={handleChange}
          customRequest={customRequest}
          beforeUpload={beforeUpload}
          onRemove={handleRemove}
          onPreview={handlePreview}
          showUploadList={{
            showPreviewIcon: true,
            showRemoveIcon: true,
            showDownloadIcon: false,
          }}
        >
          {showLargeUpload && (
            <div
              style={{
                display: "flex",
                alignItems: "center",
                gap: "8px",
                padding: "8px 16px",
                border: "1px dashed #d9d9d9",
                borderRadius: "6px",
                cursor: "pointer",
                transition: "all 0.3s",
              }}
              onMouseEnter={(e) => {
                e.currentTarget.style.borderColor = "#1890ff";
                e.currentTarget.style.color = "#1890ff";
              }}
              onMouseLeave={(e) => {
                e.currentTarget.style.borderColor = "#d9d9d9";
                e.currentTarget.style.color = "inherit";
              }}
            >
              <InboxOutlined style={{ fontSize: "16px" }} />
              <span style={{ fontSize: "14px" }}>{label || "点击上传"}</span>
            </div>
          )}
          {showSmallUpload && (
            <div
              style={{
                display: "flex",
                alignItems: "center",
                gap: "8px",
                padding: "8px 16px",
                border: "1px dashed #d9d9d9",
                borderRadius: "6px",
                cursor: "pointer",
                transition: "all 0.3s",
              }}
              onMouseEnter={(e) => {
                e.currentTarget.style.borderColor = "#1890ff";
                e.currentTarget.style.color = "#1890ff";
              }}
              onMouseLeave={(e) => {
                e.currentTarget.style.borderColor = "#d9d9d9";
                e.currentTarget.style.color = "inherit";
              }}
            >
              <UploadOutlined style={{ fontSize: "16px" }} />
              <span style={{ fontSize: "14px" }}>上传更多</span>
            </div>
          )}
        </Upload>

        {/* 隐藏的预览图片列表，用于PreviewGroup */}
        {previewImagesRef.current.map((url, index) => (
          <Image
            key={index}
            style={{ display: "none" }}
            src={url}
            alt={`预览 ${index + 1}`}
          />
        ))}
      </Image.PreviewGroup>
    </>
  );
}

