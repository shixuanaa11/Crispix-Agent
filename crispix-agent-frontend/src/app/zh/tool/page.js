'use client';

import { useState, useMemo } from 'react';
import { Card, Tabs, Input, Empty, Tag } from 'antd';
import { SearchOutlined, ShoppingOutlined } from '@ant-design/icons';
import { motion } from 'framer-motion';
import Link from 'next/link';
import { 
  FileImageOutlined, 
  AppstoreOutlined, 
  StarOutlined, 
  ToolOutlined,
  ThunderboltOutlined,
  CheckCircleOutlined,
  ScissorOutlined,
  BgColorsOutlined,
  PictureOutlined,
  ExpandOutlined,
  MergeCellsOutlined,
  SwapOutlined,
  CompressOutlined,
  FormatPainterOutlined,
  IdcardOutlined,
  GlobalOutlined,
  GiftOutlined,
  CrownOutlined,
  SmileOutlined,
  ShopOutlined,
  FileSearchOutlined,
  EnvironmentOutlined
} from '@ant-design/icons';
import { Zap, Sparkles } from 'lucide-react';
import { getToolIds } from '@/config/toolsConfig';
import BlurGradientBackground from '@/components/tool/BlurGradientBackground';

// 工具数据配置：name 为路由标识，与动态路由 /zh/tool/[toolId] 对应
const toolsData = [
  // 图像处理类
  {
    name: 'image-upscale',
    title: '图像超分',
    description: 'AI超分辨率技术，一键提升图像清晰度，还原细节',
    icon: <FileImageOutlined />,
    category: 'image-processing',
    color: 'blue',
    gradient: 'from-blue-500 to-cyan-500',
    imgUrl: 'https://cos.crispix.fun/upload/webp/2026-02-07_2h5cu5thoyg02jf6.webp?imageMogr2/format/webp',
    badges: ['热门']
  },
  {
    name: 'seedvr2',
    title: '超清增强',
    description: '比图像超分更进一步（SeedVR2）：清晰度增强、降噪、去伪影，支持 2K/4K/8K，支持自选输出格式',
    icon: <ThunderboltOutlined />,
    category: 'image-processing',
    color: 'blue',
    gradient: 'from-blue-500 to-cyan-500',
    imgUrl: 'https://cos.crispix.fun/upload/webp/2026-02-07_98ni49nj86s4jmk1.jpeg?imageMogr2/format/webp',
    badges: ['专业','定制工作流']
  },
  {
    name: 'image-layered',
    title: '图像分层',
    description: '智能语义分割，自动分离主体与背景，支持精细编辑',
    icon: <AppstoreOutlined />,
    category: 'image-processing',
    color: 'green',
    gradient: 'from-green-500 to-emerald-500',
    imgUrl: 'https://images.unsplash.com/photo-1611224923853-80b023f02d71?ixlib=rb-4.0.3&auto=format&fit=crop&w=800&q=80',
    badges: ['新品']
  },
  {
    name: 'product-refinement',
    title: '电商产品精修',
    description: '生成用户上传图片产品的白底正视图，让产品变得更有质感和崭新',
    icon: <ShoppingOutlined />,
    category: 'ecommerce',
    color: 'orange',
    gradient: 'from-blue-500 to-cyan-500',
    imgUrl: 'https://cos.crispix.fun/upload/webp/2026-02-08_lq2lszmzm45z8bbm.jpg?imageMogr2/format/webp',
    badges: ['电商'] 
  },
  {
    name: 'remove-bg',
    title: '背景移除',
    description: '一键智能抠图，精准分离主体与背景',
    icon: <ScissorOutlined />,
    category: 'image-processing',
    color: 'blue',
    gradient: 'from-blue-500 to-cyan-500',
    imgUrl: 'https://images.unsplash.com/photo-1441986300917-64674bd600d8?ixlib=rb-4.0.3&auto=format&fit=crop&w=800&q=80',
    badges: ['专业']
  },

  {
    name: 'character-setting-sheet',
    title: '角色设定图',
    description: '将上传的动漫人物等角色生成规范的人物设定图，便于设定统一与二次创作',
    icon: <IdcardOutlined />,
    category: 'creative',
    color: 'purple',
    gradient: 'from-purple-500 to-pink-500',
    imgUrl: 'https://cos.crispix.fun/upload/webp/2026-02-08_ukujauy804vwl5sf.png?imageMogr2/format/webp',
    badges:['创意','🍌 NanoBanana Pro']
  },
  {
    name: 'character-to-figurine',
    title: '人物转手办',
    description: '将人物图片变成可爱的 3D 手办风格角色，适合头像、周边与收藏',
    icon: <CrownOutlined />,
    category: 'creative',
    color: 'purple',
    gradient: 'from-purple-500 to-pink-500',
    imgUrl: 'https://images.unsplash.com/photo-1513475382585-d06e58bcb0e0?ixlib=rb-4.0.3&auto=format&fit=crop&w=800&q=80',
    badges:['创意']
  },
  // 创意生成类
  {
    name: 'floating-island-3d-model',
    title: '漂浮岛立体模型',
    description: '输入国家/城市/地标，生成包含标志性建筑与文化元素的 3D 漂浮微型岛屿',
    icon: <GlobalOutlined />,
    category: 'creative',
    color: 'purple',
    gradient: 'from-purple-500 to-pink-500',
    imgUrl: 'https://cos.crispix.fun/upload/webp/2026-02-08_q2erjxx2fn7a94y8.jpg?imageMogr2/format/webp',
    badges: ['创意']
  },
  {
    name: 'christmas-ornament-3d-character',
    title: '圣诞装饰品 3D 人物',
    description: '把人物照片变成可爱的 3D 小人，装进圣诞装饰球中，适合作为头像与节日礼物',
    icon: <GiftOutlined />,
    category: 'creative',
    color: 'purple',
    gradient: 'from-purple-500 to-pink-500',
    imgUrl: 'https://cos.crispix.fun/upload/webp/2026-02-08_opdlcf8n3dxjmzfe.jpg?imageMogr2/format/webp',
    badges: ['节日','创意']
  },
  {
    name: 'emoji-sticker',
    title: '一键生成表情包',
    description: '上传人物/角色图片，一键生成一组有趣的表情包，适合社交分享、群聊斗图',
    icon: <SmileOutlined />,
    category: 'creative',
    color: 'yellow',
    gradient: 'from-yellow-500 to-orange-500',
    imgUrl: 'https://cos.crispix.fun/upload/webp/2026-02-07_hjl7o4ew7fbn7zr8.png?imageMogr2/format/webp',
    badges: ['创意','🍌🍌NanoBanana 2']  
  },
  // 电商工具类
  {
    name: 'ecommerce-promotion-poster',
    title: '电商宣传海报',
    description: '上传产品图，一键生成高端大气、视觉冲击力强的电商宣传海报',
    icon: <PictureOutlined />,
    category: 'ecommerce',
    color: 'orange',
    gradient: 'from-orange-500 to-red-500',
    imgUrl: 'https://cos.crispix.fun/upload/webp/2026-02-08_thhlctr3otivgwmu.png?imageMogr2/format/webp',
    badges: ['电商','🍌🍌NanoBanana 2']
  },
  {
    name: 'product-detail-image',
    title: '商品详情图',
    description: '为产品生成精美的详情页展示图，突出卖点与使用场景',
    icon: <FileSearchOutlined />,
    category: 'ecommerce',
    color: 'orange',
    gradient: 'from-orange-500 to-red-500',
    imgUrl: 'https://cos.crispix.fun/upload/webp/2026-02-08_014tczlfgrmv4yde.png?imageMogr2/format/webp',
    badges: ['电商','🍌🍌NanoBanana 2']
  },
  {
    name: 'ecommerce-scene-image',
    title: '电商场景图',
    description: '将产品放入真实使用场景中，提升商品吸引力与转化率',
    icon: <EnvironmentOutlined />,
    category: 'ecommerce',
    color: 'orange',
    gradient: 'from-orange-500 to-red-500',
    imgUrl: 'https://cos.crispix.fun/upload/webp/2026-02-08_595rky7cl3gkdjw7.png?imageMogr2/format/webp',
    badges: ['电商','🍌🍌NanoBanana 2']
  },
];

