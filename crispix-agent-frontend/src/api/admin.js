// 包含管理员能使用的接口
import request from "@/utils/request";
/**
 * 邀请码生成
 * @param {Object} params
 * @param {number} [params.count=1] - 生成数量
 * @param {number|null} [params.expireDays] - 邀请码可被使用的天数，null 表示永不过期
 * @param {number|null} [params.memberDurationDays] - 激活后会员有效天数，null 表示永久会员
 */
export const generateInviteCode = async ({ count = 1, expireDays = null, memberDurationDays = null } = {}) => {
  const response = await request.post('/invite-code/generate', {
    count,
    expireDays,
    memberDurationDays,
  });
  return response.data;
};

/**
 * 邀请码列表（分页）
 * @param {Object} params
 * @param {number} [params.current=1] - 页码
 * @param {number} [params.size=10] - 每页条数
 * @param {number|null} [params.status] - 状态
 * @param {string} [params.code] - 邀请码
 * @param {string} [params.usedByUserId] - 被使用用户ID
 */
export const queryInviteCodeList = async ({
  current = 1,
  size = 10,
  status = null,
  code,
  usedByUserId,
} = {}) => {
  const params = { current, size };
  if (status !== null && status !== undefined) params.status = status;
  if (code != null && code !== '') params.code = code;
  if (usedByUserId != null && usedByUserId !== '') params.usedByUserId = usedByUserId;
  const response = await request.get('/invite-code/list', { params });
  return response.data;
};

/**
 * 用户账号列表（user 表分页）
 * @param {Object} params
 * @param {number} [params.current=1] - 页码
 * @param {number} [params.size=10] - 每页条数
 * @param {string} [params.phone] - 手机号筛选
 * @param {number} [params.status] - 状态筛选
 * @param {string} [params.userId] - 用户ID筛选
 * @returns {Promise<{ records?: any[], list?: any[], total: number }>}
 */
export const getAdminUserList = async ({
  current = 1,
  size = 10,
  phone,
  status,
  userId,
} = {}) => {
  const params = { current, size };
  if (phone != null && phone !== '') params.phone = phone;
  if (status != null && status !== '') params.status = status;
  if (userId != null && userId !== '') params.userId = userId;
  const response = await request.get('/admin/users', { params });
  return response.data;
};

/**
 * 封禁用户（将用户状态设为禁用）
 * POST /admin/users/{userId}/ban
 */
export const banAdminUser = async (userId) => {
  const response = await request.post(`/admin/users/${userId}/ban`);
  return response.data;
};

/**
 * 解封用户（将用户状态设为正常）
 * POST /admin/users/{userId}/unban
 */
export const unbanAdminUser = async (userId) => {
  const response = await request.post(`/admin/users/${userId}/unban`);
  return response.data;
};

/**
 * 登录日志列表（login_log 表分页）
 * GET /admin/login-logs?current=1&size=10&userId=xxx&phone=xxx&status=1
 * @param {Object} params
 * @param {number} [params.current=1] - 页码
 * @param {number} [params.size=10] - 每页条数
 * @param {string} [params.userId] - 用户ID筛选
 * @param {string} [params.phone] - 手机号筛选
 * @param {number} [params.status] - 状态筛选
 * @returns {Promise<{ records?: any[], total: number }>}
 */
export const getLoginLogList = async ({
  current = 1,
  size = 10,
  userId,
  phone,
  status,
} = {}) => {
  const params = { current, size };
  if (userId != null && userId !== '') params.userId = userId;
  if (phone != null && phone !== '') params.phone = phone;
  if (status !== null && status !== undefined) params.status = status;
  const response = await request.get('/admin/login-logs', { params });
  return response.data;
};

/**
 * 功能使用详情（usage_record 表分页）
 * GET /admin/usage/records?pageNum=1&pageSize=20&userId=xxx&toolId=xxx&...
 * @param {Object} params
 * @param {number} [params.pageNum=1] - 页码
 * @param {number} [params.pageSize=20] - 每页条数
 * @param {string} [params.userId] - 用户ID
 * @param {number} [params.sourceType] - 来源类型
 * @param {string} [params.toolId] - 工具ID
 * @param {string} [params.modelName] - 模型名
 * @param {string} [params.category] - 分类
 * @param {number} [params.isSuccess] - 是否成功 0/1
 * @param {string} [params.startTime] - 开始时间 ISO
 * @param {string} [params.endTime] - 结束时间 ISO
 * @returns {Promise<{ records?: any[], list?: any[], total: number }>}
 */
export const getUsageRecords = async ({
  pageNum = 1,
  pageSize = 20,
  userId,
  sourceType,
  toolId,
  modelName,
  category,
  isSuccess,
  startTime,
  endTime,
} = {}) => {
  const params = { pageNum, pageSize };
  if (userId != null && userId !== '') params.userId = userId;
  if (sourceType !== null && sourceType !== undefined) params.sourceType = sourceType;
  if (toolId != null && toolId !== '') params.toolId = toolId;
  if (modelName != null && modelName !== '') params.modelName = modelName;
  if (category != null && category !== '') params.category = category;
  if (isSuccess !== null && isSuccess !== undefined) params.isSuccess = isSuccess;
  if (startTime != null && startTime !== '') params.startTime = startTime;
  if (endTime != null && endTime !== '') params.endTime = endTime;
  const response = await request.get('/admin/usage/records', { params });
  return response.data;
};