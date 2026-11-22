'use client';

import { useState } from 'react';
import { Modal, Tabs } from 'antd';
import { AdminTabUsers, AdminTabLoginLogs, AdminTabUsageStats, AdminTabInviteCodes } from './admin';

const AdminManagementModal = ({ open, onClose }) => {
  const [activeTab, setActiveTab] = useState('users');

  const tabItems = [
    { key: 'users', label: '用户信息', children: <AdminTabUsers activeTab={activeTab} open={open} /> },
    { key: 'login-logs', label: '用户登录日志', children: <AdminTabLoginLogs activeTab={activeTab} open={open} /> },
    { key: 'usage-stats', label: '功能使用情况', children: <AdminTabUsageStats activeTab={activeTab} open={open} /> },
    { key: 'invite-codes', label: '邀请码管理', children: <AdminTabInviteCodes activeTab={activeTab} open={open} /> },
  ];

  return (
    <Modal
      title="管理后台"
      open={open}
      onCancel={onClose}
      footer={null}
      width={1200}
      className="admin-management-modal"
    >
      <Tabs activeKey={activeTab} onChange={setActiveTab} items={tabItems} />
    </Modal>
  );
};

export default AdminManagementModal;
