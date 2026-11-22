'use client';

import { useState } from 'react';
import { Modal, Tabs, Avatar, Button, Descriptions, Table, Empty, message, Space } from 'antd';
import { UserOutlined, EditOutlined, LogoutOutlined } from '@ant-design/icons';
import { useSelector, useDispatch } from 'react-redux';
import { logout } from '@/store/slices/authSlice';

const formatDateTime = (val) => {
  if (!val) return '-';
  try {
    const d = new Date(val);
    return d.toLocaleString('zh-CN', {
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
    });
  } catch {
    return String(val);
  }
};

const AccountManagementModal = ({ open, onClose }) => {
  const dispatch = useDispatch();
  const { user } = useSelector((state) => state.auth);
  const [activeTab, setActiveTab] = useState('account');

  // 处理登出
  const handleLogout = async () => {
    await dispatch(logout());
    if (onClose) {
      onClose();
    }
  };

  // 处理编辑资料
  const handleEditProfile = () => {
    // TODO: 实现编辑资料功能
    message.info('编辑资料功能开发中');
  };

  // 使用记录表格列定义
  const usageColumns = [
    {
      title: '时间',
      dataIndex: 'time',
      key: 'time',
      width: 180,
    },
    {
      title: '操作类型',
      dataIndex: 'type',
      key: 'type',
      width: 120,
    },
    {
      title: '消耗积分',
      dataIndex: 'credits',
      key: 'credits',
      width: 100,
    },
    {
      title: '详情',
      dataIndex: 'description',
      key: 'description',
    },
  ];

  // 账单表格列定义
  const billingColumns = [
    {
      title: '日期',
      dataIndex: 'date',
      key: 'date',
      width: 120,
    },
    {
      title: '类型',
      dataIndex: 'type',
      key: 'type',
      width: 100,
    },
    {
      title: '金额',
      dataIndex: 'amount',
      key: 'amount',
      width: 120,
    },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 100,
    },
    {
      title: '备注',
      dataIndex: 'note',
      key: 'note',
    },
  ];

  // 模拟数据 - 实际应该从 API 获取
  const usageData = [];
  const billingData = [];

  // 账户管理标签页内容
  const AccountManagementContent = () => (
    <div className="py-4">
      {/* 用户资料部分 */}
      <div className="flex items-center justify-between mb-6 pb-6 border-b border-gray-200">
        <Space size="large" align="center">
          <Avatar
            size={64}
            style={{ backgroundColor: '#87d068' }}
            icon={<UserOutlined />}
          >
            {user?.nickname?.[0] || user?.phone?.[user.phone.length - 1] || 'U'}
          </Avatar>
          <div>
            <div className="text-lg font-semibold text-gray-900 mb-1">
              {user?.nickname || user?.phone || '未知用户'}
            </div>
            <div className="text-sm text-gray-600">
              {user?.email || user?.phone || '暂无邮箱'}
            </div>
          </div>
        </Space>
        <Space>
          <Button
            icon={<EditOutlined />}
            onClick={handleEditProfile}
          >
            编辑资料
          </Button>
          <Button
            icon={<LogoutOutlined />}
            
            danger
            onClick={handleLogout}
          >
            退出登录
          </Button>
        </Space>
      </div>

      {/* 账户信息部分 */}
      <div>
        <h3 className="text-base font-semibold text-gray-900 mb-4">账户信息</h3>
        <Descriptions column={1} bordered>
          <Descriptions.Item label="当前订阅">
            {user?.memberLevelName || (user?.memberLevel === 0 ? '免费用户' : user?.memberLevel === 1 ? '普通会员' : user?.memberLevel === 2 ? '高级会员' : '免费用户')}
          </Descriptions.Item>
          <Descriptions.Item label="会员过期时间">
            {formatDateTime(
              user?.memberExpireAt ??
                user?.memberExpireTime ??
                user?.expireAt ??
                user?.expireTime ??
                user?.vipExpireAt ??
                user?.vipExpireTime ??
                user?.memberExpiredAt ??
                user?.membershipExpireAt
            )}
          </Descriptions.Item>
        </Descriptions>
      </div>
    </div>
  );

  // 使用记录标签页内容
  const UsageContent = () => (
    <div className="py-4">
      {usageData.length > 0 ? (
        <Table
          columns={usageColumns}
          dataSource={usageData}
          rowKey="id"
          pagination={{
            pageSize: 10,
            showSizeChanger: true,
            showTotal: (total) => `共 ${total} 条记录`,
          }}
        />
      ) : (
        <Empty description="暂无使用记录" />
      )}
    </div>
  );

  // 账单标签页内容
  const BillingContent = () => (
    <div className="py-4">
      {billingData.length > 0 ? (
        <Table
          columns={billingColumns}
          dataSource={billingData}
          rowKey="id"
          pagination={{
            pageSize: 10,
            showSizeChanger: true,
            showTotal: (total) => `共 ${total} 条记录`,
          }}
        />
      ) : (
        <Empty description="暂无账单记录" />
      )}
    </div>
  );

  const tabItems = [
    {
      key: 'account',
      label: '个人信息',
      children: <AccountManagementContent />,
    },
    {
      key: 'usage',
      label: '用量',
      children: <UsageContent />,
    },
    {
      key: 'billing',
      label: '账单',
      children: <BillingContent />,
    },
  ];

  return (
    <Modal
      title="账号管理"
      open={open}
      onCancel={onClose}
      footer={null}
      width={1000}
      className="account-management-modal"
    >
      <Tabs
        activeKey={activeTab}
        onChange={setActiveTab}
        items={tabItems}
      />
    </Modal>
  );
};

export default AccountManagementModal;

