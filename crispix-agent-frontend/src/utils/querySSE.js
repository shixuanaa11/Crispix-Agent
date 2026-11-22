import { fetchEventSource } from '@microsoft/fetch-event-source';
import { getAccessToken } from './token';

// const customHost = process.env.SERVICE_BASE_URL || '';
// 创建 Axios 实例
// 区分开发和生产环境

const DEV_BASE_URL = 'http://localhost:8080';
const PROD_BASE_URL = "https://api.crispix.fun";
const DEFAULT_SSE_URL = `${DEV_BASE_URL}/web/api/v1/gpt/queryAgentStreamIncr`;

/**
 * 创建服务器发送事件（SSE）连接
 * @param config SSE 配置
 *   - body: 请求体
 *   - handleMessage: 收到消息的回调
 *   - handleError: 错误回调
 *   - handleClose: 连接关闭回调（正常结束或中止都会调用）
 *   - signal: 可选，AbortSignal，用于主动停止 SSE（如页面卸载时取消）
 * @returns {{ abort: () => void }} 返回 abort 方法，用于主动停止当前 SSE
 */
const querySSE = (config) => {
  const { body = null, handleMessage, handleError, handleClose, signal: externalSignal } = config;

  const controller = new AbortController();
  const signal = externalSignal ?? controller.signal;

  // 动态构建请求头，包含认证信息
  const token = getAccessToken();
  const headers = {
    'Content-Type': 'application/json',
    'Cache-Control': 'no-cache',
    'Connection': 'keep-alive',
    'Accept': 'text/event-stream',
    // 如果存在 token，添加 Authorization 头
    ...(token && { 'Authorization': `Bearer ${token}` }),
  };

  fetchEventSource(DEFAULT_SSE_URL, {
    method: 'POST',
    credentials: 'include',
    headers,
    body: JSON.stringify(body),
    openWhenHidden: true,
    signal,
    onmessage(event) {
      if (event.data) {
        try {
          const parsedData = JSON.parse(event.data);
          handleMessage(parsedData);
        } catch (error) {
          console.error('Error parsing SSE message:', error);
          handleError(new Error('Failed to parse SSE message'));
        }
      }
    },
    onerror(error) {
      console.error('SSE error:', error);
      handleError(error);
    },
    onclose() {
      console.log('SSE connection closed');
      handleClose();
    }
  });

  return {
    abort: () => controller.abort(),
  };
};

export default querySSE;
