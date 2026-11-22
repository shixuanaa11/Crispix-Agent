import React from 'react';
import Navbar from '@/components/layout/Navbar';
import WelcomeModalProvider from '@/components/layout/WelcomeModalProvider';

/**
 * /zh 路由布局 - 包含 Navbar
 * 只对 /zh 及其子路由生效
 */
export default function ZhLayout({ children }) {
  return (
    <>
      <Navbar />
      <main>{children}</main>
      <WelcomeModalProvider />
    </>
  );
}