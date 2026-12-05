'use client';
import { usePathname, useRouter } from 'next/navigation';
import { useSelector } from 'react-redux';
import { Spin, Result, Button } from 'antd';
import { shouldRedirectTo403, isProtectedRoute } from '@/routes';
import { getAccessToken, getRefreshToken } from '@/utils/token';
import { useEffect, useState } from 'react';

const IS_DEMO_MODE = process.env.NEXT_PUBLIC_DEMO_MODE === 'true';

/**
 * 路由保护组件（客户端权限检查）
 * 检查用户是否已登录，未登录时显示403页面
 * 注意：基础路由拦截在 middleware.js 中处理
 * 
 * @param {Object} props
 * @param {React.ReactNode} props.children - 子组件
 */
const AuthGuard = ({ children }) => {
  const { isAuthenticated, isLoading } = useSelector((state) => state.auth);
  const router = useRouter();
  const pathname = usePathname();
  const [mounted, setMounted] = useState(false);
  const [hasToken, setHasToken] = useState(false);

  // 标记组件已挂载（客户端），并检查 token
  // 使用 useEffect 确保服务器端和客户端初始渲染一致，避免 Hydration 错误
  useEffect(() => {
    setMounted(true);
    // 在客户端挂载后检查 token
    const token = getAccessToken() || getRefreshToken();
    const hasTokenValue = !!token;
    setHasToken(hasTokenValue);
  }, []);

  // 开源/Demo 模式直接放行所有受保护路由
  if (IS_DEMO_MODE) {
    return <>{children}</>;
  }

  const isProtected = isProtectedRoute(pathname);

  // 检查是否需要显示403页面
  const show403 = shouldRedirectTo403(pathname, isAuthenticated, isLoading);

  // 调试日志
  console.log('[AuthGuard] Render -', {
    pathname,
    isProtected,
    isAuthenticated,
    isLoading,
    hasToken,
    mounted,
    show403,
  });

  // 如果正在加载，显示 loading
  if (isLoading) {
    console.log('[AuthGuard] 显示 Loading (isLoading=true)');
    return (
      <div
        style={{
          display: 'flex',
          justifyContent: 'center',
          alignItems: 'center',
          minHeight: 'calc(100vh - 64px)',
        }}
      >
        <Spin size="large" />
      </div>
    );
  }

  // 如果访问受保护路由，有 token 但未认证，说明正在刷新 token，显示 loading
  // 这个检查必须在 show403 之前，确保有 token 时优先显示 loading
  // 注意：只在客户端挂载后检查，避免服务器端和客户端渲染不一致
  if (mounted && isProtected && hasToken && !isAuthenticated) {
    console.log('[AuthGuard] 显示 Loading (有token但未认证，正在刷新)');
    return (
      <div
        style={{
          display: 'flex',
          justifyContent: 'center',
          alignItems: 'center',
          minHeight: 'calc(100vh - 64px)',
        }}
      >
        <Spin size="large" />
      </div>
    );
  }

  // 如果访问受保护路由但未登录，显示 403
  // 注意：只在客户端挂载后检查，避免服务器端和客户端渲染不一致
  if (mounted && (show403 || (isProtected && !isAuthenticated))) {
    console.log('[AuthGuard] 显示 403 - show403:', show403, 'isProtected:', isProtected, 'isAuthenticated:', isAuthenticated);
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
          status="403"
          title="403"
          subTitle="抱歉，您没有权限访问此页面。"
          extra={
            <Button
              type="primary"
              onClick={() => router.push('/zh')}
            >
              返回首页
            </Button>
          }
        />
      </div>
    );
  }

  // 服务器端渲染或客户端未挂载时，显示 loading（避免 Hydration 错误）
  if (!mounted && isProtected) {
    console.log('[AuthGuard] 显示 Loading (服务器端渲染或未挂载)');
    return (
      <div
        style={{
          display: 'flex',
          justifyContent: 'center',
          alignItems: 'center',
          minHeight: 'calc(100vh - 64px)',
        }}
      >
        <Spin size="large" />
      </div>
    );
  }


  console.log('[AuthGuard] 显示正常内容');
  return <>{children}</>;
};

export default AuthGuard;

