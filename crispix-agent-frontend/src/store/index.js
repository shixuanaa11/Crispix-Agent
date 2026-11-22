import { configureStore, combineReducers } from '@reduxjs/toolkit';
import projectReducer from './slices/projectSlice';
import authReducer from './slices/authSlice';

// 1. 合并多个 reducer
const rootReducer = combineReducers({
  project: projectReducer,
  auth: authReducer,
});

// 2. 配置 Store
export const store = configureStore({
  reducer: rootReducer,
});

