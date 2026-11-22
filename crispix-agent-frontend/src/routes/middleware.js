import { NextResponse } from 'next/server';

/**
 * 路由拦截器中间件逻辑
 * 统一处理所有路由拦截逻辑：
 * 1. 根路径重定向到 /zh
 * 2. 权限检查（在客户端 AuthGuard 中处理，因为需要访问 localStorage）
 * 
 * 注意：404 处理由 Next.js 自动处理，使用 app/not-found.js
 * 
 * @param {import('next/server').NextRequest} request - Next.js 请求对象
 * @returns {NextResponse}
 */
export function handleRouteMiddleware(request) {
  const { pathname } = request.nextUrl;

  // 1. 根路径重定向到 /zh
  if (pathname === '/') {
    return NextResponse.redirect(new URL('/zh', request.url));
  }

  // 2. 权限检查在客户端 AuthGuard 中处理
  // 因为需要访问 localStorage 和 Redux state，无法在 Edge Runtime 中处理
  // 3. 404 处理由 Next.js 自动处理，使用 app/not-found.js

  return NextResponse.next();
}

/**
 * Middleware 配置
 */
export const middlewareConfig = {
  matcher: [
    /*
     * 匹配所有路径除了：
     * - api (API routes)
     * - _next/static (static files)
     * - _next/image (image optimization files)
     * - favicon.ico (favicon file)
     */
    '/((?!api|_next/static|_next/image|favicon.ico).*)',
  ],
};

