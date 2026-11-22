'use client';

import { useState, useCallback, useEffect } from 'react';
import Link from 'next/link';
import {
  Table,
  Button,
  Input,
  Select,
  DatePicker,
  message,
  Empty,
  Tag,
  Typography,
  Image,
} from 'antd';
import { SearchOutlined } from '@ant-design/icons';
import { getUsageRecords } from '@/api/admin';
import { getToolConfig } from '@/config/toolsConfig';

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

function getToolTitleByToolId(toolId) {
  if (!toolId) return null;
  return getToolConfig(toolId)?.title ?? null;
}

const { Paragraph } = Typography;
const copyableCellClass = 'text-blue-600 mb-0';

const TAB_KEY = 'usage-stats';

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
    title: '任务ID',
    dataIndex: 'taskId',
    key: 'taskId',
    width: 200,
    ellipsis: true,
    render: (val, record) => {
      const id = val ?? record?.toolHistoryId ?? '-';
      const toolId = record?.toolId;
      if (!toolId || !id || id === '-') {
        return <span>{id}</span>;
      }
      return (
        <Link
          href={`/zh/tool/${toolId}/?id=${id}`}
          className="text-blue-600 hover:text-blue-500"
          target="_blank"
          rel="noopener noreferrer"
        >
          {id}
        </Link>
      );
    },
  },
  {
    title: '工具',
    dataIndex: 'toolId',
    key: 'toolId',
    width: 160,
    ellipsis: true,
    render: (val) => (
      <Paragraph copyable className={copyableCellClass} style={{ marginBottom: 0 }}>
        {getToolTitleByToolId(val) ?? val ?? '-'}
      </Paragraph>
    ),
  },
  {
    title: '来源类型',
    dataIndex: 'sourceType',
    key: 'sourceType',
    width: 100,
    render: (v) => (v != null ? String(v) : '-'),
  },
  {
    title: '是否成功',
    dataIndex: 'isSuccess',
    key: 'isSuccess',
    width: 90,
    render: (v) => {
      const map = { 0: { color: 'red', text: '失败' }, 1: { color: 'green', text: '成功' } };
      const t = map[v] ?? { color: 'default', text: v != null ? String(v) : '-' };
      return <Tag color={t.color}>{t.text}</Tag>;
    },
  },
  {
    title: '输出',
    dataIndex: 'outputResult',
    key: 'output',
    width: 120,
    render: (val, record) => {
      const url = record?.outputResult?.files?.[0]?.url;
      if (!url) return '-';
      return (
        <Image
          src={url}
          alt="输出"
          width={64}
          height={64}
          className="object-cover rounded"
          fallback="data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='64' height='64' viewBox='0 0 64 64'%3E%3Crect fill='%23f3f4f6' width='64' height='64'/%3E%3Ctext x='50%25' y='50%25' fill='%239ca3af' text-anchor='middle' dy='.3em' font-size='10'%3E暂无%3C/text%3E%3C/svg%3E"
        />
      );
    },
  },
  {
    title: '工具耗时',
    dataIndex: 'processingTime',
    key: 'processingTime',
    width: 90,
    render: (v) => (v != null ? `${v}秒` : '-'),
  },
  {
    title: '使用时间',
    dataIndex: 'usageTime',
    key: 'usageTime',
    width: 170,
    render: (v, record) => formatDateTime(v ?? record?.createdAt),
  },
];

export default function AdminTabUsageStats({ activeTab, open }) {
  const [list, setList] = useState([]);
  const [loading, setLoading] = useState(false);
  const [pagination, setPagination] = useState({ current: 1, pageSize: 20, total: 0 });
  const [filters, setFilters] = useState({
    userId: '',
    toolId: '',
    sourceType: undefined,
    isSuccess: undefined,
    dateRange: null,
  });

  const fetchList = useCallback(
    async (pageNum = 1, pageSize = 20) => {
      setLoading(true);
      try {
        let startTime;
        let endTime;
        if (filters.dateRange && filters.dateRange[0] && filters.dateRange[1]) {
          const start = filters.dateRange[0];
          const end = filters.dateRange[1];
          startTime = start.format ? start.format('YYYY-MM-DDTHH:mm:ss') : String(start);
          endTime = end.format ? end.format('YYYY-MM-DDTHH:mm:ss') : String(end);
        }
        const data = await getUsageRecords({
          pageNum,
          pageSize,
          userId: filters.userId?.trim() || undefined,
          toolId: filters.toolId?.trim() || undefined,
          sourceType: filters.sourceType,
          isSuccess: filters.isSuccess,
          startTime,
          endTime,
        });
        const page = data?.data ?? data;
        const records = page?.records ?? page?.list ?? [];
        const total = page?.total ?? 0;
        setList(Array.isArray(records) ? records : []);
        setPagination((prev) => ({ ...prev, current: pageNum, pageSize, total }));
      } catch (err) {
        message.error('获取功能使用记录失败');
        console.error(err);
        setList([]);
        setPagination((prev) => ({ ...prev, total: 0 }));
      } finally {
        setLoading(false);
      }
    },
    [
      filters.userId,
      filters.toolId,
      filters.sourceType,
      filters.isSuccess,
      filters.dateRange,
    ]
  );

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
          placeholder="工具ID"
          value={filters.toolId}
          onChange={(e) => setFilters((f) => ({ ...f, toolId: e.target.value }))}
          style={{ width: 160 }}
          allowClear
        />
        <Select
          placeholder="来源类型"
          allowClear
          style={{ width: 110 }}
          value={filters.sourceType}
          onChange={(v) => setFilters((f) => ({ ...f, sourceType: v }))}
          options={[
            { label: '全部', value: undefined },
            { label: '1', value: 1 },
            { label: '2', value: 2 },
          ]}
        />
        <Select
          placeholder="是否成功"
          allowClear
          style={{ width: 100 }}
          value={filters.isSuccess}
          onChange={(v) => setFilters((f) => ({ ...f, isSuccess: v }))}
          options={[
            { label: '全部', value: undefined },
            { label: '成功', value: 1 },
            { label: '失败', value: 0 },
          ]}
        />
        <DatePicker.RangePicker
          showTime
          placeholder={['开始时间', '结束时间']}
          value={filters.dateRange}
          onChange={(dates) =>
            setFilters((f) => ({ ...f, dateRange: dates && dates.length === 2 ? dates : null }))
          }
          style={{ width: 360 }}
        />
        <Button type="primary" icon={<SearchOutlined />} onClick={() => fetchList(1, pagination.pageSize)}>
          搜索
        </Button>
      </div>
      <Table
        columns={columns}
        dataSource={list}
        rowKey={(record, index) => record.toolHistoryId ?? record.taskId ?? `usage-${index}`}
        loading={loading}
        scroll={{ x: 1100, y: 400 }}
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
        locale={{ emptyText: <Empty description="暂无使用记录" /> }}
      />
    </div>
  );
}
