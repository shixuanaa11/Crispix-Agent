'use client';

import { useState, useEffect } from 'react';
import { motion, AnimatePresence } from 'framer-motion';
import { LeftOutlined, RightOutlined, UpOutlined, DownOutlined } from '@ant-design/icons';

const PageFlipContainer = ({ children, sectionNames }) => {
  const [currentPage, setCurrentPage] = useState(0);
  const [isTransitioning, setIsTransitioning] = useState(false);
  
  // 简化的背景渐变配置
  const backgroundGradients = [
    'linear-gradient(135deg, #667eea 0%, #764ba2 100%)', // 首页
    'linear-gradient(135deg, #f093fb 0%, #f5576c 100%)', // 图像分析
    'linear-gradient(135deg, #4facfe 0%, #00f2fe 100%)', // 图像生成
    'linear-gradient(135deg, #43e97b 0%, #38f9d7 100%)', // 图像增强
    'linear-gradient(135deg, #fa709a 0%, #fee140 100%)', // 模板库
    'linear-gradient(135deg, #a8edea 0%, #fed6e3 100%)'  // 功能特性
  ];
  
  // 快速简洁的内容过渡动画
  const contentVariants = {
    enter: {
      opacity: 0,
      y: 20
    },
    center: {
      opacity: 1,
      y: 0,
      transition: {
        duration: 0.4,
        ease: "easeOut"
      }
    },
    exit: {
      opacity: 0,
      y: -20,
      transition: {
        duration: 0.3,
        ease: "easeIn"
      }
    }
  };
  
  // 快速背景切换
  const backgroundVariants = {
    enter: {
      opacity: 0
    },
    center: {
      opacity: 1,
      transition: {
        duration: 0.5,
        ease: "easeOut"
      }
    },
    exit: {
      opacity: 0,
      transition: {
        duration: 0.3,
        ease: "easeIn"
      }
    }
  };
  
  const nextPage = () => {
    if (currentPage < children.length - 1 && !isTransitioning) {
      setCurrentPage(prev => prev + 1);
      setIsTransitioning(true);
    }
  };
  
  const prevPage = () => {
    if (currentPage > 0 && !isTransitioning) {
      setCurrentPage(prev => prev - 1);
      setIsTransitioning(true);
    }
  };
  
  const goToPage = (pageIndex) => {
    if (pageIndex !== currentPage && !isTransitioning) {
      setCurrentPage(pageIndex);
      setIsTransitioning(true);
    }
  };
  
  // 键盘导航
  useEffect(() => {
    const handleKeyDown = (event) => {
      if (event.key === 'ArrowRight' || event.key === 'ArrowDown') nextPage();
      if (event.key === 'ArrowLeft' || event.key === 'ArrowUp') prevPage();
    };
    
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [currentPage, isTransitioning]);
  
  // 优化的滚动导航 - 更快响应
  useEffect(() => {
    let lastScrollTime = 0;
    
    const handleWheel = (event) => {
      const now = Date.now();
      if (now - lastScrollTime < 600 || isTransitioning) return;
      
      const delta = event.deltaY;
      if (Math.abs(delta) > 30) {
        if (delta > 0) {
          nextPage();
        } else {
          prevPage();
        }
        lastScrollTime = now;
      }
    };
    
    window.addEventListener('wheel', handleWheel, { passive: true });
    return () => window.removeEventListener('wheel', handleWheel);
  }, [currentPage, isTransitioning]);
  
  // 缩短过渡时间
  useEffect(() => {
    if (isTransitioning) {
      const timer = setTimeout(() => {
        setIsTransitioning(false);
      }, 500);
      return () => clearTimeout(timer);
    }
  }, [isTransitioning]);
  
  return (
    <div className="relative w-full h-screen overflow-hidden">
      {/* 简化的背景层 */}
      <AnimatePresence mode="wait">
        <motion.div
          key={`bg-${currentPage}`}
          className="absolute inset-0 w-full h-full"
          style={{
            background: backgroundGradients[currentPage] || backgroundGradients[0]
          }}
          variants={backgroundVariants}
          initial="enter"
          animate="center"
          exit="exit"
        />
      </AnimatePresence>
      
      {/* 内容层 */}
      <div className="relative z-10 w-full h-full">
        <AnimatePresence mode="wait">
          <motion.div
            key={currentPage}
            variants={contentVariants}
            initial="enter"
            animate="center"
            exit="exit"
            className="absolute inset-0 w-full h-full"
          >
            {children[currentPage]}
          </motion.div>
        </AnimatePresence>
      </div>
      
      {/* 优化后的右侧导航栏 */}
      <div className="fixed right-6 top-1/2 transform -translate-y-1/2 z-50">
        <div className="flex flex-col items-center space-y-4 bg-gray-900/95 backdrop-blur-md rounded-2xl px-4 py-6 shadow-2xl border border-gray-700/50">
          {/* 上一页按钮 */}
          <motion.button
            className={`p-3 rounded-xl transition-all duration-300 ${
              currentPage > 0 
                ? 'bg-gradient-to-r from-blue-500 to-purple-600 text-white hover:from-blue-600 hover:to-purple-700 shadow-lg shadow-blue-500/25' 
                : 'bg-gray-700 text-gray-500 cursor-not-allowed'
            }`}
            onClick={prevPage}
            disabled={currentPage === 0 || isTransitioning}
            whileHover={currentPage > 0 ? { scale: 1.1, y: -2 } : {}}
            whileTap={currentPage > 0 ? { scale: 0.9 } : {}}
          >
            <UpOutlined className="text-lg" />
          </motion.button>
          
          {/* 页面指示器 */}
          <div className="flex flex-col space-y-3 py-2">
            {children.map((_, index) => (
              <motion.button
                key={index}
                className={`w-4 h-4 rounded-full transition-all duration-300 ${
                  index === currentPage 
                    ? 'bg-gradient-to-r from-blue-400 to-purple-500 scale-125 shadow-lg shadow-blue-400/50' 
                    : 'bg-gray-600 hover:bg-gray-500 border-2 border-gray-500'
                }`}
                onClick={() => goToPage(index)}
                whileHover={{ scale: 1.3 }}
                whileTap={{ scale: 0.8 }}
              >
                {/* 添加内部指示点 */}
                {index === currentPage && (
                  <motion.div 
                    className="w-1.5 h-1.5 bg-white rounded-full absolute top-1/2 left-1/2 transform -translate-x-1/2 -translate-y-1/2"
                    initial={{ scale: 0 }}
                    animate={{ scale: 1 }}
                    transition={{ delay: 0.1 }}
                  />
                )}
              </motion.button>
            ))}
          </div>
          
          {/* 下一页按钮 */}
          <motion.button
            className={`p-3 rounded-xl transition-all duration-300 ${
              currentPage < children.length - 1 
                ? 'bg-gradient-to-r from-blue-500 to-purple-600 text-white hover:from-blue-600 hover:to-purple-700 shadow-lg shadow-blue-500/25' 
                : 'bg-gray-700 text-gray-500 cursor-not-allowed'
            }`}
            onClick={nextPage}
            disabled={currentPage === children.length - 1 || isTransitioning}
            whileHover={currentPage < children.length - 1 ? { scale: 1.1, y: -2 } : {}}
            whileTap={currentPage < children.length - 1 ? { scale: 0.9 } : {}}
          >
            <DownOutlined className="text-lg" />
          </motion.button>
        </div>
        
        {/* 页面标题 */}
        <motion.div 
          className="text-center mt-4 text-gray-200 text-sm font-medium bg-gray-900/90 backdrop-blur-md rounded-lg px-4 py-2 shadow-lg border border-gray-700/50"
          key={currentPage}
          initial={{ opacity: 0, x: 10 }}
          animate={{ opacity: 1, x: 0 }}
          transition={{ delay: 0.2 }}
        >
          {sectionNames[currentPage]}
        </motion.div>
      </div>
      
      {/* 底部进度指示 */}

    </div>
  );
};

export default PageFlipContainer;