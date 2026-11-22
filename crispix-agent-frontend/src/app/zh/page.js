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
      {/* 版权信息 - 与 AgentCTA 同底色的延续，避免割裂 */}
      <footer className="py-8 text-center text-sm" style={{ background: "#060010" }}>
        <div className="max-w-7xl mx-auto px-4 space-y-1">
          <div className="font-medium text-slate-300">Crispix AI</div>
          <div className="text-slate-500">©2025 Created by axuan</div>
          <div>
            <a
              href="https://beian.miit.gov.cn/"
              target="_blank"
              rel="noopener noreferrer"
              className="text-slate-500 hover:text-slate-300 transition-colors"
            >
              粤ICP备2025411736号-1
            </a>
          </div>
        </div>
      </footer>
    </div>
  );
}