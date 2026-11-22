# Next.js + React + Redux Toolkit 双Token登录详细实现方案

## 📋 目录

1. [项目结构设计](#项目结构设计)
2. [依赖安装](#依赖安装)
3. [Token存储工具](#token存储工具)
4. [Redux Store配置](#redux-store配置)
5. [Auth Slice实现](#auth-slice实现)
6. [API服务层](#api服务层)
7. [Axios拦截器](#axios拦截器)
8. [登录/登出组件](#登录登出组件)
9. [路由保护](#路由保护)
10. [多标签页同步](#多标签页同步)
11. [错误处理](#错误处理)
12. [完整实现清单](#完整实现清单)

---

## 🏗️ 项目结构设计

### 完整目录结构

```
src/
├── app/                          # Next.js App Router
│   ├── layout.tsx                # 根布局
│   ├── page.tsx                  # 首页
│   ├── login/
│   │   └── page.tsx              # 登录页
│   ├── register/
│   │   └── page.tsx              # 注册页
│   └── (protected)/              # 受保护路由组
│       ├── dashboard/
│       │   └── page.tsx
│       └── profile/
│           └── page.tsx
│
├── lib/
│   ├── store/
│   │   ├── index.ts              # Store配置
│   │   ├── hooks.ts              # Typed hooks
│   │   └── middleware.ts         # 自定义中间件
│   │
│   ├── features/
│   │   └── auth/
│   │       ├── authSlice.ts      # Auth状态切片
│   │       ├── authApi.ts        # RTK Query API
│   │       └── types.ts          # 类型定义
│   │
│   ├── api/
│   │   ├── client.ts             # Axios实例
│   │   ├── interceptors.ts       # 拦截器配置
│   │   └── endpoints.ts          # API端点常量
│   │
│   └── utils/
│       ├── token.ts               # Token工具函数
│       ├── storage.ts             # 存储工具函数
│       └── error.ts               # 错误处理工具
│
├── components/
│   ├── auth/
│   │   ├── LoginForm.tsx         # 登录表单
│   │   ├── RegisterForm.tsx      # 注册表单
│   │   └── Captcha.tsx           # 验证码组件
│   │
│   ├── layout/
│   │   ├── ProtectedRoute.tsx    # 路由保护组件
│   │   └── AuthGuard.tsx         # 认证守卫
│   │
│   └── common/
│       ├── Loading.tsx
│       └── ErrorBoundary.tsx
│
└── hooks/
    ├── useAuth.ts                # 认证Hook
    └── useTokenRefresh.ts       # Token刷新Hook
```

---

## 📦 依赖安装

### 必需依赖

```json
{
  "dependencies": {
    "next": "^14.0.0",
    "react": "^18.2.0",
    "react-dom": "^18.2.0",
    "@reduxjs/toolkit": "^2.0.0",
    "react-redux": "^9.0.0",
    "axios": "^1.6.0",
    "js-cookie": "^3.0.5"
  },
  "devDependencies": {
    "@types/node": "^20.0.0",
    "@types/react": "^18.2.0",
    "@types/react-dom": "^18.2.0",
    "@types/js-cookie": "^3.0.5",
    "typescript": "^5.0.0"
  }
}
```

### 安装命令

```bash
npm install @reduxjs/toolkit react-redux axios js-cookie
npm install -D @types/js-cookie
```

---

## 💾 Token存储工具

### 文件：`src/lib/utils/token.ts`

**功能：**
- Token的存储和获取
- Token清除
- Token有效性检查（可选）

**实现要点：**
- 使用localStorage存储
- Key命名：`crispix_access_token`、`crispix_refresh_token`
- 提供TypeScript类型
- 处理SSR环境（Next.js）

**关键函数：**
1. `getAccessToken(): string | null`
2. `getRefreshToken(): string | null`
3. `setTokens(accessToken: string, refreshToken: string): void`
4. `clearTokens(): void`
5. `hasTokens(): boolean`

**注意事项：**
- 检查`typeof window !== 'undefined'`（SSR安全）
- 使用try-catch处理localStorage异常
- 提供默认值避免null错误

---

## 🗄️ Redux Store配置

### 文件：`src/lib/store/index.ts`

**配置内容：**

1. **Store创建**
   - 使用`configureStore`
   - 配置reducer
   - 配置中间件（Redux DevTools、持久化等）

2. **Reducer组合**
   - authReducer（认证相关）
   - 其他业务reducer

3. **中间件配置**
   - Redux DevTools（开发环境）
   - 自定义中间件（Token刷新、错误处理）

4. **类型导出**
   - `RootState`类型
   - `AppDispatch`类型

### 文件：`src/lib/store/hooks.ts`

**Typed Hooks：**
- `useAppDispatch(): AppDispatch`
- `useAppSelector<T>(selector: (state: RootState) => T): T`

**目的：**
- 替代原生`useDispatch`和`useSelector`
- 提供TypeScript类型支持
- 避免每次使用时都要声明类型

---

## 🔐 Auth Slice实现

### 文件：`src/lib/features/auth/types.ts`

**类型定义：**

```typescript
// 用户信息
interface User {
  userId: string;
  phone: string;
  nickname: string;
  role: number;           // 0-普通用户，1-管理员
  roleName: string;
  isAdmin: boolean;
  memberLevel: number;    // 0-非会员，1-普通会员，2-高级会员
  memberLevelName: string;
  isMember: boolean;
  isVip: boolean;
}

// 登录响应
interface LoginResponse {
  accessToken: string;
  refreshToken: string;
  userId: string;
  phone: string;
  nickname: string;
  role: number;
  roleName: string;
  isAdmin: boolean;
  memberLevel: number;
  memberLevelName: string;
  isMember: boolean;
  isVip: boolean;
}

// 登录请求
interface LoginByPhoneRequest {
  phone: string;
  code: string;
}

interface LoginByPasswordRequest {
  phone: string;
  password: string;
  captchaId: string;
  captchaCode: string;
}

// 注册请求
interface RegisterRequest {
  phone: string;
  password: string;
  captchaId: string;
  captchaCode: string;
}

// 验证码响应
interface CaptchaResponse {
  captchaId: string;
  imageBase64: string;
}
```

### 文件：`src/lib/features/auth/authSlice.ts`

**State结构：**

```typescript
interface AuthState {
  user: User | null;
  isAuthenticated: boolean;
  isLoading: boolean;
  error: string | null;
  // Token不存储在state中，只存储在localStorage
}
```

**Actions：**

1. **同步Actions：**
   - `setUser(user: User)`
   - `clearUser()`
   - `setLoading(loading: boolean)`
   - `setError(error: string | null)`

2. **异步Thunks（使用createAsyncThunk）：**
   - `loginByPhone(request: LoginByPhoneRequest)`
   - `loginByPassword(request: LoginByPasswordRequest)`
   - `register(request: RegisterRequest)`
   - `logout()`
   - `refreshToken()`
   - `getCaptcha()`
   - `sendSmsCode(phone: string, captchaId: string, captchaCode: string)`

**Reducer逻辑：**

- `loginByPhone.fulfilled`：
  - 保存Token到localStorage
  - 更新user和isAuthenticated
  - 清除error

- `loginByPhone.rejected`：
  - 设置error
  - 清除user和isAuthenticated

- `logout.fulfilled`：
  - 清除localStorage中的Token
  - 清除user
  - 设置isAuthenticated为false

- `refreshToken.fulfilled`：
  - 更新localStorage中的Token
  - 可选：更新user信息

**注意事项：**
- 使用`createSlice`创建slice
- 使用`createAsyncThunk`处理异步操作
- 所有Token操作都要同步到localStorage
- 错误处理要友好

---

## 🌐 API服务层

### 文件：`src/lib/api/endpoints.ts`

**API端点常量：**

```typescript
export const API_ENDPOINTS = {
  // 认证相关
  AUTH: {
    CAPTCHA: '/auth/captcha',
    SEND_SMS: '/auth/sms/send',
    LOGIN_PHONE: '/auth/login/phone',
    LOGIN_PASSWORD: '/auth/login/password',
    REGISTER: '/auth/register',
    REFRESH_TOKEN: '/auth/token/refresh',
    LOGOUT: '/auth/logout',
  },
  // 其他业务端点...
} as const;
```

### 文件：`src/lib/api/client.ts`

**Axios实例配置：**

1. **基础配置：**
   - baseURL：`process.env.NEXT_PUBLIC_API_BASE_URL`或`http://localhost:8080`
   - timeout：10000ms
   - headers：`Content-Type: application/json`

2. **请求拦截器：**
   - 从localStorage获取Access Token
   - 添加到`Authorization`头：`Bearer {token}`
   - Token不存在时不添加（让后端返回401）

3. **响应拦截器：**
   - 正常响应：直接返回`response.data`
   - 401错误：触发Token刷新流程
   - 其他错误：统一错误处理

4. **Token刷新逻辑：**
   - 检查是否有Refresh Token
   - 调用`/auth/token/refresh`接口
   - 更新localStorage中的Token
   - 重试原始请求
   - 刷新失败：清除Token，跳转登录页

5. **刷新锁机制：**
   - 使用全局变量`isRefreshing`标记
   - 使用Promise队列`failedQueue`存储等待的请求
   - 刷新完成后统一处理队列

**关键代码结构：**

```typescript
// 刷新锁
let isRefreshing = false;
let failedQueue: Array<{
  resolve: (value?: any) => void;
  reject: (reason?: any) => void;
}> = [];

// 响应拦截器
axiosInstance.interceptors.response.use(
  (response) => response.data,
  async (error) => {
    const originalRequest = error.config;
    
    // 401错误且未重试过
    if (error.response?.status === 401 && !originalRequest._retry) {
      if (isRefreshing) {
        // 加入等待队列
        return new Promise((resolve, reject) => {
          failedQueue.push({ resolve, reject });
        }).then(() => {
          return axiosInstance(originalRequest);
        });
      }
      
      originalRequest._retry = true;
      isRefreshing = true;
      
      try {
        const refreshToken = getRefreshToken();
        if (!refreshToken) {
          throw new Error('No refresh token');
        }
        
        const response = await axios.post(API_ENDPOINTS.AUTH.REFRESH_TOKEN, {
          refreshToken,
        });
        
        const { accessToken, refreshToken: newRefreshToken } = response.data.data;
        setTokens(accessToken, newRefreshToken);
        
        // 处理等待队列
        failedQueue.forEach(({ resolve }) => resolve());
        failedQueue = [];
        
        // 重试原请求
        originalRequest.headers.Authorization = `Bearer ${accessToken}`;
        return axiosInstance(originalRequest);
      } catch (refreshError) {
        // 刷新失败
        failedQueue.forEach(({ reject }) => reject(refreshError));
        failedQueue = [];
        clearTokens();
        // 跳转登录页（需要根据路由系统实现）
        if (typeof window !== 'undefined') {
          window.location.href = '/login';
        }
        return Promise.reject(refreshError);
      } finally {
        isRefreshing = false;
      }
    }
    
    return Promise.reject(error);
  }
);
```

### 文件：`src/lib/features/auth/authApi.ts`（可选，使用RTK Query）

**如果使用RTK Query：**

1. **创建API Slice：**
   - 使用`createApi`和`fetchBaseQuery`
   - 配置baseQuery（包含Token处理）

2. **定义Endpoints：**
   - `loginByPhone`
   - `loginByPassword`
   - `register`
   - `logout`
   - `refreshToken`
   - `getCaptcha`
   - `sendSmsCode`

3. **Tag配置：**
   - 用于缓存管理
   - 登录成功后清除相关缓存

**注意：**
- RTK Query可以替代部分Thunk逻辑
- 但Token刷新逻辑仍需在拦截器中处理
- 可以选择混合使用：Thunk + RTK Query

---

## 🔄 Axios拦截器详细实现

### 文件：`src/lib/api/interceptors.ts`

**请求拦截器：**

```typescript
export const setupRequestInterceptor = (axiosInstance: AxiosInstance) => {
  axiosInstance.interceptors.request.use(
    (config) => {
      // 从localStorage获取Token
      const token = getAccessToken();
      if (token) {
        config.headers.Authorization = `Bearer ${token}`;
      }
      return config;
    },
    (error) => {
      return Promise.reject(error);
    }
  );
};
```

**响应拦截器：**

```typescript
export const setupResponseInterceptor = (
  axiosInstance: AxiosInstance,
  store: Store
) => {
  axiosInstance.interceptors.response.use(
    (response) => {
      // 直接返回data
      return response.data;
    },
    async (error) => {
      const originalRequest = error.config;
      
      // 401处理（见上面的代码结构）
      // ...
      
      // 其他错误处理
      return Promise.reject(error);
    }
  );
};
```

**导出函数：**

```typescript
export const setupInterceptors = (
  axiosInstance: AxiosInstance,
  store: Store
) => {
  setupRequestInterceptor(axiosInstance);
  setupResponseInterceptor(axiosInstance, store);
};
```

---

## 🔑 登录/登出组件实现

### 文件：`src/components/auth/LoginForm.tsx`

**功能：**
- 手机号输入
- 密码输入（密码登录）
- 验证码输入（短信登录）
- 图形验证码显示和输入
- 提交登录
- 错误提示
- 加载状态

**实现要点：**

1. **状态管理：**
   - 使用React useState管理表单状态
   - 使用Redux dispatch调用登录action
   - 使用useSelector获取loading和error

2. **表单验证：**
   - 手机号格式验证
   - 密码长度验证（密码登录）
   - 验证码非空验证

3. **图形验证码：**
   - 页面加载时获取
   - 验证失败后刷新
   - 显示Base64图片

4. **登录流程：**
   - 验证表单
   - 调用Redux thunk（`loginByPhone`或`loginByPassword`）
   - 成功后跳转（使用Next.js router）
   - 失败后显示错误

5. **登录类型切换：**
   - 提供切换按钮（短信登录/密码登录）
   - 切换时重置表单

**关键代码结构：**

```typescript
const LoginForm = () => {
  const dispatch = useAppDispatch();
  const { isLoading, error } = useAppSelector((state) => state.auth);
  const router = useRouter();
  
  const [loginType, setLoginType] = useState<'phone' | 'password'>('phone');
  const [formData, setFormData] = useState({...});
  const [captcha, setCaptcha] = useState<CaptchaResponse | null>(null);
  
  // 获取验证码
  const fetchCaptcha = async () => {
    // 调用API获取验证码
  };
  
  // 提交登录
  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    // 验证表单
    // 调用dispatch登录
    // 处理结果
  };
  
  // 组件挂载时获取验证码
  useEffect(() => {
    fetchCaptcha();
  }, []);
  
  return (
    <form onSubmit={handleSubmit}>
      {/* 表单内容 */}
    </form>
  );
};
```

### 文件：`src/components/auth/RegisterForm.tsx`

**类似LoginForm，但：**
- 包含密码确认字段
- 调用`register` action
- 注册成功后自动登录

### 文件：`src/components/auth/Captcha.tsx`

**功能：**
- 显示验证码图片
- 点击刷新验证码
- 输入验证码

**实现：**
- 接收`captchaId`和`imageBase64`作为props
- 提供`onRefresh`回调
- 提供`onChange`回调

---

## 🛡️ 路由保护

### Next.js App Router方案

### 文件：`src/middleware.ts`

**中间件实现：**

```typescript
import { NextResponse } from 'next/server';
import type { NextRequest } from 'next/server';

export function middleware(request: NextRequest) {
  const token = request.cookies.get('crispix_access_token')?.value;
  // 或者从header读取（如果使用）
  
  const { pathname } = request.nextUrl;
  
  // 公开路由
  const publicPaths = ['/login', '/register', '/'];
  const isPublicPath = publicPaths.some(path => pathname.startsWith(path));
  
  // 受保护路由
  if (!isPublicPath && !token) {
    const redirectUrl = new URL('/login', request.url);
    redirectUrl.searchParams.set('redirect', pathname);
    return NextResponse.redirect(redirectUrl);
  }
  
  // 已登录用户访问登录页，重定向到首页
  if ((pathname === '/login' || pathname === '/register') && token) {
    return NextResponse.redirect(new URL('/', request.url));
  }
  
  return NextResponse.next();
}

export const config = {
  matcher: [
    '/((?!api|_next/static|_next/image|favicon.ico).*)',
  ],
};
```

**注意：**
- Next.js中间件在Edge Runtime运行
- 无法直接访问localStorage
- 需要使用Cookie或Header传递Token
- 或者只在客户端做路由保护

### 文件：`src/components/layout/AuthGuard.tsx`

**客户端路由保护：**

```typescript
const AuthGuard = ({ children }: { children: React.ReactNode }) => {
  const { isAuthenticated, isLoading } = useAppSelector((state) => state.auth);
  const router = useRouter();
  
  useEffect(() => {
    if (!isLoading && !isAuthenticated) {
      const currentPath = window.location.pathname;
      router.push(`/login?redirect=${encodeURIComponent(currentPath)}`);
    }
  }, [isAuthenticated, isLoading, router]);
  
  if (isLoading) {
    return <Loading />;
  }
  
  if (!isAuthenticated) {
    return null;
  }
  
  return <>{children}</>;
};
```

### 文件：`src/components/layout/ProtectedRoute.tsx`

**使用方式：**

```typescript
// 在layout.tsx或page.tsx中使用
<ProtectedRoute>
  <YourProtectedComponent />
</ProtectedRoute>
```

**或者使用HOC：**

```typescript
export const withAuth = <P extends object>(
  Component: React.ComponentType<P>
) => {
  return (props: P) => {
    return (
      <AuthGuard>
        <Component {...props} />
      </AuthGuard>
    );
  };
};
```

---

## 🔄 多标签页同步

### 文件：`src/lib/store/middleware.ts`

**Storage事件监听中间件：**

```typescript
export const storageSyncMiddleware: Middleware = (store) => (next) => (action) => {
  const result = next(action);
  
  // 监听storage事件（其他标签页的变更）
  if (typeof window !== 'undefined') {
    window.addEventListener('storage', (e) => {
      if (e.key === 'crispix_access_token') {
        // Token被清除（登出）
        if (!e.newValue) {
          store.dispatch(clearUser());
        } else {
          // Token更新（登录）
          // 可选：重新获取用户信息
        }
      }
    });
  }
  
  return result;
};
```

**在Store中应用：**

```typescript
export const store = configureStore({
  reducer: {
    auth: authReducer,
  },
  middleware: (getDefaultMiddleware) =>
    getDefaultMiddleware().concat(storageSyncMiddleware),
});
```

**在Auth Slice中处理：**

- `logout` action执行时，清除localStorage
- 其他标签页通过storage事件监听到变化
- 自动同步登出状态

---

## ⚠️ 错误处理

### 文件：`src/lib/utils/error.ts`

**错误处理工具：**

```typescript
// 错误类型
export enum ErrorType {
  NETWORK = 'NETWORK',
  AUTH = 'AUTH',
  VALIDATION = 'VALIDATION',
  SERVER = 'SERVER',
}

// 错误信息映射
export const getErrorMessage = (error: any): string => {
  if (error.response) {
    // 服务器返回错误
    const status = error.response.status;
    const message = error.response.data?.message || error.response.data?.error;
    
    switch (status) {
      case 401:
        return '登录已过期，请重新登录';
      case 403:
        return '无权限访问';
      case 404:
        return '资源不存在';
      case 500:
        return '服务器错误，请稍后重试';
      default:
        return message || '请求失败，请稍后重试';
    }
  } else if (error.request) {
    // 请求发送但未收到响应
    return '网络错误，请检查网络连接';
  } else {
    // 其他错误
    return error.message || '未知错误';
  }
};
```

**在组件中使用：**

```typescript
const errorMessage = useAppSelector((state) => state.auth.error);
const displayError = errorMessage ? getErrorMessage(errorMessage) : null;
```

### 文件：`src/components/common/ErrorBoundary.tsx`

**错误边界组件：**

```typescript
class ErrorBoundary extends React.Component<
  { children: React.ReactNode },
  { hasError: boolean; error: Error | null }
> {
  constructor(props: { children: React.ReactNode }) {
    super(props);
    this.state = { hasError: false, error: null };
  }
  
  static getDerivedStateFromError(error: Error) {
    return { hasError: true, error };
  }
  
  componentDidCatch(error: Error, errorInfo: React.ErrorInfo) {
    console.error('Error caught by boundary:', error, errorInfo);
  }
  
  render() {
    if (this.state.hasError) {
      return (
        <div>
          <h2>出错了</h2>
          <p>{this.state.error?.message}</p>
          <button onClick={() => window.location.reload()}>刷新页面</button>
        </div>
      );
    }
    
    return this.props.children;
  }
}
```

---

## 📝 完整实现清单

### 1. 工具函数层

- [ ] `src/lib/utils/token.ts`
  - [ ] `getAccessToken()`
  - [ ] `getRefreshToken()`
  - [ ] `setTokens(accessToken, refreshToken)`
  - [ ] `clearTokens()`
  - [ ] `hasTokens()`

- [ ] `src/lib/utils/storage.ts`（可选）
  - [ ] 统一的localStorage操作封装

- [ ] `src/lib/utils/error.ts`
  - [ ] `getErrorMessage(error)`
  - [ ] 错误类型定义

### 2. API层

- [ ] `src/lib/api/endpoints.ts`
  - [ ] 所有API端点常量

- [ ] `src/lib/api/client.ts`
  - [ ] Axios实例创建
  - [ ] 基础配置
  - [ ] 请求拦截器
  - [ ] 响应拦截器
  - [ ] Token刷新逻辑
  - [ ] 刷新锁机制

- [ ] `src/lib/api/interceptors.ts`（可选，如果拆分）
  - [ ] 拦截器配置函数

### 3. Redux Store层

- [ ] `src/lib/store/index.ts`
  - [ ] Store配置
  - [ ] Reducer组合
  - [ ] 中间件配置
  - [ ] 类型导出

- [ ] `src/lib/store/hooks.ts`
  - [ ] `useAppDispatch`
  - [ ] `useAppSelector`

- [ ] `src/lib/store/middleware.ts`（可选）
  - [ ] 自定义中间件（如storage同步）

### 4. Auth Feature层

- [ ] `src/lib/features/auth/types.ts`
  - [ ] 所有TypeScript类型定义

- [ ] `src/lib/features/auth/authSlice.ts`
  - [ ] State定义
  - [ ] Slice创建
  - [ ] 同步Actions
  - [ ] 异步Thunks：
    - [ ] `loginByPhone`
    - [ ] `loginByPassword`
    - [ ] `register`
    - [ ] `logout`
    - [ ] `refreshToken`
    - [ ] `getCaptcha`
    - [ ] `sendSmsCode`

- [ ] `src/lib/features/auth/authApi.ts`（可选，如果使用RTK Query）
  - [ ] API Slice创建
  - [ ] Endpoints定义

### 5. 组件层

- [ ] `src/components/auth/LoginForm.tsx`
  - [ ] 表单UI
  - [ ] 表单验证
  - [ ] 登录类型切换
  - [ ] 错误显示
  - [ ] 加载状态

- [ ] `src/components/auth/RegisterForm.tsx`
  - [ ] 注册表单
  - [ ] 密码确认
  - [ ] 错误处理

- [ ] `src/components/auth/Captcha.tsx`
  - [ ] 验证码显示
  - [ ] 刷新功能

- [ ] `src/components/layout/AuthGuard.tsx`
  - [ ] 认证检查
  - [ ] 重定向逻辑

- [ ] `src/components/layout/ProtectedRoute.tsx`
  - [ ] 路由保护包装

- [ ] `src/components/common/Loading.tsx`
  - [ ] 加载动画

- [ ] `src/components/common/ErrorBoundary.tsx`
  - [ ] 错误边界

### 6. Hooks层

- [ ] `src/hooks/useAuth.ts`
  - [ ] 认证状态Hook
  - [ ] 登录/登出方法封装

- [ ] `src/hooks/useTokenRefresh.ts`（可选）
  - [ ] Token刷新Hook
  - [ ] 定时检查逻辑

### 7. 页面层

- [ ] `src/app/login/page.tsx`
  - [ ] 登录页面
  - [ ] 使用LoginForm组件
  - [ ] 处理登录重定向

- [ ] `src/app/register/page.tsx`
  - [ ] 注册页面
  - [ ] 使用RegisterForm组件

- [ ] `src/app/layout.tsx`
  - [ ] Redux Provider
  - [ ] 全局配置

- [ ] `src/app/(protected)/**/page.tsx`
  - [ ] 受保护页面
  - [ ] 使用AuthGuard或ProtectedRoute

### 8. 中间件层（App Router）

- [ ] `src/middleware.ts`
  - [ ] 路由保护逻辑
  - [ ] Token检查
  - [ ] 重定向处理

### 9. 环境配置

- [ ] `.env.local`
  - [ ] `NEXT_PUBLIC_API_BASE_URL`

### 10. 类型定义

- [ ] `src/types/global.d.ts`（可选）
  - [ ] 全局类型扩展

---

## 🎯 实现顺序建议

### 第一阶段：基础搭建
1. 安装依赖
2. 创建项目结构
3. 实现Token工具函数
4. 配置Redux Store
5. 创建Auth Slice（基础结构）

### 第二阶段：API层
1. 创建Axios实例
2. 实现请求拦截器
3. 实现响应拦截器
4. 实现Token刷新逻辑
5. 测试API调用

### 第三阶段：认证功能
1. 实现登录Thunk
2. 实现注册Thunk
3. 实现登出Thunk
4. 实现验证码获取
5. 测试登录流程

### 第四阶段：UI组件
1. 创建登录表单组件
2. 创建注册表单组件
3. 创建验证码组件
4. 创建登录/注册页面
5. 测试UI交互

### 第五阶段：路由保护
1. 实现AuthGuard组件
2. 实现中间件（如使用）
3. 保护受保护路由
4. 测试路由跳转

### 第六阶段：优化
1. 实现多标签页同步
2. 优化错误处理
3. 添加加载状态
4. 性能优化
5. 测试完整流程

---

## 🔧 关键实现细节

### 1. Token刷新锁机制

**问题：** 多个请求同时401时，会触发多次刷新

**解决：**
- 使用全局变量`isRefreshing`标记
- 使用Promise队列存储等待的请求
- 刷新完成后统一处理队列

### 2. SSR兼容性

**问题：** Next.js SSR时无法访问localStorage

**解决：**
- 所有localStorage操作前检查`typeof window !== 'undefined'`
- 使用Cookie作为备选（中间件场景）
- 客户端组件中使用`useEffect`初始化

### 3. 路由重定向

**问题：** 登录后需要跳转到原页面

**解决：**
- 使用Next.js router的query参数：`/login?redirect=/dashboard`
- 登录成功后读取redirect参数并跳转
- 默认跳转到首页

### 4. 状态持久化

**问题：** 刷新页面后Redux状态丢失

**解决：**
- 用户信息可以从localStorage恢复（可选）
- 主要依赖Token，页面加载时重新获取用户信息
- 或使用redux-persist（可选）

### 5. 错误处理

**问题：** 需要统一的错误提示

**解决：**
- 在Auth Slice中统一处理错误
- 使用错误工具函数格式化错误信息
- 在组件中显示友好的错误提示

---

## 📚 参考实现模式

### Redux Toolkit标准模式

```typescript
// 1. 定义State和Actions
const authSlice = createSlice({
  name: 'auth',
  initialState,
  reducers: {
    // 同步actions
  },
  extraReducers: (builder) => {
    // 异步thunks
    builder
      .addCase(loginByPhone.pending, (state) => {
        state.isLoading = true;
        state.error = null;
      })
      .addCase(loginByPhone.fulfilled, (state, action) => {
        state.isLoading = false;
        state.user = action.payload;
        state.isAuthenticated = true;
      })
      .addCase(loginByPhone.rejected, (state, action) => {
        state.isLoading = false;
        state.error = action.error.message || '登录失败';
      });
  },
});

// 2. 创建异步Thunk
export const loginByPhone = createAsyncThunk(
  'auth/loginByPhone',
  async (request: LoginByPhoneRequest, { rejectWithValue }) => {
    try {
      const response = await axios.post(API_ENDPOINTS.AUTH.LOGIN_PHONE, request);
      const { accessToken, refreshToken, ...userData } = response.data.data;
      setTokens(accessToken, refreshToken);
      return userData;
    } catch (error: any) {
      return rejectWithValue(getErrorMessage(error));
    }
  }
);
```

### 组件使用模式

```typescript
const LoginForm = () => {
  const dispatch = useAppDispatch();
  const { isLoading, error } = useAppSelector((state) => state.auth);
  const router = useRouter();
  
  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    const result = await dispatch(loginByPhone(formData));
    if (loginByPhone.fulfilled.match(result)) {
      router.push('/dashboard');
    }
  };
  
  return (
    <form onSubmit={handleSubmit}>
      {/* 表单内容 */}
      {error && <div className="error">{error}</div>}
      <button type="submit" disabled={isLoading}>
        {isLoading ? '登录中...' : '登录'}
      </button>
    </form>
  );
};
```

---

## ✅ 测试检查点

### 功能测试
- [ ] 手机号验证码登录
- [ ] 手机号密码登录
- [ ] 用户注册
- [ ] 图形验证码获取和验证
- [ ] 短信验证码发送
- [ ] Token自动刷新
- [ ] 登出功能
- [ ] 路由保护
- [ ] 登录重定向
- [ ] 多标签页同步

### 边界测试
- [ ] Token过期处理
- [ ] 刷新Token失败处理
- [ ] 网络错误处理
- [ ] 并发请求处理
- [ ] 页面刷新后状态恢复
- [ ] 未登录访问受保护路由

### 用户体验测试
- [ ] 加载状态显示
- [ ] 错误提示友好
- [ ] 表单验证及时
- [ ] 操作流畅无卡顿

---

## 🎓 总结

本方案提供了完整的Next.js + React + Redux Toolkit双Token登录实现指南，包括：

1. **完整的项目结构**：清晰的目录组织
2. **详细的实现步骤**：每个文件的具体要求
3. **关键代码模式**：可直接参考的实现模式
4. **实现清单**：确保不遗漏任何功能
5. **测试检查点**：验证实现正确性

按照此方案实现，可以构建一个完整、安全、用户友好的认证系统。所有代码都可以直接提供给AI模型生成具体实现。

