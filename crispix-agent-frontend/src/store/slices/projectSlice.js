import { createSlice } from '@reduxjs/toolkit';

const initialState = {
  // 使用对象存储项目数据，key 为 projectId
  projects: {}
};

export const projectSlice = createSlice({
  name: 'project',
  initialState,
  reducers: {
    // 设置/更新项目初始化数据
    setProjectInitData: (state, action) => {
      const { projectId, data } = action.payload;
      // 以 projectId 为 key 存储数据，支持多项目并存
      state.projects[projectId] = data;
    },
    // 清除项目初始化数据
    clearProjectInitData: (state, action) => {
        const { projectId } = action.payload;
        if (state.projects[projectId]) {
            delete state.projects[projectId];
        }
    }
  },
});

export const { setProjectInitData, clearProjectInitData } = projectSlice.actions;

// Selector: 根据 projectId 从 store 中获取对应的项目数据
export const selectProjectData = (state, projectId) => state.project.projects[projectId];

export default projectSlice.reducer;

