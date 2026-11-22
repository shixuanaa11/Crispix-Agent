import request from "@/utils/request";
import { message } from "antd";

/**
 * 工具接口 API
 * 所有工具接口采用异步执行模式
 */

/**
 * 执行 Recraft Crisp Upscale（图像超分增强）
 * @param {Object} params - 请求参数
 * @param {string} params.fileId - 图片fileId（必填）
 * @returns {Promise<Object>} 返回任务信息 { taskId, toolId, status, message }
 */
export const executeRecraftCrispUpscale = async ({ fileId }) => {
  const response = await request.post("/tool/recraft-crisp-upscale", {
    fileId,
  });
  // request 返回的是整个 BaseResponse，直接返回 data 部分
  return response.data;
};

/**
 * 执行 Clarity Upscaler（超清实感）
 * @param {Object} params - 请求参数
 * @param {string} params.fileId - 图片fileId（必填）
 * @param {number} [params.scale] - 放大倍数（可选，默认2）
 * @returns {Promise<Object>} 返回任务信息 { taskId, toolId, status, message }
 */
export const executeClarityUpscaler = async ({ fileId, outputFormat }) => {
  const params = { fileId, outputFormat };
  const response = await request.post("/tool/clarity-upscaler", params);
  return response.data;
};

/**
 * 执行 SeedVR2（超清增强）
 * @param {Object} params - 请求参数
 * @param {string} params.fileId - 图片 fileId（必填）
 * @param {string} [params.resolution] - 目标分辨率：2k、4k、8k
 * @param {string} [params.outputFormat] - 输出格式：jpeg、webp、png
 * @returns {Promise<Object>} 返回任务信息 { taskId, toolId, status, message }
 */
export const executeSeedVr2 = async ({ fileId, resolution, outputFormat }) => {
  const body = { fileId };
  if (resolution !== undefined) body.resolution = resolution;
  if (outputFormat !== undefined) body.outputFormat = outputFormat;
  const response = await request.post("/tool/seedvr2", body);
  return response.data;
};

/**
 * 执行 Qwen Image Layered（图像分层）
 * @param {Object} params - 请求参数
 * @param {string} params.fileId - 图片fileId（必填）
 * @param {number} [params.numLayers] - 解析的图层数（可选）
 * @param {string} [params.description] - 描述（可选，默认"auto"）
 * @param {string} [params.outputFormat] - 输出格式（可选，如"webp"）
 * @param {number} [params.outputQuality] - 输出质量（可选，默认100）
 * @returns {Promise<Object>} 返回任务信息 { taskId, toolId, status, message }
 */
export const executeQwenImageLayered = async ({
  fileId,
  numLayers,
  description,
  outputFormat,
  outputQuality,
}) => {
  const params = { fileId };
  if (numLayers !== undefined) params.numLayers = numLayers;
  if (description !== undefined) params.description = description;
  if (outputFormat !== undefined) params.outputFormat = outputFormat;
  if (outputQuality !== undefined) params.outputQuality = outputQuality;

  const response = await request.post("/tool/qwen-image-layered", params);
  return response.data;
};

/**
 * 执行 Product Refinement（电商产品精修）
 * @param {Object} params - 请求参数
 * @param {string} params.fileId - 图片fileId（必填）
 * @param {string} [params.size] - 图像分辨率：可选 custom、2K（2048 像素）或 4K（4096 像素），若选择 "custom" 请以 "宽x高" 的像素格式提供具体尺寸（例如 "1920x1080"）
 * @param {string} [params.aspectRatio] - 长宽比：match_input_image（适配用户输入图片，默认）、1:1、4:3、3:4、16:9、9:16、3:2、2:3、21:9
 * @param {string} [params.extraDescription] - 额外描述：对识别的产品进行描述，以便于模型更好的识别
 * @returns {Promise<Object>} 返回任务信息 { taskId, toolId, status, message }
 */
export const executeProductRefinement = async ({
  fileId,
  size,
  aspectRatio,
  extraDescription,
}) => {
  const params = { fileId };
  if (size !== undefined) params.size = size;
  if (aspectRatio !== undefined) params.aspectRatio = aspectRatio;
  if (extraDescription !== undefined) params.extraDescription = extraDescription;

  const response = await request.post("/tool/product-refinement", params);
  return response.data;
};

