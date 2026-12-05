'use client'

import React, { useCallback, useState, useEffect } from 'react';
import { Spin } from 'antd';
import ChatInput from './input/ChatInput';
import { EditOutlined, PictureOutlined, SearchOutlined, CameraOutlined } from '@ant-design/icons';
import { getRecentProjects } from '@/api/app';
import RecentProjectCard, { RecentProjectCardStyles } from './recentProjects/RecentProjectCard';
import RecentProjectsModal from './recentProjects/RecentProjectsModal';
import { getProjectId, parseProjectsResponse, PREVIEW_SIZE } from './recentProjects/projectUtils';

const HERO_TITLES = [
  { line1: '若画面已在心里，', line2: '描述它，我来为你呈现', accent: '。' },
  { line1: '不必一次说全，', line2: '一个感受就足够开场', accent: '。' },
  { line1: '欢迎回来，', line2: '今天想先捕捉哪一种氛围', accent: '？' },
  { line1: '把光、色与情绪，', line2: '慢慢译成可见的图像', accent: '。' },
  { line1: '从一句描述开始，', line2: '走向一张完整的画面', accent: '。' },
  { line1: '嘿，', line2: '准备好把闪念画成图像了吗', accent: '？' },
];

const pickRandomHeroTitle = () =>
  HERO_TITLES[Math.floor(Math.random() * HERO_TITLES.length)];

const SUGGESTION_CHIPS = [
  [
    {
      message: '帮我规划一套小红书干货图文：主题是「AI 电商主图提效」，输出封面 + 3 张分镜配图',
      icon: PictureOutlined,
      tag: '小红书图文',
    },
    {
      message: '为一款极简风香薰蜡烛设计电商主图与温暖家居场景图，保持品牌色调与瓶身质感一致',
      icon: CameraOutlined,
      tag: '电商视觉',
      compact: true,
    },
  ],
  [
    {
      message: '调研同类极简护肤品的热门主图视觉风格，总结差异化卖点并生成 1 张高转化促销海报',
      icon: SearchOutlined,
      tag: '竞品拆解 + 海报',
      showSearch: true,
    },
  ],
];

