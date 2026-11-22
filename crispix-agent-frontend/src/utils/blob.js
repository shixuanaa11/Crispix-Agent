/**
 * Blob URL 工具类
 * 用于管理文件预览的 Blob URL 创建、清理等操作
 * 防止内存泄漏，统一管理 Blob URL 生命周期
 */

/**
 * 创建 Blob URL
 * @param {File|Blob} file - 文件对象
 * @returns {string} Blob URL
 */
export const createBlobURL = (file) => {
  if (!file) {
    return null;
  }
  
  try {
    return URL.createObjectURL(file);
  } catch (error) {
    console.error('创建 Blob URL 失败:', error);
    return null;
  }
};

/**
 * 检查字符串是否为 Blob URL
 * @param {string} url - 待检查的 URL
 * @returns {boolean} 是否为 Blob URL
 */
export const isBlobURL = (url) => {
  if (!url || typeof url !== 'string') {
    return false;
  }
  return url.startsWith('blob:');
};

/**
 * 清理单个 Blob URL
 * @param {string} url - Blob URL
 */
export const revokeBlobURL = (url) => {
  if (isBlobURL(url)) {
    try {
      URL.revokeObjectURL(url);
    } catch (error) {
      console.error('清理 Blob URL 失败:', error);
    }
  }
};

/**
 * 清理文件对象中的 Blob URL
 * 支持清理 url 和 thumbUrl 属性
 * @param {Object} file - 文件对象
 */
export const revokeFileBlobURLs = (file) => {
  if (!file) {
    return;
  }
  
  if (file.url) {
    revokeBlobURL(file.url);
  }
  
  if (file.thumbUrl) {
    revokeBlobURL(file.thumbUrl);
  }
};

/**
 * 批量清理 Blob URL
 * @param {string[]} urls - Blob URL 数组
 */
export const revokeBlobURLs = (urls) => {
  if (!Array.isArray(urls)) {
    return;
  }
  
  urls.forEach(url => {
    revokeBlobURL(url);
  });
};

/**
 * 批量清理文件对象数组中的 Blob URL
 * @param {Object[]} files - 文件对象数组
 */
export const revokeFilesBlobURLs = (files) => {
  if (!Array.isArray(files)) {
    return;
  }
  
  files.forEach(file => {
    revokeFileBlobURLs(file);
  });
};

/**
 * 为文件对象创建预览 URL
 * 如果文件已有 originFileObj，则创建 Blob URL
 * @param {Object} file - 文件对象（Ant Design Upload 格式）
 * @returns {Object} 更新后的文件对象，包含 url 和 thumbUrl
 */
export const createFilePreviewURL = (file) => {
  if (!file) {
    return file;
  }
  
  // 如果已有 thumbUrl 或 url，直接返回
  if (file.thumbUrl || file.url) {
    return {
      ...file,
      url: file.url || file.thumbUrl,
      thumbUrl: file.thumbUrl || file.url,
    };
  }
  
  // 如果有 originFileObj，创建 Blob URL
  if (file.originFileObj) {
    const blobURL = createBlobURL(file.originFileObj);
    if (blobURL) {
      return {
        ...file,
        url: blobURL,
        thumbUrl: blobURL,
      };
    }
  }
  
  return file;
};

/**
 * 为文件列表创建预览 URL
 * @param {Object[]} fileList - 文件对象数组
 * @returns {Object[]} 更新后的文件对象数组
 */
export const createFileListPreviewURLs = (fileList) => {
  if (!Array.isArray(fileList)) {
    return [];
  }
  
  return fileList.map(file => createFilePreviewURL(file));
};

/**
 * 清理文件列表中的 Blob URL
 * @param {Object[]} fileList - 文件对象数组
 */
export const revokeFileListBlobURLs = (fileList) => {
  revokeFilesBlobURLs(fileList);
};

/**
 * Blob URL 管理器类
 * 用于统一管理多个 Blob URL 的生命周期
 */
export class BlobURLManager {
  constructor() {
    this.urls = new Set();
  }
  
  /**
   * 创建并注册 Blob URL
   * @param {File|Blob} file - 文件对象
   * @returns {string} Blob URL
   */
  create(file) {
    const url = createBlobURL(file);
    if (url) {
      this.urls.add(url);
    }
    return url;
  }
  
  /**
   * 注册已存在的 Blob URL
   * @param {string} url - Blob URL
   */
  register(url) {
    if (isBlobURL(url)) {
      this.urls.add(url);
    }
  }
  
  /**
   * 清理单个 Blob URL
   * @param {string} url - Blob URL
   */
  revoke(url) {
    if (this.urls.has(url)) {
      revokeBlobURL(url);
      this.urls.delete(url);
    }
  }
  
  /**
   * 清理所有注册的 Blob URL
   */
  revokeAll() {
    this.urls.forEach(url => {
      revokeBlobURL(url);
    });
    this.urls.clear();
  }
  
  /**
   * 获取所有注册的 Blob URL
   * @returns {string[]} Blob URL 数组
   */
  getAll() {
    return Array.from(this.urls);
  }
  
  /**
   * 清理管理器（析构函数）
   */
  destroy() {
    this.revokeAll();
  }
}

