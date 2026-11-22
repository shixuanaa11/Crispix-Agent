'use client';

import { Result, Button } from 'antd';
import { useRouter } from 'next/navigation';

/**
 * Next.js 标准 404 处理
 * 当用户访问不存在的路由时显示此页面
 * 注意：基础路由拦截在 middleware.js 中统一处理
 */
export default function NotFound() {
  const router = useRouter();

  const handleBackHome = () => {
    // 返回首页
    router.push('/zh');
  };

  return (
    <div
      style={{
        display: 'flex',
        justifyContent: 'center',
        alignItems: 'center',
        minHeight: '100vh',
        padding: '20px',
      }}
    >
      <Result
        status="404"
        title="404"
        subTitle="抱歉，您访问的页面不存在。"
        extra={
          <Button
            type="primary"
            onClick={handleBackHome}
          >
            返回首页
          </Button>
        }
      />
    </div>
  );
}

