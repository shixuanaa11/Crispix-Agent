import request from "@/utils/request";

/**
 * 获取图形验证码
 * @returns {Promise<{captchaId: string, imageBase64: string}>}
 */
export const getCaptcha = async () => {
  const response = await request.get('/auth/captcha');
  // 直接返回完整响应对象，让业务层处理成功/失败逻辑
  return response;
};

/**
 * 发送短信验证码
 * @param {string} phone - 手机号
 * @param {string} captchaId - 图形验证码ID
 * @param {string} captchaCode - 图形验证码
 * @returns {Promise<any>}
 */
export const sendSmsCode = async (phone, captchaId, captchaCode) => {
  const response = await request.post('/auth/sms/send', {
    phone,
    captchaId,
    captchaCode,
  });
  // 直接返回完整响应对象，让业务层处理成功/失败逻辑
  return response;
};

/**
 * 手机号验证码登录
 * @param {string} phone - 手机号
 * @param {string} code - 短信验证码
 * @returns {Promise<any>}
 */
export const loginByPhone = async (phone, code) => {
  const response = await request.post('/auth/login/phone', {
    phone,
    code,
  });
  // 直接返回完整响应对象，让业务层处理成功/失败逻辑
  return response;
};

/**
 * 手机号密码登录（可选）
 * @param {string} phone - 手机号
 * @param {string} password - 密码
 * @param {string} captchaId - 图形验证码ID
 * @param {string} captchaCode - 图形验证码
 * @returns {Promise<any>}
 */
export const loginByPassword = async (phone, password, captchaId, captchaCode) => {
  const response = await request.post('/auth/login/password', {
    phone,
    password,
    captchaId,
    captchaCode,
  });
  // 直接返回完整响应对象，让业务层处理成功/失败逻辑
  return response;
};

/**
 * 用户注册（可选）
 * @param {string} phone - 手机号
 * @param {string} password - 密码
 * @param {string} captchaId - 图形验证码ID
 * @param {string} captchaCode - 图形验证码
 * @returns {Promise<any>}
 */
export const register = async (phone, password, captchaId, captchaCode) => {
  const response = await request.post('/auth/register', {
    phone,
    password,
    captchaId,
    captchaCode,
  });
  // 直接返回完整响应对象，让业务层处理成功/失败逻辑
  return response;
};

/**
 * 刷新Token
 * @param {string} refreshToken - Refresh Token
 * @returns {Promise<{accessToken: string, refreshToken: string}>}
 */
export const refreshToken = async (refreshToken) => {
  const response = await request.post('/auth/token/refresh', {
    refreshToken,
  });
  // 直接返回完整响应对象，让业务层处理成功/失败逻辑
  return response;
};

/**
 * 登出
 * @returns {Promise<any>}
 */
export const logout = async () => {
  const response = await request.post('/auth/logout');
  return response;
};

/**
 * 邀请码使用
 * @param {string} code - 邀请码
 * @returns {Promise<any>}
 */
export const activateInviteCode = async (code) => {
  const response = await request.post('/invite-code/activate', { code });
  return response.data;
};

