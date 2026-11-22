import { createSlice, createAsyncThunk } from '@reduxjs/toolkit';
import * as authApi from '@/api/auth';
import { setTokens, clearTokens, getRefreshToken, getAccessToken } from '@/utils/token';

/**
 * 用户信息结构
 * @typedef {Object} User
 * @property {string} userId - 用户ID
 * @property {string} phone - 手机号
 * @property {string} nickname - 昵称
 * @property {number} role - 角色 (0-普通用户，1-管理员)
 * @property {string} roleName - 角色名称
 * @property {boolean} isAdmin - 是否管理员
 * @property {number} memberLevel - 会员等级 (0-非会员，1-普通会员，2-高级会员)
 * @property {string} memberLevelName - 会员等级名称
 * @property {boolean} isMember - 是否会员
 * @property {boolean} isVip - 是否VIP
 */

// 初始状态：服务器端和客户端必须一致，避免 Hydration 错误
// 注意：不能在初始状态中检查 localStorage，因为服务器端没有 window 对象
const initialState = {
  user: null,
  isAuthenticated: false,
  isLoading: false, // 初始为 false，在客户端挂载后通过 useEffect 检查 token
  error: null,
};

/**
 * 提取错误消息
 * 优先使用 description，如果没有则使用 message
 * @param {Object} error - 错误对象
 * @param {string} defaultMessage - 默认错误消息
 * @returns {string} 错误消息
 */
const getErrorMessage = (error, defaultMessage = '操作失败') => {
  // 检查 error.response?.data 中的 description 和 message
  const errorData = error.response?.data;
  if (errorData) {
    // 优先使用 description
    if (errorData.description) {
      return errorData.description;
    }
    // 如果没有 description，使用 message
    if (errorData.message) {
      return errorData.message;
    }
  }
  // 如果都没有，使用 error.message 或默认消息
  return error.message || defaultMessage;
};

/**
 * 获取图形验证码
 */
export const getCaptcha = createAsyncThunk(
  'auth/getCaptcha',
  async (_, { rejectWithValue }) => {
    try {
      const response = await authApi.getCaptcha();
      // 接口格式固定：{ code: 0, data: {...}, message: "success", description: "" }
      // code === 0 表示成功，失败会被 request.js 拦截器抛出错误
      return response.data;
    } catch (error) {
      return rejectWithValue(getErrorMessage(error, '获取验证码失败'));
    }
  }
);

/**
 * 发送短信验证码
 */
export const sendSmsCode = createAsyncThunk(
  'auth/sendSmsCode',
  async ({ phone, captchaId, captchaCode }, { rejectWithValue }) => {
    try {
      const response = await authApi.sendSmsCode(phone, captchaId, captchaCode);
      // 接口格式固定：{ code: 0, data: {...}, message: "success", description: "" }
      return response.data;
    } catch (error) {
      return rejectWithValue(getErrorMessage(error, '发送验证码失败'));
    }
  }
);

/**
 * 手机号验证码登录
 */
export const loginByPhone = createAsyncThunk(
  'auth/loginByPhone',
  async ({ phone, code }, { rejectWithValue }) => {
    try {
      const response = await authApi.loginByPhone(phone, code);
      // 接口格式固定：{ code: 0, data: { accessToken, refreshToken, ... }, message: "success", description: "" }
      // code === 0 表示成功，失败会被 request.js 拦截器抛出错误
      const { accessToken, refreshToken, ...userData } = response.data;
      
      // 保存Token到localStorage
      setTokens(accessToken, refreshToken);
      
      return userData;
    } catch (error) {
      return rejectWithValue(getErrorMessage(error, '登录失败'));
    }
  }
);

/**
 * 手机号密码登录（可选）
 */
export const loginByPassword = createAsyncThunk(
  'auth/loginByPassword',
  async ({ phone, password, captchaId, captchaCode }, { rejectWithValue }) => {
    try {
      const response = await authApi.loginByPassword(phone, password, captchaId, captchaCode);
      // 接口格式固定：{ code: 0, data: { accessToken, refreshToken, ... }, message: "success", description: "" }
      // code === 0 表示成功，失败会被 request.js 拦截器抛出错误
      const { accessToken, refreshToken, ...userData } = response.data;
      
      // 保存Token到localStorage
      setTokens(accessToken, refreshToken);
      
      return userData;
    } catch (error) {
      return rejectWithValue(getErrorMessage(error, '登录失败'));
    }
  }
);

/**
 * 刷新Token
 */
export const refreshTokenThunk = createAsyncThunk(
  'auth/refreshToken',
  async (_, { rejectWithValue }) => {
    console.log('[refreshTokenThunk] 开始刷新 token');
    try {
      const refreshTokenValue = getRefreshToken();
      if (!refreshTokenValue) {
        console.log('[refreshTokenThunk] 没有 refreshToken，抛出错误');
        throw new Error('No refresh token');
      }
      
      console.log('[refreshTokenThunk] 调用 API 刷新 token');
      const response = await authApi.refreshToken(refreshTokenValue);
      console.log('[refreshTokenThunk] API 返回:', response);
      
      // 接口格式固定：{ code: 0, data: { accessToken, refreshToken, userId, phone, ... }, message: "success", description: "" }
      // 刷新Token接口返回 LoginVo，包含 accessToken、refreshToken 和用户信息
      const { accessToken, refreshToken: newRefreshToken, ...userData } = response.data;
      
      console.log('[refreshTokenThunk] 更新 token 到 localStorage，用户信息:', userData);
      // 更新Token到localStorage
      setTokens(accessToken, newRefreshToken);
      
      // 返回用户信息，用于恢复登录状态
      return userData;
    } catch (error) {
      console.error('[refreshTokenThunk] 刷新失败:', error);
      // 刷新失败，清除Token
      clearTokens();
      return rejectWithValue(getErrorMessage(error, '刷新Token失败'));
    }
  }
);

