'use client';

import React from 'react';
import { Attachments, Sender } from '@ant-design/x';
import { Upload, Button, Badge, Tooltip } from 'antd';
import { CloudUploadOutlined, LinkOutlined } from '@ant-design/icons';
import { uploadImage } from '@/api/upload';

function extractFileId(response) {
  if (!response) return null;
  return (
    response?.data?.data?.fileId ||
    response?.data?.fileId ||
    response?.fileId ||
    response?.data?.id ||
    response?.id ||
    null
  );
}

const TOOLTIP_ATTACHMENT = '附件：上传图片，支持点击或拖拽，最多 5 张，支持 jpg/png/webp，单张不超过10M';

/**
 * 附件面板：Sender.Header + Attachments，包含上传校验与请求逻辑
 */
export function AttachmentHeader({
  items,
  setItems,
  open,
  onOpenChange,
  attachmentsRef,
  getDropContainer,
  messageApi,
}) {
  const beforeUpload = (file) => {
    const isJpgOrPng =
      file.type === 'image/jpeg' ||
      file.type === 'image/png' ||
      file.type === 'image/webp';
    if (!isJpgOrPng) {
      messageApi.error('不支持该图片的格式，推荐 jpg 或 png');
    }
    const isLt10M = file.size / 1024 / 1024 < 10;
    if (!isLt10M) {
      messageApi.error('不能上传超过10M的图片');
    }
    if (!isJpgOrPng || !isLt10M) return Upload.LIST_IGNORE;
    return true;
  };

  const handleChange = ({ file, fileList }) => {
    if (file.status === 'removed') {
      const removedItem = items.find((i) => i.uid === file.uid);
      if (removedItem) {
        if (removedItem.url?.startsWith('blob:')) URL.revokeObjectURL(removedItem.url);
        if (removedItem.thumbUrl?.startsWith('blob:')) URL.revokeObjectURL(removedItem.thumbUrl);
      }
    }

    const updatedList = fileList.map((f) => {
      const itemInState = items.find((i) => i.uid === f.uid) || {};
      let thumbUrl = itemInState.thumbUrl;
      if (f.originFileObj && !thumbUrl) {
        thumbUrl = URL.createObjectURL(f.originFileObj);
      }
      const newItem = { ...f, thumbUrl };

      if (f.status === 'done') {
        newItem.url = f.response?.url || thumbUrl;
        newItem.fileId = extractFileId(f.response);
      } else if (f.status === 'error') {
        newItem.url = thumbUrl;
        newItem.response =
          (typeof f.response === 'string' && f.response) ||
          f.response?.message ||
          f.error?.code ||
          'Server Error 500';
      } else {
        newItem.url = newItem.url || thumbUrl;
      }
      return newItem;
    });
    setItems(updatedList);
  };

  const customRequest = async ({ file, onProgress, onSuccess, onError }) => {
    let hasErrored = false;
    const handleProgress = ({ percent, status, error }) => {
      if (status === 'error' && !hasErrored) {
        hasErrored = true;
        const serverMsg =
          error?.response?.data?.message ||
          error?.response?.data ||
          error?.message ||
          'Server Error 500';
        onError?.(error || new Error(serverMsg));
        messageApi.error('上传失败');
        return;
      }
      if (!hasErrored && typeof percent === 'number') onProgress?.({ percent });
    };
    try {
      const resp = await uploadImage(file, handleProgress);
      if (!hasErrored) {
        onProgress?.({ percent: 100 });
        onSuccess?.(resp);
        messageApi.success(`上传成功：${file?.name || '文件'}`);
      }
    } catch (err) {
      if (!hasErrored) {
        hasErrored = true;
        const serverMsg =
          err?.response?.data?.message ||
          err?.response?.data ||
          err?.message ||
          'Server Error 500';
        onError?.(err);
        messageApi.error(`上传失败：${serverMsg}`);
      }
    }
  };

  return (
    <Sender.Header
      title="附件"
      open={open}
      onOpenChange={onOpenChange}
      styles={{ content: { padding: 0 } }}
    >
      <Attachments
        ref={attachmentsRef}
        multiple
        maxCount={5}
        overflow="scrollY"
        beforeUpload={beforeUpload}
        items={items}
        onChange={handleChange}
        customRequest={customRequest}
        placeholder={(type) =>
          type === 'drop'
            ? { title: '拖拽文件到这里' }
            : {
                icon: <CloudUploadOutlined />,
                title: '上传图片',
                description: '点击或拖拽上传',
              }
        }
        getDropContainer={getDropContainer}
      />
    </Sender.Header>
  );
}

/**
 * 附件触发按钮：用于输入框 footer，点击展开附件面板
 */
export { extractFileId };

export function AttachmentTrigger({ open, onOpenChange, itemsCount }) {
  return (
    <Tooltip title={TOOLTIP_ATTACHMENT} placement="top">
      <Badge dot={itemsCount > 0 && !open}>
        <Button onClick={() => onOpenChange(!open)} icon={<LinkOutlined />} />
      </Badge>
    </Tooltip>
  );
}
