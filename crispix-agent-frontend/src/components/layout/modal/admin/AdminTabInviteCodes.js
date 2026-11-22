'use client';

import { useState, useCallback, useEffect } from 'react';
import {
  Modal,
  Table,
  Button,
  message,
  Empty,
  Tag,
  Form,
  InputNumber,
  Switch,
  Select,
  Input,
  Typography,
} from 'antd';
import { PlusOutlined, SearchOutlined } from '@ant-design/icons';

const { Paragraph } = Typography;
import { generateInviteCode, queryInviteCodeList } from '@/api/admin';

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

const TAB_KEY = 'invite-codes';

export default function AdminTabInviteCodes({ activeTab, open }) {
  const [list, setList] = useState([]);
  const [loading, setLoading] = useState(false);
  const [generating, setGenerating] = useState(false);
  const [generateModalOpen, setGenerateModalOpen] = useState(false);
  const [form] = Form.useForm();
  const [pagination, setPagination] = useState({ current: 1, pageSize: 10, total: 0 });
  const [statusFilter, setStatusFilter] = useState(null);
  const [filters, setFilters] = useState({ code: '', usedByUserId: '' });

  const fetchList = useCallback(async (current = 1, size = 10, status = null) => {
    setLoading(true);
    try {
      const data = await queryInviteCodeList({
        current,
        size,
        status,
        code: filters.code?.trim() || undefined,
        usedByUserId: filters.usedByUserId?.trim() || undefined,
      });
      const records = data?.records ?? data?.list ?? (Array.isArray(data) ? data : []);
      const total = data?.total ?? (Array.isArray(data) ? data.length : 0);
      setList(Array.isArray(records) ? records : []);
      setPagination((prev) => ({ ...prev, current, pageSize: size, total }));
    } catch (err) {
      message.error('获取邀请码列表失败');
      console.error(err);
      setList([]);
      setPagination((prev) => ({ ...prev, total: 0 }));
    } finally {
      setLoading(false);
    }
  }, [filters.code, filters.usedByUserId]);

  useEffect(() => {
    if (open && activeTab === TAB_KEY) {
      fetchList(1, pagination.pageSize, statusFilter);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, activeTab]);

  const handleOpenGenerateModal = () => {
    form.setFieldsValue({ count: 1, expireDays: null, hasExpireDays: false, memberDurationDays: null, hasMemberDuration: false });
    setGenerateModalOpen(true);
  };

  const handleGenerate = async () => {
    try {
      const values = await form.validateFields();
      const { count, expireDays, hasExpireDays, memberDurationDays, hasMemberDuration } = values;
      setGenerating(true);
      const data = await generateInviteCode({
        count,
        expireDays: hasExpireDays ? expireDays : null,
        memberDurationDays: hasMemberDuration ? memberDurationDays : null,
      });
      if (Array.isArray(data) && data.length > 0) {
        message.success(`成功生成 ${data.length} 个邀请码`);
      } else {
        message.success('邀请码生成成功');
      }
      setGenerateModalOpen(false);
      form.resetFields();
      await fetchList(1, pagination.pageSize, statusFilter);
    } catch (err) {
      if (err.errorFields) return;
      message.error('生成邀请码失败');
      console.error(err);
    } finally {
      setGenerating(false);
    }
  };

  const handleTableChange = (newPagination) => {
    setPagination((prev) => ({ ...prev, current: newPagination.current, pageSize: newPagination.pageSize }));
    fetchList(newPagination.current, newPagination.pageSize, statusFilter);
  };

  const handleStatusChange = (value) => {
    setStatusFilter(value);
    setPagination((prev) => ({ ...prev, current: 1 }));
    fetchList(1, pagination.pageSize, value);
  };

  const handleSearch = () => {
    setPagination((prev) => ({ ...prev, current: 1 }));
    fetchList(1, pagination.pageSize, statusFilter);
  };

  const columns = [
    { title: 'ID', dataIndex: 'id', key: 'id', width: 70, fixed: 'left' },
    {
      title: '邀请码',
      dataIndex: 'code',
      key: 'code',
      width: 180,
      fixed: 'left',
      render: (text) => (
        <Paragraph copyable style={{ marginBottom: 0 }}>
          {text || '-'}
        </Paragraph>
      ),
    },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 90,
      render: (status) => {
        const map = { 0: { color: 'green', text: '未使用' }, 1: { color: 'default', text: '已使用' } };
        const t = map[status] || { color: 'default', text: '未知' };
        return <Tag color={t.color}>{t.text}</Tag>;
      },
    },
    { title: '创建时间', dataIndex: 'createdAt', key: 'createdAt', width: 160, render: formatDateTime },
    { title: '过期时间', dataIndex: 'expireAt', key: 'expireAt', width: 160, render: (t) => (t ? formatDateTime(t) : '永不过期') },
    {
      title: '会员有效天数',
      dataIndex: 'memberDurationDays',
      key: 'memberDurationDays',
      width: 110,
      render: (v) => (v != null ? `${v} 天` : '永久'),
    },
    { title: '使用时间', dataIndex: 'usedAt', key: 'usedAt', width: 160, render: formatDateTime },
    {
      title: '使用者ID',
      dataIndex: 'usedByUserId',
      key: 'usedByUserId',
      width: 180,
      ellipsis: false,
      render: (t) => (
        <Paragraph copyable style={{ marginBottom: 0 }}>
          {t || '-'}
        </Paragraph>
      ),
    },
    {
      title: '创建者ID',
      dataIndex: 'createdBy',
      key: 'createdBy',
      width: 180,
      ellipsis: false,
      render: (t) => (
        <Paragraph copyable style={{ marginBottom: 0 }}>
          {t || '-'}
        </Paragraph>
      ),
    },
  ];

  return (
    <>
      <div className="py-4">
        <div className="mb-4 flex flex-wrap items-center gap-3">
          <Input
            placeholder="邀请码"
            value={filters.code}
            onChange={(e) => setFilters((f) => ({ ...f, code: e.target.value }))}
            style={{ width: 160 }}
            allowClear
          />
          <Input
            placeholder="被使用用户ID"
            value={filters.usedByUserId}
            onChange={(e) => setFilters((f) => ({ ...f, usedByUserId: e.target.value }))}
            style={{ width: 180 }}
            allowClear
          />
          <Select
            placeholder="筛选状态"
            allowClear
            style={{ width: 150 }}
            value={statusFilter}
            onChange={handleStatusChange}
            options={[
              { label: '全部', value: null },
              { label: '未使用', value: 0 },
              { label: '已使用', value: 1 },
            ]}
          />
          <Button type="primary" icon={<SearchOutlined />} onClick={handleSearch}>
            搜索
          </Button>
          <Button  icon={<PlusOutlined />} onClick={handleOpenGenerateModal}>
            生成邀请码
          </Button>
        </div>
        <Table
          columns={columns}
          dataSource={list}
          rowKey={(record) => record.id}
          loading={loading}
          scroll={{ x: 1200, y: 400 }}
          pagination={{
            current: pagination.current,
            pageSize: pagination.pageSize,
            total: pagination.total,
            showSizeChanger: true,
            showTotal: (total) => `共 ${total} 条记录`,
            pageSizeOptions: ['10', '20', '50', '100'],
          }}
          onChange={handleTableChange}
          locale={{ emptyText: <Empty description="暂无邀请码" /> }}
        />
      </div>

      <Modal
        title="生成邀请码"
        open={generateModalOpen}
        onCancel={() => { setGenerateModalOpen(false); form.resetFields(); }}
        onOk={handleGenerate}
        confirmLoading={generating}
        okText="生成"
        cancelText="取消"
      >
        <Form form={form} layout="vertical" initialValues={{ count: 1, expireDays: null, hasExpireDays: false, memberDurationDays: null, hasMemberDuration: false }}>
          <Form.Item
            label="生成数量"
            name="count"
            rules={[
              { required: true, message: '请输入生成数量' },
              { type: 'number', min: 1, max: 100, message: '数量范围：1-100' },
            ]}
          >
            <InputNumber min={1} max={100} style={{ width: '100%' }} placeholder="请输入生成数量（1-100）" />
          </Form.Item>
          <Form.Item label="邀请码可被使用的天数" name="hasExpireDays" valuePropName="checked">
            <Switch checkedChildren="设置" unCheckedChildren="永不过期" />
          </Form.Item>
          <Form.Item noStyle shouldUpdate={(prev, cur) => prev.hasExpireDays !== cur.hasExpireDays}>
            {({ getFieldValue }) =>
              getFieldValue('hasExpireDays') ? (
                <Form.Item
                  label="过期天数（天）"
                  name="expireDays"
                  rules={[
                    { required: true, message: '请输入过期天数' },
                    { type: 'number', min: 1, message: '过期天数必须大于0' },
                  ]}
                >
                  <InputNumber min={1} style={{ width: '100%' }} placeholder="邀请码可被使用的天数" />
                </Form.Item>
              ) : null
            }
          </Form.Item>
          <Form.Item label="激活后会员有效天数" name="hasMemberDuration" valuePropName="checked">
            <Switch checkedChildren="设置" unCheckedChildren="永久会员" />
          </Form.Item>
          <Form.Item noStyle shouldUpdate={(prev, cur) => prev.hasMemberDuration !== cur.hasMemberDuration}>
            {({ getFieldValue }) =>
              getFieldValue('hasMemberDuration') ? (
                <Form.Item
                  label="会员有效天数（天）"
                  name="memberDurationDays"
                  rules={[
                    { required: true, message: '请输入会员有效天数' },
                    { type: 'number', min: 1, message: '有效天数必须大于0' },
                  ]}
                >
                  <InputNumber min={1} style={{ width: '100%' }} placeholder="激活后会员有效天数" />
                </Form.Item>
              ) : null
            }
          </Form.Item>
        </Form>
      </Modal>
    </>
  );
}
