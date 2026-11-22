'use client';

import { useState, useEffect, useCallback } from 'react';
import Link from 'next/link';
import {
  Modal,
  Table,
  Button,
  DatePicker,
  Select,
  Space,
  message,
  Empty,
  Tag,
  Image,
} from 'antd';
import {
  SearchOutlined,
  ShareAltOutlined,
  ReloadOutlined,
  CalendarOutlined,
  LoadingOutlined,
} from '@ant-design/icons';
import { getToolHistory } from '@/api/tool';
import { TOOLS_CONFIG } from '@/config/toolsConfig';



/** 根据 toolId 从 toolsConfig 中取工具标题 */
function getToolTitleByToolId(toolId) {
  if (!toolId) return null;
  const tool = TOOLS_CONFIG.find((c) => c.id === toolId);
  return tool?.title ?? null;
}

const ToolUsageModal = ({ open, onClose }) => {
  const [loading, setLoading] = useState(false);
  const [records, setRecords] = useState([]);
  const [total, setTotal] = useState(0);

  const [filters, setFilters] = useState({
    dateRange: null, // [start, end] 对应 createTimeStart / createTimeEnd
    status: 'all',
  });

  const [pagination, setPagination] = useState({
    current: 1,
    pageSize: 10,
  });

  const fetchRecords = useCallback(
    async (pageNum = 1, pageSize = 10) => {
      if (!open) return;
      setLoading(true);
      try {
        const params = {
          pageNum,
          pageSize,
        };
        if (filters.status !== 'all' && filters.status !== '') params.status = Number(filters.status);
        if (filters.dateRange && filters.dateRange[0]) {
          const start = filters.dateRange[0];
          params.createTimeStart = start.format ? start.format('YYYY-MM-DD 00:00:00') : String(start);
        }
        if (filters.dateRange && filters.dateRange[1]) {
          const end = filters.dateRange[1];
          params.createTimeEnd = end.format ? end.format('YYYY-MM-DD 23:59:59') : String(end);
        }
        const data = await getToolHistory(params);
        const list = data?.records ?? data?.list ?? data?.data ?? [];
        const totalCount = data?.total ?? list.length;
        setRecords(Array.isArray(list) ? list : []);
        setTotal(totalCount);
        setPagination((prev) => ({ ...prev, current: pageNum, pageSize }));
      } catch (err) {
        message.error('获取工具使用记录失败');
        console.error(err);
        setRecords([]);
        setTotal(0);
      } finally {
        setLoading(false);
      }
    },
    [open, filters.dateRange, filters.status]
  );

  useEffect(() => {
    if (open) {
      fetchRecords(pagination.current, pagination.pageSize);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps -- 仅打开时拉取，分页由 handleTableChange 处理
  }, [open, fetchRecords]);

  const onSearch = () => {
    setPagination((prev) => ({ ...prev, current: 1 }));
    fetchRecords(1, pagination.pageSize);
  };

  const onReset = () => {
    setFilters({
      dateRange: null,
      status: 'all',
    });
    setPagination((prev) => ({ ...prev, current: 1 }));
    fetchRecords(1, pagination.pageSize);
  };

  const handleTableChange = (newPagination) => {
    fetchRecords(newPagination.current, newPagination.pageSize);
  };

  const handleShareOne = (record) => {
    message.info('分享功能开发中');
  };

  const formatDateTime = (val) => {
    if (!val) return '-';
    try {
      const d = new Date(val);
      const pad = (n) => String(n).padStart(2, '0');
      const str = `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
      return str ;
    } catch {
      return val;
    }
  };

  const displayRecords = records;

  const statusOptions = [
    { label: '全部', value: 'all' },
    { label: '成功', value: 1 },
    { label: '失败', value: 2 },
    { label: '生成中', value: 3 },
  ];

  const columns = [
    {
      title: 'ID',
      dataIndex: 'id',
      key: 'id',
      width: 200,
      ellipsis: true,
      render: (val, record) => {
        const id = val ?? record?.taskId ?? '-';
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
      title: '工具名字',
      dataIndex: 'toolName',
      key: 'toolName',
      width: 150,
      ellipsis: true,
      render: (val, record) => {
        return (<Link
        href={`/zh/tool/${record?.toolId}`}
        className="text-blue-600 hover:text-blue-500"
        target="_blank"
        rel="noopener noreferrer"
      >
        {getToolTitleByToolId(record?.toolId) ?? val ?? '-'}
      </Link>
        )
      }
    },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 110,
      render: (status) => {
        const s = String(status ?? '').toLowerCase();
        const n = Number(status);
        const isSuccess = s === 'success' || n === 1;
        const isFail = s === 'fail' || s === 'failed' || n === 2;
        const isLoading = s === 'pending' || n === 0;
        if (isLoading) {
          return (
            <Tag color="blue" className="rounded-full">
              <Space size={4}>
                <LoadingOutlined spin />
                <span>生成中</span>
              </Space>
            </Tag>
          );
        }
        const color = isSuccess ? 'green' : isFail ? 'red' : 'default';
        const text = isSuccess ? '成功' : isFail ? '失败' : (status != null && status !== '' ? String(status) : '-');
        return (
          <Tag color={color} className="rounded-full">
            {text}
          </Tag>
        );
      },
    },
    {
      title: '输出',
      dataIndex: 'output',
      key: 'output',
      width: 120,
      render: (val, record) => {
        const url = record?.outputResult?.files?.[0]?.url ?? val;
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
      width: 80,
      render: (val, record) => record.processingTime+'秒',
    },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      key: 'createdAt',
      width: 200,
      render: (val, record) => formatDateTime(val ?? record?.createTime ?? record?.createdAt),
    },
    {
      title: '操作',
      key: 'actions',
      width: 80,
      fixed: 'right',
      render: (_, record) => (
        <Button
          type="text"
          size="small"
          icon={<ShareAltOutlined />}
          onClick={() => handleShareOne(record)}
        />
      ),
    },
  ];

  const tableScrollX = 280 + 260 + 110 + 120 + 200 + 80;
  const tableScrollY = 420;

  return (
    <Modal
      title="工具使用详情"
      open={open}
      onCancel={onClose}
      footer={null}
      width={1120}
      className="tool-usage-modal"
      styles={{ body: { padding: 0 } }}
    >
      <div className="min-h-[400px]">
        {/* 筛选区 */}
        <div className="p-4 border-b border-gray-200 space-y-3">
          <div className="flex flex-wrap items-center gap-3">
          <DatePicker.RangePicker
            placeholder={['开始时间', '结束时间']}
              value={filters.dateRange}
              onChange={(dates) => setFilters((f) => ({ ...f, dateRange: dates && dates.length === 2 ? dates : null }))}
             
            />
            
            <span className="text-sm text-gray-600">任务状态：</span>
            <Select
              value={filters.status}
              onChange={(v) => setFilters((f) => ({ ...f, status: v }))}
              options={statusOptions}
              className="w-28"
            />
            <Button icon={<ReloadOutlined />} onClick={onReset}>
              重置
            </Button>
            <Button type="primary" icon={<SearchOutlined />} onClick={onSearch}>
              搜索
            </Button>
          </div>
        </div>

        {/* 表格：横向滚动避免超边 */}
        <div className="p-4 w-full overflow-hidden">
          <Table
            columns={columns}
            dataSource={displayRecords}
            rowKey={(r) => r?.id ?? r?.taskId ?? Math.random()}
            loading={loading}
            scroll={{ x: tableScrollX, y: tableScrollY }}
            pagination={{
              current: pagination.current,
              pageSize: pagination.pageSize,
              total,
              showSizeChanger: true,
              showTotal: (t) => `共 ${t} 条`,
              pageSizeOptions: ['10', '20'],
            }}
            onChange={handleTableChange}
            locale={{ emptyText: <Empty description="暂无使用记录" /> }}
          />
        </div>
      </div>
    </Modal>
  );
};

export default ToolUsageModal;
