import { getAccessToken } from '@/utils/token';

/**
 * 统一鉴权与版本模式配置（单一真源）
 *
 * - opensource：开源版，免登录、REST/SSE 统一不附带 Token、跳过 403/登录弹窗、隐藏商业版账号/邀请码入口
 * - commercial：商业版，启用完整手机号/短信登录、JWT 刷新、路由守卫与会员体系（默认）
 *
 * 通过环境变量 NEXT_PUBLIC_AUTH_MODE=opensource | commercial 控制
 * （同时兼容旧环境变量 NEXT_PUBLIC_DEMO_MODE=true）
 */
const resolveAuthMode = () => {
  const mode = process.env.NEXT_PUBLIC_AUTH_MODE?.toLowerCase();
  if (mode === 'opensource' || mode === 'commercial') {
    return mode;
  }
  if (process.env.NEXT_PUBLIC_DEMO_MODE === 'true') {
    return 'opensource';
  }
  return 'commercial';
};

export const AUTH_MODE = resolveAuthMode();
export const IS_OPENSOURCE = AUTH_MODE === 'opensource';
export const IS_AUTH_ENABLED = !IS_OPENSOURCE;

export const OPENSOURCE_USER = {
  userId: 'demo-user',
  phone: '',
  nickname: '开源版用户',
  role: 0,
  roleName: 'OpenSource',
  isAdmin: false,
  memberLevel: 1,
  memberLevelName: '开源版',
  isMember: true,
  isVip: false,
};

/**
 * 统一生成 REST 与 SSE 的认证请求头
 * 商业版：若本地存在 Access Token 则附加 Authorization: Bearer <token>
 * 开源版：不附带任何认证头，避免残留过期 Token 干扰
 */
export const getAuthHeaders = () => {
  if (!IS_AUTH_ENABLED) {
    return {};
  }
  const token = getAccessToken();
  return token ? { Authorization: `Bearer ${token}` } : {};
};
