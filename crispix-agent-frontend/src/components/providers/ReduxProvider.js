'use client';
import { useEffect } from 'react';
import { Provider, useDispatch } from 'react-redux';
import { store } from '@/store';
import { refreshTokenThunk, setLoading, setUser } from '@/store/slices/authSlice';
import { getRefreshToken } from '@/utils/token';

const IS_DEMO_MODE = process.env.NEXT_PUBLIC_DEMO_MODE === 'true';

const DEMO_USER = {
  userId: 'demo-user',
  phone: '',
  nickname: 'Demo 体验用户',
  role: 0,
  roleName: 'Demo',
  isAdmin: false,
  memberLevel: 1,
  memberLevelName: '开源体验版',
  isMember: true,
  isVip: false,
};

// 内部组件：用于在 Provider 内部使用 dispatch
function AuthInitializer({ children }) {
  const dispatch = useDispatch();

  useEffect(() => {
    // 客户端挂载后，检查是否有 refreshToken
    const refreshToken = getRefreshToken();

    if (refreshToken) {
      // 先设置 loading 状态，避免 AuthGuard 误判
      dispatch(setLoading(true));
      // 然后刷新 token 并恢复用户信息
      dispatch(refreshTokenThunk());
    } else if (IS_DEMO_MODE) {
      // 开源/Demo 模式：免登录自动注入体验用户（需配合后端 crispix.auth.enabled=false）
      dispatch(setUser(DEMO_USER));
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

