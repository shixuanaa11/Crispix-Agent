'use client';

import { useState } from 'react';
import { motion } from 'framer-motion';
import { Card, Button, Badge, Table, Form, Input, Select } from 'antd';
import { CheckOutlined, StarOutlined, CrownOutlined, RocketOutlined } from '@ant-design/icons';

const PricingPage = () => {
  const [billingCycle, setBillingCycle] = useState('monthly');
  const [hoveredPlan, setHoveredPlan] = useState(null);

  const plans = [
    {
      id: 'basic',
      name: '基础版',
      icon: <RocketOutlined className="text-2xl" />,
      price: { monthly: 99, yearly: 990 },
      originalPrice: { monthly: 129, yearly: 1290 },
      description: '适合个人用户和小型项目',
      features: [
        '每月1,000次API调用',
        '基础图像识别',
        '标准响应速度',
        '邮件支持',
        '基础文档',
        '社区论坛访问'
      ],
      buttonText: '开始使用',
      popular: false,
      color: 'from-blue-400 to-blue-600'
    },
    {
      id: 'pro',
      name: '专业版',
      icon: <StarOutlined className="text-2xl" />,
      price: { monthly: 299, yearly: 2990 },
      originalPrice: { monthly: 399, yearly: 3990 },
      description: '适合中小企业和团队使用',
      features: [
        '每月10,000次API调用',
        '高级图像识别',
        '优先响应速度',
        '24/7在线支持',
        '完整文档和SDK',
        '自定义模型训练',
        '团队协作功能',
        '数据分析报告'
      ],
      buttonText: '立即升级',
      popular: true,
      color: 'from-purple-400 to-purple-600'
    },
    {
      id: 'enterprise',
      name: '企业版',
      icon: <CrownOutlined className="text-2xl" />,
      price: { monthly: 999, yearly: 9990 },
      originalPrice: { monthly: 1299, yearly: 12990 },
      description: '适合大型企业和高频使用',
      features: [
        '无限API调用',
        '企业级图像识别',
        '最高优先级',
        '专属客户经理',
        '定制化解决方案',
        '私有化部署',
        'SLA保障',
        '高级安全认证',
        '专业培训服务'
      ],
      buttonText: '联系销售',
      popular: false,
      color: 'from-orange-400 to-orange-600'
    }
  ];

  const featureComparison = [
    { feature: 'API调用次数', basic: '1,000/月', pro: '10,000/月', enterprise: '无限' },
    { feature: '图像识别精度', basic: '标准', pro: '高级', enterprise: '企业级' },
    { feature: '响应速度', basic: '标准', pro: '优先', enterprise: '最高优先级' },
    { feature: '技术支持', basic: '邮件', pro: '24/7在线', enterprise: '专属客户经理' },
    { feature: '自定义模型', basic: '❌', pro: '✅', enterprise: '✅' },
    { feature: '私有化部署', basic: '❌', pro: '❌', enterprise: '✅' },
    { feature: 'SLA保障', basic: '❌', pro: '99.9%', enterprise: '99.99%' }
  ];

  const tableColumns = [
    { title: '功能特性', dataIndex: 'feature', key: 'feature', width: '30%' },
    { title: '基础版', dataIndex: 'basic', key: 'basic', align: 'center' },
    { title: '专业版', dataIndex: 'pro', key: 'pro', align: 'center' },
    { title: '企业版', dataIndex: 'enterprise', key: 'enterprise', align: 'center' }
  ];

  return (
    <div className="min-h-screen bg-gradient-to-br from-slate-50 via-blue-50 to-purple-50 pt-16">
      <div className="max-w-7xl mx-auto px-4 py-12">
        
        {/* 页面标题 */}
        <motion.div 
          className="text-center mb-16"
          initial={{ opacity: 0, y: 30 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: 0.6 }}
        >
          <h1 className="text-5xl font-bold text-gray-800 mb-6">
            选择适合您的
            <span className="bg-gradient-to-r from-blue-600 to-purple-600 bg-clip-text text-transparent"> 价格方案</span>
          </h1>
          <p className="text-xl text-gray-600 max-w-3xl mx-auto leading-relaxed">
            灵活的定价方案，满足不同规模用户的需求，助力您的AI图像处理项目成功
          </p>
          
          {/* 计费周期切换 */}
          <div className="mt-8 flex items-center justify-center space-x-4">
            <span className={`text-lg ${billingCycle === 'monthly' ? 'text-gray-800 font-semibold' : 'text-gray-500'}`}>
              按月付费
            </span>
            <motion.div 
              className="relative w-16 h-8 bg-gray-200 rounded-full cursor-pointer"
              onClick={() => setBillingCycle(billingCycle === 'monthly' ? 'yearly' : 'monthly')}
              whileTap={{ scale: 0.95 }}
            >
              <motion.div 
                className="absolute top-1 w-6 h-6 bg-blue-500 rounded-full shadow-md"
                animate={{ x: billingCycle === 'yearly' ? 36 : 4 }}
                transition={{ type: "spring", stiffness: 300, damping: 30 }}
              />
            </motion.div>
            <span className={`text-lg ${billingCycle === 'yearly' ? 'text-gray-800 font-semibold' : 'text-gray-500'}`}>
              按年付费
              <Badge count="省20%" className="ml-2" style={{ backgroundColor: '#10B981' }} />
            </span>
          </div>
        </motion.div>

        {/* 价格卡片 */}
        <div className="grid md:grid-cols-3 gap-8 mb-20">
          {plans.map((plan, index) => (
            <motion.div
              key={plan.id}
              className="relative"
              initial={{ opacity: 0, y: 50 }}
              animate={{ opacity: 1, y: 0 }}
              transition={{ duration: 0.6, delay: index * 0.1 }}
              onHoverStart={() => setHoveredPlan(plan.id)}
              onHoverEnd={() => setHoveredPlan(null)}
            >
              {/* 推荐标签 */}
              {plan.popular && (
                <motion.div 
                  className="absolute -top-4 left-1/2 transform -translate-x-1/2 z-10"
                  animate={{ 
                    scale: [1, 1.05, 1],
                    boxShadow: [
                      '0 0 0 0 rgba(168, 85, 247, 0.4)',
                      '0 0 0 10px rgba(168, 85, 247, 0)',
                      '0 0 0 0 rgba(168, 85, 247, 0)'
                    ]
                  }}
                  transition={{ duration: 2, repeat: Infinity }}
                >
                  <Badge.Ribbon text="推荐" color="purple">
                    <div className="w-20 h-8" />
                  </Badge.Ribbon>
                </motion.div>
              )}
              
              <motion.div
                className={`relative h-full bg-white rounded-2xl shadow-lg overflow-hidden border-2 ${
                  plan.popular ? 'border-purple-200' : 'border-gray-100'
                }`}
                whileHover={{ 
                  y: -10,
                  boxShadow: '0 25px 50px rgba(0, 0, 0, 0.15)',
                  scale: 1.02
                }}
                transition={{ type: "spring", stiffness: 300, damping: 30 }}
              >
                {/* 卡片头部 */}
                <div className={`p-8 bg-gradient-to-br ${plan.color} text-white relative overflow-hidden`}>
                  <motion.div 
                    className="absolute inset-0 bg-white opacity-10"
                    animate={{ 
                      background: hoveredPlan === plan.id 
                        ? 'radial-gradient(circle at 50% 50%, rgba(255,255,255,0.2) 0%, transparent 70%)'
                        : 'transparent'
                    }}
                  />
                  <div className="relative z-10">
                    <div className="flex items-center justify-between mb-4">
                      {plan.icon}
                      <motion.div
                        animate={{ rotate: hoveredPlan === plan.id ? 360 : 0 }}
                        transition={{ duration: 0.6 }}
                      >
                        <StarOutlined className="text-xl opacity-60" />
                      </motion.div>
                    </div>
                    <h3 className="text-2xl font-bold mb-2">{plan.name}</h3>
                    <p className="text-sm opacity-90">{plan.description}</p>
                  </div>
                </div>

                {/* 价格区域 */}
                <div className="p-8">
                  <div className="text-center mb-6">
                    <div className="flex items-baseline justify-center space-x-2">
                      <span className="text-sm text-gray-500 line-through">
                        ¥{plan.originalPrice[billingCycle]}
                      </span>
                      <motion.span 
                        className="text-4xl font-bold text-gray-800"
                        key={`${plan.id}-${billingCycle}`}
                        initial={{ scale: 1.2, color: '#3A86FF' }}
                        animate={{ scale: 1, color: '#1E293B' }}
                        transition={{ duration: 0.3 }}
                      >
                        ¥{plan.price[billingCycle]}
                      </motion.span>
                    </div>
                    <p className="text-gray-500 text-sm mt-1">
                      {billingCycle === 'monthly' ? '每月' : '每年'}
                    </p>
                  </div>

                  {/* 功能列表 */}
                  <ul className="space-y-3 mb-8">
                    {plan.features.map((feature, featureIndex) => (
                      <motion.li 
                        key={featureIndex}
                        className="flex items-center space-x-3"
                        initial={{ opacity: 0, x: -20 }}
                        animate={{ opacity: 1, x: 0 }}
                        transition={{ delay: index * 0.1 + featureIndex * 0.05 }}
                      >
                        <CheckOutlined className="text-green-500 flex-shrink-0" />
                        <span className="text-gray-700 text-sm">{feature}</span>
                      </motion.li>
                    ))}
                  </ul>

                  {/* 行动按钮 */}
                  <Button 
                    type={plan.popular ? "primary" : "default"}
                    size="large"
                    block
                    className={`h-12 font-semibold ${
                      plan.popular 
                        ? 'bg-gradient-to-r from-purple-500 to-purple-600 border-none hover:from-purple-600 hover:to-purple-700' 
                        : ''
                    }`}
                  >
                    {plan.buttonText}
                  </Button>
                </div>
              </motion.div>
            </motion.div>
          ))}
        </div>

        {/* 功能对比表 */}
        <motion.div 
          className="bg-white rounded-2xl shadow-lg p-8 mb-16"
          initial={{ opacity: 0, y: 30 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: 0.6, delay: 0.4 }}
        >
          <h2 className="text-3xl font-bold text-center text-gray-800 mb-8">功能对比</h2>
          <Table 
            columns={tableColumns}
            dataSource={featureComparison}
            pagination={false}
            className="feature-comparison-table"
            rowKey="feature"
          />
        </motion.div>

        {/* 企业定制区域 */}
        <motion.div 
          className="bg-gradient-to-br from-gray-900 to-blue-900 rounded-2xl p-12 text-white"
          initial={{ opacity: 0, scale: 0.95 }}
          animate={{ opacity: 1, scale: 1 }}
          transition={{ duration: 0.6, delay: 0.6 }}
        >
          <div className="grid md:grid-cols-2 gap-12 items-center">
            <div>
              <h2 className="text-4xl font-bold mb-6">企业定制解决方案</h2>
              <p className="text-xl text-gray-300 mb-8 leading-relaxed">
                需要更多定制化功能？我们为企业客户提供专属的解决方案，
                包括私有化部署、定制开发和专业技术支持。
              </p>
              <ul className="space-y-3 text-gray-300">
                <li className="flex items-center space-x-3">
                  <CheckOutlined className="text-green-400" />
                  <span>专属服务器部署</span>
                </li>
                <li className="flex items-center space-x-3">
                  <CheckOutlined className="text-green-400" />
                  <span>定制化功能开发</span>
                </li>
                <li className="flex items-center space-x-3">
                  <CheckOutlined className="text-green-400" />
                  <span>7×24小时技术支持</span>
                </li>
                <li className="flex items-center space-x-3">
                  <CheckOutlined className="text-green-400" />
                  <span>专业培训和咨询</span>
                </li>
              </ul>
            </div>
            
            <motion.div 
              className="bg-white/10 backdrop-blur-sm rounded-xl p-8"
              whileHover={{ scale: 1.02, backgroundColor: 'rgba(255,255,255,0.15)' }}
              transition={{ duration: 0.3 }}
            >
              <h3 className="text-2xl font-bold mb-6">联系我们</h3>
              <Form layout="vertical">
                <Form.Item label={<span className="text-white">公司名称</span>}>
                  <Input placeholder="请输入公司名称" size="large" />
                </Form.Item>
                <Form.Item label={<span className="text-white">联系人</span>}>
                  <Input placeholder="请输入联系人姓名" size="large" />
                </Form.Item>
                <Form.Item label={<span className="text-white">邮箱地址</span>}>
                  <Input placeholder="请输入邮箱地址" size="large" />
                </Form.Item>
                <Form.Item label={<span className="text-white">需求规模</span>}>
                  <Select placeholder="请选择需求规模" size="large">
                    <Select.Option value="small">小型团队 (10-50人)</Select.Option>
                    <Select.Option value="medium">中型企业 (50-200人)</Select.Option>
                    <Select.Option value="large">大型企业 (200+人)</Select.Option>
                  </Select>
                </Form.Item>
                <Button type="primary" size="large" block className="mt-4">
                  提交咨询
                </Button>
              </Form>
            </motion.div>
          </div>
        </motion.div>
      </div>
    </div>
  );
};

export default PricingPage;