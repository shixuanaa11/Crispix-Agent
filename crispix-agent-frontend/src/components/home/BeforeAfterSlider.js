'use client';

import { useState, useRef, useEffect, useCallback } from 'react';

/**
 * Before/After 图像对比滑动组件
 * 支持鼠标拖动和触摸滑动来对比两张图片
 */
const BeforeAfterSlider = ({ 
  beforeImage = '/api/placeholder/800/600', 
  afterImage = '/api/placeholder/800/600',
  width = 320,
  height = 320,
  defaultPosition = 50 // 默认滑块位置（百分比）
}) => {
  const [sliderPosition, setSliderPosition] = useState(defaultPosition);
  const [isDragging, setIsDragging] = useState(false);
  const containerRef = useRef(null);
  const isDraggingRef = useRef(false);

  // 更新 isDragging 的 ref，避免闭包问题
  useEffect(() => {
    isDraggingRef.current = isDragging;
  }, [isDragging]);

  // 处理鼠标移动
  const handleMouseMove = useCallback((e) => {
    if (!isDraggingRef.current || !containerRef.current) return;
    
    const rect = containerRef.current.getBoundingClientRect();
    const x = e.clientX - rect.left;
    const percentage = Math.max(0, Math.min(100, (x / rect.width) * 100));
    setSliderPosition(percentage);
  }, []);

  // 处理触摸移动
  const handleTouchMove = useCallback((e) => {
    if (!isDraggingRef.current || !containerRef.current) return;
    
    const touch = e.touches[0];
    const rect = containerRef.current.getBoundingClientRect();
    const x = touch.clientX - rect.left;
    const percentage = Math.max(0, Math.min(100, (x / rect.width) * 100));
    setSliderPosition(percentage);
  }, []);

  // 开始拖动
  const handleStart = useCallback(() => {
    setIsDragging(true);
  }, []);

  // 结束拖动
  const handleEnd = useCallback(() => {
    setIsDragging(false);
  }, []);

  // 添加全局事件监听
  useEffect(() => {
    if (isDragging) {
      document.addEventListener('mousemove', handleMouseMove);
      document.addEventListener('mouseup', handleEnd);
      document.addEventListener('touchmove', handleTouchMove, { passive: false });
      document.addEventListener('touchend', handleEnd);
      
      return () => {
        document.removeEventListener('mousemove', handleMouseMove);
        document.removeEventListener('mouseup', handleEnd);
        document.removeEventListener('touchmove', handleTouchMove);
        document.removeEventListener('touchend', handleEnd);
      };
    }
  }, [isDragging, handleMouseMove, handleTouchMove, handleEnd]);

  // 处理容器点击（仅在非拖动状态下）
  const handleContainerClick = useCallback((e) => {
    if (isDraggingRef.current || !containerRef.current) return;
    const rect = containerRef.current.getBoundingClientRect();
    const x = e.clientX - rect.left;
    const percentage = Math.max(0, Math.min(100, (x / rect.width) * 100));
    setSliderPosition(percentage);
  }, []);

  return (
    <div 
      className="relative mx-auto rounded-2xl overflow-hidden shadow-2xl cursor-col-resize select-none"
      style={{ width: `${width}px`, height: `${height}px` }}
      ref={containerRef}
      onClick={handleContainerClick}
    >
      {/* Before 图片（底层） */}
      <div 
        className="absolute inset-0 bg-gradient-to-br from-gray-300 to-gray-400"
        style={{ 
          clipPath: `inset(0 ${100 - sliderPosition}% 0 0)`,
          transition: isDragging ? 'none' : 'clip-path 0.1s ease-out'
        }}
      >
        <div className="absolute inset-4 bg-gradient-to-br from-gray-400 to-gray-500 rounded-xl flex items-center justify-center">
          <div className="text-4xl opacity-60">📷</div>
        </div>
        <div className="absolute bottom-2 left-2 bg-black bg-opacity-50 text-white text-xs px-2 py-1 rounded">
          原图
        </div>
      </div>

      {/* After 图片（顶层） */}
      <div className="absolute inset-0 bg-gradient-to-br from-green-200 to-green-300">
        <div className="absolute inset-4 bg-gradient-to-br from-green-300 to-green-400 rounded-xl flex items-center justify-center">
          <div className="text-4xl">✨📷</div>
        </div>
        <div className="absolute bottom-2 right-2 bg-black bg-opacity-50 text-white text-xs px-2 py-1 rounded">
          增强后
        </div>
      </div>

      {/* 滑块控制条 */}
      <div
        className="absolute top-0 bottom-0 w-1 bg-white shadow-lg z-10"
        style={{ 
          left: `${sliderPosition}%`,
          transform: 'translateX(-50%)',
          cursor: 'col-resize'
        }}
        onMouseDown={handleStart}
        onTouchStart={handleStart}
      >
        {/* 滑块圆形按钮 */}
        <div 
          className="absolute top-1/2 left-1/2 transform -translate-x-1/2 -translate-y-1/2 w-12 h-12 bg-white rounded-full shadow-xl border-4 border-green-500 flex items-center justify-center transition-transform hover:scale-110"
          style={{ cursor: 'col-resize' }}
        >
          <div className="flex flex-col items-center">
            <svg 
              width="16" 
              height="16" 
              viewBox="0 0 24 24" 
              fill="none" 
              stroke="currentColor" 
              strokeWidth="2"
              className="text-green-500"
            >
              <path d="M9 18l6-6-6-6" />
            </svg>
            <svg 
              width="16" 
              height="16" 
              viewBox="0 0 24 24" 
              fill="none" 
              stroke="currentColor" 
              strokeWidth="2"
              className="text-green-500 -mt-1"
            >
              <path d="M15 18l-6-6 6-6" />
            </svg>
          </div>
        </div>
      </div>

      {/* 提示文字 */}
      {!isDragging && (
        <div 
          className="absolute top-4 left-1/2 transform -translate-x-1/2 bg-black bg-opacity-60 text-white text-xs px-3 py-1.5 rounded-full z-20 pointer-events-none transition-opacity"
          style={{ opacity: sliderPosition > 45 && sliderPosition < 55 ? 1 : 0 }}
        >
          ← 拖动查看对比 →
        </div>
      )}
    </div>
  );
};

export default BeforeAfterSlider;

