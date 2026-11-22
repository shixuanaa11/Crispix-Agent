/**
 * 路由模块统一导出
 * 提供所有路由相关的配置和工具函数
 */

// 配置
export * from './config';

// 中间件逻辑
export { handleRouteMiddleware, middlewareConfig } from './middleware';

// 路由保护逻辑
export * from './guard';

