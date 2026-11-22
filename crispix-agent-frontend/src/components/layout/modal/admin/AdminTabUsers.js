'use client';

import { useState, useCallback, useEffect } from 'react';
import { Table, Button, Input, Select, message, Empty, Tag, Modal, Typography } from 'antd';
import { SearchOutlined, StopOutlined, CheckCircleOutlined } from '@ant-design/icons';
import { getAdminUserList, banAdminUser, unbanAdminUser } from '@/api/admin';

function formatDateTime(dateTime) {
  if (!dateTime) return '-';
  try {
    const date = new Date(dateTime);
    return date.toLocaleString('zh-CN', {
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
    });
  } catch {
    return dateTime;
  }
}

const { Paragraph } = Typography;
const copyableCellClass = 'text-blue-600 mb-0';

const buildUserColumns = (formatFn, onToggleStatus) => [
  {
    title: '用户ID',
    dataIndex: 'userId',
    key: 'userId',
    width: 180,
    ellipsis: false,
    render: (val) => (
      <Paragraph copyable className={copyableCellClass} style={{ marginBottom: 0 }}>
        {val || '-'}
      </Paragraph>
    ),
  },
  {
    title: '手机号',
    dataIndex: 'phone',
    key: 'phone',
    width: 140,
    ellipsis: true,
    render: (val) => (
      <Paragraph copyable className={copyableCellClass} style={{ marginBottom: 0 }}>
        {val || '-'}
      </Paragraph>
    ),
  },
  { title: '昵称', dataIndex: 'nickname', key: 'nickname', width: 100, ellipsis: true },
  {
    title: '角色',
    dataIndex: 'role',
    key: 'role',
    width: 90,
    render: (v) => {
      const map = { 0: '普通用户', 1: '管理员' };
      return map[v] ?? (v != null ? String(v) : '-');
    },
  },
  {
    title: '状态',
    dataIndex: 'status',
    key: 'status',
    width: 80,
    render: (v) => {
      const map = { 0: { color: 'red', text: '禁用' }, 1: { color: 'green', text: '正常' } };
      const t = map[v] || { color: 'default', text: v != null ? String(v) : '-' };
      return <Tag color={t.color}>{t.text}</Tag>;
    },
  },
  {
    title: '会员等级',
    dataIndex: 'memberLevel',
    key: 'memberLevel',
    width: 100,
    render: (v) => {
      const map = { null: '非会员', 0: '非会员', 1: '普通会员', 2: '高级会员' };
      return map[v] ?? (v != null ? String(v) : '非会员');
    },
  },
  { title: '会员到期', dataIndex: 'memberExpireAt', key: 'memberExpireAt', width: 160, render: (v) => (v ? formatFn(v) : '-') },
  {
    title: '邀请码',
    dataIndex: 'inviteCode',
    key: 'inviteCode',
    width: 140,
    ellipsis: false,
    render: (val) => (
      <Paragraph copyable className={copyableCellClass} style={{ marginBottom: 0 }}>
        {val || '-'}
      </Paragraph>
    ),
  },
  { title: '最后登录', dataIndex: 'lastLoginTime', key: 'lastLoginTime', width: 160, render: formatFn },
  { title: '最后登录IP', dataIndex: 'lastLoginIp', key: 'lastLoginIp', width: 120, ellipsis: true, render: (v) => v || '-' },
  { title: '创建时间', dataIndex: 'createdAt', key: 'createdAt', width: 160, render: formatFn },
  { title: '更新时间', dataIndex: 'updatedAt', key: 'updatedAt', width: 160, render: formatFn },
  {
    title: '操作',
    key: 'actions',
    width: 100,
    fixed: 'right',
    render: (_, record) => {
      const isAdmin = record.role === 1;
      const isDisabled = record.status === 0;
      if (isAdmin) return <span className="text-gray-400">-</span>;
      return isDisabled ? (
        <Button
          type="link"
          size="small"
          icon={<CheckCircleOutlined />}
          onClick={() => onToggleStatus(record, 1)}
        >
          解封
        </Button>
      ) : (
        <Button
          type="link"
          size="small"
          danger
          icon={<StopOutlined />}
          onClick={() => onToggleStatus(record, 0)}
        >
          封禁
        </Button>
      );
    },
  },
];

