# 双Token登录机制说明

## 📊 架构图

```mermaid
graph TB
    subgraph "客户端"
        Client[客户端应用]
    end
    
    subgraph "认证服务"
        Login[登录接口<br/>/auth/login/phone<br/>/auth/login/password]
        Refresh[刷新Token接口<br/>/auth/token/refresh]
        Logout[登出接口<br/>/auth/logout]
    end
    
    subgraph "JWT工具类"
        GenAT[生成Access Token<br/>JWT格式<br/>24小时过期]
        GenRT[生成Refresh Token<br/>UUID格式<br/>7天过期]
        Validate[验证Token]
        Blacklist[Token黑名单]
    end
    
    subgraph "Redis存储"
        RTStore[(Refresh Token存储<br/>refresh_token:xxx)]
        BlackStore[(Token黑名单<br/>token_blacklist:xxx)]
    end
    
    subgraph "业务接口"
        API[需要认证的接口<br/>Authorization: Bearer {accessToken}]
        AuthInterceptor[认证拦截器<br/>验证Access Token]
    end
    
    Client -->|1. 登录请求| Login
    Login --> GenAT
    Login --> GenRT
    GenAT -->|返回Access Token| Client
    GenRT -->|存储到Redis| RTStore
    GenRT -->|返回Refresh Token| Client
    
    Client -->|2. 使用Access Token| API
    API --> AuthInterceptor
    AuthInterceptor --> Validate
    Validate -->|检查黑名单| BlackStore
    Validate -->|验证通过| API
    
    Client -->|3. Access Token过期| Refresh
    Refresh -->|验证Refresh Token| RTStore
    RTStore -->|删除旧Token| RTStore
    Refresh --> GenAT
    Refresh --> GenRT
    GenAT -->|返回新Access Token| Client
    GenRT -->|返回新Refresh Token| Client
    
    Client -->|4. 登出| Logout
    Logout --> Blacklist
    Blacklist -->|加入黑名单| BlackStore
```

## 🔄 完整流程图

```mermaid
sequenceDiagram
    participant Client as 客户端
    participant Auth as 认证服务
    participant JWT as JWT工具
    participant Redis as Redis
    participant API as 业务接口
    
    Note over Client,API: 1. 登录流程
    Client->>Auth: POST /auth/login/phone<br/>{phone, code}
    Auth->>JWT: generateTokenPair(userId, loginType, role)
    JWT->>JWT: 生成Access Token<br/>(JWT格式, 24小时)
    JWT->>JWT: 生成Refresh Token<br/>(UUID格式)
    JWT->>Redis: 存储Refresh Token<br/>refresh_token:{token} = userId<br/>TTL: 7天
    JWT-->>Auth: TokenPair(accessToken, refreshToken)
    Auth-->>Client: 返回Token对
    
    Note over Client,API: 2. 使用Access Token访问接口
    Client->>API: GET /api/xxx<br/>Authorization: Bearer {accessToken}
    API->>JWT: validateToken(accessToken)
    JWT->>Redis: 检查黑名单<br/>token_blacklist:{jti}
    Redis-->>JWT: 不在黑名单
    JWT->>JWT: 验证Token签名和过期时间
    JWT-->>API: 验证通过
    API-->>Client: 返回数据
    
    Note over Client,API: 3. Access Token过期，刷新Token
    Client->>API: GET /api/xxx<br/>Authorization: Bearer {accessToken}
    API->>JWT: validateToken(accessToken)
    JWT-->>API: Token已过期
    API-->>Client: 401 Unauthorized
    
    Client->>Auth: POST /auth/token/refresh<br/>{refreshToken}
    Auth->>JWT: refreshTokenAndGetUserId(refreshToken)
    JWT->>Redis: 获取refresh_token:{token}
    Redis-->>JWT: 返回userId
    JWT->>Redis: 删除旧Refresh Token<br/>(单次使用)
    JWT->>JWT: 生成新的Token对
    JWT->>Redis: 存储新Refresh Token
    JWT-->>Auth: 新Token对
    Auth-->>Client: 返回新Token对
    
    Note over Client,API: 4. 登出流程
    Client->>Auth: POST /auth/logout<br/>Authorization: Bearer {accessToken}
    Auth->>JWT: blacklistToken(accessToken)
    JWT->>JWT: 解析Token获取jti和过期时间
    JWT->>Redis: 加入黑名单<br/>token_blacklist:{jti} = "1"<br/>TTL: 剩余过期时间
    Auth-->>Client: 登出成功
```

## 🔑 Token 结构说明

### Access Token (JWT格式)

**存储位置：** 客户端（内存/本地存储）

**格式：** JWT (JSON Web Token)

**内容：**
```json
{
  "userId": "abc123def456",
  "loginType": "phone",
  "role": 0,
  "type": "access",
  "iat": 1234567890,
  "exp": 1234654290
}
```

**特点：**
- ✅ 包含用户信息（userId, role）
- ✅ 无状态，服务端无需存储
- ✅ 有效期：**24小时**
- ✅ 每次请求都需要携带
- ✅ 过期后需要刷新

**使用方式：**
```
Authorization: Bearer {accessToken}
```

---

### Refresh Token (UUID格式)

**存储位置：** Redis

**格式：** UUID字符串（如：`f7e8d9c0b1a2b3c4d5e6f7a8b9c0d1e2`）

**Redis存储：**
```
Key: refresh_token:{refreshToken}
Value: userId
TTL: 7天
```

**特点：**
- ✅ 不包含敏感信息
- ✅ 存储在Redis中，可撤销
- ✅ 有效期：**7天**
- ✅ 单次使用（刷新后自动删除）
- ✅ 用于获取新的Access Token

