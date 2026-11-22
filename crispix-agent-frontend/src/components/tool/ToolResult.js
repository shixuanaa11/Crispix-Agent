'use client';

import { useState, useEffect } from 'react';
import { Spin, Empty, Image, Button } from 'antd';
import { LeftOutlined, RightOutlined, CloseCircleOutlined } from '@ant-design/icons';
import { downloadImage } from '@/utils';
import  ImageInfoModal  from '@/components/agent/modals/ImageInfoModal';

/**
 * 结果展示组件 - 完全由接口 status 驱动：pending | success | failed，另加 idle（无结果）
 * @param {'idle'|'pending'|'success'|'failed'} status - 与接口 status 对应，决定展示加载/成功/失败/空
 * @param {object} [result] - 成功时的结果（含 images）
 * @param {string} [errorMessage] - 失败时接口返回的 errorMessage
 */
export default function ToolResult({ status, result, errorMessage }) {
  const [currentImageIndex, setCurrentImageIndex] = useState(0);
  const [infoModalOpen, setInfoModalOpen] = useState(false);

  useEffect(() => {
    if (result && result.images) {
      setCurrentImageIndex(0);
    }
  }, [result]);

  if (status === 'pending') {
    return (
      <div className="flex flex-col items-center justify-center py-20 min-h-[380px]">
        <Spin size="large" />
        <p className="mt-4 text-slate-600">正在处理中...</p>
      </div>
    );
  }

  if (status === 'failed') {
    return (
      <div className="min-h-[380px] flex flex-col items-center justify-center py-16 px-4">
        <CloseCircleOutlined className="text-6xl mb-4" style={{ color: '#ef4444' }} />
        <p className="text-base font-medium text-slate-800 mb-1">任务执行失败</p>
        <p className="text-sm text-slate-500 text-center max-w-md">{errorMessage || '处理失败'}</p>
      </div>
    );
  }

  if (status === 'idle' || !result || !result.images || result.images.length === 0) {
    return (
      <div className="min-h-[380px] flex flex-col items-center justify-center">
        <Empty
          description="暂无处理结果"
          image={Empty.PRESENTED_IMAGE_SIMPLE}
          className="py-20"
        />
      </div>
    );
  }

  const images = result.images || [];
  const currentImage = images[currentImageIndex] || images[0];
  const hasMultipleImages = images.length > 1;

  return (
    <div className="space-y-4 min-h-[380px]">
      {/* 主图片展示区域 */}
      <div className="relative rounded-lg overflow-hidden bg-slate-100">
        {currentImage && (
          <Image
            src={currentImage.url}
            alt={currentImage.name || '处理结果'}
            className="w-full"
            preview={{
              mask: '预览'
            }}
          />
        )}
      </div>

      {/* 图片切换按钮和缩略图导航（多图时显示） */}
      {hasMultipleImages && (
        <div className="flex items-center justify-center gap-2 pb-2">
          <Button
            type="default"
            shape="circle"
            icon={<LeftOutlined />}
            disabled={currentImageIndex === 0}
            onClick={() => setCurrentImageIndex(prev => Math.max(0, prev - 1))}
            className="flex-shrink-0"
          />
          <div className="flex gap-2 overflow-x-auto justify-center flex-1">
            {images.map((image, index) => (
              <div
                key={index}
                className={`flex-shrink-0 cursor-pointer rounded-lg overflow-hidden border-2 transition-all ${
                  currentImageIndex === index
                    ? 'border-blue-500 shadow-md'
                    : 'border-slate-200 hover:border-slate-300'
                }`}
                onClick={() => setCurrentImageIndex(index)}
              >
                <Image
                  src={image.url}
                  alt={image.name || `图片 ${index + 1}`}
                  width={80}
                  height={80}
                  className="object-cover"
                  preview={false}
                />
              </div>
            ))}
          </div>
          <Button
            type="default"
            shape="circle"
            icon={<RightOutlined />}
            disabled={currentImageIndex === images.length - 1}
            onClick={() => setCurrentImageIndex(prev => Math.min(images.length - 1, prev + 1))}
            className="flex-shrink-0"
          />
        </div>
      )}

      {/* 当前图片操作栏 */}
      {currentImage && (
        <div className="flex items-center justify-between p-3 bg-slate-50 rounded-lg">
          <span className="text-sm text-slate-700">
            {currentImage.name || `图片 ${currentImageIndex + 1}`}
            {hasMultipleImages && (
              <span className="ml-2 text-slate-500">
                ({currentImageIndex + 1} / {images.length})
              </span>
            )}
          </span>
          <div className="flex gap-2">
            <Button
              type="primary"
              onClick={() => downloadImage(currentImage.url, currentImage.name || `result_${currentImageIndex + 1}`)}
            >
              下载
            </Button>
            <Button onClick={() => setInfoModalOpen(true)}>图片信息</Button>
          </div>
        </div>
      )}

      {/* 图片信息弹窗 */}
      <ImageInfoModal
        open={infoModalOpen}
        onClose={() => setInfoModalOpen(false)}
        imageObj={currentImage}
      />

      {/* 描述信息 */}
      {/* {result.description && (
        <div className="p-4 bg-slate-50 rounded-lg">
          <p className="text-sm text-slate-600">{result.description}</p>
        </div>
      )} */}
    </div>
  );
}
