import Hero3D from "@/components/home/Hero3D";
import ModulesOverview from "@/components/home/ModulesOverview";
import CoreCapabilities from "@/components/home/CoreCapabilities";
import AgentCTA from "@/components/home/AgentCTA";
import CrispixTool from "@/components/home/CrispixTool";

export default function Home() {
  return (
    <div className="w-full overflow-x-hidden">
      <Hero3D />
      <ModulesOverview />
      <CoreCapabilities />
      <CrispixTool />
      <AgentCTA />
      {/* 开源项目页脚 */}
      <footer className="py-10 text-center text-sm border-t border-white/10" style={{ background: "#060010" }}>
        <div className="max-w-7xl mx-auto px-4 space-y-2">
          <div className="font-medium text-slate-200">
            Crispix Agent · Open Source under MIT License
          </div>
          <div className="flex items-center justify-center gap-4 text-slate-400">
            <a
              href="https://github.com/shixuanaa11/Crispix-Agent"
              target="_blank"
              rel="noopener noreferrer"
              className="hover:text-white transition-colors"
            >
              GitHub 仓库
            </a>
            <span>·</span>
            <a
              href="https://github.com/shixuanaa11/Crispix-Agent/issues"
              target="_blank"
              rel="noopener noreferrer"
              className="hover:text-white transition-colors"
            >
              意见反馈 (Issues)
            </a>
            <span>·</span>
            <a
              href="mailto:2217855611@qq.com"
              className="hover:text-white transition-colors"
            >
              联系作者
            </a>
          </div>
          <div className="text-slate-500">©2025 Created by axuan</div>
        </div>
      </footer>
    </div>
  );
}