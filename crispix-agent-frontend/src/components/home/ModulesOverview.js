'use client';

import { ThunderboltOutlined, BranchesOutlined, SwapOutlined, GlobalOutlined } from '@ant-design/icons';
import { motion } from 'framer-motion';

const ModulesOverview = () => {
  return (
    <section className="relative py-32 overflow-hidden bg-gradient-to-b from-white via-blue-50/30 to-white">
      {/* 科技感背景网格 - 亮色版本 */}
      <div className="absolute inset-0 opacity-[0.03]">
        <div className="absolute inset-0" style={{
          backgroundImage: `
            linear-gradient(rgba(59, 130, 246, 0.15) 1px, transparent 1px),
            linear-gradient(90deg, rgba(59, 130, 246, 0.15) 1px, transparent 1px)
          `,
          backgroundSize: '60px 60px'
        }} />
      </div>

      {/* 静态光效 - 亮色版本 */}
      <div className="absolute top-0 left-1/4 w-96 h-96 bg-blue-200/40 rounded-full blur-3xl" />
      <div className="absolute bottom-0 right-1/4 w-96 h-96 bg-indigo-200/40 rounded-full blur-3xl" />

      <div className="relative max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        {/* 标题区域 */}
        <div className="text-center mb-20">
          <motion.div
            initial={{ opacity: 0, y: 20 }}
            whileInView={{ opacity: 1, y: 0 }}
            viewport={{ once: true }}
            transition={{ duration: 0.6 }}
          >
            <div className="inline-flex items-center px-4 py-2 bg-white/80 border border-blue-100 rounded-full mb-6 backdrop-blur-sm shadow-sm">
              <div className="w-2 h-2 bg-blue-500 rounded-full mr-2" />
              <span className="text-sm text-slate-700 font-medium">双核引擎</span>
            </div>
            <h2 className="text-4xl lg:text-6xl font-bold text-slate-900 mb-6 tracking-tight">
              两大核心模块
            </h2>
            <p className="text-lg text-slate-600 max-w-2xl mx-auto leading-relaxed">
              以智能体为核心，AI功能为辅助，为您提供最专业的图像处理解决方案
            </p>
          </motion.div>
        </div>

        {/* 模块卡片 */}
        <div className="relative grid md:grid-cols-2 gap-8 lg:gap-12">
          {/* ReAct Card */}
          <motion.div
            initial={{ opacity: 0, y: 40 }}
            whileInView={{ opacity: 1, y: 0 }}
            viewport={{ once: true }}
            transition={{ duration: 0.8, delay: 0 }}
            className="group relative rounded-3xl p-1 bg-gradient-to-br from-slate-100 to-slate-200 hover:from-blue-200 hover:to-blue-100 transition-all duration-500"
          >
            <div className="bg-white rounded-[20px] h-full p-8 md:p-12 relative overflow-hidden">
              <div className="absolute top-0 right-0 p-8 opacity-10 group-hover:opacity-20 transition-opacity">
                <ThunderboltOutlined className="text-blue-600" style={{ fontSize: 120 }} />
              </div>

              <div className="relative z-10">
                <div className="w-14 h-14 rounded-2xl bg-blue-100 text-blue-600 flex items-center justify-center mb-6 group-hover:scale-110 transition-transform duration-300">
                  <ThunderboltOutlined style={{ fontSize: 28 }} />
                </div>
                <h4 className="text-2xl font-bold text-slate-900 mb-4">ReAct 模式</h4>
                <p className="text-slate-600 mb-8 leading-relaxed">
                  基于 &quot;Reasoning + Acting&quot; 范式。适用于信息检索、简单问答和单步工具调用。直接连接感知与行动，低延迟，高效率。
                </p>

                <ul className="space-y-3">
                  {['实时天气查询', '快速图像变清晰', '简单数据计算'].map((item, i) => (
                    <li key={i} className="flex items-center gap-3 text-slate-700">
                      <span className="w-1.5 h-1.5 rounded-full bg-blue-500" />
                      {item}
                    </li>
                  ))}
                </ul>
              </div>
            </div>
          </motion.div>

          {/* Connection Icon */}
          <div className="absolute left-1/2 top-1/2 -translate-x-1/2 -translate-y-1/2 z-20 hidden lg:flex w-16 h-16 bg-white rounded-full shadow-lg items-center justify-center border border-slate-100">
            <SwapOutlined className="text-slate-400" style={{ fontSize: 24 }} />
          </div>

          {/* Plan Card */}
          <motion.div
            initial={{ opacity: 0, y: 40 }}
            whileInView={{ opacity: 1, y: 0 }}
            viewport={{ once: true }}
            transition={{ duration: 0.8, delay: 0.2 }}
            className="group relative rounded-3xl p-1 bg-gradient-to-bl from-slate-100 to-slate-200 hover:from-violet-200 hover:to-violet-100 transition-all duration-500"
          >
            <div className="bg-white rounded-[20px] h-full p-8 md:p-12 relative overflow-hidden">
              <div className="absolute top-0 right-0 p-8 opacity-10 group-hover:opacity-20 transition-opacity">
                <GlobalOutlined className="text-violet-600" style={{ fontSize: 120 }} />
              </div>

              <div className="relative z-10">
                <div className="w-14 h-14 rounded-2xl bg-violet-100 text-violet-600 flex items-center justify-center mb-6 group-hover:scale-110 transition-transform duration-300">
                  <BranchesOutlined style={{ fontSize: 28 }} />
                </div>
                <h4 className="text-2xl font-bold text-slate-900 mb-4">Plan 模式</h4>
                <p className="text-slate-600 mb-8 leading-relaxed">
                  深度规划引擎。面对复杂模糊的目标，自动进行任务拆解（Decomposition）、路径规划与自我反思（Reflection）。
                </p>

                <ul className="space-y-3">
                  {['复杂海报设计与合成', '长篇研报生成', '多步数据分析工作流'].map((item, i) => (
                    <li key={i} className="flex items-center gap-3 text-slate-700">
                      <span className="w-1.5 h-1.5 rounded-full bg-violet-500" />
                      {item}
                    </li>
                  ))}
                </ul>
              </div>
            </div>
          </motion.div>
        </div>
      </div>
    </section>
  );
};

export default ModulesOverview;