const PreMessageInterface = ({ 
  inputInfo,
  send
}) => {
    const [recentProjects, setRecentProjects] = useState([]);
    const [projectsTotal, setProjectsTotal] = useState(0);
    const [previewLoading, setPreviewLoading] = useState(false);
    const [allProjectsOpen, setAllProjectsOpen] = useState(false);
    const [heroTitle] = useState(pickRandomHeroTitle);

    // 用户发送，方法回调给给父组件,改变inputInfo
    const changeInputInfo = useCallback((info) => {
     send(info);
   }, [send]);
   
   // 处理示例按钮点击
   const handleExampleClick = useCallback((message) => {
     const newInfo = { 
       ...inputInfo, 
       message,
       deepThink: inputInfo?.deepThink || 0,  // 保持原有的 deepThink 值
     };
     send(newInfo);
   }, [inputInfo, send]);

   // 获取首页预览项目（仅前 9 条）
   const fetchPreviewProjects = useCallback(async () => {
     try {
       setPreviewLoading(true);
       const response = await getRecentProjects(1, PREVIEW_SIZE);
       const { projects, total } = parseProjectsResponse(response);
       setRecentProjects(projects);
       setProjectsTotal(total);
     } catch (error) {
       console.error('获取最近项目失败:', error);
       setRecentProjects([]);
       setProjectsTotal(0);
     } finally {
       setPreviewLoading(false);
     }
   }, []);

   useEffect(() => {
     fetchPreviewProjects();
   }, [fetchPreviewProjects]);

   const handleOpenAllProjects = useCallback(() => {
     setAllProjectsOpen(true);
   }, []);

   const handleProjectClick = useCallback((projectId) => {
     if (projectId) {
       window.open(`/project?projectId=${projectId}`, '_blank');
     }
   }, []);

   const previewEnd = Math.min(recentProjects.length, projectsTotal || recentProjects.length);
   
  return (
    <>
      <RecentProjectCardStyles />
      <style jsx>{`
        .morphic-blur-container {
          position: relative;
          min-height: 100vh;
          padding: 0;
          overflow-y: auto;
          overflow-x: hidden;
          background: var(--gradient-aurora);
        }
        
        /* 极光动画层 */
        .morphic-blur-container .aurora-animated-layer {
          position: absolute;
          inset: 0;
          overflow: hidden;
          z-index: 1;
        }

        .morphic-blur-container .aurora-animated-layer::before {
          content: "";
          position: absolute;
          inset: 0;
          background: var(--gradient-aurora);
          filter: blur(40px) saturate(1.1);
          animation: aurora-pan 18s ease-in-out infinite;
        }

        /* 暗角遮罩 */
        .morphic-blur-container .aurora-vignette {
          position: absolute;
          inset: 0;
          z-index: 2;
          background: radial-gradient(ellipse at center, transparent 40%, oklch(0.2 0.02 250 / 0.08) 100%);
          pointer-events: none;
        }

        /* 毛玻璃效果层 - 保持内容可读性 */
        .morphic-blur-container .glass-overlay {
          position: absolute;
          inset: 0;
          z-index: 3;
          background: rgba(255, 255, 255, 0.25);
          backdrop-filter: blur(6px);
          -webkit-backdrop-filter: blur(6px);
          pointer-events: none;
        }
        
        .hero-stage {
          position: relative;
          z-index: 10;
          display: flex;
          flex-direction: column;
          align-items: center;
          justify-content: center;
          width: 100%;
          min-height: 100vh;
          padding: 20px;
          box-sizing: border-box;
        }

        .main-content {
          display: flex;
          flex-direction: column;
          align-items: center;
          width: 100%;
          max-width: 900px;
        }
        
        .recent-projects-section {
          position: relative;
          z-index: 10;
          width: 100%;
          max-width: 1200px;
          margin: 0 auto;
          padding: 0 20px 40px;
        }

        .recent-projects-loading {
          position: relative;
          z-index: 10;
          text-align: center;
          padding: 40px 20px;
        }

        .recent-projects-header {
          display: flex;
          align-items: flex-start;
          justify-content: space-between;
          gap: 16px;
          margin-bottom: 24px;
        }

        .recent-projects-heading {
          min-width: 0;
        }

        .recent-projects-title {
          margin: 0 0 6px;
          font-size: 24px;
          font-weight: 700;
          color: oklch(0.22 0.04 265);
        }

        .recent-projects-stats {
          margin: 0;
          font-size: 14px;
          color: oklch(0.55 0.03 260);
        }

        .recent-projects-view-all {
          flex-shrink: 0;
          border: none;
          background: transparent;
          padding: 4px 0;
          font: inherit;
          font-size: 14px;
          font-weight: 500;
          color: oklch(0.48 0.03 260);
          cursor: pointer;
          transition: color 0.2s ease;
        }

        .recent-projects-view-all:hover {
          color: oklch(0.35 0.08 250);
        }
        
        /* 内容区域样式调整 */
        .morphic-blur-container > *:not(.aurora-animated-layer):not(.aurora-vignette):not(.glass-overlay) {
          position: relative;
          z-index: 10;
        }
        
        /* 按钮样式优化 - 适配新背景 */
        .example-button {
          background: rgba(255, 255, 255, 0.2) !important;
          border: 1px solid rgba(255, 255, 255, 0.4) !important;
          color: rgba(0, 0, 0, 0.8) !important;
          backdrop-filter: blur(8px);
          -webkit-backdrop-filter: blur(8px);
          border-radius: 20px !important;
          transition: all 0.3s ease;
          font-weight: 500;
        }
        
        .example-button:hover {
          background: rgba(255, 255, 255, 0.3) !important;
          border-color: rgba(255, 255, 255, 0.6) !important;
          color: rgba(0, 0, 0, 0.9) !important;
          transform: translateY(-2px);
          box-shadow: 0 4px 16px rgba(0, 0, 0, 0.1);
        }
        
        /* 文字颜色调整 */
        .card-title {
          color: rgba(0, 0, 0, 0.85);
          font-weight: 600;
        }
        
        .card-subtitle {
          color: rgba(0, 0, 0, 0.6);
        }
        
        .example-text {
          color: rgba(0, 0, 0, 0.7);
          font-weight: 500;
        }

        .hero-header {
          text-align: center;
          margin-bottom: 40px;
          max-width: 900px;
        }

        .hero-badge {
          display: inline-flex;
          align-items: center;
          gap: 8px;
          padding: 6px 14px 6px 12px;
          margin-bottom: 28px;
          background: rgba(255, 255, 255, 0.92);
          border: 1px solid oklch(0.92 0.01 250 / 0.8);
          border-radius: 999px;
          box-shadow: 0 2px 12px oklch(0.4 0.06 250 / 0.08);
        }

        .hero-badge-icon {
          display: flex;
          color: oklch(0.55 0.18 250);
          font-size: 14px;
        }

        .hero-badge-text {
          font-size: 13px;
          font-weight: 500;
          color: oklch(0.45 0.04 260);
          letter-spacing: 0.01em;
        }

        .hero-badge-new {
          display: inline-flex;
          align-items: center;
          padding: 2px 8px;
          border-radius: 999px;
          font-size: 11px;
          font-weight: 700;
          letter-spacing: 0.04em;
          color: #fff;
          background: linear-gradient(135deg, oklch(0.58 0.18 250), oklch(0.52 0.20 265));
        }

        .hero-title {
          margin: 0 0 20px;
          font-size: clamp(32px, 5vw, 52px);
          font-weight: 700;
          line-height: 1.25;
          letter-spacing: -0.02em;
          background: linear-gradient(
            100deg,
            oklch(0.30 0.10 40) 0%,
            oklch(0.35 0.14 280) 45%,
            oklch(0.55 0.18 230) 100%
          );
          -webkit-background-clip: text;
          background-clip: text;
          -webkit-text-fill-color: transparent;
          color: transparent;
        }

        .hero-title-line {
          display: block;
        }

        .hero-title-accent {
          background: none;
          -webkit-background-clip: border-box;
          background-clip: border-box;
          -webkit-text-fill-color: oklch(0.72 0.16 55);
          color: oklch(0.72 0.16 55);
        }

        .hero-subtitle {
          margin: 0;
          font-size: clamp(15px, 2vw, 18px);
          line-height: 1.7;
          font-weight: 400;
          color: oklch(0.48 0.03 260);
        }

        .chat-input-shell {
          width: 100%;
          max-width: 900px;
          margin: 0 auto 14px;
          padding: 16px 18px 12px;
          background: rgba(255, 255, 255, 0.82);
          border: 1px solid oklch(1 0 0 / 0.72);
          border-radius: 28px;
          box-shadow:
            0 1px 0 0 oklch(1 0 0 / 0.75) inset,
            0 24px 60px -28px oklch(0.4 0.1 250 / 0.24);
          backdrop-filter: blur(20px) saturate(1.08);
          -webkit-backdrop-filter: blur(20px) saturate(1.08);
        }

        .chat-input-shell :global(.pre-message-sender) {
          border: none !important;
          box-shadow: none !important;
          background: transparent !important;
        }

        .suggestion-chips {
          width: 100%;
          max-width: 900px;
          margin: 0 auto;
          display: flex;
          flex-direction: column;
          align-items: center;
          gap: 12px;
        }

        .suggestion-row {
          display: flex;
          flex-wrap: wrap;
          justify-content: center;
          gap: 12px;
          width: 100%;
        }

        .suggestion-chip {
          display: inline-flex;
          align-items: center;
          gap: 10px;
          max-width: 100%;
          padding: 10px 16px;
          border: 1px solid oklch(1 0 0 / 0.58);
          border-radius: 999px;
          background: rgba(255, 255, 255, 0.72);
          box-shadow: 0 10px 28px -16px oklch(0.4 0.08 250 / 0.22);
          backdrop-filter: blur(12px);
          -webkit-backdrop-filter: blur(12px);
          cursor: pointer;
          font: inherit;
          outline: none;
          transition: transform 0.2s ease, box-shadow 0.2s ease, background 0.2s ease;
        }

        .suggestion-chip:hover {
          transform: translateY(-1px);
          background: rgba(255, 255, 255, 0.9);
          box-shadow: 0 14px 32px -14px oklch(0.4 0.08 250 / 0.28);
        }

        .suggestion-chip-icon {
          display: flex;
          align-items: center;
          justify-content: center;
          color: oklch(0.52 0.04 260);
          font-size: 14px;
          flex-shrink: 0;
        }

        .suggestion-chip-text {
          font-size: 14px;
          font-weight: 500;
          color: oklch(0.28 0.03 260);
          white-space: nowrap;
          overflow: hidden;
          text-overflow: ellipsis;
        }

        .suggestion-chip-text-compact {
          max-width: min(42vw, 320px);
        }

        .suggestion-chip-tag {
          flex-shrink: 0;
          padding: 2px 8px;
          border-radius: 999px;
          border: 1px solid oklch(0.92 0.01 250);
          background: oklch(0.97 0.01 250);
          font-size: 11px;
          font-weight: 500;
          color: oklch(0.52 0.03 260);
        }

        .suggestion-chip-search {
          display: flex;
          align-items: center;
          justify-content: center;
          margin-left: 2px;
          color: oklch(0.55 0.04 260);
          font-size: 14px;
          flex-shrink: 0;
        }
        
        /* 响应式设计 */
        @media (max-width: 768px) {
          .hero-stage {
            padding: 20px 16px;
            min-height: 100svh;
          }
          
          .morphic-blur-container .glass-overlay {
            backdrop-filter: blur(4px);
            -webkit-backdrop-filter: blur(4px);
          }

          .hero-badge {
            margin-bottom: 20px;
            padding: 5px 12px 5px 10px;
          }

          .hero-badge-text {
            font-size: 12px;
          }

          .chat-input-shell {
            padding: 12px 14px 10px;
            border-radius: 22px;
          }

          .suggestion-chip {
            padding: 8px 12px;
          }

          .suggestion-chip-text-compact {
            max-width: 52vw;
          }

          .recent-projects-header {
            flex-direction: column;
            align-items: flex-start;
          }
        }
      `}</style>
      
      <div className="morphic-blur-container">
          {/* 极光动画层 */}
          <div className="aurora-animated-layer"></div>
          {/* 暗角遮罩 */}
          <div className="aurora-vignette"></div>
          {/* 毛玻璃覆盖层 */}
          <div className="glass-overlay"></div>
          
          {/* 主内容区：固定占满视口并垂直居中，不受下方卡片影响 */}
          <div className="hero-stage">
            <div className="main-content">
            {/* 顶部徽章 + 渐变标题 + 副标题 */}
            <div className="hero-header">
              <div className="hero-badge">
                <span className="hero-badge-icon" aria-hidden="true">
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="currentColor">
                    <path d="M12 2l1.8 5.4L19 9l-5.2 1.6L12 16l-1.8-5.4L5 9l5.2-1.6L12 2zm7 11l1.1 3.3L23 17l-3.3 1.1L19 21l-1.1-3.3L15 17l3.3-1.1L19 13zm-14 0l1.1 3.3L9 17l-3.3 1.1L5 21l-1.1-3.3L1 17l3.3-1.1L5 13z" />
                  </svg>
                </span>
                <span className="hero-badge-text">Crispix Agent · 对话式图像创作助手</span>
                <span className="hero-badge-new">NEW</span>
              </div>

              <h1 className="hero-title">
                <span className="hero-title-line">{heroTitle.line1}</span>
                <span className="hero-title-line">
                  {heroTitle.line2}<span className="hero-title-accent">{heroTitle.accent}</span>
                </span>
              </h1>

              <p className="hero-subtitle">
                从一份感受出发，图像由我来打造 — 描述你的画面，让灵感即刻成形。
              </p>
            </div>

            {/* 输入框区域 */}
            <div className="chat-input-shell">
              <ChatInput
                placeholder="描述您想要的图像或提出问题... 例如：日落时分的京都竹林，胶片质感"
                send={changeInputInfo}
                inputInfo={inputInfo}
              />
            </div>

            {/* 底部灵感标签 */}
            <div className="suggestion-chips">
              {SUGGESTION_CHIPS.map((row, rowIndex) => (
                <div key={rowIndex} className="suggestion-row">
                  {row.map((chip) => {
                    const Icon = chip.icon;
                    return (
                      <button
                        key={chip.message}
                        type="button"
                        className="suggestion-chip"
                        onClick={() => handleExampleClick(chip.message)}
                      >
                        <span className="suggestion-chip-icon">
                          <Icon />
                        </span>
                        <span
                          className={`suggestion-chip-text${chip.compact ? ' suggestion-chip-text-compact' : ''}`}
                        >
                          {chip.message}
                        </span>
                        <span className="suggestion-chip-tag">{chip.tag}</span>
                        {chip.showSearch && (
                          <span className="suggestion-chip-search">
                            <SearchOutlined />
                          </span>
                        )}
                      </button>
                    );
                  })}
                </div>
              ))}
            </div>
          </div>
          </div>

          {/* 最近项目区域 - 在 hero 下方独立排列 */}
          {!previewLoading && recentProjects.length > 0 && (
            <div className="recent-projects-section">
              <div className="recent-projects-header">
                <div className="recent-projects-heading">
                  <h2 className="recent-projects-title">最近项目</h2>
                  <p className="recent-projects-stats">
                    共 {projectsTotal} 条 · 第 1-{previewEnd} 条
                  </p>
                </div>
                <button
                  type="button"
                  className="recent-projects-view-all"
                  onClick={handleOpenAllProjects}
                >
                  查看全部 →
                </button>
              </div>

              <div className="project-grid">
                {recentProjects.map((project, index) => (
                  <RecentProjectCard
                    key={getProjectId(project) || index}
                    project={project}
                    index={index}
                    onClick={() => handleProjectClick(getProjectId(project))}
                  />
                ))}
              </div>
            </div>
          )}

          <RecentProjectsModal
            open={allProjectsOpen}
            onClose={() => setAllProjectsOpen(false)}
            onProjectClick={handleProjectClick}
          />
          
          {/* 加载状态 - 只在加载时显示 */}
          {previewLoading && (
            <div className="recent-projects-loading">
              <Spin size="large" />
            </div>
          )}
      </div>
    </>
  );
};

export default PreMessageInterface;