/**
 * 执行 Character Setting Sheet（角色设定图）
 * @param {Object} params - 请求参数
 * @param {string} params.fileId - 参考图 fileId（必填）
 * @param {string} [params.extraDescription] - 额外描述，便于模型更好识别
 * @param {string} [params.aspectRatio] - 长宽比：match_input_image、1:1、4:3、3:4、16:9、9:16、3:2、2:3、21:9
 * @param {string} [params.outputFormat] - 输出格式（如 png、jpg、webp）
 * @returns {Promise<Object>} 返回任务信息 { taskId, toolId, status, message }
 */
export const executeCharacterSettingSheet = async ({
  fileId,
  extraDescription,
  aspectRatio,
  outputFormat,
}) => {
  const params = { fileId };
  if (extraDescription !== undefined) params.extraDescription = extraDescription;
  if (aspectRatio !== undefined) params.aspectRatio = aspectRatio;
  if (outputFormat !== undefined) params.outputFormat = outputFormat;

  const response = await request.post("/tool/character-setting-sheet", params);
  return response.data;
};

/**
 * 执行 Floating Island 3D Model（漂浮岛立体模型）
 * @param {Object} params - 请求参数
 * @param {string} params.location - 地点/岛屿形状描述（必填）
 * @param {string} [params.fileId] - 参考图 fileId（可选），无则按纯文生图
 * @param {string} [params.size] - 图像分辨率：2K 或 4K
 * @param {string} [params.aspectRatio] - 长宽比：match_input_image、1:1、4:3、3:4、16:9、9:16、3:2、2:3、21:9
 * @param {string} [params.extraDescription] - 额外描述，便于模型更好识别
 * @returns {Promise<Object>} 返回任务信息 { taskId, toolId, status, message }
 */
export const executeFloatingIsland3DModel = async ({
  location,
  fileId,
  size,
  aspectRatio,
  extraDescription,
}) => {
  const params = { location };
  if (fileId !== undefined) params.fileId = fileId;
  if (size !== undefined) params.size = size;
  if (aspectRatio !== undefined) params.aspectRatio = aspectRatio;
  if (extraDescription !== undefined) params.extraDescription = extraDescription;

  const response = await request.post("/tool/floating-island-3d-model", params);
  return response.data;
};

/**
 * 执行 Christmas Ornament 3D Character（圣诞装饰品 3D 人物）
 * @param {Object} params - 请求参数
 * @param {string} params.fileId - 参考人物图 fileId（必填）
 * @param {string} [params.size] - 图像分辨率：custom、2K 或 4K，默认 2K
 * @param {string} [params.aspectRatio] - 长宽比，不传则默认 match_input_image
 * @returns {Promise<Object>} 返回任务信息 { taskId, toolId, status, message }
 */
export const executeChristmasOrnament3DCharacter = async ({
  fileId,
  size,
  aspectRatio,
  extraDescription,
}) => {
  const params = { fileId };
  if (size !== undefined) params.size = size;
  if (aspectRatio !== undefined) params.aspectRatio = aspectRatio;
  if (extraDescription !== undefined) params.extraDescription = extraDescription;

  const response = await request.post("/tool/christmas-ornament-3d-character", params);
  return response.data;
};

/**
 * 执行 Character to Figurine（人物转手办）
 * @param {Object} params - 请求参数
 * @param {string} params.fileId - 参考人物图 fileId（必填）
 * @param {string} [params.aspectRatio] - 长宽比：match_input_image、1:1、4:3、3:4、16:9、9:16、3:2、2:3、21:9
 * @param {string} [params.model] - 使用模型：banana、seedDream
 * @param {string} [params.extraDescription] - 额外描述
 * @param {string} [params.outputFormat] - 输出格式（banana 独有，如 png、jpg）
 * @param {string} [params.size] - 图像分辨率：2K 或 4K（seedDream 独有，默认 2K）
 * @returns {Promise<Object>} 返回任务信息 { taskId, toolId, status, message }
 */