const TAB_KEY = 'users';

export default function AdminTabUsers({ activeTab, open }) {
  const [userList, setUserList] = useState([]);
  const [loading, setLoading] = useState(false);
  const [pagination, setPagination] = useState({ current: 1, pageSize: 10, total: 0 });
  const [filters, setFilters] = useState({ userId: '', phone: '', status: undefined });

  const fetchUserList = useCallback(async (current = 1, size = 10) => {
    setLoading(true);
    try {
      const data = await getAdminUserList({
        current,
        size,
        userId: filters.userId?.trim() || undefined,
        phone: filters.phone?.trim() || undefined,
        status: filters.status,
      });
      const page = data?.data ?? data;
      const list = page?.records ?? page?.list ?? [];
      const total = page?.total ?? 0;
      setUserList(Array.isArray(list) ? list : []);
      setPagination((prev) => ({ ...prev, current, pageSize: size, total }));
    } catch (err) {
      message.error('获取用户列表失败');
      console.error(err);
      setUserList([]);
      setPagination((prev) => ({ ...prev, total: 0 }));
    } finally {
      setLoading(false);
    }
  }, [filters.userId, filters.phone, filters.status]);

  useEffect(() => {
    if (open && activeTab === TAB_KEY) {
      fetchUserList(1, pagination.pageSize);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, activeTab]);

  const handleToggleStatus = useCallback((record, nextStatus) => {
    const isBan = nextStatus === 0;
    const action = isBan ? '封禁' : '解封';
    const userId = record.userId ?? record.id;
    if (!userId) {
      message.error('用户ID不存在');
      return;
    }
    Modal.confirm({
      title: `确认${action}`,
      content: isBan ? `确定要封禁用户「${record.nickname || record.phone || userId}」吗？封禁后该用户将无法登录。` : `确定要解封用户「${record.nickname || record.phone || userId}」吗？`,
      okText: '确定',
      okButtonProps: isBan ? { danger: true } : {},
      cancelText: '取消',
      onOk: async () => {
        try {
          if (isBan) {
            await banAdminUser(userId);
          } else {
            await unbanAdminUser(userId);
          }
          message.success(`${action}成功`);
          fetchUserList(pagination.current, pagination.pageSize);
        } catch (err) {
          message.error(`${action}失败`);
          console.error(err);
        }
      },
    });
  }, [pagination, fetchUserList]);


  return (
    <div className="py-4">
      <div className="mb-4 flex flex-wrap items-center gap-3">
        <Input
          placeholder="用户ID"
          value={filters.userId}
          onChange={(e) => setFilters((f) => ({ ...f, userId: e.target.value }))}
          style={{ width: 200 }}
          allowClear
        />
        <Input
          placeholder="手机号"
          value={filters.phone}
          onChange={(e) => setFilters((f) => ({ ...f, phone: e.target.value }))}
          style={{ width: 160 }}
          allowClear
        />
        <Select
          placeholder="状态"
          allowClear
          style={{ width: 120 }}
          value={filters.status}
          onChange={(v) => setFilters((f) => ({ ...f, status: v }))}
          options={[
            { label: '全部', value: undefined },
            { label: '正常', value: 1 },
            { label: '禁用', value: 0 },
          ]}
        />
        <Button type="primary" icon={<SearchOutlined />} onClick={() => fetchUserList(1, pagination.pageSize)}>
          搜索
        </Button>
      </div>
      <Table
        columns={buildUserColumns(formatDateTime, handleToggleStatus)}
        dataSource={userList}
        rowKey={(record) => record.userId ?? record.id}
        loading={loading}
        scroll={{ x: 1500, y: 400 }}
        pagination={{
          current: pagination.current,
          pageSize: pagination.pageSize,
          total: pagination.total,
          showSizeChanger: true,
          showTotal: (t) => `共 ${t} 条`,
          pageSizeOptions: ['10', '20', '50', '100'],
          onChange: (page, pageSize) => {
            setPagination((p) => ({ ...p, current: page, pageSize: pageSize || p.pageSize }));
            fetchUserList(page, pageSize || pagination.pageSize);
          },
        }}
        locale={{ emptyText: <Empty description="暂无用户" /> }}
      />
    </div>
  );
}
