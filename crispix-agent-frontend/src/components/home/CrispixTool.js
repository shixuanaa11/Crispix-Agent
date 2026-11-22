'use client';

import { FileImageOutlined, StarOutlined, AppstoreOutlined, ToolOutlined, ThunderboltOutlined, ArrowRightOutlined } from '@ant-design/icons';
import { motion } from 'framer-motion';
import { Button } from 'antd';

const CrispixTool = () => {

  const tools = [
    {
      id: 1,
      title: '图像变清晰',
      description: 'AI超分辨率技术，一键提升图像清晰度，还原细节，让模糊照片焕然一新',
      icon: FileImageOutlined,
      imgUrl: 'https://picsum.photos/id/237/400/300',
      badge: '热门'
    },
    {
      id: 2,
      title: '图片变手办',
      description: '风格迁移技术，将真实照片转换为精美手办风格，保留人物特征',
      icon: StarOutlined,
      imgUrl: 'https://picsum.photos/id/1018/400/300',
      badge: null
    },
    {
      id: 3,
      title: '提取产品白底图',
      description: '智能抠图技术，自动分离产品主体与背景，生成专业白底图',
      icon: AppstoreOutlined,
      imgUrl: 'https://images.unsplash.com/photo-1441986300917-64674bd600d8?ixlib=rb-4.0.3&auto=format&fit=crop&w=800&q=80',
      badge: '专业'
    },
    {
      id: 4,
      title: '图片分层',
      description: '智能语义分割，自动分离主体与背景，支持精细编辑和图层管理',
      icon: ToolOutlined,
      imgUrl: 'https://images.unsplash.com/photo-1611224923853-80b023f02d71?ixlib=rb-4.0.3&auto=format&fit=crop&w=800&q=80',
      badge: null
    },
    {
      id: 5,
      title: '风格转换',
      description: '多种艺术风格一键转换，油画、水彩、素描、卡通等多种风格',
      icon: ThunderboltOutlined,
      imgUrl: 'https://images.unsplash.com/photo-1541961017774-22349e4a1262?ixlib=rb-4.0.3&auto=format&fit=crop&w=800&q=80',
      badge: null
    },
    {
      id: 6,
      title: '背景替换',
      description: '智能背景替换，自动识别主体，快速更换背景，支持自定义背景',
      icon: FileImageOutlined,
      imgUrl: 'https://images.unsplash.com/photo-1557683316-973673baf926?ixlib=rb-4.0.3&auto=format&fit=crop&w=800&q=80',
      badge: null
    }
  ];


  return (
    <section className="relative py-32 overflow-hidden bg-gradient-to-br from-blue-400/20 via-cyan-300/15 to-yellow-300/20">
      {/* 背景装饰 - 圆形光效 */}
      <div className="absolute top-0 left-0 w-[600px] h-[600px] bg-blue-400/30 rounded-full blur-3xl -translate-x-1/2 -translate-y-1/2" />
      <div className="absolute bottom-0 right-0 w-[500px] h-[500px] bg-cyan-300/30 rounded-full blur-3xl translate-x-1/2 translate-y-1/2" />
      <div className="absolute top-1/2 left-1/2 -translate-x-1/2 -translate-y-1/2 w-[400px] h-[400px] bg-yellow-300/20 rounded-full blur-3xl" />
      
      {/* 网格装饰 */}
      <div className="absolute inset-0 opacity-[0.04]">
        <div className="absolute inset-0" style={{
          backgroundImage: `
            linear-gradient(rgba(59, 130, 246, 0.2) 1px, transparent 1px),
            linear-gradient(90deg, rgba(59, 130, 246, 0.2) 1px, transparent 1px)
          `,
          backgroundSize: '80px 80px'
        }} />
      </div>

      <div className="relative max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        {/* 标题区域 */}
        <motion.div
          initial={{ opacity: 0, y: 20 }}
          whileInView={{ opacity: 1, y: 0 }}
          viewport={{ once: true }}
          transition={{ duration: 0.6 }}
          className="text-center mb-20"
        >
          <div className="inline-flex items-center px-4 py-2 bg-white/80 border border-blue-100 rounded-full mb-6 backdrop-blur-sm shadow-sm">
            <div className="w-2 h-2 bg-blue-500 rounded-full mr-2" />
            <span className="text-sm text-slate-700 font-medium">AI工具箱</span>
          </div>
          <h2 className="text-4xl lg:text-6xl font-bold text-slate-900 mb-6 tracking-tight">
            Crispix Tool
          </h2>
          <p className="text-lg text-slate-600 max-w-2xl mx-auto leading-relaxed">
            独立的一键式AI工具集，上传图片即可快速处理。从图像增强到风格转换，无需复杂配置，直接使用。
          </p>
        </motion.div>

        {/* 工具卡片网格 */}
        <div className="grid md:grid-cols-2 lg:grid-cols-3 gap-6 mb-12">
          {tools.map((tool, index) => {
            const Icon = tool.icon;
            
            return (
              <motion.div
                key={tool.id}
                initial={{ opacity: 0, y: 40 }}
                whileInView={{ opacity: 1, y: 0 }}
                viewport={{ once: true }}
                transition={{ duration: 0.6, delay: index * 0.1 }}
                className="group relative bg-white rounded-2xl overflow-hidden border border-slate-100 shadow-sm hover:shadow-xl transition-all duration-300 hover:-translate-y-1 cursor-pointer"
              >
                <div className="h-48 overflow-hidden relative">
                  <img 
                    src={tool.imgUrl} 
                    alt={tool.title} 
                    className="w-full h-full object-cover group-hover:scale-105 transition-transform duration-700" 
                  />
                  <div className="absolute inset-0 bg-gradient-to-t from-slate-900/60 to-transparent opacity-0 group-hover:opacity-100 transition-opacity duration-300 flex items-end p-4">
                    <span className="text-white text-sm font-medium">点击试用功能</span>
                  </div>
                  {tool.badge && (
                    <span className="absolute top-3 right-3 bg-white/90 backdrop-blur text-xs font-bold px-2 py-1 rounded text-slate-800 shadow-sm">
                      {tool.badge}
                    </span>
                  )}
                </div>
                <div className="p-6">
                  <div className="flex items-center gap-3 mb-3">
                    <div className="w-10 h-10 rounded-lg bg-slate-50 flex items-center justify-center text-slate-700 group-hover:bg-blue-600 group-hover:text-white transition-colors duration-300">
                      <Icon style={{ fontSize: 20 }} />
                    </div>
                    <h3 className="font-bold text-lg text-slate-900">{tool.title}</h3>
                  </div>
                  <p className="text-sm text-slate-500 leading-relaxed">{tool.description}</p>
                </div>
              </motion.div>
            );
          })}
        </div>

        {/* 跳转按钮 */}
        <motion.div
          initial={{ opacity: 0, y: 20 }}
          whileInView={{ opacity: 1, y: 0 }}
          viewport={{ once: true }}
          transition={{ duration: 0.6, delay: 0.6 }}
          className="text-center"
        >
          <Button 
            type="primary" 
            size="large" 
            className="h-14 px-8 text-lg font-medium bg-gradient-to-r from-blue-500 to-cyan-500 border-0 hover:from-blue-600 hover:to-cyan-600 shadow-xl hover:scale-105 transition-transform"
            icon={<ArrowRightOutlined />}
          >
            进入工具箱
          </Button>
        </motion.div>
      </div>
    </section>
  );
};

export default CrispixTool;

