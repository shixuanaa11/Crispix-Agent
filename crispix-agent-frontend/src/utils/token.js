/**
 * Token工具函数
 * 用于管理Access Token和Refresh Token的存储和获取
 */

const ACCESS_TOKEN_KEY = 'crispix_access_token';
const REFRESH_TOKEN_KEY = 'crispix_refresh_token';

/**
 * 获取Access Token
 * @returns {string|null}
 */
export const getAccessToken = () => {
  if (typeof window === 'undefined') {
    return null;
  }
  try {
    return localStorage.getItem(ACCESS_TOKEN_KEY);
  } catch (error) {
    console.error('获取Access Token失败:', error);
    return null;
  }
};

/**
 * 获取Refresh Token
 * @returns {string|null}
 */
export const getRefreshToken = () => {
  if (typeof window === 'undefined') {
    return null;
  }
  try {
    return localStorage.getItem(REFRESH_TOKEN_KEY);
  } catch (error) {
    console.error('获取Refresh Token失败:', error);
    return null;
  }
};

/**
 * 设置Token
 * @param {string} accessToken - Access Token
 * @param {string} refreshToken - Refresh Token
 */
export const setTokens = (accessToken, refreshToken) => {
  if (typeof window === 'undefined') {
    return;
  }
  try {
    localStorage.setItem(ACCESS_TOKEN_KEY, accessToken);
    localStorage.setItem(REFRESH_TOKEN_KEY, refreshToken);
  } catch (error) {
    console.error('设置Token失败:', error);
  }
};

/**
 * 清除Token
 */
export const clearTokens = () => {
  if (typeof window === 'undefined') {
    return;
  }
  try {
    localStorage.removeItem(ACCESS_TOKEN_KEY);
    localStorage.removeItem(REFRESH_TOKEN_KEY);
  } catch (error) {
    console.error('清除Token失败:', error);
  }
};

/**
 * 检查是否有Token
 * @returns {boolean}
 */
export const hasTokens = () => {
  const accessToken = getAccessToken();
  const refreshToken = getRefreshToken();
  return !!(accessToken && refreshToken);
};

