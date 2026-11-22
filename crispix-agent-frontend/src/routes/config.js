/**
 * 路由配置
 * 统一管理路由拦截规则和路由定义
 */

// 公开路由 - 不需要登录即可访问
export const PUBLIC_ROUTES = [
  '/zh',
  '/zh/agent',
  '/zh/pricing',
  '/zh/templates',
];

// 受保护路由 - 需要登录才能访问
export const PROTECTED_ROUTES = [
  '/project',
];

/**
 * 检查路由是否需要登录
 * @param {string} pathname - 路径名
 * @returns {boolean}
 */
export const isProtectedRoute = (pathname) => {
  return PROTECTED_ROUTES.some(route => pathname.startsWith(route));
};

/**
 * 检查路由是否为公开路由
 * @param {string} pathname - 路径名
 * @returns {boolean}
 */
export const isPublicRoute = (pathname) => {
  return PUBLIC_ROUTES.some(route => pathname === route || pathname.startsWith(route + '/'));
};

