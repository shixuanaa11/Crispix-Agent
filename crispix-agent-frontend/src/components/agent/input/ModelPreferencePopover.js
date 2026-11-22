'use client';

import React, { useEffect, useMemo, useState } from 'react';
import { Popover, Button, Tooltip, Switch, Spin, Empty } from 'antd';
import { AppstoreOutlined, CheckOutlined } from '@ant-design/icons';
import request from '@/utils/request';

const TOOLTIP_MODEL_PREFERENCE = '模型偏好：选择使用的工具（可多选）';

const sectionTitleStyle = { fontSize: 13, color: 'rgba(0,0,0,0.45)', marginBottom: 8, marginTop: 4 };
const listStyle = { display: 'flex', flexDirection: 'column', gap: 4 };

function ModelItem({ model, selected, onSelect }) {
  return (
    <div
      role="button"
      tabIndex={0}
      onClick={() => onSelect(model.id)}
      onKeyDown={(e) => e.key === 'Enter' && onSelect(model.id)}
      style={{
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'space-between',
        padding: '10px 12px',
        borderRadius: 8,
        cursor: 'pointer',
        background: selected ? 'rgba(22,119,255,0.08)' : 'transparent',
        border: `1px solid ${selected ? 'rgba(22,119,255,0.3)' : 'transparent'}`,
      }}
    >
      <div style={{ minWidth: 0 }}>
        <div
          style={{
            fontWeight: 500,
            color: 'rgba(0,0,0,0.88)',
            whiteSpace: 'nowrap',
            overflow: 'hidden',
            textOverflow: 'ellipsis',
          }}
        >
          {model.name}
        </div>
        <div
          style={{
            fontSize: 12,
            color: 'rgba(0,0,0,0.45)',
            marginTop: 2,
            overflow: 'hidden',
            display: '-webkit-box',
            WebkitLineClamp: 3,
            WebkitBoxOrient: 'vertical',
            lineHeight: 1.35,
          }}
        >
          {model.description}
        </div>
      </div>
      {selected && <CheckOutlined style={{ color: '#1677ff', marginLeft: 8 }} />}
    </div>
  );
}

const AUTO_HINT = '开启后由模型智能判断使用哪个模型';

/**
 * 模型偏好弹层：图像生成栏，下拉滑动选择模型；支持自动模式
 */
export default function ModelPreferencePopover({
  toolIds,
  onToolIdsChange,
  modelAuto = true,
  onModelAutoChange,
}) {
  const [popoverOpen, setPopoverOpen] = useState(false);
  const [modelOptions, setModelOptions] = useState([]);
  const [loading, setLoading] = useState(false);
  const [loadFailed, setLoadFailed] = useState(false);

  const fetchModels = async () => {
    setLoading(true);
    setLoadFailed(false);
    try {
      const res = await request.get('/agent/selectable-tools');
      const raw = res?.data ?? res;
      const list = Array.isArray(raw)
        ? raw
        : (Array.isArray(raw?.models) ? raw.models : (Array.isArray(raw?.items) ? raw.items : []));

      const pickToolId = (item) =>item?.id ;

      const normalized = (list || [])
        .map((item) => {
          const id = pickToolId(item);
          if (!id) return null;
          return {
            id: String(id),
            name: item?.name ?? item?.label ?? String(id),
            description: item?.description ?? item?.desc ?? '',
          };
        })
        .filter(Boolean);

      const deduped = [];
      const seen = new Set();
      for (const opt of normalized) {
        const k = String(opt.id).trim().toLowerCase();
        if (seen.has(k)) continue;
        seen.add(k);
        deduped.push(opt);
      }

      setModelOptions(deduped);
    } catch (e) {
      setLoadFailed(true);
      setModelOptions([]);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    if (!popoverOpen) return;
    if (modelOptions.length > 0 || loading) return;
    fetchModels();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [popoverOpen]);

  const selectedIds = Array.isArray(toolIds)
    ? toolIds
    : (toolIds ? [toolIds] : []);

  const toggleToolId = (id) => {
    const next = selectedIds.includes(id)
      ? selectedIds.filter((x) => x !== id)
      : [...selectedIds, id];
    onToolIdsChange(next);
  };

  const visibleOptions = useMemo(() => modelOptions, [modelOptions]);

  const content = (
    <div
      style={{
        minWidth: 400,
        maxWidth: 420,
        padding: '12px 0',
        background: 'rgba(255,255,255,0.98)',
        borderRadius: 12,
        boxShadow: '0 8px 24px rgba(0,0,0,0.12)',
        border: '1px solid rgba(0,0,0,0.06)',
      }}
    >
      <div
        style={{
          padding: '0 16px 12px',
          borderBottom: '1px solid rgba(0,0,0,0.06)',
          marginBottom: 8,
        }}
      >
        <div
          style={{
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: 12,
          }}
        >
          <div style={{ fontSize: 15, fontWeight: 600, color: 'rgba(0,0,0,0.88)' }}>
            模型偏好
          </div>
          {typeof onModelAutoChange === 'function' && (
            <Tooltip title={AUTO_HINT} placement="top">
              <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6, fontSize: 13, color: 'rgba(0,0,0,0.65)', cursor: 'help' }}>
                自动模式
                <Switch size="small" checked={modelAuto} onChange={onModelAutoChange} />
              </span>
            </Tooltip>
          )}
        </div>
        
      </div>
      <div
        style={{
          padding: '0 12px',
          maxHeight: 320,
          overflowY: 'auto',
          ...(modelAuto
            ? { pointerEvents: 'none', opacity: 0.55 }
            : {}),
        }}
      >
        <div style={sectionTitleStyle}>可选工具</div>
        <Spin spinning={loading}>
          {loadFailed ? (
            <div style={{ padding: '8px 4px', color: 'rgba(0,0,0,0.45)', fontSize: 12 }}>
              加载模型列表失败，请稍后重试。
              <Button type="link" size="small" onClick={fetchModels} style={{ paddingInline: 4 }}>
                重试
              </Button>
            </div>
          ) : visibleOptions.length === 0 ? (
            <div style={{ padding: '8px 0' }}>
              <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无可选模型" />
            </div>
          ) : (
            <div style={listStyle}>
              {visibleOptions.map((m) => (
                <ModelItem
                  key={`gen-${m.id}`}
                  model={m}
                  selected={selectedIds.includes(m.id)}
                  onSelect={toggleToolId}
                />
              ))}
            </div>
          )}
        </Spin>
      </div>
    </div>
  );

  return (
    <Popover
      open={popoverOpen}
      onOpenChange={setPopoverOpen}
      trigger="click"
      content={content}
      placement="topLeft"
    >
      <Tooltip title={TOOLTIP_MODEL_PREFERENCE} placement="top">
        <Button icon={<AppstoreOutlined />} />
      </Tooltip>
    </Popover>
  );
}