// 分类配置
const categories = [
  { key: 'all', label: '全部', icon: '🔵' },
  { key: 'image-processing', label: '图像处理', icon: '🖼️' },
  { key: 'creative', label: '创意生成', icon: '✨' },
  { key: 'ecommerce', label: '电商工具', icon: '🛒' }
];

// 颜色配置
const getColorClasses = (color) => {
  const colors = {
    blue: {
      bg: 'bg-blue-50',
      border: 'border-blue-200',
      iconBg: 'bg-blue-100',
      iconText: 'text-blue-600',
      hover: 'hover:border-blue-400 hover:bg-blue-50',
      tag: 'blue'
    },
    purple: {
      bg: 'bg-purple-50',
      border: 'border-purple-200',
      iconBg: 'bg-purple-100',
      iconText: 'text-purple-600',
      hover: 'hover:border-purple-400 hover:bg-purple-50',
      tag: 'purple'
    },
    orange: {
      bg: 'bg-orange-50',
      border: 'border-orange-200',
      iconBg: 'bg-orange-100',
      iconText: 'text-orange-600',
      hover: 'hover:border-orange-400 hover:bg-orange-50',
      tag: 'orange'
    },
    green: {
      bg: 'bg-green-50',
      border: 'border-green-200',
      iconBg: 'bg-green-100',
      iconText: 'text-green-600',
      hover: 'hover:border-green-400 hover:bg-green-50',
      tag: 'green'
    },
    yellow: {
      bg: 'bg-yellow-50',
      border: 'border-yellow-200',
      iconBg: 'bg-yellow-100',
      iconText: 'text-yellow-600',
      hover: 'hover:border-yellow-400 hover:bg-yellow-50',
      tag: 'gold'
    },
    red: {
      bg: 'bg-red-50',
      border: 'border-red-200',
      iconBg: 'bg-red-100',
      iconText: 'text-red-600',
      hover: 'hover:border-red-400 hover:bg-red-50',
      tag: 'red'
    }
  };
  return colors[color] || colors.blue;
};

