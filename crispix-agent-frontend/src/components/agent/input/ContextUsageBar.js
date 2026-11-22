import React, { useState } from 'react';
import { Popover, Progress } from 'antd';

const COLOR_MAP = {
  systemBase: '#6366f1',
  tools:      '#3b82f6',
  files:      '#06b6d4',
  skill:      '#10b981',
  memory:     '#f59e0b',
  history:    '#94a3b8',
};

const LABEL_MAP = {
  systemBase: '系统提示词',
  tools:      '工具',
  files:      '文件清单',
  skill:      'Skill',
  memory:     '上下文记忆',
  history:    '对话历史',
};

// contextWarning 对应的提示文案（v7 方案 §6.3）
const WARNING_TEXT = {
  partial:    '上下文较满，早期历史已折叠（模型仍能看到最近 6 轮完整记录）',
  compressed: '上下文接近上限，早期历史已压缩。如需保留完整记忆，建议开启新会话',
};
const WARNING_COLOR = {
  partial:    '#f59e0b',
  compressed: '#ef4444',
};

// 圆环颜色：基于峰值 peakUsagePercent（单调增长）
function getRingColor(pct) {
  if (pct >= 90) return '#ef4444';
  if (pct >= 80) return '#f59e0b';
  return '#3b82f6';
}

function formatTokens(n = 0) {
  if (n >= 1000) return `${(n / 1000).toFixed(1)}k`;
  return String(n);
}

// ── Popover 浮层明细面板 ─────────────────────────────────
const PanelContent = ({
  peakUsagePercent,
  peakTotalTokens,
  usagePercent,
  totalTokens,
  effectiveMaxTokens,
  components,
  contextWarning,
}) => {
  const peak = peakUsagePercent ?? usagePercent ?? 0;
  const peakTokens = peakTotalTokens ?? totalTokens ?? 0;
  const current = usagePercent ?? 0;
  const remainTokens = Math.max(0, effectiveMaxTokens - totalTokens);

  return (
    <div style={{ width: 310, padding: '2px 0' }}>
      {/* 标题：峰值（主）+ 本轮（副） */}
      <div style={{ fontSize: 12, fontWeight: 600, color: '#e5e7eb', marginBottom: 4 }}>
        上下文窗口用量
      </div>
      <div style={{ fontSize: 11, color: '#6b7280', marginBottom: 10 }}>
        会话峰值&nbsp;
        <span style={{ color: getRingColor(peak), fontWeight: 700 }}>
          {peak.toFixed(1)}%
        </span>
        &nbsp;（{formatTokens(peakTokens)} / {formatTokens(effectiveMaxTokens)} tokens）
      </div>

      {/* 总览数字卡片：本轮 step 快照 */}
      <div style={{
        display: 'grid',
        gridTemplateColumns: '1fr 1fr 1fr',
        gap: 6,
        marginBottom: 12,
      }}>
        {[
          { label: '本轮已用', value: formatTokens(totalTokens), sub: `${current.toFixed(1)}%`, color: getRingColor(current) },
          { label: '剩余可用', value: formatTokens(remainTokens), sub: `${(100 - current).toFixed(1)}%`, color: '#9ca3af' },
          { label: '有效上限', value: formatTokens(effectiveMaxTokens), sub: '= 标称 × 65%', color: '#6b7280' },
        ].map(card => (
          <div key={card.label} style={{
            background: '#111827',
            borderRadius: 6,
            padding: '7px 8px',
            textAlign: 'center',
          }}>
            <div style={{ fontSize: 10, color: '#6b7280', marginBottom: 3 }}>{card.label}</div>
            <div style={{ fontSize: 13, fontWeight: 700, color: card.color }}>{card.value}</div>
            <div style={{ fontSize: 10, color: '#4b5563', marginTop: 2 }}>{card.sub}</div>
          </div>
        ))}
      </div>

      {/* 堆叠色条（宽度相对 effectiveMaxTokens） */}
      {components.length > 0 && (
        <div style={{
          display: 'flex',
          height: 10,
          borderRadius: 5,
          overflow: 'hidden',
          background: '#374151',
          marginBottom: 4,
        }}>
          {components.filter(c => c.tokens > 0).map(c => (
            <div
              key={c.name}
              style={{
                width: `${(c.tokens / effectiveMaxTokens) * 100}%`,
                background: COLOR_MAP[c.name] ?? '#6b7280',
                minWidth: 2,
              }}
            />
          ))}
        </div>
      )}

      <div style={{ fontSize: 10, color: '#4b5563', textAlign: 'right', marginBottom: 12 }}>
        条形宽度 = 各分量占有效窗口（{formatTokens(effectiveMaxTokens)}）的比例
      </div>

      {/* 分割线 + 列表表头 */}
      <div style={{
        display: 'flex', alignItems: 'center', gap: 8,
        marginBottom: 6, paddingBottom: 5,
        borderBottom: '1px solid #374151',
      }}>
        <div style={{ width: 8, flexShrink: 0 }} />
        <span style={{ flex: 1, fontSize: 10, color: '#4b5563' }}>分量</span>
        <span style={{ fontSize: 10, color: '#4b5563', width: 64, textAlign: 'right', flexShrink: 0 }}>tokens</span>
        <span style={{ fontSize: 10, color: '#4b5563', width: 48, textAlign: 'right', flexShrink: 0 }}>占已用</span>
        <span style={{ fontSize: 10, color: '#4b5563', width: 42, textAlign: 'right', flexShrink: 0 }}>占窗口</span>
      </div>

      {/* 各分量明细行 */}
      {components.map(({ name, label, tokens, percent }) => {
        const ofWindow = effectiveMaxTokens > 0 ? (tokens / effectiveMaxTokens) * 100 : 0;
        return (
          <div key={name} style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 7 }}>
            <div style={{
              width: 8, height: 8, borderRadius: 2,
              background: COLOR_MAP[name] ?? '#6b7280', flexShrink: 0,
            }} />
            <span style={{ flex: 1, fontSize: 11, color: '#d1d5db' }}>
              {label || LABEL_MAP[name] || name}
            </span>
            <span style={{ fontSize: 11, color: '#9ca3af', width: 64, textAlign: 'right', flexShrink: 0 }}>
              {tokens?.toLocaleString?.() ?? 0}
            </span>
            <span style={{ fontSize: 11, color: '#6b7280', width: 48, textAlign: 'right', flexShrink: 0 }}>
              {percent?.toFixed(1)}%
            </span>
            <span style={{ fontSize: 11, color: '#4b5563', width: 42, textAlign: 'right', flexShrink: 0 }}>
              {ofWindow.toFixed(1)}%
            </span>
          </div>
        );
      })}

      {/* contextWarning 压缩状态提示（v7） */}
      {contextWarning && WARNING_TEXT[contextWarning] && (
        <div style={{
          marginTop: 10, paddingTop: 8,
          borderTop: '1px solid #374151',
          fontSize: 11,
          color: WARNING_COLOR[contextWarning] ?? '#f59e0b',
          lineHeight: 1.5,
        }}>
          {contextWarning === 'compressed' ? '⚠ ' : '⚡ '}
          {WARNING_TEXT[contextWarning]}
        </div>
      )}
    </div>
  );
};

