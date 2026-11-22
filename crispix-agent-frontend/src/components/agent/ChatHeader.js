import React from 'react';
import { Typography } from 'antd';

const { Title, Text } = Typography;

const ChatHeader = ({ isInitialState = true }) => {
  if (isInitialState) {
    // 初始状态的完整标题界面
    return (
      <div style={{
        textAlign: 'center',
        marginBottom: '40px',
        padding: '20px'
      }}>
        {/* 主标题 */}
        <div style={{
          marginBottom: '40px',
          color: '#1e293b'
        }}>
          <h1 style={{
            fontSize: '48px',
            fontWeight: 'bold',
            margin: '0 0 16px 0',
            textShadow: '0 2px 4px rgba(0,0,0,0.3)'
          }}>
            今天我们设计些什么，阿轩?
          </h1>
        </div>

        {/* 品牌标识 */}
        <div style={{ marginBottom: '40px' }}>
          <Title level={1} style={{ 
            fontSize: '3rem', 
            background: 'linear-gradient(135deg, #667eea 0%, #764ba2 100%)',
            WebkitBackgroundClip: 'text',
            WebkitTextFillColor: 'transparent',
            marginBottom: '16px'
          }}>
            Crispix Agent
          </Title>
          <Text style={{ fontSize: '18px', color: '#666' }}>
            智能图像处理助手，让创意无限可能
          </Text>
        </div>
      </div>
    );
  }

  // 对话状态的简化标题
  return (
    <div style={{
      padding: '16px 24px',
      borderBottom: '1px solid #f0f0f0',
      background: 'rgba(255, 255, 255, 0.95)',
      backdropFilter: 'blur(10px)',
      position: 'sticky',
      top: 0,
      zIndex: 100
    }}>
      <div style={{
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'space-between'
      }}>
        <div>
          <Title level={4} style={{ 
            margin: 0,
            background: 'linear-gradient(135deg, #667eea 0%, #764ba2 100%)',
            WebkitBackgroundClip: 'text',
            WebkitTextFillColor: 'transparent'
          }}>
            Crispix Agent
          </Title>
          <Text type="secondary" style={{ fontSize: '12px' }}>
            智能图像处理助手
          </Text>
        </div>
      </div>
    </div>
  );
};

export default ChatHeader;