// 工具卡片组件
const ToolCard = ({ tool, index }) => {
  const colors = getColorClasses(tool.color);
  const categoryLabel = categories.find(cat => cat.key === tool.category)?.label || '';
  const availableToolIds = getToolIds();
  const isAvailable = availableToolIds.includes(tool.name);
  const href = isAvailable ? `/zh/tool/${tool.name}` : '#';
  const badgeList = Array.isArray(tool.badges) ? tool.badges : (tool.badge ? [tool.badge] : []);

  return (
    <motion.div
      initial={{ opacity: 0, y: 40 }}
      whileInView={{ opacity: 1, y: 0 }}
      viewport={{ once: true }}
      transition={{ duration: 0.6, delay: index * 0.05 }}
    >
      {isAvailable ? (
        <Link href={href} target="_blank" rel="noopener noreferrer">
        <Card
          hoverable
          className={`
            h-full
            border border-slate-100
            rounded-2xl
            overflow-hidden
            transition-all duration-300
            hover:shadow-xl
            hover:-translate-y-1
            group
            bg-white
          `}
          bodyStyle={{ padding: 0 }}
        >
          {/* 图片区域 */}
          {tool.imgUrl && (
            <div className="h-48 overflow-hidden relative">
              <img 
                src={tool.imgUrl} 
                alt={tool.title} 
                className="w-full h-full object-cover group-hover:scale-105 transition-transform duration-700" 
              />
              <div className="absolute inset-0 bg-gradient-to-t from-slate-900/60 to-transparent opacity-0 group-hover:opacity-100 transition-opacity duration-300 flex items-end p-4">
                <span className="text-white text-sm font-medium">点击查看详情</span>
              </div>
              {/* 标签显示 */}
              {badgeList.length > 0 && (
                <div className="absolute top-3 right-3 flex flex-wrap gap-1 justify-end">
                  {badgeList.map((b) => {
                    const isNanoBanana =
                      typeof b === 'string' && b.toLowerCase().includes('nanobanana');
                    return (
                      <span
                        key={b}
                        className={`
                          ${isNanoBanana ? 'bg-yellow-100 text-yellow-800' : 'bg-white/90 text-slate-800'}
                          backdrop-blur text-xs font-bold px-2 py-1 rounded shadow-sm
                        `}
                      >
                        {b}
                      </span>
                    );
                  })}
                </div>
              )}
            </div>
          )}
          
          {/* 内容区域 */}
          <div className="p-6">
            <div className="flex items-center gap-3 mb-3">
              <div className={`
                w-10 h-10
                rounded-lg
                ${colors.iconBg}
                ${colors.iconText}
                flex items-center justify-center
                group-hover:scale-110
                transition-transform duration-300
              `}>
                {tool.icon}
              </div>
              <h3 className="font-bold text-lg text-slate-900">{tool.title}</h3>
            </div>
            <p className="text-sm text-slate-500 leading-relaxed">{tool.description}</p>
            {!isAvailable && (
              <div className="mt-3">
                <Tag color="default" className="text-xs">即将推出</Tag>
              </div>
            )}
          </div>
        </Card>
      </Link>
      ) : (
        <Card
          className={`
            h-full
            border border-slate-100
            rounded-2xl
            overflow-hidden
            opacity-60
            bg-white
          `}
          bodyStyle={{ padding: 0 }}
        >
          {/* 图片区域 */}
          {tool.imgUrl && (
            <div className="h-48 overflow-hidden relative">
              <img 
                src={tool.imgUrl} 
                alt={tool.title} 
                className="w-full h-full object-cover" 
              />
              {badgeList.length > 0 && (
                <div className="absolute top-3 right-3 flex flex-wrap gap-1 justify-end">
                  {badgeList.map((b) => {
                    const isNanoBanana =
                      typeof b === 'string' && b.toLowerCase().includes('nanobanana');
                    return (
                      <span
                        key={b}
                        className={`
                          ${isNanoBanana ? 'bg-yellow-100 text-yellow-800' : 'bg-white/90 text-slate-800'}
                          backdrop-blur text-xs font-bold px-2 py-1 rounded shadow-sm
                        `}
                      >
                        {b}
                      </span>
                    );
                  })}
                </div>
              )}
            </div>
          )}
          
          {/* 内容区域 */}
          <div className="p-6">
            <div className="flex items-center gap-3 mb-3">
              <div className={`
                w-10 h-10
                rounded-lg
                ${colors.iconBg}
                ${colors.iconText}
                flex items-center justify-center
              `}>
                {tool.icon}
              </div>
              <h3 className="font-bold text-lg text-slate-900">{tool.title}</h3>
            </div>
            <p className="text-sm text-slate-500 leading-relaxed">{tool.description}</p>
            <div className="mt-3">
              <Tag color="default" className="text-xs">即将推出</Tag>
            </div>
          </div>
        </Card>
      )}
    </motion.div>
  );
};

