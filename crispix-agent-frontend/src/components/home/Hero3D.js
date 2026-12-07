'use client';

import { useRef, useState, useEffect } from 'react';
import Link from 'next/link';
import { Button, Typography } from 'antd';

const { Text } = Typography;
import { ArrowRightOutlined, GithubOutlined, RobotOutlined, EyeOutlined, BulbOutlined, ThunderboltOutlined, SearchOutlined, FileImageOutlined, AppstoreOutlined, CheckCircleOutlined, LoadingOutlined } from '@ant-design/icons';
import { motion } from 'framer-motion';

// 浮动动画组件 - 优化版本
function FloatingElement({ children, delay = 0, duration = 3, intensity = 20 }) {
  return (
    <motion.div
      animate={{
        y: [0, -Math.min(intensity, 12), 0], // 进一步限制移动范围
        rotate: [0, 2, 0], // 减少旋转幅度
        scale: [1, 1.005, 1] // 微小缩放
      }}
      transition={{
        duration: duration,
        delay: delay,
        repeat: Infinity,
        ease: "easeInOut",
        type: "tween" // 使用tween而不是spring
      }}

    >
      {children}
    </motion.div>
  );
}

// 在Hero3D组件中使用更保守的参数
{/* 浮动的几何图形 */}
<div className="floating-shapes" style={{ overflow: 'visible' }}>
  {Array.from({ length: 7 }, (_, i) => (
    <FloatingElement key={i} delay={i * 0.4} intensity={6 + i * 0.3}>
      <div className={`shape shape-${i + 1}`} />
    </FloatingElement>
  ))}
</div>

// 简化卡片组件 - 移除3D动效避免文字模糊
function Card3D({ children, className = "", ...props }) {
  return (
    <div
      className={`relative ${className}`}
      {...props}
    >
      {children}
    </div>
  );
}

// 优化后的粒子效果组件 - 适配深色背景
function ParticleField() {
  const [particles, setParticles] = useState([]);
  
  useEffect(() => {
    const newParticles = Array.from({ length: 30 }, (_, i) => {
      // 将粒子分布在边缘区域，避开中心内容区
      const isLeftSide = Math.random() > 0.5;
      const x = isLeftSide 
        ? Math.random() * 25 // 左侧 0-25%
        : 75 + Math.random() * 25; // 右侧 75-100%
      
      return {
        id: i,
        x: x,
        y: Math.random() * 100,
        size: Math.random() * 2 + 1,
        duration: Math.random() * 4 + 3,
        delay: Math.random() * 3,
        opacity: Math.random() * 0.3 + 0.1
      };
    });
    setParticles(newParticles);
  }, []);
  
  return (
    <>
      {/* 背景粒子层 - 低层级 */}
      <div className="absolute inset-0 overflow-hidden pointer-events-none" style={{ zIndex: 1 }}>
        {particles.slice(0, 15).map((particle) => (
          <motion.div
            key={particle.id}
            className="absolute rounded-full bg-blue-400/40"
            style={{
              left: `${particle.x}%`,
              top: `${particle.y}%`,
              width: `${particle.size}px`,
              height: `${particle.size}px`,
              opacity: particle.opacity * 0.5
            }}
            animate={{
              y: [0, -60, 0],
              opacity: [particle.opacity * 0.5, particle.opacity * 0.8, particle.opacity * 0.5],
              scale: [1, 1.3, 1]
            }}
            transition={{
              duration: particle.duration,
              delay: particle.delay,
              repeat: Infinity,
              ease: "easeInOut"
            }}
          />
        ))}
      </div>
      
      {/* 前景粒子层 - 高层级，但避开中心区域 */}
      <div className="absolute inset-0 overflow-hidden pointer-events-none" style={{ zIndex: 15 }}>
        {particles.slice(15).map((particle) => (
          <motion.div
            key={particle.id + 15}
            className="absolute rounded-full bg-gradient-to-r from-blue-400/60 to-indigo-400/60"
            style={{
              left: `${particle.x}%`,
              top: `${particle.y}%`,
              width: `${particle.size * 1.2}px`,
              height: `${particle.size * 1.2}px`,
              opacity: particle.opacity
            }}
            animate={{
              y: [0, -80, 0],
              opacity: [particle.opacity, particle.opacity * 1.2, particle.opacity],
              scale: [1, 1.5, 1],
              rotate: [0, 180, 360]
            }}
            transition={{
              duration: particle.duration * 1.2,
              delay: particle.delay,
              repeat: Infinity,
              ease: "easeInOut"
            }}
          />
        ))}
      </div>
    </>
  );
}

