'use client';
import { useEffect } from 'react';
import { Provider, useDispatch } from 'react-redux';
import { store } from '@/store';
import { refreshTokenThunk, setLoading } from '@/store/slices/authSlice';
import { getRefreshToken } from '@/utils/token';

// 内部组件：用于在 Provider 内部使用 dispatch
function AuthInitializer({ children }) {
  const dispatch = useDispatch();

  useEffect(() => {
    // 客户端挂载后，检查是否有 refreshToken
    const refreshToken = getRefreshToken();
    console.log('[ReduxProvider] useEffect - refreshToken:', refreshToken ? 'exists' : 'null');
    
    if (refreshToken) {
      console.log('[ReduxProvider] 设置 isLoading=true 并调用 refreshTokenThunk');
      // 先设置 loading 状态，避免 AuthGuard 误判
      dispatch(setLoading(true));
      // 然后刷新 token 并恢复用户信息
      dispatch(refreshTokenThunk());
    } else {
      console.log('[ReduxProvider] 没有 refreshToken，跳过刷新');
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