export const executeCharacterToFigurine = async ({
  fileId,
  aspectRatio,
  model,
  extraDescription,
  outputFormat,
  size,
}) => {
  const body = { fileId };
  if (aspectRatio !== undefined) body.aspectRatio = aspectRatio;
  if (model !== undefined) body.model = model;
  if (extraDescription !== undefined) body.extraDescription = extraDescription;
  if (outputFormat !== undefined) body.outputFormat = outputFormat;
  if (size !== undefined) body.size = size;

  const response = await request.post("/tool/character-to-figurine", body);
  return response.data;
};

/**
 * 执行 Ecommerce Promotion Poster（电商宣传海报）
 * @param {Object} params - 请求参数
 * @param {string} params.fileId - 参考图 fileId（必填）
 * @param {string} [params.aspectRatio] - 长宽比，如 "1:1"、"16:9"
 * @param {string} [params.outputFormat] - 输出格式，如 "jpg"、"png"
 * @param {string} [params.extraDescription] - 额外描述，追加到固定提示词后
 * @returns {Promise<Object>} 返回任务信息 { taskId, toolId, status, message }
 */
export const executeEcommercePromotionPoster = async ({
  fileId,
  aspectRatio,
  outputFormat,
  extraDescription,
}) => {
  const body = { fileId };
  if (aspectRatio !== undefined) body.aspectRatio = aspectRatio;
  if (outputFormat !== undefined) body.outputFormat = outputFormat;
  if (extraDescription !== undefined) body.extraDescription = extraDescription;

  const response = await request.post("/tool/ecommerce-promotion-poster", body);
  return response.data;
};

/**
 * 执行 Product Detail Image（商品详情图）
 * @param {Object} params - 请求参数
 * @param {string} params.fileId - 参考图 fileId（必填）
 * @param {string} [params.content] - 内容描述，替换提示词中的 {content}；留空时由模型自行判断
 * @param {string} [params.aspectRatio] - 长宽比，如 "1:1"、"16:9"
 * @param {string} [params.outputFormat] - 输出格式，如 "jpg"、"png"
 * @param {string} [params.extraDescription] - 额外描述，追加到固定提示词后
 * @returns {Promise<Object>} 返回任务信息 { taskId, toolId, status, message }
 */
export const executeProductDetailImage = async ({
  fileId,
  content,
  aspectRatio,
  outputFormat,
  extraDescription,
}) => {
  const body = { fileId };
  if (content !== undefined) body.content = content;
  if (aspectRatio !== undefined) body.aspectRatio = aspectRatio;
  if (outputFormat !== undefined) body.outputFormat = outputFormat;
  if (extraDescription !== undefined) body.extraDescription = extraDescription;

  const response = await request.post("/tool/product-detail-image", body);
  return response.data;
};

/**
 * 执行 Ecommerce Scene Image（电商场景图）
 * @param {Object} params - 请求参数
 * @param {string} params.fileId - 参考图 fileId（必填）
 * @param {string} [params.aspectRatio] - 长宽比，如 "1:1"、"16:9"、"match_input_image"
 * @param {string} [params.outputFormat] - 输出格式，如 "jpg"、"png"
 * @param {string} [params.extraDescription] - 额外描述，追加到固定提示词后
 * @returns {Promise<Object>} 返回任务信息 { taskId, toolId, status, message }
 */
export const executeEcommerceSceneImage = async ({
  fileId,
  aspectRatio,
  outputFormat,
  extraDescription,
}) => {
  const body = { fileId };
  if (aspectRatio !== undefined) body.aspectRatio = aspectRatio;
  if (outputFormat !== undefined) body.outputFormat = outputFormat;
  if (extraDescription !== undefined) body.extraDescription = extraDescription;

  const response = await request.post("/tool/ecommerce-scene-image", body);
  return response.data;
};

/**
 * 执行 Emoji Sticker（一键生成表情包）
 * @param {Object} params - 请求参数
 * @param {string} params.fileId - 参考图 fileId（必填）
 * @param {string} [params.aspectRatio] - 长宽比，如 "1:1"、"16:9"、"match_input_image"
 * @param {string} [params.outputFormat] - 输出格式，如 "jpg"、"png"
 * @returns {Promise<Object>} 返回任务信息 { taskId, toolId, status, message }
 */