**使用方式：**
```json
POST /auth/token/refresh
{
  "refreshToken": "f7e8d9c0b1a2b3c4d5e6f7a8b9c0d1e2"
}
```

---

## 🔐 安全机制

### 1. Token黑名单

**用途：** 登出时使Access Token立即失效

**实现：**
```java
// 登出时将Token加入黑名单
token_blacklist:{jti} = "1"
TTL = Access Token剩余过期时间
```

**验证流程：**
1. 验证Token签名和过期时间
2. 检查Token是否在黑名单中
3. 如果不在黑名单，允许访问

---

### 2. Refresh Token单次使用

**机制：** 每次使用Refresh Token刷新后，旧的Token会被删除

**好处：**
- 防止Token被盗用后重复使用
- 如果Token泄露，只能使用一次

**流程：**
```
1. 客户端使用Refresh Token请求刷新
2. 服务端验证Token并从Redis获取userId
3. 立即删除旧的Refresh Token
4. 生成新的Token对返回
```

---

### 3. Token过期策略

| Token类型 | 过期时间 | 过期后处理 |
|----------|---------|-----------|
| Access Token | 24小时 | 使用Refresh Token刷新 |
| Refresh Token | 7天 | 需要重新登录 |

---

## 📱 客户端使用示例

### 1. 登录并保存Token

```javascript
// 登录
const response = await fetch('/auth/login/password', {
  method: 'POST',
  headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({
    phone: '13800138000',
    password: '123456',
    captchaId: 'xxx',
    captchaCode: 'abcd'
  })
});

const { accessToken, refreshToken } = await response.json();

// 保存Token
localStorage.setItem('accessToken', accessToken);
localStorage.setItem('refreshToken', refreshToken);
```

### 2. 使用Access Token请求接口

```javascript
// 请求业务接口
const response = await fetch('/api/some-endpoint', {
  headers: {
    'Authorization': `Bearer ${localStorage.getItem('accessToken')}`
  }
});

// 如果返回401，说明Token过期
if (response.status === 401) {
  await refreshToken();
  // 重新请求
}
```

### 3. 刷新Token

```javascript
async function refreshToken() {
  const refreshToken = localStorage.getItem('refreshToken');
  
  const response = await fetch('/auth/token/refresh', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ refreshToken })
  });
  
  if (response.ok) {
    const { accessToken, refreshToken: newRefreshToken } = await response.json();
    localStorage.setItem('accessToken', accessToken);
    localStorage.setItem('refreshToken', newRefreshToken);
  } else {
    // Refresh Token也过期了，需要重新登录
    window.location.href = '/login';
  }
}
```

### 4. 登出

```javascript
async function logout() {
  const accessToken = localStorage.getItem('accessToken');
  
  await fetch('/auth/logout', {
    method: 'POST',
    headers: {
      'Authorization': `Bearer ${accessToken}`
    }
  });
  
  // 清除本地Token
  localStorage.removeItem('accessToken');
  localStorage.removeItem('refreshToken');
}
```

---

## 🔍 状态图

```mermaid
stateDiagram-v2
    [*] --> 未登录
    
    未登录 --> 已登录: 登录成功<br/>获取Token对
    
    已登录 --> 使用中: 使用Access Token<br/>访问接口
    
    使用中 --> 使用中: Token有效<br/>正常访问
    
    使用中 --> Token过期: Access Token过期<br/>返回401
    
    Token过期 --> 刷新中: 使用Refresh Token<br/>刷新
    
    刷新中 --> 已登录: 刷新成功<br/>获取新Token对
    
    刷新中 --> 未登录: Refresh Token过期<br/>需要重新登录
    
    已登录 --> 已登出: 主动登出<br/>Token加入黑名单
    
    已登出 --> 未登录: 清除本地Token
```

---

## 📊 Redis数据结构

### Refresh Token存储

```
Key: refresh_token:{refreshToken}
Value: userId
TTL: 604800000毫秒 (7天)
```

**示例：**
```
refresh_token:f7e8d9c0b1a2b3c4d5e6f7a8b9c0d1e2 = "abc123def456"
```

### Token黑名单

```
Key: token_blacklist:{jti}
Value: "1"
TTL: Access Token剩余过期时间
```

**示例：**
```
token_blacklist:jti123456 = "1"
TTL: 剩余23小时
```

---

## ⚡ 性能优化

### 1. Access Token无状态验证

- ✅ 不需要查询数据库
- ✅ 不需要查询Redis（除非在黑名单中）
- ✅ 验证速度快

### 2. Refresh Token集中管理

- ✅ 存储在Redis，可快速撤销
- ✅ 支持分布式部署
- ✅ 单次使用机制提高安全性

### 3. 黑名单优化

- ✅ 只存储已登出的Token
- ✅ 自动过期，无需手动清理
- ✅ 使用Token的jti作为Key，节省空间

---

## 🛡️ 安全建议

1. **HTTPS传输**：生产环境必须使用HTTPS
2. **Token存储**：客户端使用HttpOnly Cookie或安全的本地存储
3. **定期刷新**：客户端可以在Token快过期时主动刷新
4. **异常处理**：Refresh Token过期时引导用户重新登录
5. **监控告警**：监控异常Token使用情况

---

## 📝 总结

### 双Token机制的优势

1. **安全性高**：Access Token短期有效，Refresh Token可撤销
2. **性能好**：Access Token无状态验证，速度快
3. **用户体验好**：自动刷新，无需频繁登录
4. **灵活性强**：支持单点登录、登出、Token撤销

### 关键点

- Access Token：短期有效，用于日常请求
- Refresh Token：长期有效，用于刷新Access Token
- 黑名单机制：支持立即撤销Token
- 单次使用：Refresh Token使用后自动删除

