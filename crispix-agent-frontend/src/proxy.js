/**
 * Next.js 16 Proxy 入口文件（原 middleware.js）
 * 注意：此文件必须在项目根目录（src/），Next.js 要求
 * 实际的路由拦截逻辑在 src/routes/middleware.js 中
 */

import { handleRouteMiddleware } from '@/routes';

/**
 * Next.js 16 Proxy（替代原 middleware）
 * 统一处理所有路由拦截逻辑
 *
 * @param {import('next/server').NextRequest} request - Next.js 请求对象
 */
export function proxy(request) {
  return handleRouteMiddleware(request);
}

export const config = {
  matcher: [
    '/((?!api|_next/static|_next/image|favicon.ico|favicon.svg).*)',
  ],
};