/**
 * 用户注册
 */
export const register = createAsyncThunk(
  'auth/register',
  async ({ phone, password, captchaId, captchaCode }, { rejectWithValue }) => {
    try {
      const response = await authApi.register(phone, password, captchaId, captchaCode);
      // 接口格式固定：{ code: 0, data: { accessToken, refreshToken, ... }, message: "success", description: "" }
      // code === 0 表示成功，失败会被 request.js 拦截器抛出错误
      const { accessToken, refreshToken, ...userData } = response.data;
      
      // 保存Token到localStorage
      setTokens(accessToken, refreshToken);
      
      return userData;
    } catch (error) {
      return rejectWithValue(getErrorMessage(error, '注册失败'));
    }
  }
);

/**
 * 登出
 */
export const logout = createAsyncThunk(
  'auth/logout',
  async (_, { rejectWithValue }) => {
    try {
      await authApi.logout();
    } catch (error) {
      // 即使API调用失败，也要清除本地Token
      console.error('登出API调用失败:', error);
    } finally {
      // 清除Token
      clearTokens();
    }
  }
);

const authSlice = createSlice({
  name: 'auth',
  initialState,
  reducers: {
    // 设置用户信息
    setUser: (state, action) => {
      state.user = action.payload;
      state.isAuthenticated = !!action.payload;
      state.error = null;
    },
    // 清除用户信息
    clearUser: (state) => {
      state.user = null;
      state.isAuthenticated = false;
      state.error = null;
    },
    // 设置加载状态
    setLoading: (state, action) => {
      state.isLoading = action.payload;
    },
    // 设置错误信息
    setError: (state, action) => {
      state.error = action.payload;
    },
    // 清除错误信息
    clearError: (state) => {
      state.error = null;
    },
  },
  extraReducers: (builder) => {
    // 获取验证码
    builder
      .addCase(getCaptcha.pending, (state) => {
        state.error = null;
      })
      .addCase(getCaptcha.fulfilled, (state, action) => {
        // 验证码信息不存储在state中，直接返回给组件使用
      })
      .addCase(getCaptcha.rejected, (state, action) => {
        state.error = action.payload;
      });

    // 发送短信验证码
    builder
      .addCase(sendSmsCode.pending, (state) => {
        state.error = null;
      })
      .addCase(sendSmsCode.fulfilled, (state) => {
        // 发送成功，不需要更新state
      })
      .addCase(sendSmsCode.rejected, (state, action) => {
        state.error = action.payload;
      });

    // 手机号验证码登录
    builder
      .addCase(loginByPhone.pending, (state) => {
        state.isLoading = true;
        state.error = null;
      })
      .addCase(loginByPhone.fulfilled, (state, action) => {
        state.isLoading = false;
        state.user = action.payload;
        state.isAuthenticated = true;
        state.error = null;
      })
      .addCase(loginByPhone.rejected, (state, action) => {
        state.isLoading = false;
        state.error = action.payload;
        state.user = null;
        state.isAuthenticated = false;
      });

    // 手机号密码登录
    builder
      .addCase(loginByPassword.pending, (state) => {
        state.isLoading = true;
        state.error = null;
      })
      .addCase(loginByPassword.fulfilled, (state, action) => {
        state.isLoading = false;
        state.user = action.payload;
        state.isAuthenticated = true;
        state.error = null;
      })
      .addCase(loginByPassword.rejected, (state, action) => {
        state.isLoading = false;
        state.error = action.payload;
        state.user = null;
        state.isAuthenticated = false;
      });

    // 用户注册
    builder
      .addCase(register.pending, (state) => {
        state.isLoading = true;
        state.error = null;
      })
      .addCase(register.fulfilled, (state, action) => {
        state.isLoading = false;
        state.user = action.payload;
        state.isAuthenticated = true;
        state.error = null;
      })
      .addCase(register.rejected, (state, action) => {
        state.isLoading = false;
        state.error = action.payload;
        state.user = null;
        state.isAuthenticated = false;
      });

    // 刷新Token
    builder
      .addCase(refreshTokenThunk.pending, (state) => {
        // 刷新Token时设置loading状态，防止AuthGuard在刷新期间误判为未登录
        console.log('[authSlice] refreshTokenThunk.pending - 设置 isLoading=true');
        state.isLoading = true;
        state.error = null;
      })
      .addCase(refreshTokenThunk.fulfilled, (state, action) => {
        // 刷新Token成功，同时更新用户信息（因为接口返回 LoginVo，包含用户信息）
        console.log('[authSlice] refreshTokenThunk.fulfilled - 设置 isAuthenticated=true, user:', action.payload);
        state.isLoading = false;
        state.user = action.payload;
        state.isAuthenticated = true;
        state.error = null;
      })
      .addCase(refreshTokenThunk.rejected, (state, action) => {
        // 刷新失败，清除用户信息
        console.log('[authSlice] refreshTokenThunk.rejected - 清除用户信息, error:', action.payload);
        state.isLoading = false;
        state.user = null;
        state.isAuthenticated = false;
        state.error = action.payload;
      });

    // 登出
    builder
      .addCase(logout.pending, (state) => {
        state.isLoading = true;
      })
      .addCase(logout.fulfilled, (state) => {
        state.isLoading = false;
        state.user = null;
        state.isAuthenticated = false;
        state.error = null;
      })
      .addCase(logout.rejected, (state) => {
        state.isLoading = false;
        // 即使API调用失败，也要清除本地状态
        state.user = null;
        state.isAuthenticated = false;
      });
  },
});

export const { setUser, clearUser, setLoading, setError, clearError } = authSlice.actions;
export default authSlice.reducer;