// 模拟步骤数据
const SIMULATION_STEPS = [
  {
    id: 1,
    label: '需求理解',
    detail: '分析用户指令，提取关键信息：主题、风格、色调要求'
  },
  {
    id: 2,
    label: '素材搜索',
    detail: '在素材库中搜索匹配的科技风格元素和蓝色调资源'
  },
  {
    id: 3,
    label: '图像生成',
    detail: '使用AI生成符合要求的发布会海报主视觉'
  },
  {
    id: 4,
    label: '后期优化',
    detail: '调整色彩、布局，添加文字和装饰元素'
  }
];

// 优化后的MotionScene3D组件 - Crispix Agent 主题
function MotionScene3D() {
  const [activeStepIndex, setActiveStepIndex] = useState(0);

  useEffect(() => {
    const interval = setInterval(() => {
      setActiveStepIndex((prev) => {
        if (prev >= SIMULATION_STEPS.length) {
          return 0; // 重置到开始
        }
        return prev + 1;
      });
    }, 2000); // 每2秒切换一步

    return () => clearInterval(interval);
  }, []);

  return (
    <div className="relative w-full h-full p-2">
      <div className="relative ">
        <div className="absolute -inset-1 bg-gradient-to-r from-blue-500 to-indigo-500 rounded-2xl blur opacity-20"></div>

        <div className="relative glass-card rounded-2xl p-5 md:p-6 shadow-2xl h-full flex flex-col">
          {/* Header of the simulated card */}
          <div className="flex items-center justify-between mb-5 pb-3 border-b border-slate-100 shrink-0">
            <div className="flex gap-2">
              <div className="w-3 h-3 rounded-full bg-red-400" />
              <div className="w-3 h-3 rounded-full bg-yellow-400" />
              <div className="w-3 h-3 rounded-full bg-green-400" />
            </div>
            <div className="text-xs font-mono text-slate-400">AUTOPLAN-AGENT-CORE</div>
          </div>

          {/* Simulated Chat Input */}
          <div className="bg-slate-50 rounded-lg p-4 mb-5 border border-slate-100 flex items-start gap-3 shrink-0">
            <div className="w-8 h-8 rounded-full bg-slate-200 flex items-center justify-center shrink-0">
              <span className="text-sm font-bold text-slate-600">U</span>
            </div>
            <div className="min-w-0 flex-1">
              <p className="text-sm text-slate-500 mb-1">User Instruction</p>
              <p className="text-sm text-slate-800 font-medium leading-relaxed">
                &ldquo;请帮我设计一张科技风格的发布会海报，主题是&apos;AI未来&apos;，需要蓝色调。&rdquo;
              </p>
            </div>
          </div>

          {/* Process Steps */}
          <div className="flex-1 space-y-3">
            {SIMULATION_STEPS.map((step, index) => {
              const isActive = index === activeStepIndex;
              const isCompleted = index < activeStepIndex;
              
              // Icon selection logic
              let Icon = BulbOutlined;
              if (step.id === 2) Icon = SearchOutlined;
              if (step.id === 3) Icon = FileImageOutlined;
              if (step.id === 4) Icon = AppstoreOutlined;

              return (
                <div 
                  key={step.id}
                  className={`flex items-start gap-3 p-3 rounded-lg ${isActive ? 'bg-blue-50/50 border border-blue-100' : 'opacity-60'}`}
                >
                  <div className={`w-8 h-8 rounded-full flex items-center justify-center shrink-0 ${isActive ? 'bg-blue-600 text-white' : isCompleted ? 'bg-green-500 text-white' : 'bg-slate-200 text-slate-400'}`}>
                    {isCompleted ? <CheckCircleOutlined style={{ fontSize: 16 }} /> : isActive ? <LoadingOutlined style={{ fontSize: 16 }} spin /> : <Icon style={{ fontSize: 16 }} />}
                  </div>
                  <div className="min-w-0 flex-1">
                    <div className="flex items-center gap-2 flex-wrap">
                      <span className={`text-sm font-bold ${isActive ? 'text-blue-700' : 'text-slate-700'}`}>{step.label}</span>
                      {isActive && <span className="text-xs px-2 py-0.5 rounded bg-blue-100 text-blue-600 font-medium">Running</span>}
                    </div>
                    <p className="text-sm text-slate-500 mt-1 leading-relaxed">{step.detail}</p>
                  </div>
                </div>
              );
            })}
            
            {/* Final Result Placeholder */}
            <div className={`mt-4 p-4 rounded-xl border-2 border-dashed border-slate-200 flex items-center justify-center ${activeStepIndex >= SIMULATION_STEPS.length ? 'bg-green-50/50 border-green-200 opacity-100' : 'opacity-0 h-0 overflow-hidden'}`}>
              <div className="text-center">
                <div className="inline-flex items-center justify-center w-12 h-12 rounded-full bg-green-100 text-green-600 mb-2">
                  <CheckCircleOutlined style={{ fontSize: 24 }} />
                </div>
                <p className="text-sm font-semibold text-green-800">任务完成</p>
                <p className="text-xs text-green-600">output_poster_final.png</p>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}





// 数据流可视化 - 适配深色背景
function DataStreamVisualization() {
  return (
    <div className="absolute inset-0 pointer-events-none">
      {Array.from({ length: 3 }, (_, i) => (
        <motion.div
          key={i}
          className="absolute w-full h-0.5 bg-gradient-to-r from-transparent via-blue-400/60 to-transparent"
          style={{
            top: `${30 + i * 20}%`,
            left: 0
          }}
          animate={{
            x: ['-100%', '100%']
          }}
          transition={{
            duration: 3,
            delay: i * 0.5,
            repeat: Infinity,
            ease: "linear"
          }}
        />
      ))}
    </div>
  );
}

const Hero3D = () => {
  const heroRef = useRef(null);

  return (
    <section 
      ref={heroRef}
      className="relative min-h-screen flex items-center justify-center overflow-hidden pt-20 pb-24 bg-gradient-to-br from-blue-50 via-cyan-50 to-sky-300"
      style={{
  
  
      
      }}
    >
      {/* 背景动画效果 */}
      <div className="absolute inset-0 pointer-events-none" style={{ zIndex: 1 }}>
        {/* 浮动的几何图形 */}
        <div className="floating-shapes" style={{ overflow: 'visible' }}>
          {Array.from({ length: 7 }, (_, i) => (
            <FloatingElement key={i} delay={i * 0.5} intensity={6 + i * 0.5}>
              <div className={`shape shape-${i + 1}`} />
            </FloatingElement>
          ))}
        </div>
      </div>

      <div className="relative z-10 max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        <div className="grid lg:grid-cols-2 gap-16 items-center">
          {/* 左侧内容 */}
          <div className="text-center lg:text-left">
            {/* 顶部徽章 - 开源项目标识 */}
            <motion.a
              href="https://github.com/shixuanaa11/Crispix-Agent"
              target="_blank"
              rel="noopener noreferrer"
              initial={{ opacity: 0, y: -10 }}
              animate={{ opacity: 1, y: 0 }}
              transition={{ duration: 0.6, delay: 0.1 }}
              className="relative inline-block mb-8 group no-underline"
            >
              {/* 极淡的中性阴影光晕 */}
              <div className="absolute -inset-2 bg-slate-900/[0.06] blur-xl rounded-full" />

              {/* 旋转边框 - 银灰 shimmer */}
              <div className="relative inline-flex p-[1px] rounded-full overflow-hidden">
                <motion.div
                  className="absolute inset-[-150%]"
                  animate={{ rotate: 360 }}
                  transition={{ duration: 8, repeat: Infinity, ease: 'linear' }}
                  style={{
                    background:
                      'conic-gradient(from 0deg, #e5e7eb 0%, #111827 20%, #d1d5db 40%, #9ca3af 60%, #111827 80%, #e5e7eb 100%)',
                  }}
                />

                {/* 内容主体 - 纯净白底 */}
                <div className="relative flex items-center gap-2.5 pl-1.5 pr-3.5 py-1.5 bg-white rounded-full shadow-[0_6px_20px_-8px_rgba(15,23,42,0.15)]">
                  {/* MIT 开源徽章 */}
                  <span className="inline-flex items-center gap-1.5 px-2.5 py-1 bg-slate-900 rounded-full">
                    <span className="relative flex w-1.5 h-1.5">
                      <span className="absolute inline-flex w-full h-full rounded-full bg-emerald-400 opacity-75 animate-ping" />
                      <span className="relative inline-flex w-1.5 h-1.5 rounded-full bg-emerald-400" />
                    </span>
                    <Text
                      style={{
                        color: '#fff',
                        fontSize: 10,
                        fontWeight: 600,
                        letterSpacing: '0.14em',
                        textTransform: 'uppercase',
                        lineHeight: 1,
                      }}
                    >
                      Open Source
                    </Text>
                  </span>

                  {/* 文案 */}
                  <div className="flex items-center gap-1.5 whitespace-nowrap">
                    <Text
                      strong
                      style={{
                        fontSize: 14,
                        color: '#0f172a',
                        letterSpacing: '-0.01em',
                      }}
                    >
                      MIT 开源
                    </Text>
                    <Text type="secondary" style={{ fontSize: 13 }}>
                      支持本地部署 · 免登录开箱体验
                    </Text>
                  </div>

                  {/* 右侧箭头 */}
                  <motion.span
                    animate={{ x: [0, 2, 0] }}
                    transition={{ duration: 1.8, repeat: Infinity, ease: 'easeInOut' }}
                    className="flex items-center justify-center text-slate-400 group-hover:text-slate-900 transition-colors"
                  >
                    <ArrowRightOutlined style={{ fontSize: 11 }} />
                  </motion.span>
                </div>
              </div>
            </motion.a>
            
            {/* 主标题 */}
            <h1 className="mb-8 leading-tight">
              <div className="text-5xl lg:text-7xl font-bold text-slate-900 mb-3 tracking-tight">
                Crispix Agent
              </div>
              <div className="text-4xl lg:text-6xl font-bold text-slate-500 mb-8 tracking-tight">
                开源视觉创作多智能体
              </div>
            </h1>
            
            {/* 描述文字 */}
            <p className="text-lg text-slate-600 mb-10 leading-relaxed max-w-2xl">
              一个面向视觉创作场景的开源全栈 AI Agent 与图像工具箱（Next.js + Spring Boot）。
              内置 ReAct / Plan-Solve 双模式自主规划引擎、可插拔 Skill 与 13 款开箱即用的图像处理工具，欢迎 Star 与二次开发。
            </p>
            
            {/* 按钮组 */}
            <div className="flex flex-col sm:flex-row gap-4 justify-center lg:justify-start">
              <Link href="/zh/agent">
                <Button
                  type="primary"
                  size="large"
                  className="h-14 px-8 text-lg font-medium bg-gradient-to-r from-blue-600 to-indigo-600 border-0 hover:from-blue-700 hover:to-indigo-700"
                  icon={<ArrowRightOutlined />}
                >
                  体验 AI 智能体
                </Button>
              </Link>

              <Button
                size="large"
                href="https://github.com/shixuanaa11/Crispix-Agent"
                target="_blank"
                rel="noopener noreferrer"
                className="h-14 px-8 text-lg font-medium"
                style={{
                  background: '#171717',
                  color: '#ffffff',
                  borderColor: '#171717',
                }}
                icon={<GithubOutlined />}
              >
                GitHub 开源仓库
              </Button>

              <Link href="/zh/tool">
                <Button
                  size="large"
                  className="h-14 px-6 text-base font-medium border border-slate-300 bg-white/80 hover:border-blue-400 hover:text-blue-600"
                >
                  图像工具箱
                </Button>
              </Link>
            </div>
          </div>
          
          {/* 右侧 3D 场景 */}
          <div className="flex justify-center lg:justify-end">
            <Card3D className="relative w-[480px] h-[700px]">
              <MotionScene3D />
            </Card3D>
          </div>
        </div>
      </div>
    </section>
  );
};

export default Hero3D;