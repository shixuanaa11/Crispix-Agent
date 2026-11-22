'use client';

/**
 * 模糊渐变背景组件
 * 5 个渐变球：左上、中上、右上、右下、左下（左下为白色/浅色光晕，使过渡更自然）
 * 通过 preset 选择预设风格，或通过 colors 自定义（至少 4 个，第 5 个可选，缺省时用默认左下白）
 */
const BOTTOM_LEFT_WHITE = {
  position: '-bottom-[20%] -left-[10%]',
  size: 'w-[70%] h-[50%]',
  color: 'rgba(255,255,255,1)',
  blur: 80,
  opacity: 100,
  mixBlend: '',
};

const PRESETS = {
  // 工具列表页同款：暖黄 + 绿 + 青 + 淡蓝 + 左下白
  toolList: [
    { position: '-top-[10%] -left-[10%]', size: 'w-[70%] h-[70%]', color: '#FDF6D5', blur: 100, opacity: 90 },
    { position: 'top-[5%] left-[30%]', size: 'w-[60%] h-[60%]', color: '#E2F6D1', blur: 110, opacity: 80 },
    { position: '-top-[10%] -right-[10%]', size: 'w-[60%] h-[70%]', color: '#B8EFE9', blur: 120, opacity: 80 },
    { position: 'bottom-0 right-0', size: 'w-[60%] h-[60%]', color: '#D9F5F9', blur: 120, opacity: 60 },
    BOTTOM_LEFT_WHITE,
  ],
  // 蓝色系
  blue: [
    { position: '-top-[10%] -left-[10%]', size: 'w-[70%] h-[70%]', color: 'rgba(191,219,254,0.9)', blur: 100, opacity: 90 },
    { position: 'top-[5%] left-[30%]', size: 'w-[60%] h-[60%]', color: 'rgba(186,230,253,0.8)', blur: 110, opacity: 80 },
    { position: '-top-[10%] -right-[10%]', size: 'w-[60%] h-[70%]', color: 'rgba(165,243,252,0.8)', blur: 120, opacity: 80 },
    { position: 'bottom-0 right-0', size: 'w-[60%] h-[60%]', color: 'rgba(207,250,254,0.6)', blur: 120, opacity: 60 },
    BOTTOM_LEFT_WHITE,
  ],
  // 绿色系
  green: [
    { position: '-top-[10%] -left-[10%]', size: 'w-[70%] h-[70%]', color: 'rgba(220,252,231,0.9)', blur: 100, opacity: 90 },
    { position: 'top-[5%] left-[30%]', size: 'w-[60%] h-[60%]', color: 'rgba(187,247,208,0.8)', blur: 110, opacity: 80 },
    { position: '-top-[10%] -right-[10%]', size: 'w-[60%] h-[70%]', color: 'rgba(167,243,208,0.8)', blur: 120, opacity: 80 },
    { position: 'bottom-0 right-0', size: 'w-[60%] h-[60%]', color: 'rgba(153,246,228,0.6)', blur: 120, opacity: 60 },
    BOTTOM_LEFT_WHITE,
  ],
  // 橙色/暖色系
  orange: [
    { position: '-top-[10%] -left-[10%]', size: 'w-[70%] h-[70%]', color: 'rgba(255,237,213,0.9)', blur: 100, opacity: 90 },
    { position: 'top-[5%] left-[30%]', size: 'w-[60%] h-[60%]', color: 'rgba(254,215,170,0.8)', blur: 110, opacity: 80 },
    { position: '-top-[10%] -right-[10%]', size: 'w-[60%] h-[70%]', color: 'rgba(253,186,116,0.8)', blur: 120, opacity: 80 },
    { position: 'bottom-0 right-0', size: 'w-[60%] h-[60%]', color: 'rgba(254,243,199,0.6)', blur: 120, opacity: 60 },
    BOTTOM_LEFT_WHITE,
  ],
  // 紫色系
  purple: [
    { position: '-top-[10%] -left-[10%]', size: 'w-[70%] h-[70%]', color: 'rgba(243,232,255,0.9)', blur: 100, opacity: 90 },
    { position: 'top-[5%] left-[30%]', size: 'w-[60%] h-[60%]', color: 'rgba(233,213,255,0.8)', blur: 110, opacity: 80 },
    { position: '-top-[10%] -right-[10%]', size: 'w-[60%] h-[70%]', color: 'rgba(221,214,254,0.8)', blur: 120, opacity: 80 },
    { position: 'bottom-0 right-0', size: 'w-[60%] h-[60%]', color: 'rgba(250,240,230,0.6)', blur: 120, opacity: 60 },
    BOTTOM_LEFT_WHITE,
  ],
  // 黄色系（表情包等）
  yellow: [
    { position: '-top-[10%] -left-[10%]', size: 'w-[70%] h-[70%]', color: 'rgba(254,249,195,0.9)', blur: 100, opacity: 90 },
    { position: 'top-[5%] left-[30%]', size: 'w-[60%] h-[60%]', color: 'rgba(254,243,199,0.8)', blur: 110, opacity: 80 },
    { position: '-top-[10%] -right-[10%]', size: 'w-[60%] h-[70%]', color: 'rgba(253,230,138,0.8)', blur: 120, opacity: 80 },
    { position: 'bottom-0 right-0', size: 'w-[60%] h-[60%]', color: 'rgba(254,240,138,0.6)', blur: 120, opacity: 60 },
    BOTTOM_LEFT_WHITE,
  ],
};

