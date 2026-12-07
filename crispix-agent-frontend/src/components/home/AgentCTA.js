"use client";

import Link from "next/link";
import { ArrowRightOutlined, GithubOutlined } from "@ant-design/icons";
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
              开源免费，开箱即用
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
            基于 MIT 协议完全开源，支持本地源码与 Docker 部署，开源模式下免登录即可体验。
            一句话描述创作需求，让 Crispix Agent 自动规划并交付视觉作品。
          </motion.p>

          {/* 按钮 */}
          <motion.div
            initial={{ opacity: 0, scale: 0.9 }}
            whileInView={{ opacity: 1, scale: 1 }}
            viewport={{ once: true }}
            transition={{ duration: 0.6, delay: 0.9 }}
            className="flex flex-wrap justify-center gap-4"
          >
            <Link href="/zh/agent">
              <Button
                type="primary"
                size="large"
                className="h-14 px-8 text-lg font-medium bg-white text-blue-600 border-0 hover:bg-white/90 shadow-xl hover:scale-105 transition-transform"
                icon={<ArrowRightOutlined />}
              >
                进入 AI 工作台
              </Button>
            </Link>
            <Button
              size="large"
              href="https://github.com/shixuanaa11/Crispix-Agent"
              target="_blank"
              rel="noopener noreferrer"
              className="h-14 px-8 text-lg font-medium hover:scale-105 transition-transform"
              style={{
                background: "rgba(255, 255, 255, 0.1)",
                color: "#ffffff",
                borderColor: "rgba(255, 255, 255, 0.3)",
              }}
              icon={<GithubOutlined />}
            >
              前往 GitHub Star
            </Button>
          </motion.div>
        </div>
      </div>
    </section>
  );
};

export default AgentCTA;
