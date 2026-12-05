/**
 * 路由保护逻辑
 * 客户端权限检查相关函数
 */

import { isProtectedRoute } from './config';
import { IS_AUTH_ENABLED } from '@/config/auth';

/**
 * 检查当前路由是否需要权限保护
 * @param {string} pathname - 当前路径
 * @param {boolean} isAuthenticated - 是否已登录
 * @param {boolean} isLoading - 是否正在加载
 * @returns {boolean} - 是否需要显示403页面
 */
export const shouldRedirectTo403 = (pathname, isAuthenticated, isLoading) => {
  if (!IS_AUTH_ENABLED) {
    return false;
  }
  // 只对受保护的路由进行权限检查
  return !isLoading && !isAuthenticated && isProtectedRoute(pathname);
};

