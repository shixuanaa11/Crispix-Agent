// 消息类型常量
export const MESSAGE_TYPE = {
  USER: 'user',
  ASSISTANT: 'assistant',
  SYSTEM: 'system'
};

// API 端点常量
export const API_ENDPOINTS = {
  CHAT: '/api/chat',
  UPLOAD: '/api/upload',
  SESSIONS: '/api/sessions'
};

// 本地存储键名常量
export const STORAGE_KEYS = {
  SESSION_ID: 'crispix_session_id',
  USER_PREFERENCES: 'crispix_user_preferences',
  CHAT_HISTORY: 'crispix_chat_history'
};

// 文件类型常量
export const FILE_TYPES = {
  IMAGE: ['jpg', 'jpeg', 'png', 'gif', 'webp', 'svg'],
  DOCUMENT: ['pdf', 'doc', 'docx', 'txt', 'md'],
  AUDIO: ['mp3', 'wav', 'ogg', 'aac'],
  VIDEO: ['mp4', 'avi', 'mov', 'wmv']
};

// 主题常量
export const THEMES = {
  LIGHT: 'light',
  DARK: 'dark',
  AUTO: 'auto'
};

// 状态常量
export const STATUS = {
  IDLE: 'idle',
  LOADING: 'loading',
  SUCCESS: 'success',
  ERROR: 'error'
};

// 默认配置
export const DEFAULT_CONFIG = {
  MAX_FILE_SIZE: 10 * 1024 * 1024, // 10MB
  MAX_MESSAGE_LENGTH: 4000,
  TYPING_DELAY: 50,
  AUTO_SAVE_INTERVAL: 30000 // 30秒
};

// 错误消息
export const ERROR_MESSAGES = {
  NETWORK_ERROR: '网络连接错误，请检查网络设置',
  FILE_TOO_LARGE: '文件大小超出限制',
  INVALID_FILE_TYPE: '不支持的文件类型',
  SESSION_EXPIRED: '会话已过期，请刷新页面',
  UNKNOWN_ERROR: '发生未知错误，请稍后重试'
};

// 成功消息
export const SUCCESS_MESSAGES = {
  FILE_UPLOADED: '文件上传成功',
  MESSAGE_SENT: '消息发送成功',
  SESSION_SAVED: '会话保存成功'
};