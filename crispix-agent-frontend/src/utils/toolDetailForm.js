/**
 * 工具详情表单：按新后端格式解析 inputParams / outputResult
 *
 * inputParams 单文件：{ file: { fileId, url } }（后端键 file，值平铺）
 * inputParams 多文件：{ files: [{ fileId, url }, ...] }
 * outputResult：{ files: [{ fileId, url, name?, ... }], fileCount? }
 *
 * 表单单图字段 key 一般为 fileId，后端键为 file，此处默认做映射，无需每页配置 paramKey。
 */

const DEFAULT_PARAM_KEY_MAP = { file: 'fileId' };

export function matchInputParamsToForm(formConfig, inputParams, paramKeyMap = {}) {
  const formValues = {};
  const fileId = {};
  const fileIds = {};
  const fileIdPreview = {};
  const fileIdsPreview = {};

  if (!formConfig?.length || !inputParams || typeof inputParams !== 'object') {
    return { formValues, fileId, fileIds, fileIdPreview, fileIdsPreview };
  }

  const mergedMap = { ...DEFAULT_PARAM_KEY_MAP, ...paramKeyMap };
  const toFormKey = (key) => mergedMap[key] ?? key;

  for (const [key, value] of Object.entries(inputParams)) {
    const formKey = toFormKey(key);
    const field = formConfig.find((f) => f.key === formKey);
    const type = field?.type;

    if (type === 'single_file') {
      // 支持平铺 { fileId, url } 或嵌套 value.file
      const file = value && typeof value === 'object' && 'fileId' in value
        ? value
        : value?.file;
      if (file?.fileId) {
        fileId[formKey] = file.fileId;
        fileIdPreview[formKey] = { fileId: file.fileId, url: file.url || '' };
      }
      continue;
    }

    if (type === 'multi_file') {
      const files = value?.files;
      if (Array.isArray(files) && files.length > 0) {
        fileIds[formKey] = files.map((f) => f.fileId).filter(Boolean);
        fileIdsPreview[formKey] = files.map((f) => ({ fileId: f.fileId, url: f.url || '' }));
      }
      continue;
    }

    if (field && value !== undefined && value !== null) {
      formValues[formKey] = value;
    }
  }

  return { formValues, fileId, fileIds, fileIdPreview, fileIdsPreview };
}

/**
 * 将 outputResult（新格式 { files: [...] }）转为 ToolResult 所需格式
 */
export function outputResultToToolResult(outputResult, description = '') {
  const files = outputResult?.files;
  if (!Array.isArray(files) || files.length === 0) return null;

  const images = files
    .filter((f) => f?.url)
    .map((f, i) => ({
      name: f.name || `输出图片 ${i + 1}`,
      url: f.url,
      fileId: f.fileId,
      ...f,
    }));

  if (images.length === 0) return null;
  return { type: 'images', images, description: description || '处理完成' };
}
