"use client";

import { Upload, message, Image } from "antd";
import { InboxOutlined } from "@ant-design/icons";
import { useCallback, useState, useRef, useEffect } from "react";
import { uploadImage } from "@/api/upload";
import {
  createBlobURL,
  revokeFileBlobURLs,
  createFileListPreviewURLs,
} from "@/utils/blob";

/**
 * 单图上传组件
 *
 * @param {Object} props - 组件属性
 * @param {string} props.label - 标签文本
 * @param {string} props.accept - 接受的文件类型，默认 'image/*'
 * @param {number} props.maxSize - 最大文件大小（字节）
 * @param {Function} props.onChange - 值变化回调，参数为 fileId（字符串或 null）
 * @param {{ fileId: string, url: string }|undefined} props.initialValue - 初始图片（从详情回填时带 fileId 和 url 用于预览）
 */
export default function SingleFileUpload({
  label,
  accept = "image/*",
  maxSize,
  onChange,
  initialValue,
}) {
  const [fileList, setFileList] = useState([]);
  const previewImageRef = useRef(null);
  const [previewVisible, setPreviewVisible] = useState(false);
  const onChangeRef = useRef(onChange);
  const initialValueAppliedRef = useRef(false);

  useEffect(() => {
    onChangeRef.current = onChange;
  }, [onChange]);

  // 从详情回填：有 initialValue（fileId + url）时初始化展示并通知父组件
  useEffect(() => {
    if (!initialValue?.fileId || initialValueAppliedRef.current) return;
    const url = initialValue.url || '';
    if (url) {
      setFileList([
        {
          uid: `initial-${initialValue.fileId}`,
          name: initialValue.fileId,
          status: 'done',
          url,
          thumbUrl: url,
          fileId: initialValue.fileId,
        },
      ]);
    }
    onChangeRef.current?.(initialValue.fileId);
    initialValueAppliedRef.current = true;
  }, [initialValue]);

  // 处理文件列表变化
  const handleChange = useCallback(({ fileList: newFileList }) => {
    const updatedList = createFileListPreviewURLs(newFileList);
    setFileList(updatedList);
  }, []);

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
          setFileList((currentList) =>
            currentList.map((item) =>
              item.uid === file.uid
                ? {
                    ...item,
                    status: "uploading",
                    percent: progressData.percent,
                  }
                : item
            )
          );

          onProgress?.({ percent: progressData.percent });
        });

        const fileId = res?.data?.fileId;

        if (!fileId) {
          throw new Error("上传成功但未返回 fileId");
        }

        // 更新文件状态为成功
        setFileList((currentList) =>
          currentList.map((item) =>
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
          )
        );

        // 直接调用 onChange 回调，通知父组件
        onChangeRef.current?.(fileId);

        message.success(`${file.name} 上传成功`);
        onSuccess?.(res);
      } catch (error) {
        // 更新文件状态为错误
        setFileList((currentList) =>
          currentList.map((item) =>
            item.uid === file.uid ? { ...item, status: "error" } : item
          )
        );

        // 上传失败，通知父组件清空值
        onChangeRef.current?.(null);

        if (previewUrl) {
          revokeFileBlobURLs({ thumbUrl: previewUrl, url: previewUrl });
        }

        const errorMessage =
          error?.response?.data?.message || error?.message || "上传失败";
        message.error(`${file.name} 上传失败: ${errorMessage}`);
        onError?.(error);
      }
    },
    []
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

      return true;
    },
    [maxSize]
  );

  // 处理文件删除
  const handleRemove = useCallback(() => {
    setFileList([]);
    // 删除文件，通知父组件清空值
    onChangeRef.current?.(null);
    return true;
  }, []);

  // 自定义预览功能
  const handlePreview = useCallback((file) => {
    const previewUrl = file.url || file.thumbUrl;

    if (previewUrl) {
      previewImageRef.current = previewUrl;
      setPreviewVisible(true);
    }
  }, []);

  const hasFile = fileList.length > 0;

  return (
    <>
      <Upload
        accept={accept}
        multiple={false}
        maxCount={1}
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
        {!hasFile && (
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
      </Upload>

      {/* 预览Modal */}
      {previewImageRef.current && (
        <Image
          style={{ display: "none" }}
          src={previewImageRef.current}
          alt="预览图片"
          preview={{
            open: previewVisible,
            onOpenChange: (open) => {
              if (!open) {
                setPreviewVisible(false);
                previewImageRef.current = null;
              }
            },
          }}
        />
      )}
    </>
  );
}
