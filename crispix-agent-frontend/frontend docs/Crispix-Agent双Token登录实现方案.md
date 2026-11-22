# Crispix-Agent 双Token登录实现方案

## 📋 目录

1. [项目现状分析](#项目现状分析)
2. [实现方案概述](#实现方案概述)
3. [文件结构设计](#文件结构设计)
4. [详细实现步骤](#详细实现步骤)
5. [代码实现要点](#代码实现要点)
6. [路由保护方案](#路由保护方案)
7. [与现有代码集成](#与现有代码集成)
8. [实现清单](#实现清单)
9. [测试检查点](#测试检查点)

---

## 🔍 项目现状分析

### 当前项目技术栈
- **框架**: Next.js 15.4.3 (App Router)
- **React**: 19.1.0
- **状态管理**: Redux Toolkit 2.11.1 + React Redux 9.2.0
- **HTTP客户端**: Axios 1.11.0
- **UI库**: Ant Design 6.0.0
- **语言**: JavaScript (部分工具文件使用 TypeScript)

### 现有代码结构
```
src/
├── store/
│   ├── index.js              # Redux Store配置（已有）
│   └── slices/
│       └── projectSlice.js   # 项目Slice（已有）
├── utils/
│   ├── request.js            # Axios实例（已有，需改造）
│   └── utils.ts              # 工具函数（已有）
├── api/
│   ├── app.js                # 应用API（已有）
│   └── upload.js             # 上传API（已有）
├── components/
│   ├── providers/
│   │   └── ReduxProvider.js  # Redux Provider（已有）
│   └── layout/
│       └── Navbar.js         # 导航栏（已有）
└── app/
    ├── zh/                   # 中文路由
    │   ├── layout.js         # 布局（已有ReduxProvider）
    │   ├── agent/
    │   └── pricing/
    └── project/
```

### 需要改造的现有文件
1. **`src/utils/request.js`**: 需要添加Token拦截器和刷新逻辑
2. **`src/store/index.js`**: 需要添加authReducer
3. **`src/app/zh/layout.js`**: 可能需要添加AuthGuard（可选）

---

## 🎯 实现方案概述

### 核心功能
1. **双Token机制**: Access Token + Refresh Token
2. **手机号验证码登录**: 支持短信验证码登录
3. **手机号密码登录**: 支持密码登录（可选）
4. **自动Token刷新**: 401时自动刷新Token
5. **路由保护**: 保护需要登录的页面
6. **多标签页同步**: 登录/登出状态同步

### 技术选型
- **Token存储**: localStorage（`crispix_access_token`, `crispix_refresh_token`）
- **状态管理**: Redux Toolkit (createSlice + createAsyncThunk)
- **API调用**: 改造现有 `utils/request.js`
- **UI组件**: Ant Design Form组件
- **路由保护**: Next.js Middleware + 客户端AuthGuard组件

---

## 📁 文件结构设计

### 新增文件结构
```
src/
├── store/
│   ├── index.js                    # 扩展：添加authReducer
│   └── slices/
│       ├── projectSlice.js         # 已有
│       └── authSlice.js            # 新增：认证状态管理
│
├── utils/
│   ├── request.js                  # 改造：添加Token拦截器
│   ├── token.js                    # 新增：Token工具函数
│   └── utils.ts                    # 已有
│
├── api/
│   ├── app.js                      # 已有
│   ├── upload.js                   # 已有
│   └── auth.js                     # 新增：认证相关API
│
├── components/
│   ├── auth/                       # 新增：认证相关组件
│   │   ├── LoginForm.js           # 登录表单
│   │   ├── RegisterForm.js        # 注册表单（可选）
│   │   └── Captcha.js             # 图形验证码组件
│   │
│   ├── layout/
│   │   ├── Navbar.js              # 已有
│   │   └── AuthGuard.js           # 新增：路由保护组件
│   │
│   └── providers/
│       └── ReduxProvider.js       # 已有
│
└── app/
    ├── zh/
    │   ├── login/                  # 新增：登录页
    │   │   └── page.js
    │   ├── register/               # 新增：注册页（可选）
    │   │   └── page.js
    │   └── layout.js               # 已有
    │
    └── middleware.js               # 新增：Next.js中间件（路由保护）
```

---

## 🔧 详细实现步骤

### 第一步：Token工具函数

**文件**: `src/utils/token.js`

**功能**:
- Token的存储、获取、清除
- SSR安全处理（检查`typeof window !== 'undefined'`）

**关键函数**:
```javascript
// 获取Access Token
export const getAccessToken = () => { ... }

// 获取Refresh Token
export const getRefreshToken = () => { ... }

// 设置Token
export const setTokens = (accessToken, refreshToken) => { ... }

// 清除Token
export const clearTokens = () => { ... }

// 检查是否有Token
export const hasTokens = () => { ... }
```

**注意事项**:
- 使用localStorage存储
- Key命名：`crispix_access_token`、`crispix_refresh_token`
- 所有操作前检查`typeof window !== 'undefined'`
- 使用try-catch处理localStorage异常

---

### 第二步：认证API接口

**文件**: `src/api/auth.js`

**功能**:
- 封装所有认证相关的API调用

**接口列表**:
```javascript
// 获取图形验证码
export const getCaptcha = async () => { ... }

// 发送短信验证码
export const sendSmsCode = async (phone, captchaId, captchaCode) => { ... }

// 手机号验证码登录
export const loginByPhone = async (phone, code) => { ... }

// 手机号密码登录（可选）
export const loginByPassword = async (phone, password, captchaId, captchaCode) => { ... }

// 用户注册（可选）
export const register = async (phone, password, captchaId, captchaCode) => { ... }

// 刷新Token
export const refreshToken = async (refreshToken) => { ... }

// 登出
export const logout = async () => { ... }
```

**注意事项**:
- 使用现有的`request`实例（改造后的）
- 返回格式统一：`response.data`
- 错误由拦截器统一处理

---

### 第三步：Auth Slice

**文件**: `src/store/slices/authSlice.js`

**State结构**:
```javascript
const initialState = {
  user: null,              // 用户信息
  isAuthenticated: false,  // 是否已认证
  isLoading: false,        // 加载状态
  error: null,            // 错误信息
};
```

**Actions**:
1. **同步Actions**:
   - `setUser(user)`: 设置用户信息
   - `clearUser()`: 清除用户信息
   - `setLoading(loading)`: 设置加载状态
   - `setError(error)`: 设置错误信息

2. **异步Thunks**:
   - `loginByPhone({ phone, code })`: 手机号验证码登录
   - `loginByPassword({ phone, password, captchaId, captchaCode })`: 密码登录（可选）
   - `register({ phone, password, captchaId, captchaCode })`: 注册（可选）
   - `logout()`: 登出
   - `refreshToken()`: 刷新Token
   - `getCaptcha()`: 获取图形验证码
   - `sendSmsCode({ phone, captchaId, captchaCode })`: 发送短信验证码

**Reducer逻辑**:
- `loginByPhone.fulfilled`: 保存Token到localStorage，更新user和isAuthenticated
- `loginByPhone.rejected`: 设置error，清除user
- `logout.fulfilled`: 清除localStorage中的Token，清除user，设置isAuthenticated为false
- `refreshToken.fulfilled`: 更新localStorage中的Token

**用户信息结构**（根据后端返回）:
```javascript
{
  userId: string,
  phone: string,
  nickname: string,
  role: number,           // 0-普通用户，1-管理员
  roleName: string,
  isAdmin: boolean,
  memberLevel: number,    // 0-非会员，1-普通会员，2-高级会员
  memberLevelName: string,
  isMember: boolean,
  isVip: boolean,
}
```

---

### 第四步：改造Redux Store

**文件**: `src/store/index.js`

**改造内容**:
```javascript
import { configureStore, combineReducers } from '@reduxjs/toolkit';
import projectReducer from './slices/projectSlice';
import authReducer from './slices/authSlice';  // 新增

const rootReducer = combineReducers({
  project: projectReducer,
  auth: authReducer,  // 新增
});

export const store = configureStore({
  reducer: rootReducer,
});

// 导出类型（如果使用TypeScript）
// export type RootState = ReturnType<typeof store.getState>;
// export type AppDispatch = typeof store.dispatch;
```

**可选：Typed Hooks**（如果使用TypeScript）:
创建 `src/store/hooks.js`:
```javascript
import { useDispatch, useSelector } from 'react-redux';

export const useAppDispatch = () => useDispatch();
export const useAppSelector = useSelector;
```

---

### 第五步：改造Axios请求拦截器

**文件**: `src/utils/request.js`

**改造内容**:

1. **导入Token工具**:
```javascript
import { getAccessToken, getRefreshToken, setTokens, clearTokens } from './token';
```

2. **请求拦截器改造**:
```javascript
request.interceptors.request.use(
  (config) => {
    // 从localStorage获取Token
    const token = getAccessToken();
    if (token) {
      config.headers.Authorization = `Bearer ${token}`;
    }
    return config;
  },
  (error) => {
    console.error('请求错误:', error);
    return Promise.reject(error);
  }
);
```

3. **响应拦截器改造**（添加Token刷新逻辑）:
```javascript
// 刷新锁机制
let isRefreshing = false;
let failedQueue = [];

request.interceptors.response.use(
  (response) => {
    // 直接返回data
    return response.data;
  },
  async (error) => {
    const originalRequest = error.config;
    
    // 401错误且未重试过
    if (error.response?.status === 401 && !originalRequest._retry) {
      if (isRefreshing) {
        // 加入等待队列
        return new Promise((resolve, reject) => {
          failedQueue.push({ resolve, reject });
        }).then(() => {
          return request(originalRequest);
        });
      }
      
      originalRequest._retry = true;
      isRefreshing = true;
      
      try {
        const refreshTokenValue = getRefreshToken();
        if (!refreshTokenValue) {
          throw new Error('No refresh token');
        }
        
        // 调用刷新Token接口（需要创建临时axios实例，避免循环）
        const axios = require('axios');
        const refreshResponse = await axios.post(
          `${DEV_BASE_URL}/auth/token/refresh`,
          { refreshToken: refreshTokenValue }
        );
        
        const { accessToken, refreshToken: newRefreshToken } = refreshResponse.data.data;
        setTokens(accessToken, newRefreshToken);
        
        // 处理等待队列
        failedQueue.forEach(({ resolve }) => resolve());
        failedQueue = [];
        
        // 重试原请求
        originalRequest.headers.Authorization = `Bearer ${accessToken}`;
        return request(originalRequest);
      } catch (refreshError) {
        // 刷新失败
        failedQueue.forEach(({ reject }) => reject(refreshError));
        failedQueue = [];
        clearTokens();
        
        // 跳转登录页
        if (typeof window !== 'undefined') {
          const message = showMessage();
          message?.error('登录已过期，请重新登录');
          window.location.href = '/zh/login';
        }
        return Promise.reject(refreshError);
      } finally {
        isRefreshing = false;
      }
    }
    
    // 其他错误处理（保持原有逻辑）
    const message = showMessage();
    if (error.response) {
      const { status, data: resData } = error.response;
      
      switch (status) {
        case 401:
          // 已在上方处理，这里不需要再处理
          break;
        case 403:
          message?.error(error.message || '没有权限访问');
          break;
        case 404:
          message?.error(error.message || '请求的资源不存在');
          break;
        case 500:
          message?.error(error.message || '服务器内部错误');
          break;
        default:
          message?.error(error.message || `请求失败，状态码: ${status}`);
      }
    } else if (error.request) {
      message?.error(error.message || '网络错误，请检查网络连接');
    } else {
      message?.error('请求配置错误');
    }
    
    return Promise.reject(error);
  }
);
```

**注意事项**:
- Token刷新时使用临时axios实例，避免循环调用
- 刷新锁机制防止并发刷新
- 刷新失败后清除Token并跳转登录页
- 保持原有的错误处理逻辑

---

### 第六步：登录表单组件

**文件**: `src/components/auth/LoginForm.js`

**功能**:
- 手机号输入
- 验证码输入（短信登录）
- 图形验证码显示和输入
- 提交登录
- 错误提示
- 加载状态

**实现要点**:
1. 使用Ant Design Form组件
2. 使用Redux dispatch调用登录action
3. 使用useSelector获取loading和error
4. 表单验证（手机号格式、验证码非空）
5. 图形验证码：页面加载时获取，验证失败后刷新
6. 登录成功后跳转（使用Next.js router）

**关键代码结构**:
```javascript
'use client';
import { useState, useEffect } from 'react';
import { useRouter, useSearchParams } from 'next/navigation';
import { Form, Input, Button, message } from 'antd';
import { useDispatch, useSelector } from 'react-redux';
import { loginByPhone, getCaptcha, sendSmsCode } from '@/store/slices/authSlice';
import Captcha from './Captcha';

const LoginForm = () => {
  const dispatch = useDispatch();
  const { isLoading, error } = useSelector((state) => state.auth);
  const router = useRouter();
  const searchParams = useSearchParams();
  
  const [form] = Form.useForm();
  const [captcha, setCaptcha] = useState(null);
  const [countdown, setCountdown] = useState(0);
  
  // 获取验证码
  const fetchCaptcha = async () => {
    try {
      const result = await dispatch(getCaptcha());
      if (getCaptcha.fulfilled.match(result)) {
        setCaptcha(result.payload);
      }
    } catch (err) {
      console.error('获取验证码失败:', err);
    }
  };
  
  // 发送短信验证码
  const handleSendSms = async () => {
    const phone = form.getFieldValue('phone');
    const captchaCode = form.getFieldValue('captchaCode');
    
    if (!phone || !/^1[3-9]\d{9}$/.test(phone)) {
      message.error('请输入正确的手机号');
      return;
    }
    
    if (!captchaCode) {
      message.error('请输入图形验证码');
      return;
    }
    
    try {
      const result = await dispatch(sendSmsCode({
        phone,
        captchaId: captcha.captchaId,
        captchaCode,
      }));
      
      if (sendSmsCode.fulfilled.match(result)) {
        message.success('验证码已发送');
        // 开始倒计时
        setCountdown(60);
        const timer = setInterval(() => {
          setCountdown((prev) => {
            if (prev <= 1) {
              clearInterval(timer);
              return 0;
            }
            return prev - 1;
          });
        }, 1000);
      }
    } catch (err) {
      console.error('发送验证码失败:', err);
    }
  };
  
  // 提交登录
  const handleSubmit = async (values) => {
    try {
      const result = await dispatch(loginByPhone({
        phone: values.phone,
        code: values.smsCode,
      }));
      
      if (loginByPhone.fulfilled.match(result)) {
        message.success('登录成功');
        // 跳转到原页面或首页
        const redirect = searchParams.get('redirect') || '/zh';
        router.push(redirect);
      }
    } catch (err) {
      console.error('登录失败:', err);
    }
  };
  
  // 组件挂载时获取验证码
  useEffect(() => {
    fetchCaptcha();
  }, []);
  
  return (
    <Form form={form} onFinish={handleSubmit} layout="vertical">
      <Form.Item
        name="phone"
        label="手机号"
        rules={[
          { required: true, message: '请输入手机号' },
          { pattern: /^1[3-9]\d{9}$/, message: '请输入正确的手机号' },
        ]}
      >
        <Input placeholder="请输入手机号" />
      </Form.Item>
      
      <Form.Item
        name="captchaCode"
        label="图形验证码"
        rules={[{ required: true, message: '请输入图形验证码' }]}
      >
        <div style={{ display: 'flex', gap: 8 }}>
          <Input placeholder="请输入图形验证码" />
          <Captcha
            captchaId={captcha?.captchaId}
            imageBase64={captcha?.imageBase64}
            onRefresh={fetchCaptcha}
          />
        </div>
      </Form.Item>
      
      <Form.Item
        name="smsCode"
        label="短信验证码"
        rules={[{ required: true, message: '请输入短信验证码' }]}
      >
        <div style={{ display: 'flex', gap: 8 }}>
          <Input placeholder="请输入短信验证码" />
          <Button
            onClick={handleSendSms}
            disabled={countdown > 0}
          >
            {countdown > 0 ? `${countdown}秒后重试` : '发送验证码'}
          </Button>
        </div>
      </Form.Item>
      
      {error && (
        <div style={{ color: 'red', marginBottom: 16 }}>
          {error}
        </div>
      )}
      
      <Form.Item>
        <Button
          type="primary"
          htmlType="submit"
          loading={isLoading}
          block
        >
          登录
        </Button>
      </Form.Item>
    </Form>
  );
};

export default LoginForm;
```

---

### 第七步：图形验证码组件

**文件**: `src/components/auth/Captcha.js`

**功能**:
- 显示验证码图片
- 点击刷新验证码

**实现**:
```javascript
'use client';
import { Image } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';

const Captcha = ({ captchaId, imageBase64, onRefresh }) => {
  if (!imageBase64) return null;
  
  return (
    <div
      style={{
        display: 'flex',
        alignItems: 'center',
        cursor: 'pointer',
        border: '1px solid #d9d9d9',
        borderRadius: 8,
        padding: '4px 8px',
      }}
      onClick={onRefresh}
    >
      <Image
        src={`data:image/png;base64,${imageBase64}`}
        alt="验证码"
        width={100}
        height={36}
        preview={false}
      />
      <ReloadOutlined style={{ marginLeft: 8, color: '#1890ff' }} />
    </div>
  );
};

export default Captcha;
```

---

### 第八步：登录页面

**文件**: `src/app/zh/login/page.js`

**实现**:
```javascript
'use client';
import LoginForm from '@/components/auth/LoginForm';
import { Card } from 'antd';

export default function LoginPage() {
  return (
    <div style={{
      display: 'flex',
      justifyContent: 'center',
      alignItems: 'center',
      minHeight: 'calc(100vh - 64px)',
      padding: 24,
    }}>
      <Card
        title="登录"
        style={{ width: 400 }}
      >
        <LoginForm />
      </Card>
    </div>
  );
}
```

---

### 第九步：路由保护组件

**文件**: `src/components/layout/AuthGuard.js`

**功能**:
- 检查用户是否已登录
- 未登录时重定向到登录页
- 显示加载状态

**实现**:
```javascript
'use client';
import { useEffect } from 'react';
import { useRouter, usePathname } from 'next/navigation';
import { useSelector } from 'react-redux';
import { Spin } from 'antd';

const AuthGuard = ({ children }) => {
  const { isAuthenticated, isLoading } = useSelector((state) => state.auth);
  const router = useRouter();
  const pathname = usePathname();
  
  useEffect(() => {
    if (!isLoading && !isAuthenticated) {
      const currentPath = pathname || window.location.pathname;
      router.push(`/zh/login?redirect=${encodeURIComponent(currentPath)}`);
    }
  }, [isAuthenticated, isLoading, router, pathname]);
  
  if (isLoading) {
    return (
      <div style={{
        display: 'flex',
        justifyContent: 'center',
        alignItems: 'center',
        minHeight: 'calc(100vh - 64px)',
      }}>
        <Spin size="large" />
      </div>
    );
  }
  
  if (!isAuthenticated) {
    return null;
  }
  
  return <>{children}</>;
};

export default AuthGuard;
```

**使用方式**:
在需要保护的页面或layout中使用：
```javascript
import AuthGuard from '@/components/layout/AuthGuard';

export default function ProtectedPage() {
  return (
    <AuthGuard>
      <YourContent />
    </AuthGuard>
  );
}
```

---

### 第十步：Next.js中间件（可选）

**文件**: `src/middleware.js`（项目根目录，不是src/app/）

**功能**:
- 服务端路由保护
- Token检查（从Cookie读取，如果使用Cookie存储）

**实现**:
```javascript
import { NextResponse } from 'next/server';
import type { NextRequest } from 'next/server';

export function middleware(request: NextRequest) {
  // 注意：中间件无法访问localStorage，需要使用Cookie
  // 如果使用localStorage，则只在客户端做路由保护
  const token = request.cookies.get('crispix_access_token')?.value;
  
  const { pathname } = request.nextUrl;
  
  // 公开路由
  const publicPaths = ['/zh/login', '/zh/register', '/zh'];
  const isPublicPath = publicPaths.some(path => pathname.startsWith(path));
  
  // 受保护路由
  if (!isPublicPath && !token) {
    const redirectUrl = new URL('/zh/login', request.url);
    redirectUrl.searchParams.set('redirect', pathname);
    return NextResponse.redirect(redirectUrl);
  }
  
  // 已登录用户访问登录页，重定向到首页
  if ((pathname === '/zh/login' || pathname === '/zh/register') && token) {
    return NextResponse.redirect(new URL('/zh', request.url));
  }
  
  return NextResponse.next();
}

export const config = {
  matcher: [
    '/((?!api|_next/static|_next/image|favicon.ico).*)',
  ],
};
```

**注意事项**:
- 如果使用localStorage存储Token，中间件无法访问
- 可以选择：
  1. 不使用中间件，只在客户端做路由保护（推荐）
  2. 同时使用Cookie存储Token（需要改造token.js）
  3. 中间件只做基础检查，客户端做详细检查

---

### 第十一步：多标签页同步（可选）

**文件**: `src/store/slices/authSlice.js`（扩展）

**功能**:
- 监听localStorage变化
- 同步登录/登出状态

**实现**:
在`authSlice.js`中添加：
```javascript
// 在slice外部添加storage事件监听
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
```

或者在组件中监听：
```javascript
// 在AuthGuard或layout中
useEffect(() => {
  const handleStorageChange = (e) => {
    if (e.key === 'crispix_access_token' && !e.newValue) {
      // 其他标签页登出，当前标签页也登出
      dispatch(clearUser());
    }
  };
  
  window.addEventListener('storage', handleStorageChange);
  return () => window.removeEventListener('storage', handleStorageChange);
}, [dispatch]);
```

---

## 🔗 与现有代码集成

### 1. 改造Navbar组件

**文件**: `src/components/layout/Navbar.js`

**添加功能**:
- 显示用户信息
- 登出按钮
- 登录/注册入口

**示例**:
```javascript
'use client';
import { useSelector, useDispatch } from 'react-redux';
import { Button, Dropdown } from 'antd';
import { UserOutlined, LogoutOutlined } from '@ant-design/icons';
import { logout } from '@/store/slices/authSlice';
import { useRouter } from 'next/navigation';

const Navbar = () => {
  const { user, isAuthenticated } = useSelector((state) => state.auth);
  const dispatch = useDispatch();
  const router = useRouter();
  
  const handleLogout = async () => {
    await dispatch(logout());
    router.push('/zh/login');
  };
  
  return (
    <nav>
      {/* 现有导航内容 */}
      
      {isAuthenticated ? (
        <Dropdown
          menu={{
            items: [
              {
                key: 'profile',
                label: `用户：${user?.nickname || user?.phone}`,
              },
              {
                key: 'logout',
                label: '登出',
                icon: <LogoutOutlined />,
                onClick: handleLogout,
              },
            ],
          }}
        >
          <Button icon={<UserOutlined />}>
            {user?.nickname || user?.phone}
          </Button>
        </Dropdown>
      ) : (
        <Button onClick={() => router.push('/zh/login')}>
          登录
        </Button>
      )}
    </nav>
  );
};
```

### 2. 保护现有路由

**需要保护的页面**:
- `/zh/agent` - Agent页面
- `/zh/pricing` - 定价页面（如果需要登录）
- `/project` - 项目页面

**实现方式**:
在对应的`page.js`或`layout.js`中添加`AuthGuard`：
```javascript
import AuthGuard from '@/components/layout/AuthGuard';

export default function AgentPage() {
  return (
    <AuthGuard>
      {/* 现有内容 */}
    </AuthGuard>
  );
}
```

---

## 📝 实现清单

### 第一阶段：基础工具层
- [ ] `src/utils/token.js` - Token工具函数
  - [ ] `getAccessToken()`
  - [ ] `getRefreshToken()`
  - [ ] `setTokens(accessToken, refreshToken)`
  - [ ] `clearTokens()`
  - [ ] `hasTokens()`

### 第二阶段：API层
- [ ] `src/api/auth.js` - 认证API
  - [ ] `getCaptcha()`
  - [ ] `sendSmsCode(phone, captchaId, captchaCode)`
  - [ ] `loginByPhone(phone, code)`
  - [ ] `refreshToken(refreshToken)`
  - [ ] `logout()`

- [ ] `src/utils/request.js` - 改造Axios拦截器
  - [ ] 请求拦截器：添加Token
  - [ ] 响应拦截器：Token刷新逻辑
  - [ ] 刷新锁机制

### 第三阶段：Redux层
- [ ] `src/store/slices/authSlice.js` - Auth Slice
  - [ ] State定义
  - [ ] 同步Actions
  - [ ] 异步Thunks：
    - [ ] `loginByPhone`
    - [ ] `logout`
    - [ ] `refreshToken`
    - [ ] `getCaptcha`
    - [ ] `sendSmsCode`

- [ ] `src/store/index.js` - 扩展Store
  - [ ] 添加authReducer

### 第四阶段：组件层
- [ ] `src/components/auth/LoginForm.js` - 登录表单
  - [ ] 表单UI（Ant Design）
  - [ ] 表单验证
  - [ ] 错误显示
  - [ ] 加载状态

- [ ] `src/components/auth/Captcha.js` - 验证码组件
  - [ ] 验证码显示
  - [ ] 刷新功能

- [ ] `src/components/layout/AuthGuard.js` - 路由保护组件
  - [ ] 认证检查
  - [ ] 重定向逻辑

### 第五阶段：页面层
- [ ] `src/app/zh/login/page.js` - 登录页面
  - [ ] 使用LoginForm组件
  - [ ] 处理登录重定向

### 第六阶段：集成
- [ ] `src/components/layout/Navbar.js` - 添加用户信息显示
  - [ ] 显示用户信息
  - [ ] 登出功能

- [ ] 保护需要登录的页面
  - [ ] `/zh/agent` 页面
  - [ ] `/project` 页面
  - [ ] 其他需要保护的页面

### 第七阶段：优化（可选）
- [ ] `src/middleware.js` - Next.js中间件（如果使用Cookie）
- [ ] 多标签页同步
- [ ] 错误处理优化
- [ ] 加载状态优化

---

## ✅ 测试检查点

### 功能测试
- [ ] 手机号验证码登录
- [ ] 图形验证码获取和验证
- [ ] 短信验证码发送
- [ ] Token自动刷新
- [ ] 登出功能
- [ ] 路由保护
- [ ] 登录重定向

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

## 🎯 实现顺序建议

### 推荐实现顺序
1. **第一步**：创建Token工具函数（`src/utils/token.js`）
2. **第二步**：创建认证API（`src/api/auth.js`）
3. **第三步**：创建Auth Slice（`src/store/slices/authSlice.js`）
4. **第四步**：扩展Redux Store（`src/store/index.js`）
5. **第五步**：改造Axios拦截器（`src/utils/request.js`）
6. **第六步**：创建登录表单组件（`src/components/auth/LoginForm.js`）
7. **第七步**：创建验证码组件（`src/components/auth/Captcha.js`）
8. **第八步**：创建登录页面（`src/app/zh/login/page.js`）
9. **第九步**：创建路由保护组件（`src/components/layout/AuthGuard.js`）
10. **第十步**：集成到现有页面（Navbar、保护路由）

### 测试顺序
1. 先测试Token工具函数
2. 测试API调用（使用Postman或浏览器控制台）
3. 测试Redux状态管理
4. 测试登录流程
5. 测试路由保护
6. 测试完整流程

---

## ⚠️ 注意事项

### 1. 后端API接口确认
在开始实现前，需要确认后端API的：
- 接口路径（如：`/auth/login/phone`）
- 请求参数格式
- 响应数据格式
- 错误响应格式

### 2. Token存储方式
- 当前方案使用localStorage
- 如果需要在中间件中做路由保护，需要同时使用Cookie
- 或者只在客户端做路由保护（推荐）

### 3. 错误处理
- 统一使用`showMessage()`显示错误（已有工具函数）
- 在拦截器中处理401错误
- 在组件中处理业务错误

### 4. 路由路径
- 项目使用中文路由（`/zh/`）
- 登录页路径：`/zh/login`
- 需要根据实际情况调整

### 5. 类型定义
- 项目主要使用JavaScript
- 如果后续迁移到TypeScript，需要添加类型定义
- 当前可以添加JSDoc注释提高可维护性

---

## 📚 参考资源

1. **Redux Toolkit文档**: https://redux-toolkit.js.org/
2. **Next.js文档**: https://nextjs.org/docs
3. **Ant Design文档**: https://ant.design/docs/react/introduce-cn
4. **Axios文档**: https://axios-http.com/docs/intro

---

## 🎓 总结

本方案基于项目现状，提供了完整的双Token登录实现指南：

1. **完整的文件结构**：基于现有项目结构设计
2. **详细的实现步骤**：每个文件的具体实现要求
3. **代码示例**：关键代码结构参考
4. **集成方案**：与现有代码的集成方式
5. **实现清单**：确保不遗漏任何功能
6. **测试检查点**：验证实现正确性

按照此方案实现，可以构建一个完整、安全、用户友好的认证系统。所有代码都可以直接实现，并与现有项目无缝集成。

