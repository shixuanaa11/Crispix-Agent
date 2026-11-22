import request from "@/utils/request";

/**
 * 创建应用/生成项目
 * @param {Object} params
 * @param {string} params.query - 用户问题
 * @param {string[]} params.fileId - 上传文件的id列表
 * @param {number} params.deepThink - 规划模式 (0: 关闭, 1: 打开)
 * @param {string[]} [params.toolIds] - 工具选择；自动模式传 ["auto"]（兼容历史 'auto'）
 */
export const createProject = async ({ query, fileId, deepThink = 0, toolIds }) => {
  const requestBody = {
    query,
    fileId,
    deepThink,
    toolIds,
  };
  console.log("createProject API 请求参数:", requestBody);  // 调试日志
  const response = await request.post('/app/gen', requestBody);
  return response.data;
};

/**
 * 获取项目详情（推荐：由后端返回初始化参数 + 状态 + 可选历史消息）
 * 说明：此接口路径与参数名需要与你后端对齐；当前按 appId 作为项目ID传递
 * @param {string} projectId - 项目ID（后端返回的 appId）
 */
export const getProjectDetail = async (projectId) => {
  // 后端接口：GET /detail?appId=xxx
  const response = await request.get('app/detail', {
    params: { appId: projectId },
  });
  return response.data;
};

/**
 * 获取最近项目列表（支持分页）
 * @param {number} current - 当前页码，默认 1
 * @param {number} size - 每页数量，默认 10
 */
export const getRecentProjects = async (current = 1, size = 10) => {
  // 后端接口：GET /app/list?current=xxx&size=xxx
  const response = await request.get('app/list', {
    params: { current, size },
  });
  return response.data;
};