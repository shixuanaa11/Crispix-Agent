'use client';

import { useState, useEffect, useRef } from 'react';
import { motion, AnimatePresence, useScroll, useTransform } from 'framer-motion';
import { UpOutlined, DownOutlined } from '@ant-design/icons';

const SpatialPageContainer = ({ children, sectionNames }) => {
  const [currentSection, setCurrentSection] = useState(0);
  const [isTransitioning, setIsTransitioning] = useState(false);
  const [particles, setParticles] = useState([]); // 新增状态管理粒子
  const containerRef = useRef(null);
  const touchStartY = useRef(0);
  const lastScrollTime = useRef(0);
  
  const { scrollY } = useScroll();
  
  // 在客户端初始化粒子
  useEffect(() => {
    const initialParticles = Array.from({ length: 20 }, (_, i) => ({
      id: i,
      left: Math.random() * 100,
      top: Math.random() * 100,
      duration: 3 + Math.random() * 2,
      delay: Math.random() * 2
    }));
    setParticles(initialParticles);
  }, []);
  
  // 空间层级变换效果
  const spatialVariants = {
    enter: (direction) => ({
      rotateX: direction > 0 ? 90 : -90,
      z: -1000,
      opacity: 0,
      scale: 0.8
    }),
    center: {
      rotateX: 0,
      z: 0,
      opacity: 1,
      scale: 1,
      transition: {
        duration: 0.8,
        ease: [0.25, 0.46, 0.45, 0.94]
      }
    },
    exit: (direction) => ({
      rotateX: direction < 0 ? 90 : -90,
      z: -1000,
      opacity: 0,
      scale: 0.8,
      transition: {
        duration: 0.8,
        ease: [0.25, 0.46, 0.45, 0.94]
      }
    })
  };
  
  // 翻页效果变换
  const pageFlipVariants = {
    enter: (direction) => ({
      rotateY: direction > 0 ? -180 : 180,
      x: direction > 0 ? 1000 : -1000,
      opacity: 0,
      scale: 0.8
    }),
    center: {
      rotateY: 0,
      x: 0,
      opacity: 1,
      scale: 1,
      transition: {
        duration: 1,
        ease: [0.25, 0.46, 0.45, 0.94]
      }
    },
    exit: (direction) => ({
      rotateY: direction < 0 ? -180 : 180,
      x: direction < 0 ? 1000 : -1000,
      opacity: 0,
      scale: 0.8,
      transition: {
        duration: 1,
        ease: [0.25, 0.46, 0.45, 0.94]
      }
    })
  };
  
  // 处理滚动切换
  const handleScroll = (event) => {
    const now = Date.now();
    if (now - lastScrollTime.current < 1000 || isTransitioning) return;
    
    const delta = event.deltaY;
    if (Math.abs(delta) > 50) {
      if (delta > 0 && currentSection < children.length - 1) {
        setCurrentSection(prev => prev + 1);
        setIsTransitioning(true);
        lastScrollTime.current = now;
      } else if (delta < 0 && currentSection > 0) {
        setCurrentSection(prev => prev - 1);
        setIsTransitioning(true);
        lastScrollTime.current = now;
      }
    }
  };
  
  // 处理触摸切换
  const handleTouchStart = (event) => {
    touchStartY.current = event.touches[0].clientY;
  };
  
  const handleTouchEnd = (event) => {
    if (isTransitioning) return;
    
    const touchEndY = event.changedTouches[0].clientY;
    const deltaY = touchStartY.current - touchEndY;
    
    if (Math.abs(deltaY) > 50) {
      if (deltaY > 0 && currentSection < children.length - 1) {
        setCurrentSection(prev => prev + 1);
        setIsTransitioning(true);
      } else if (deltaY < 0 && currentSection > 0) {
        setCurrentSection(prev => prev - 1);
        setIsTransitioning(true);
      }
    }
  };
  
  // 键盘导航
  useEffect(() => {
    const handleKeyDown = (event) => {
      if (isTransitioning) return;
      
      if (event.key === 'ArrowDown' && currentSection < children.length - 1) {
        setCurrentSection(prev => prev + 1);
        setIsTransitioning(true);
      } else if (event.key === 'ArrowUp' && currentSection > 0) {
        setCurrentSection(prev => prev - 1);
        setIsTransitioning(true);
      }
    };
    
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [currentSection, isTransitioning, children.length]);
  
  // 重置过渡状态
  useEffect(() => {
    if (isTransitioning) {
      const timer = setTimeout(() => {
        setIsTransitioning(false);
      }, 1000);
      return () => clearTimeout(timer);
    }
  }, [isTransitioning]);
  
  return (
    <div 
      ref={containerRef}
      className="relative w-full h-screen overflow-hidden"
      onWheel={handleScroll}
      onTouchStart={handleTouchStart}
      onTouchEnd={handleTouchEnd}
      style={{ perspective: '2000px' }}
    >
      {/* 3D空间容器 */}
      <div className="relative w-full h-full" style={{ transformStyle: 'preserve-3d' }}>
        <AnimatePresence mode="wait" custom={currentSection}>
          <motion.div
            key={currentSection}
            custom={currentSection}
            variants={spatialVariants}
            initial="enter"
            animate="center"
            exit="exit"
            className="absolute inset-0 w-full h-full"
            style={{ transformStyle: 'preserve-3d' }}
          >
            {children[currentSection]}
          </motion.div>
        </AnimatePresence>
      </div>
      
      {/* 导航指示器 */}
      <div className="fixed right-8 top-1/2 transform -translate-y-1/2 z-50">
        <div className="flex flex-col space-y-4">
          {children.map((_, index) => (
            <motion.button
              key={index}
              className={`w-3 h-3 rounded-full border-2 transition-all duration-300 ${
                index === currentSection
                  ? 'bg-blue-500 border-blue-500 scale-125 shadow-lg shadow-blue-500/50'
                  : 'bg-gray-600 border-gray-500 hover:bg-gray-500 hover:border-gray-400'
              }`}
              onClick={() => {
                if (!isTransitioning && index !== currentSection) {
                  setCurrentSection(index);
                  setIsTransitioning(true);
                }
              }}
              whileHover={{ scale: 1.2 }}
              whileTap={{ scale: 0.9 }}
            />
          ))}
        </div>
      </div>
      

      
      {/* 背景粒子效果 - 修复水合错误 */}
      <div className="fixed inset-0 pointer-events-none z-0">
        {particles.map((particle) => (
          <motion.div
            key={particle.id}
            className="absolute w-1 h-1 bg-white/20 rounded-full"
            style={{
              left: `${particle.left}%`,
              top: `${particle.top}%`
            }}
            animate={{
              y: [0, -100, 0],
              opacity: [0, 1, 0],
              scale: [0, 1, 0]
            }}
            transition={{
              duration: particle.duration,
              delay: particle.delay,
              repeat: Infinity
            }}
          />
        ))}
      </div>
    </div>
  );
};

export default SpatialPageContainer;