// ── 主组件 ────────────────────────────────────────────────
const ContextUsageBar = ({ contextUsage }) => {
  const [open, setOpen] = useState(false);

  if (!contextUsage) return null;

  const {
    usagePercent = 0,
    peakUsagePercent,      // v7：会话峰值，优先用于圆环（单调增长）
    peakTotalTokens,
    totalTokens = 0,
    effectiveMaxTokens = 0,
    components = [],
    contextWarning = null,
  } = contextUsage;

  // 圆环百分比 = 会话峰值（只增不减）；降级到本轮 usagePercent
  const ringPct = peakUsagePercent != null ? peakUsagePercent : usagePercent;
  const clampedRing = Math.min(ringPct, 100);
  const ringColor = getRingColor(ringPct);
  const isWarn = ringPct >= 80;

  return (
    <Popover
      open={open}
      onOpenChange={setOpen}
      trigger={['hover', 'click']}
      placement="topRight"
      color="#1f2937"
      overlayInnerStyle={{ padding: '12px 14px' }}
      content={
        <PanelContent
          peakUsagePercent={ringPct}
          peakTotalTokens={peakTotalTokens}
          usagePercent={usagePercent}
          totalTokens={totalTokens}
          effectiveMaxTokens={effectiveMaxTokens}
          components={components}
          contextWarning={contextWarning}
        />
      }
    >
      {/* 触发区域：圆形进度条（峰值） */}
      <div
        style={{
          display: 'inline-flex',
          alignItems: 'center',
          gap: 8,
          padding: '4px 14px 2px',
          cursor: 'pointer',
          userSelect: 'none',
        }}
      >
        <Progress
          type="circle"
          percent={parseFloat(clampedRing.toFixed(1))}
          size={35}
          strokeWidth={9}
          strokeColor={ringColor}
          trailColor="#e5e7eb"
          format={(pct) => (
            <span style={{ fontSize: 9, fontWeight: 700, color: isWarn ? ringColor : '#595959' }}>
              {pct}%
            </span>
          )}
        />
      </div>
    </Popover>
  );
};

export default ContextUsageBar;
