# 路由模块

统一管理所有路由相关的配置和逻辑。

## 文件结构

```
src/routes/
├── config.js          # 路由配置（公开路由、受保护路由、路由检查函数）
├── middleware.js      # 服务端路由拦截逻辑
├── guard.js           # 客户端路由保护逻辑
├── index.js           # 统一导出
└── README.md          # 说明文档
```

## 文件说明

### `config.js`
路由配置中心，定义：
- `PUBLIC_ROUTES`: 公开路由列表（不需要登录）
- `PROTECTED_ROUTES`: 受保护路由列表（需要登录）
- `EXISTING_ROUTES`: 所有已存在的路由（用于404判断）
- 路由检查工具函数

### `middleware.js`
服务端路由拦截逻辑：
- 根路径重定向到 `/zh`
- 404 路由处理
- 注意：权限检查在客户端处理（因为需要访问 localStorage）

### `guard.js`
客户端路由保护逻辑：
- 权限检查函数
- 403 重定向处理

### `index.js`
统一导出所有路由相关的配置和函数，方便其他模块使用。

## 使用方式

### 在中间件中使用
```javascript
import { handleRouteMiddleware, middlewareConfig } from '@/routes';
```

### 在组件中使用
```javascript
import { isProtectedRoute, shouldRedirectTo403 } from '@/routes';
```

## 路由分类

### 公开路由（不需要登录）
- `/zh` 及其子路由
- `/404`, `/403`

### 受保护路由（需要登录）
- `/project` 及其子路由

## 注意事项

1. `src/middleware.js` 必须在项目根目录（Next.js 要求），但实际逻辑在 `src/routes/middleware.js`
2. 权限检查在客户端处理，因为需要访问 localStorage 和 Redux state
3. 添加新路由时，需要更新 `config.js` 中的路由列表

