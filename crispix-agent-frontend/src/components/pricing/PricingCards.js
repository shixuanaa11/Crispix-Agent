'use client';

import { Card, Button, Badge } from 'antd';
import { CheckOutlined, StarOutlined } from '@ant-design/icons';

const PricingCards = () => {
  const plans = [
    {
      name: '基础版',
      price: '99',
      period: '月',
      description: '适合个人用户和小型项目',
      features: [
        '每月1000次API调用',
        '基础图像识别',
        '标准响应速度',
        '邮件支持',
        '基础文档'
      ],
      buttonText: '开始使用',
      popular: false
    },
    {
      name: '专业版',
      price: '299',
      period: '月',
      description: '适合中小企业和团队使用',
      features: [
        '每月10000次API调用',
        '高级图像识别',
        '优先响应速度',
        '24/7在线支持',
        '完整文档和SDK',
        '自定义模型训练'
      ],
      buttonText: '立即升级',
      popular: true
    },
    {
      name: '企业版',
      price: '999',
      period: '月',
      description: '适合大型企业和高频使用',
      features: [
        '无限API调用',
        '企业级图像识别',
        '最高优先级',
        '专属客户经理',
        '定制化解决方案',
        '私有化部署',
        'SLA保障'
      ],
      buttonText: '联系销售',
      popular: false
    }
  ];

  return (
    <section className="py-20 bg-gradient-to-br from-gray-50 to-blue-50">
      <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        <div className="text-center mb-16">
          <h2 className="text-4xl font-bold text-gray-900 mb-4">
            选择适合您的方案
          </h2>
          <p className="text-xl text-gray-600 max-w-3xl mx-auto">
            灵活的定价方案，满足不同规模的业务需求
          </p>
        </div>
        
        <div className="grid md:grid-cols-3 gap-8 max-w-6xl mx-auto">
          {plans.map((plan, index) => (
            <div key={index} className="relative">
              {plan.popular && (
                <div className="absolute -top-4 left-1/2 transform -translate-x-1/2 z-10">
                  <Badge.Ribbon text="推荐" color="orange">
                    <div></div>
                  </Badge.Ribbon>
                </div>
              )}
              
              <Card
                className={`h-full card-3d hover-lift transition-all duration-300 ${
                  plan.popular 
                    ? 'border-2 border-orange-400 pulse-glow' 
                    : 'border border-gray-200'
                }`}
                bodyStyle={{ padding: '2rem' }}
              >
                <div className="text-center mb-8">
                  <h3 className="text-2xl font-bold text-gray-900 mb-2">
                    {plan.name}
                  </h3>
                  <p className="text-gray-600 mb-6">
                    {plan.description}
                  </p>
                  
                  <div className="mb-6">
                    <span className="text-5xl font-bold text-gray-900">
                      ¥{plan.price}
                    </span>
                    <span className="text-gray-600 ml-2">/{plan.period}</span>
                  </div>
                </div>
                
                <ul className="space-y-4 mb-8">
                  {plan.features.map((feature, featureIndex) => (
                    <li key={featureIndex} className="flex items-center">
                      <CheckOutlined className="text-green-500 mr-3 flex-shrink-0" />
                      <span className="text-gray-700">{feature}</span>
                    </li>
                  ))}
                </ul>
                
                <Button
                  type={plan.popular ? 'primary' : 'default'}
                  size="large"
                  block
                  className={`h-12 rounded-xl font-medium ${
                    plan.popular
                      ? 'bg-gradient-to-r from-orange-500 to-orange-600 border-0'
                      : 'border-gray-300 hover:border-blue-400'
                  }`}
                >
                  {plan.buttonText}
                </Button>
              </Card>
            </div>
          ))}
        </div>
        
        {/* 企业定制区域 */}
        <div className="mt-16 text-center">
          <Card className="max-w-4xl mx-auto card-3d">
            <div className="p-8">
              <h3 className="text-2xl font-bold text-gray-900 mb-4">
                需要定制化解决方案？
              </h3>
              <p className="text-gray-600 mb-6">
                我们为大型企业提供专属的定制化服务，包括私有化部署、专属功能开发等
              </p>
              <Button
                type="primary"
                size="large"
                className="bg-gradient-to-r from-blue-500 to-blue-600 border-0 px-8"
              >
                联系我们
              </Button>
            </div>
          </Card>
        </div>
      </div>
    </section>
  );
};

export default PricingCards;