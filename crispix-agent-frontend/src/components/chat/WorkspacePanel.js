'use client';

import { useState } from 'react';
import { Card } from 'antd';

const WorkspacePanel = ({ agentType }) => {
  const [activeTab, setActiveTab] = useState('tools');

  const tabs = [
    { key: 'tools', label: '工具' },
    { key: 'history', label: '历史' },
    { key: 'settings', label: '设置' }
  ];

  const renderContent = () => {
    switch (activeTab) {
      case 'tools':
        return (
          <div className="space-y-4">
            <Card 
              className="bg-white/10 border-white/20 backdrop-blur-sm"
              bodyStyle={{ padding: '16px' }}
            >
              <h3 className="text-white font-medium mb-3">图像工具</h3>
              <div className="space-y-2">
                <button className="w-full p-3 bg-blue-500/20 hover:bg-blue-500/30 border border-blue-400/30 rounded-lg text-white text-sm transition-colors">
                  图像生成
                </button>
                <button className="w-full p-3 bg-green-500/20 hover:bg-green-500/30 border border-green-400/30 rounded-lg text-white text-sm transition-colors">
                  图像编辑
                </button>
                <button className="w-full p-3 bg-purple-500/20 hover:bg-purple-500/30 border border-purple-400/30 rounded-lg text-white text-sm transition-colors">
                  图像分析
                </button>
              </div>
            </Card>
            
            <Card 
              className="bg-white/10 border-white/20 backdrop-blur-sm"
              bodyStyle={{ padding: '16px' }}
            >
              <h3 className="text-white font-medium mb-3">快速操作</h3>
              <div className="space-y-2">
                <button className="w-full p-3 bg-orange-500/20 hover:bg-orange-500/30 border border-orange-400/30 rounded-lg text-white text-sm transition-colors">
                  上传图片
                </button>
                <button className="w-full p-3 bg-pink-500/20 hover:bg-pink-500/30 border border-pink-400/30 rounded-lg text-white text-sm transition-colors">
                  保存结果
                </button>
              </div>
            </Card>
          </div>
        );
      
      case 'history':
        return (
          <div className="space-y-3">
            <div className="text-white/70 text-sm">最近对话</div>
            <div className="space-y-2">
              {[1, 2, 3].map(i => (
                <div key={i} className="p-3 bg-white/5 border border-white/10 rounded-lg hover:bg-white/10 transition-colors cursor-pointer">
                  <div className="text-white text-sm">对话 {i}</div>
                  <div className="text-white/60 text-xs mt-1">2小时前</div>
                </div>
              ))}
            </div>
          </div>
        );
      
      case 'settings':
        return (
          <div className="space-y-4">
            <div className="text-white/70 text-sm">代理设置</div>
            <div className="space-y-3">
              <div className="flex items-center justify-between">
                <span className="text-white text-sm">自动保存</span>
                <input type="checkbox" className="rounded" defaultChecked />
              </div>
              <div className="flex items-center justify-between">
                <span className="text-white text-sm">实时预览</span>
                <input type="checkbox" className="rounded" defaultChecked />
              </div>
            </div>
          </div>
        );
      
      default:
        return null;
    }
  };

  return (
    <div className="h-full flex flex-col">
      {/* 标题栏 */}
      <div className="p-4 border-b border-white/10">
        <h2 className="text-white font-semibold text-lg">工作空间</h2>
        <p className="text-white/60 text-sm mt-1">
          {agentType ? `${agentType} 代理` : 'Crispix Agent'}
        </p>
      </div>
      
      {/* 标签页 */}
      <div className="flex border-b border-white/10">
        {tabs.map(tab => (
          <button
            key={tab.key}
            onClick={() => setActiveTab(tab.key)}
            className={`flex-1 p-3 text-sm transition-colors ${
              activeTab === tab.key
                ? 'text-blue-400 border-b-2 border-blue-400 bg-blue-500/10'
                : 'text-white/70 hover:text-white hover:bg-white/5'
            }`}
          >
            {tab.label}
          </button>
        ))}
      </div>
      
      {/* 内容区域 */}
      <div className="flex-1 p-4 overflow-y-auto">
        {renderContent()}
      </div>
    </div>
  );
};

export default WorkspacePanel;