export const executeEmojiSticker = async ({
  fileId,
  aspectRatio,
  outputFormat,
}) => {
  const body = { fileId };
  if (aspectRatio !== undefined) body.aspectRatio = aspectRatio;
  if (outputFormat !== undefined) body.outputFormat = outputFormat;

  const response = await request.post("/tool/emoji-sticker", body);
  return response.data;
};

/**
 * 查询工具执行状态
 * @param {string} taskId - 任务ID
 * @returns {Promise<Object>} 返回任务状态信息（BaseResponse 的 data 部分）
 */
export const getToolTaskStatus = async (taskId) => {
  const response = await request.get(`/tool/status/${taskId}`);
  // request 返回的是整个 BaseResponse，返回 data 部分
  return response.data;
};

/**
 * 查询工具使用历史（tool/history）
 * @param {Object} params - 查询参数
 * @param {number} [params.pageNum=1] - 页码
 * @param {number} [params.pageSize=20] - 每页数量
 * @param {string} [params.toolId] - 工具ID（可选）
 * @param {string} [params.createTimeStart] - 创建时间起（可选）
 * @param {string} [params.createTimeEnd] - 创建时间止（可选）
 * @param {number} [params.status] - 任务状态：1=成功 2=失败 3=运行中（可选）
 * @returns {Promise<Object>} 返回使用记录列表
 */
export const getToolHistory = async ({
  pageNum = 1,
  pageSize = 20,
  toolId,
  createTimeStart,
  createTimeEnd,
  status,
}) => {
  const params = { pageNum, pageSize };
  if (toolId) params.toolId = toolId;
  if (createTimeStart) params.createTimeStart = createTimeStart;
  if (createTimeEnd) params.createTimeEnd = createTimeEnd;
  if (typeof status === 'number' && !Number.isNaN(status)) params.status = status;

  const response = await request.get("/tool/history", { params });
  return response.data;
};

/**
 * 查询使用统计
 * @param {Object} params - 查询参数
 * @param {string} [params.startTime] - 开始时间（可选）
 * @param {string} [params.endTime] - 结束时间（可选）
 * @param {string} [params.toolId] - 工具ID（可选）
 * @returns {Promise<Object>} 返回使用统计数据
 */
export const getToolUsageStatistics = async ({
  startTime,
  endTime,
  toolId,
}) => {
  const params = {};
  if (startTime) params.startTime = startTime;
  if (endTime) params.endTime = endTime;
  if (toolId) params.toolId = toolId;

  const response = await request.get("/tool/usage/statistics", { params });
  return response.data;
};

/**
 * 轮询任务状态直到完成
 * @param {string} taskId - 任务ID
 * @param {Object} options - 轮询选项
 * @param {number} [options.maxAttempts=24] - 最大轮询次数
 * @param {number} [options.interval=5000] - 轮询间隔（毫秒）
 * @param {Function} [options.onProgress] - 进度回调函数
 * @returns {Promise<Object>} 返回任务完成后的结果
 */
export const pollTaskStatus = async (
  taskId,
  { maxAttempts = 24, interval = 5000, onProgress } = {}
) => {
  for (let i = 0; i < maxAttempts; i++) {
    try {
      const result = await getToolTaskStatus(taskId);
      // 兼容扁平结构 result.status 或嵌套结构 result.data.status
      const raw = result?.data ?? result;
      const status = raw.status ?? result.status;

      if (onProgress) {
        onProgress(result);
      }

      if (status === "success") {
        return result;
      }
      // 失败状态（兼容大小写 Failed/FAILED/failed）立即停止轮询
      if (String(status).toLowerCase() === "failed") {
        const errorMessage = raw.errorMessage ?? result.errorMessage ?? "任务执行失败";
        message.error("任务执行失败，" + errorMessage);
        const err = new Error(errorMessage);
        err.isTaskFailed = true;
        throw err;
      }
      // pending 等非终态才继续轮询
    } catch (error) {
      // 任务失败或最后一次尝试：直接抛出，停止轮询
      if (error.isTaskFailed || i === maxAttempts - 1) {
        throw error;
      }
      // 网络等可重试错误：等待后继续轮询
    }

    // 等待后继续轮询
    await new Promise((resolve) => setTimeout(resolve, interval));
  }

  throw new Error("任务执行超时");
};
