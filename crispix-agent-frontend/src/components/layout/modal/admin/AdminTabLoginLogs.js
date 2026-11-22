'use client';

import { useState, useCallback, useEffect } from 'react';
import { Table, Button, Input, Select, message, Empty, Tag, Typography } from 'antd';
import { SearchOutlined } from '@ant-design/icons';
import { getLoginLogList } from '@/api/admin';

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

const LOGIN_TYPE_MAP = {
  1: '手机号验证码',
  2: '手机号密码',
};

const STATUS_MAP = {
  0: { color: 'red', text: '失败' },
  1: { color: 'green', text: '成功' },
};

const columns = [
  {
    title: '用户ID',
    dataIndex: 'userId',
    key: 'userId',
    width: 180,
    ellipsis: false,
    render: (val) => (
      <Paragraph copyable className={copyableCellClass} style={{ marginBottom: 0, wordBreak: 'break-all' }}>
        {val || '-'}
      </Paragraph>
    ),
  },
  {
    title: '手机号',
    dataIndex: 'phone',
    key: 'phone',
    width: 130,
    render: (val) => (
      <Paragraph copyable className={copyableCellClass} style={{ marginBottom: 0 }}>
        {val || '-'}
      </Paragraph>
    ),
  },
  {
    title: '登录方式',
    dataIndex: 'loginType',
    key: 'loginType',
    width: 120,
    render: (v) => LOGIN_TYPE_MAP[v] ?? (v != null ? String(v) : '-'),
  },
  {
    title: '登录IP',
    dataIndex: 'loginIp',
    key: 'loginIp',
    width: 140,
    ellipsis: true,
    render: (v) => v || '-',
  },
  {
    title: '设备类型',
    dataIndex: 'deviceType',
    key: 'deviceType',
    width: 90,
    render: (v) => v || '-',
  },
  {
    title: '浏览器',
    dataIndex: 'browser',
    key: 'browser',
    width: 100,
    ellipsis: true,
    render: (v) => v || '-',
  },
  {
    title: '操作系统',
    dataIndex: 'os',
    key: 'os',
    width: 100,
    ellipsis: true,
    render: (v) => v || '-',
  },
  {
    title: '状态',
    dataIndex: 'status',
    key: 'status',
    width: 80,
    render: (v) => {
      const t = STATUS_MAP[v] ?? { color: 'default', text: v != null ? String(v) : '-' };
      return <Tag color={t.color}>{t.text}</Tag>;
    },
  },
  {
    title: '失败原因',
    dataIndex: 'failReason',
    key: 'failReason',
    width: 160,
    ellipsis: true,
    render: (v) => v || '-',
  },
  {
    title: '登录时间',
    dataIndex: 'loginTime',
    key: 'loginTime',
    width: 170,
    render: (v) => formatDateTime(v),
  },
  {
    title: 'User-Agent',
    dataIndex: 'userAgent',
    key: 'userAgent',
    width: 200,
    ellipsis: true,
    render: (v) => v || '-',
  },
];

const TAB_KEY = 'login-logs';

export default function AdminTabLoginLogs({ activeTab, open }) {
  const [list, setList] = useState([]);
  const [loading, setLoading] = useState(false);
  const [pagination, setPagination] = useState({ current: 1, pageSize: 10, total: 0 });
  const [filters, setFilters] = useState({ userId: '', phone: '', status: undefined });

  const fetchList = useCallback(async (current = 1, size = 10) => {
    setLoading(true);
    try {
      const data = await getLoginLogList({
        current,
        size,
        userId: filters.userId?.trim() || undefined,
        phone: filters.phone?.trim() || undefined,
        status: filters.status,
      });
      const page = data?.data ?? data;
      const records = page?.records ?? page?.list ?? [];
      const total = page?.total ?? 0;
      setList(Array.isArray(records) ? records : []);
      setPagination((prev) => ({ ...prev, current, pageSize: size, total }));
    } catch (err) {
      message.error('获取登录日志失败');
      console.error(err);
      setList([]);
      setPagination((prev) => ({ ...prev, total: 0 }));
    } finally {
      setLoading(false);
    }
  }, [filters.userId, filters.phone, filters.status]);

  useEffect(() => {
    if (open && activeTab === TAB_KEY) {
      fetchList(1, pagination.pageSize);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, activeTab]);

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
            { label: '成功', value: 1 },
            { label: '失败', value: 0 },
          ]}
        />
        <Button type="primary" icon={<SearchOutlined />} onClick={() => fetchList(1, pagination.pageSize)}>
          搜索
        </Button>
      </div>
      <Table
        columns={columns}
        dataSource={list}
        rowKey={(record, index) => record.id ?? record.loginTime + index}
        loading={loading}
        scroll={{ x: 1400, y: 400 }}
        pagination={{
          current: pagination.current,
          pageSize: pagination.pageSize,
          total: pagination.total,
          showSizeChanger: true,
          showTotal: (t) => `共 ${t} 条`,
          pageSizeOptions: ['10', '20', '50', '100'],
          onChange: (page, pageSize) => {
            setPagination((p) => ({ ...p, current: page, pageSize: pageSize || p.pageSize }));
            fetchList(page, pageSize || pagination.pageSize);
          },
        }}
        locale={{ emptyText: <Empty description="暂无登录日志" /> }}
      />
    </div>
  );
}
