'use client';
import { useEffect } from 'react';
import { Provider, useDispatch } from 'react-redux';
import { store } from '@/store';
import { refreshTokenThunk, setLoading, setUser } from '@/store/slices/authSlice';
import { getRefreshToken } from '@/utils/token';
import { IS_AUTH_ENABLED, OPENSOURCE_USER } from '@/config/auth';

// 内部组件：用于在 Provider 内部使用 dispatch
function AuthInitializer({ children }) {
  const dispatch = useDispatch();

  useEffect(() => {
    // 开源版：免登录，直接注入开源版默认用户（不走 refreshToken 逻辑）
    if (!IS_AUTH_ENABLED) {
      dispatch(setUser(OPENSOURCE_USER));
      return;
    }

    // 商业版：客户端挂载后检查 refreshToken 并恢复登录态
    const refreshToken = getRefreshToken();
    if (refreshToken) {
      // 先设置 loading 状态，避免 AuthGuard 误判
      dispatch(setLoading(true));
      // 然后刷新 token 并恢复用户信息
      dispatch(refreshTokenThunk());
    }
  }, [dispatch]);

  return <>{children}</>;
}

export function ReduxProvider({ children }) {
  return (
    <Provider store={store}>
      <AuthInitializer>
        {children}
      </AuthInitializer>
    </Provider>
  );
}

