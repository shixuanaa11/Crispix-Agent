"use client";

import { ArrowRightOutlined } from "@ant-design/icons";
import { motion } from "framer-motion";
import { Button } from "antd";
import LiquidEther from "@/components/providers/LiquidEther";
import GradientText from "@/components/providers/GradientText";

const AgentCTA = () => {
  return (
    <section className="relative py-40 lg:py-48 overflow-hidden">
      {/* LiquidEther 背景 */}
      <div className="absolute inset-0 z-0" style={{ background: "#060010" }}>
        <LiquidEther
          colors={["#2942ff", "#9eecff", "#a3f0cf"]}
          mouseForce={20}
          cursorSize={100}
          isViscous={true}
          viscous={30}
          iterationsViscous={32}
          iterationsPoisson={32}
          resolution={0.5}
          isBounce={false}
          autoDemo={true}
          autoSpeed={0.5}
          autoIntensity={2.2}
          takeoverDuration={0.25}
          autoResumeDelay={3000}
          autoRampDuration={0.6}
        />
      </div>

      {/* 背景遮罩层，确保文字可读性 */}
      <div className="absolute inset-0 z-[1] pointer-events-none" />

      <div className="relative max-w-4xl mx-auto px-4 sm:px-6 lg:px-8 z-10">
        <div className="text-center">
          {/* 标题 - 文字动画 */}
          <motion.h3
            initial={{ opacity: 0, y: 30 }}
            whileInView={{ opacity: 1, y: 0 }}
            viewport={{ once: true }}
            transition={{ duration: 0.8 }}
            className="text-4xl lg:text-6xl xl:text-7xl font-bold mb-6 tracking-tight"
          >
            <GradientText
              colors={["#40ffaa", "#4079ff", "#40ffaa", "#4079ff", "#40ffaa"]}
              animationSpeed={5}
              showBorder={false}
              className="custom-class"
            >
             立刻使用智能体
            </GradientText>
          </motion.h3>

          {/* 描述 */}
          <motion.p
            initial={{ opacity: 0, y: 20 }}
            whileInView={{ opacity: 1, y: 0 }}
            viewport={{ once: true }}
            transition={{ duration: 0.8, delay: 0.7 }}
            className="text-lg lg:text-xl text-white/90 mb-12 leading-relaxed max-w-3xl mx-auto"
          >
            无需复杂配置，只需一句话描述您的需求，Crispix Agent
            将自动理解、规划并执行，将您的创意转化为现实。
          </motion.p>

          {/* 按钮 */}
          <motion.div
            initial={{ opacity: 0, scale: 0.9 }}
            whileInView={{ opacity: 1, scale: 1 }}
            viewport={{ once: true }}
            transition={{ duration: 0.6, delay: 0.9 }}
            className="flex justify-center"
          >
            <Button
              type="primary"
              size="large"
              className="h-14 px-8 text-lg font-medium bg-white text-blue-600 border-0 hover:bg-white/90 shadow-xl hover:scale-105 transition-transform"
              icon={<ArrowRightOutlined />}
            >
              立即使用
            </Button>
          </motion.div>
        </div>
      </div>
    </section>
  );
};

export default AgentCTA;
