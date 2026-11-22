'use client';

import { useState, useEffect } from 'react';
import { Modal, Button, Typography, Space, Divider } from 'antd';
import { CloseOutlined, RocketOutlined } from '@ant-design/icons';

const { Title, Paragraph } = Typography;

const WELCOME_MODAL_KEY = 'crispix_welcome_modal_shown';

const WelcomeModal = () => {
  const [open, setOpen] = useState(false);

  useEffect(() => {
    // 确保在客户端执行
    if (typeof window !== 'undefined') {
      // 检查 localStorage 中是否已经显示过
      const hasShown = localStorage.getItem(WELCOME_MODAL_KEY);
      if (!hasShown) {
        // 延迟一点显示，让页面先加载
        const timer = setTimeout(() => {
          setOpen(true);
        }, 500);
        return () => clearTimeout(timer);
      }
    }
  }, []);

  const handleClose = () => {
    setOpen(false);
    // 设置 localStorage，表示已经显示过
    if (typeof window !== 'undefined') {
      localStorage.setItem(WELCOME_MODAL_KEY, 'true');
    }
  };

  return (
    <Modal
      open={open}
      onCancel={handleClose}
      footer={null}
      closable={true}
      maskClosable={true}
      width={800}
      className="welcome-modal"
      bodyStyle={{
        maxHeight: '70vh',
        overflow: 'auto',
      }}
      closeIcon={<CloseOutlined className="text-gray-400" />}
    >
      <div className="py-6 px-2 ">
        {/* 标题部分 */}
        <div className="text-center mb-6">

          <Title level={3} className="!mb-2">
            欢迎来到 Crispix
          </Title>
          <Paragraph className="text-gray-600 mb-0">
            您的 AI 智能体创作平台
          </Paragraph>
        </div>

        {/* 内容部分 */}
        <div className="space-y-4 mb-6">
          {/* 介绍 Crispix Agent & Crispix Toolbox */}
          <div>
            <Title level={5} className="!mb-2">
              🤖 Crispix Agent & Crispix Toolbox
            </Title>
            <Paragraph className="text-gray-600 !mb-0">
              Crispix Agent 是你的多模态 AI 创作与协作助手，支持对话、图像理解与复杂工作流编排；
              Crispix Toolbox 则提供一整套经过打磨的图像工具，让创意、设计与电商制作一步到位。
            </Paragraph>
          </div>

          {/* 最新版本更新：接入 gpt-image2 */}
          <div>
            <Title level={5} className="!mb-2">
              ✨ 最新版本更新：接入 gpt-image2
            </Title>
            <Paragraph className="text-gray-600 !mb-0">
              Crispix 现已接入 OpenAI 当前顶尖的生图模型 <b>gpt-image2</b>，带来更稳定的生成效果、更强的细节表现与更出色的画面质感，让你的创作更上一层楼。
            </Paragraph>
          </div>

          {/* 海报展示：gpt-image2（最新版本） */}
          <div className="space-y-3">
          <div className="w-full rounded-xl overflow-hidden bg-gray-50 border border-gray-100">
              <img
                src="https://cos.crispix.fun/upload/webp/2026-04-24_2mjjmk5nmoozb90g.png?imageMogr2/format/webp"
                alt="gpt-image2 coming 海报"
                className="w-full h-auto object-cover"
              />
            </div>

            <div className="w-full rounded-xl overflow-hidden bg-gray-50 border border-gray-100">
              <img
                src="https://cos.crispix.fun/upload/webp/2026-04-24_gbqnk5mepxbijn3i.png?imageMogr2/format/webp"
                alt="Crispix 接入 gpt-image2 海报"
                className="w-full h-auto object-cover"
              />
            </div>
          </div>

          {/* 效果展示：gpt-image2 */}
          <div>
            <Title level={5} className="!mb-2">
              🖼️ 效果展示：gpt-image2
            </Title>
            <Paragraph className="text-gray-600 !mb-2">
              比如我们让它生成一张「武汉的各街道美食攻略」图片，能够同时兼顾信息排版、画面风格与细节表现。
            </Paragraph>
            <div className="space-y-3">
              <div className="w-full rounded-xl overflow-hidden bg-gray-50 border border-gray-100">
                <img
                  src="https://cos.crispix.fun/upload/webp/2026-04-24_xd60yfnynhnl6nh7.png?imageMogr2/format/webp"
                  alt="gpt-image2 生成效果展示：武汉各街道美食攻略截图"
                  className="w-full h-auto object-cover"
                />
              </div>
              <div className="w-full rounded-xl overflow-hidden bg-gray-50 border border-gray-100">
                <img
                  src="https://cos.crispix.fun/upload/webp/2026-04-24_j59ehkexjyyt0kbp.png?imageMogr2/format/webp"
                  alt="gpt-image2 生成效果展示：武汉各街道美食攻略成图"
                  className="w-full h-auto object-cover"
                />
              </div>
            </div>
          </div>

          {/* 新功能：模型偏好 */}
          <div>
            <Title level={5} className="!mb-2">
              🎛️ 新功能：模型偏好
            </Title>
            <Paragraph className="text-gray-600 !mb-2">
              新增「<b>模型偏好</b>」功能，你可以手动选择本次生成想使用的生图工具，也可开启<b>自动模式</b>让系统为你智能匹配最合适的模型。
            </Paragraph>
            <Paragraph className="text-gray-600 !mb-0">
              当前已支持的可选工具：<b>GPT-Image-2</b>（OpenAI 顶尖图像模型）、<b>NanoBanana 2</b>（Google 主流模型，图片编辑一致性能力强）、<b>SeedDream 4.5</b>（即梦 4.5，高分辨率文生图 / 风格化能力强，中文语境理解较好）。
            </Paragraph>
          </div>

          {/* 图片展示：模型偏好 */}
          <div>
            <div className="w-full rounded-xl overflow-hidden bg-gray-50 border border-gray-100">
              <img
                src="https://cos.crispix.fun/upload/webp/2026-04-24_yytivnlkvgzilcas.png?imageMogr2/format/webp"
                alt="Crispix 模型偏好功能预览"
                className="w-full h-auto object-cover"
              />
            </div>
          </div>

    
          <Divider />
          {/* 更早版本更新：NanoBanana 2 */}
          <div>
            <Title level={4} className="!mb-2">
               更早版本更新
            </Title>
       
            <Title level={5} className="!mb-2">
            🍌🍌 全面接入 NanoBanana 2 新版本
            </Title>
            <Paragraph className="text-gray-600 !mb-2">
              新版本中，Crispix Agent 与 Crispix Toolbox 已全面接入谷歌最新发布的 NanoBanana 2 模型——
              当前最强的图像生成与编辑模型之一，更精准、更稳定，更高保真度，质感更丰富、细节更锐利。
            </Paragraph>
            <Paragraph className="text-gray-600 !mb-0">
              在 Toolbox 中，以下工具已率先接入 NanoBanana 2：
              「一键生成表情包」「电商宣传海报」「商品详情图」「电商场景图」，让你的创作与电商素材制作质量全面升级。
            </Paragraph>
          </div>

          {/* 图片展示：NanoBanana 2（更早版本） */}
          <div>
            <div className="w-full rounded-xl overflow-hidden bg-gray-50 border border-gray-100">
              <img
                src="https://cos.crispix.fun//50d7c31906084241ace35bb910da715f/2026-02-27_j3a2ptaall5gn9pj.webp"
                alt="Crispix NanoBanana 2 功能预览"
                className="w-full h-auto object-cover"
              />
            </div>
          </div>
        </div>

      </div>
    </Modal>
  );
};

export default WelcomeModal;

