import axios from 'axios';
import { showMessage } from './utils';
import { getRefreshToken, setTokens, clearTokens } from './token';
import { IS_AUTH_ENABLED, getAuthHeaders } from '@/config/auth';

// 优先读取环境变量，本地开发默认 http://localhost:8080
const API_BASE_URL =
  process.env.NEXT_PUBLIC_API_BASE_URL || 'http://localhost:8080';

// 创建axios实例
const request = axios.create({
  baseURL: API_BASE_URL,
  timeout: 10000,
  headers: {'Content-Type': 'application/json',},
});

// Token刷新锁机制
let isRefreshing = false;
let failedQueue = [];

// 请求拦截器
request.interceptors.request.use(
  (config) => {
    // 统一按版本模式注入认证头（商业版附带 Bearer Token，开源版免鉴权）
    const authHeaders = getAuthHeaders();
    if (authHeaders.Authorization) {
      config.headers.Authorization = authHeaders.Authorization;
    }
    return config;
  },
  (error) => {
    console.error('请求错误:', error);
    return Promise.reject(error);
  }
);

/**
 * 提取错误消息
 * 优先使用 description，如果没有则使用 message
 * @param {Object} errorData - 错误数据对象
 * @param {string} defaultMessage - 默认错误消息
 * @returns {string} 错误消息
 */
const getErrorMessage = (errorData, defaultMessage = '操作失败') => {
  if (!errorData) {
    return defaultMessage;
  }
  // 优先使用 description，如果没有则使用 message，都没有则使用默认消息
  return errorData.description ? errorData.description : (errorData.message ? errorData.message : defaultMessage);
};

// 响应拦截器
request.interceptors.response.use(
  (response) => {
    // 检查响应中的 code，如果不等于 0，说明是业务错误
    if (response.data && response.data.code !== undefined && response.data.code !== 0) {
      // 业务错误，抛出错误以便在 catch 中处理
      const error = new Error(getErrorMessage(response.data, '操作失败'));
      error.response = {
        status: 200, // HTTP 状态码是 200，但业务逻辑错误
        data: response.data,
      };
      return Promise.reject(error);
    }
    // 返回完整的响应对象，让业务层处理
    return response.data;
  },
  async (error) => {
    const originalRequest = error.config;
    const message = showMessage();

    // 401错误且未重试过（仅商业版执行 Token 刷新与登录过期弹窗）
    if (
      IS_AUTH_ENABLED &&
      error.response?.status === 401 &&
      !originalRequest._retry
    ) {
      if (isRefreshing) {
        // 正在刷新，加入等待队列
        return new Promise((resolve, reject) => {
          failedQueue.push({ resolve, reject });
        }).then(() => {
          return request(originalRequest);
        }).catch((err) => {
          return Promise.reject(err);
        });
      }

      originalRequest._retry = true;
      isRefreshing = true;

      try {
        const refreshTokenValue = getRefreshToken();
        if (!refreshTokenValue) {
          throw new Error('No refresh token');
        }

        // 使用临时axios实例调用刷新接口，避免循环
        const refreshResponse = await axios.post(
          `${API_BASE_URL}/auth/token/refresh`,
          { refreshToken: refreshTokenValue },
          {
            headers: { 'Content-Type': 'application/json' },
          }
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

        // 显示错误提示
        message?.error('登录已过期，请重新登录');

        // 触发登录弹窗（通过自定义事件）
        if (typeof window !== 'undefined') {
          window.dispatchEvent(new CustomEvent('auth:expired'));
        }

        return Promise.reject(refreshError);
      } finally {
        isRefreshing = false;
      }
    }

    // 其他错误处理
    if (error.response) {
      const { status, data: resData } = error.response;

      // 如果是业务错误（status 200 但 code !== 0），使用 description/message
      if (status === 200 && resData && resData.code !== undefined && resData.code !== 0) {
        message?.error(getErrorMessage(resData, '操作失败'));
      } else {
        // HTTP 状态码错误
      switch (status) {
        case 401:
          // 401错误已在上面处理，这里不需要再处理
          break;
        case 403:
            message?.error(getErrorMessage(resData, '没有权限访问'));
          break;
        case 404:
            message?.error(getErrorMessage(resData, '请求的资源不存在'));
          break;
        case 500:
            message?.error(getErrorMessage(resData, '服务器内部错误'));
          break;
        default:
            message?.error(getErrorMessage(resData, `请求失败，状态码: ${status}`));
        }
      }
    } else if (error.request) {
      message?.error(error.message || '网络错误，请检查网络连接');
    } else {
      message?.error('请求配置错误');
    }

    return Promise.reject(error);
  }
);

export default request;