export default function ToolPage() {
  const [activeCategory, setActiveCategory] = useState('all');
  const [searchText, setSearchText] = useState('');

  // 筛选工具
  const filteredTools = useMemo(() => {
    let filtered = toolsData;

    // 分类筛选
    if (activeCategory !== 'all') {
      filtered = filtered.filter(tool => tool.category === activeCategory);
    }

    // 搜索筛选
    if (searchText.trim()) {
      const keyword = searchText.toLowerCase();
      filtered = filtered.filter(tool => 
        tool.title.toLowerCase().includes(keyword) ||
        tool.description.toLowerCase().includes(keyword)
      );
    }

    return filtered;
  }, [activeCategory, searchText]);

  // 获取当前分类的工具数量
  const getCategoryCount = (categoryKey) => {
    if (categoryKey === 'all') return toolsData.length;
    return toolsData.filter(tool => tool.category === categoryKey).length;
  };

  return (
    <div className="w-full overflow-x-hidden min-h-screen relative bg-white">
      <BlurGradientBackground preset="toolList" />

      {/* Hero 区域 */}
      <section className="relative py-20 overflow-hidden z-10">
        <div className="relative max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
          <motion.div
            initial={{ opacity: 0, y: 20 }}
            animate={{ opacity: 1, y: 0 }}
            transition={{ duration: 0.6 }}
            className="text-center"
          >
            <div className="inline-flex items-center px-4 py-2 bg-white/80 border border-blue-100 rounded-full mb-6 backdrop-blur-sm shadow-sm">
              <div className="w-2 h-2 bg-blue-500 rounded-full mr-2" />
              <span className="text-sm text-slate-700 font-medium">Crispix Tool</span>
            </div>
            {/* Main Title - 模仿全能创想空间风格 */}
            <div className="relative z-10 mb-6">
              <h1 className="text-6xl md:text-7xl font-black text-slate-900 tracking-tight leading-tight inline-block">
                <span className="relative inline-block mr-4">
                Crispix
                  <span className="absolute -top-6 -left-6 text-amber-400 opacity-25 transform -rotate-12 pointer-events-none">
                    <Zap size={64} fill="currentColor" />
                  </span>
                </span>
                <span className="relative inline-block">
                  <span className="absolute inset-0 blur-2xl bg-gradient-to-r from-emerald-300 to-cyan-400 opacity-25 rounded-full pointer-events-none" />
                  <span className="relative bg-clip-text text-transparent bg-gradient-to-r from-slate-800 via-emerald-600 to-cyan-600">
                  Tool
                  </span>
                  <span className="absolute -top-2 -right-10 text-cyan-500 animate-bounce pointer-events-none" style={{ animationDelay: '700ms' }}>
                    <Sparkles size={32} fill="currentColor" className="text-cyan-300" />
                  </span>
                </span>
              </h1>
            </div>
            <p className="text-lg text-slate-600 max-w-2xl mx-auto leading-relaxed">
              一站式 AI 创作工具集合，满足您的各种创作需求。接入NanoBanana 2、NanoBanana Pro、SeedDream 4.5 等顶级图像模型，支持定制工作流与丰富创意模板，让创作更高效。
            </p>
          </motion.div>
        </div>
      </section>

      {/* 主要内容区域 */}
      <section className="relative py-12 overflow-hidden z-10">
        <div className="relative max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
          {/* 搜索和分类筛选 */}
          <div className="mb-8">
            {/* 搜索框 */}
            <div className="mb-6">
              <Input
                size="large"
                placeholder="搜索工具..."
                prefix={<SearchOutlined />}
                value={searchText}
                onChange={(e) => setSearchText(e.target.value)}
                className="max-w-md"
                allowClear
              />
            </div>

            {/* 分类标签 */}
            <Tabs
              activeKey={activeCategory}
              onChange={setActiveCategory}
              items={categories.map(cat => ({
                key: cat.key,
                label: (
                  <span className="flex items-center gap-2">
            
                    <span>{cat.label}</span>
                    <Tag color="default" className="ml-1">
                      {getCategoryCount(cat.key)}
                    </Tag>
                  </span>
                )
              }))}
            />
          </div>

          {/* 工具网格 */}
          {filteredTools.length > 0 ? ( 
            <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4 gap-6">
              {filteredTools.map((tool, index) => (
                <ToolCard key={tool.name} tool={tool} index={index} />
              ))}
            </div>
          ) : (
            <Empty 
              description="没有找到相关工具" 
              className="py-20"
            />
          )}
        </div>
      </section>

      {/* 底部提示 */}
      <section className="relative py-16 overflow-hidden z-10">
        <div className="relative max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
          <motion.div
            initial={{ opacity: 0, y: 20 }}
            whileInView={{ opacity: 1, y: 0 }}
            viewport={{ once: true }}
            transition={{ duration: 0.6 }}
            className="text-center"
          >
            <p className="text-slate-600 mb-4">
              更多功能正在开发中，敬请期待
            </p>
           
          </motion.div>
        </div>
      </section>
    </div>
  );
}

