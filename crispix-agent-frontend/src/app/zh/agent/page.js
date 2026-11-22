'use client'

import React, { useState, useEffect, useRef, useCallback } from 'react';
import { App, theme, Layout, Space, Card, Button, message } from 'antd';
import { Modal } from 'antd';
import PreMessageInterface from '@/components/agent/PreMessageInterface';
import { Typography } from 'antd';
import { createProject } from '@/api/app';

const Demo = () => {
  const [inputInfo, setInputInfo] = useState({
    message: "",
    deepThink: 0,
    modelPreference: { toolIds: ['auto'] },
  });
  // Modal实例
  const [modal, contextHolder] = Modal.useModal();
  // 其他状态
  const divRef = useRef(null);
  
  const changeInputInfo = useCallback(async (info) => {
    setInputInfo(info);
    // 当有消息输入时，在新标签页中打开项目页面
    // 仅在用户明确提交（点击发送/回车）时才创建项目，避免“切换模型偏好”等 UI 操作触发发送
    if (info?.__trigger === 'submit' && info.message && info.message.trim().length > 0) {
      try {
        // 处理 fileId：确保有值才传递
        let fileId = info.fileId;
        if (Array.isArray(fileId) && fileId.length === 0) {
          fileId = undefined; // 空数组不传递
        }
        
        const res = await createProject({
          query: info.message,
          fileId: fileId, // 如果有 fileId 就传递，否则传递 undefined
          deepThink: info.deepThink || 0,
          toolIds: info?.modelPreference?.toolIds,
        });
        
        console.log("创建项目返回:", res);
        const projectId = res?.appId;
        if (projectId) {
            // 仅携带 projectId 跳转
            window.open(`/project?projectId=${projectId}`, '_blank');
        } else {
             message.error("创建项目失败: 未获取到项目ID");
        }
      } catch (error) {
        console.error("创建项目失败"+ error.description ? error.description : error.message);
        message.error(error.description ? error.description : error.message);
      }
    }
  }, []);
  
  // ==================== 主渲染 =================
  return (
    <div ref={divRef}>
      {contextHolder}
      <PreMessageInterface 
        send={changeInputInfo}
        inputInfo={inputInfo}
      />
    </div>
  );
}
export default function CopilotDemo() {
  return (
    <App>
      <Demo />
    </App>
  );
}