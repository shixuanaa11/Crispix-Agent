'use client'
import React from 'react';

/**
 * Project 页面的布局组件
 * 注意：在 Next.js App Router 中，只有根 layout 可以有 <html> 和 <body> 标签
 * 子路由的 layout 应该只返回内容，不能包含 <html> 和 <body>
 */
export default function ProjectLayout({ children }) {
  return (
    <>
      {children}
    </>
  );
}