const NOISE_DATA_URL = `url("data:image/svg+xml,%3Csvg viewBox='0 0 200 200' xmlns='http://www.w3.org/2000/svg'%3E%3Cfilter id='noiseFilter'%3E%3CfeTurbulence type='fractalNoise' baseFrequency='0.65' numOctaves='3' stitchTiles='stitch'/%3E%3C/filter%3E%3Crect width='100%25' height='100%25' filter='url(%23noiseFilter)'/%3E%3C/svg%3E")`;

/**
 * @param {string} [preset='toolList'] - 预设名：toolList | blue | green | orange | purple | yellow
 * @param {Array<{ position?: string, size?: string, color: string, blur?: number, opacity?: number, mixBlend?: string }>} [colors] - 自定义 4 或 5 个球（顺序：左上、中上、右上、右下、左下），缺第 5 个时自动补左下白
 * @param {string} [className] - 最外层 div 的 className
 * @param {string} [mixBlend] - 默认 mix-blend 类，单条可覆写
 * @param {boolean} [noise] - 是否叠加噪点纹理，减轻渐变条带
 */
export default function BlurGradientBackground({ preset = 'toolList', colors: customColors, className = '', mixBlend = 'mix-blend-multiply', noise = false }) {
  const basePreset = PRESETS[preset] || PRESETS.toolList;
  const items =
    customColors && customColors.length >= 4
      ? customColors.map((c, i) => {
          const def = basePreset[i] || BOTTOM_LEFT_WHITE;
          return {
            position: c.position ?? def.position,
            size: c.size ?? def.size,
            color: c.color,
            blur: c.blur ?? def.blur,
            opacity: c.opacity ?? def.opacity,
            mixBlend: c.mixBlend !== undefined ? c.mixBlend : mixBlend,
          };
        })
      : basePreset;

  const resolvedItems = items.length === 4 ? [...items, { ...BOTTOM_LEFT_WHITE, mixBlend: '' }] : items;

  return (
    <div className={`fixed inset-0 pointer-events-none z-0 overflow-hidden select-none ${className}`.trim()}>
      {resolvedItems.map((item, i) => (
        <div
          key={i}
          className={`absolute ${item.position} ${item.size} rounded-full ${item.mixBlend ?? mixBlend}`.trim()}
          style={{
            backgroundColor: item.color,
            opacity: item.opacity / 100,
            filter: `blur(${item.blur}px)`,
          }}
        />
      ))}
      {noise && (
        <div
          className="absolute inset-0 opacity-[0.03] pointer-events-none"
          style={{ backgroundImage: NOISE_DATA_URL }}
        />
      )}
    </div>
  );
}

export { PRESETS, BOTTOM_LEFT_WHITE };
