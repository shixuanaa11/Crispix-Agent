'use client';

import WelcomeModal from '@/components/layout/modal/WelcomeModal';

/**
 * 欢迎弹窗提供者组件
 * 这是一个客户端组件，用于在服务端 layout 中使用
 */
export default function WelcomeModalProvider() {
  return <WelcomeModal />;
}

