import React from 'react';
import { ConfigProvider } from 'antd';
import { AntdRegistry } from '@ant-design/nextjs-registry';
import "./globals.css";
import { ReduxProvider } from '@/components/providers/ReduxProvider';

export const metadata = {
  title: "Crispix 智能体 - AI图像处理平台",
  description: "基于计算机视觉的先进自主规划智能体，提供专业的图像处理和AI对话服务",
  icons: {
    icon: [{ url: "/favicon.svg", type: "image/svg+xml" }],
  },
};

// 统一蓝色主题配置 - 参考iconly风格优化
const antdTheme = {
  token: {
    colorPrimary: '#3A86FF',        // 统一蓝色主色调
    colorPrimaryHover: '#2563EB',   // 悬停时的深蓝色
    colorPrimaryActive: '#1D4ED8',  // 激活时的更深蓝色
    colorSuccess: '#10B981',        
    colorWarning: '#FFD66B',        
    colorError: '#EF4444',          
    borderRadius: 8,                // 参考iconly使用更小的圆角
    fontFamily: 'var(--font-geist-sans)',
    boxShadow: '0 2px 8px rgba(58, 134, 255, 0.15)',
    colorBgContainer: '#FFFFFF',
    colorText: '#1E293B',
    colorTextSecondary: '#475569',
    fontSize: 14,
  },
  components: {
    Button: {
      borderRadius: 8,              // 参考iconly的圆角设计
      controlHeight: 36,            // 稍微降低按钮高度，更现代
      controlHeightLG: 40,          // 大按钮高度
      controlHeightSM: 32,          // 小按钮高度
      colorPrimary: '#3A86FF',      // 主按钮颜色
      colorPrimaryHover: '#2563EB', // 主按钮悬停颜色
      colorPrimaryActive: '#1D4ED8',// 主按钮激活颜色
      primaryShadow: '0 2px 8px rgba(58, 134, 255, 0.3)',
      fontWeight: 500,              // 稍微减轻字重，更现代
      fontSize: 14,
      paddingInline: 16,            // 水平内边距
      paddingBlock: 4,              // 垂直内边距
      // 自定义渐变背景（通过CSS变量）
      algorithm: true,
    },
    Card: {
      borderRadius: 12,             // 卡片圆角稍微减小
      boxShadow: '0 1px 3px rgba(58, 134, 255, 0.08)',
      paddingLG: 24,
    },
    Input: {
      borderRadius: 8,              // 输入框圆角与按钮保持一致
      controlHeight: 36,
      fontSize: 14,
    },
    Menu: {
      borderRadius: 8,
      itemBorderRadius: 6,
    },
    Dropdown: {
      borderRadius: 8,
    }
  },
  // 自定义CSS变量注入
  cssVar: {
    key: 'crispix'
  }
};

/**
 * 根布局 - 不包含 Navbar
 * Navbar 只在 /zh 路由下显示（在 zh/layout.js 中）
 */
export default function RootLayout({ children }) {
  return (
    <html lang="zh-CN">
      <body
        className="antialiased"
      >
        <ReduxProvider>
          <ConfigProvider theme={antdTheme}>
            <AntdRegistry>
              {children}
            </AntdRegistry>
          </ConfigProvider>
        </ReduxProvider>
      </body>
    </html>
  );
}
