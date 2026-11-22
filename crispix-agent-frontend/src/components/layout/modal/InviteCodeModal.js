'use client';

import { useState } from 'react';
import { Modal, Input, Button, message } from 'antd';
import { activateInviteCode } from '@/api/auth';

const InviteCodeModal = ({ open, onClose, onSubmit }) => {
  const [inviteCode, setInviteCode] = useState('');
  const [loading, setLoading] = useState(false);

  const handleSubmit = async () => {
    if (!inviteCode.trim()) {
      message.warning('请输入邀请码');
      return;
    }
    
    setLoading(true);
    try {
      // 调用激活邀请码接口
      const data = await activateInviteCode(inviteCode.trim());
      message.success(typeof data === 'string' ? data : (data?.message ?? '邀请码激活成功'));

      if (onSubmit) {
        onSubmit(inviteCode.trim());
      }
      handleClose();
    } catch (error) {
      // 错误信息会由 request.js 的拦截器处理并显示
      console.error('激活邀请码失败:', error);
      message.error('激活邀请码失败:'+(error.description ? error.description : error.message));
    } finally {
      setLoading(false);
    }
  };

  const handleClose = () => {
    setInviteCode('');
    if (onClose) {
      onClose();
    }
  };

  return (
    <Modal
      title="填写邀请码"
      open={open}
      onCancel={handleClose}
      footer={[
        <Button key="cancel" onClick={handleClose} disabled={loading}>
          取消
        </Button>,
        <Button key="submit" type="primary" onClick={handleSubmit} loading={loading}>
          提交
        </Button>,
      ]}
    >
      <div className="py-4">
        <Input
          placeholder="请输入邀请码"
          value={inviteCode}
          onChange={(e) => setInviteCode(e.target.value)}
          onPressEnter={handleSubmit}
          size="large"
          disabled={loading}
        />
      </div>
    </Modal>
  );
};

export default InviteCodeModal;

