'use client';

import { BulbOutlined, StarOutlined, CheckCircleOutlined, FileImageOutlined, AppstoreOutlined, AimOutlined, ArrowRightOutlined } from '@ant-design/icons';

const CoreCapabilities = () => {
  return (
    <div className="bg-gradient-to-b from-white via-blue-50/60 to-white py-24 border-t border-slate-100 relative overflow-hidden">
      {/* 背景装饰 */}
      <div className="absolute inset-0 opacity-[0.03]">
        <div className="absolute inset-0" style={{
          backgroundImage: `
            linear-gradient(rgba(59, 130, 246, 0.15) 1px, transparent 1px),
            linear-gradient(90deg, rgba(59, 130, 246, 0.15) 1px, transparent 1px)
          `,
          backgroundSize: '60px 60px'
        }} />
      </div>
      
      {/* 静态光效 */}
      <div className="absolute top-0 left-1/4 w-96 h-96 bg-blue-200/30 rounded-full blur-3xl pointer-events-none" />
      <div className="absolute bottom-0 right-1/4 w-96 h-96 bg-indigo-200/30 rounded-full blur-3xl pointer-events-none" />
      <div className="relative max-w-[1440px] mx-auto px-6 z-10">
        <div className="text-center mb-20">
          <h2 className="text-base font-bold text-blue-600 tracking-widest uppercase mb-3">核心能力演示</h2>
          <h3 className="text-4xl md:text-5xl font-bold text-slate-900">
            从想法到落地，<span className="gradient-text">只需一句话</span>
          </h3>
        </div>

        {/* CASE 1: Understanding & Planning (Left Text, Right UI) */}
        <div className="flex flex-col lg:flex-row items-center gap-16 mb-32">
          <div className="lg:w-1/2 space-y-6">
            <div className="w-14 h-14 rounded-2xl bg-blue-100 text-blue-600 flex items-center justify-center mb-2">
              <BulbOutlined style={{ fontSize: 32 }} />
            </div>
            <h3 className="text-3xl font-bold text-slate-900">只需给出你的想法</h3>
            <p className="text-lg text-slate-600 leading-relaxed">
              Crispix 将像真正的设计师一样思考和创作。它不只是执行命令，更能理解您的模糊意图。
              <br/><br/>
              通过调用合适的工具、规划设计思路、参考流行趋势，将您脑海中的一个简单概念，转化为具体可执行的视觉方案。
            </p>
            <button className="text-blue-600 font-bold flex items-center gap-2 hover:gap-4 transition-all group">
              了解规划算法 <ArrowRightOutlined className="text-xl group-hover:translate-x-1 transition-transform" />
            </button>
          </div>
          <div className="lg:w-1/2 w-full">
            {/* Chat UI Mockup */}
            <div className="bg-slate-50 rounded-3xl p-6 md:p-8 border border-slate-200 shadow-2xl relative overflow-hidden">
              <div className="absolute top-0 left-0 right-0 h-6 bg-slate-100 border-b border-slate-200 flex items-center px-4 gap-2">
                <div className="w-2.5 h-2.5 rounded-full bg-slate-300"></div>
                <div className="w-2.5 h-2.5 rounded-full bg-slate-300"></div>
              </div>
              <div className="space-y-6 mt-4">
                {/* User Message */}
                <div className="flex justify-end">
                  <div className="bg-blue-600 text-white px-6 py-4 rounded-2xl rounded-tr-sm max-w-[90%] md:max-w-[80%] shadow-lg shadow-blue-500/20 text-sm md:text-base leading-relaxed">
                    Create a poster with a series of drink elements for summer vibe.
                  </div>
                </div>
                {/* Agent Thinking */}
                <div className="flex justify-start w-full">
                  <div className="bg-white border border-slate-200 px-6 py-5 rounded-2xl rounded-tl-sm w-full max-w-[95%] shadow-sm">
                    <div className="flex items-center gap-2 mb-4 text-blue-600 text-xs font-bold uppercase tracking-wider">
                      <StarOutlined style={{ fontSize: 14 }} />
                      Thinking Process
                    </div>
                    <div className="space-y-3 mb-5">
                      <div className="h-2.5 bg-slate-100 rounded w-3/4 animate-pulse"></div>
                      <div className="h-2.5 bg-slate-100 rounded w-1/2 animate-pulse"></div>
                    </div>
                    <div className="pt-4 border-t border-slate-50">
                      <p className="text-slate-800 font-medium text-sm mb-3">
                        I have analyzed your request. Here is the execution plan:
                      </p>
                      <ul className="space-y-2 text-sm text-slate-500">
                        <li className="flex items-center gap-3">
                          <div className="w-6 h-6 rounded-full bg-green-100 text-green-600 flex items-center justify-center shrink-0">
                            <CheckCircleOutlined style={{ fontSize: 12 }} />
                          </div>
                          Retrieve summer drink assets (3d render style)
                        </li>
                        <li className="flex items-center gap-3">
                          <div className="w-6 h-6 rounded-full bg-slate-100 text-slate-400 flex items-center justify-center shrink-0 text-[10px] font-bold">2</div>
                          Generate warm sunset gradient background
                        </li>
                        <li className="flex items-center gap-3">
                          <div className="w-6 h-6 rounded-full bg-slate-100 text-slate-400 flex items-center justify-center shrink-0 text-[10px] font-bold">3</div>
                          Compose elements and add typography
                        </li>
                      </ul>
                    </div>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>

        {/* CASE 2: Generation Result (Right Text, Left UI) */}
        <div className="flex flex-col lg:flex-row-reverse items-center gap-16 mb-32">
          <div className="lg:w-1/2 space-y-6">
            <div className="w-14 h-14 rounded-2xl bg-orange-100 text-orange-600 flex items-center justify-center mb-2">
              <FileImageOutlined style={{ fontSize: 32 }} />
            </div>
            <h3 className="text-3xl font-bold text-slate-900">极致生图，所见即所得</h3>
            <p className="text-lg text-slate-600 leading-relaxed">
              基于 SDXL 与 Flux 架构的深度定制模型，确保生成的每一张海报都拥有商业级的分辨率与细节。
              <br/><br/>
              无论是光影的渲染、材质的质感，还是文字排版的审美，Crispix Agent 都能交付直接可用的成品，而非半成品素材。
            </p>
            <button className="text-orange-600 font-bold flex items-center gap-2 hover:gap-4 transition-all group">
              查看生成画廊 <ArrowRightOutlined className="text-xl group-hover:translate-x-1 transition-transform" />
            </button>
          </div>
          <div className="lg:w-1/2 w-full">
            {/* Image Result Mockup */}
            <div className="relative group rounded-3xl overflow-hidden shadow-2xl bg-slate-200 aspect-[4/3] flex items-center justify-center">
              {/* Placeholder for the drink image */}
              <div className="absolute inset-0 bg-gradient-to-br from-orange-400 to-rose-500"></div>
              <img 
                src="https://images.unsplash.com/photo-1514362545857-3bc16c4c7d1b?ixlib=rb-4.0.3&auto=format&fit=crop&w=1000&q=80" 
                alt="Summer Drink Poster" 
                className="absolute inset-0 w-full h-full object-cover opacity-90 mix-blend-overlay group-hover:scale-105 transition-transform duration-1000" 
              />
              {/* Text Overlay simulating poster content */}
              <div className="absolute inset-0 flex flex-col items-center justify-center text-white z-10 p-8 text-center">
                <p className="text-xs md:text-sm font-light tracking-[0.3em] uppercase mb-4 opacity-90">Summer Vibes Collection</p>
                <h4 className="text-4xl md:text-6xl font-serif font-bold mb-8 drop-shadow-md">Shake<br/>Things Up</h4>
                <button className="px-6 py-2 border border-white/50 rounded-full text-sm hover:bg-white hover:text-orange-500 transition-all">ORDER NOW</button>
              </div>

              {/* Floating Badge */}
              <div className="absolute bottom-6 left-6 bg-white/95 backdrop-blur px-4 py-2.5 rounded-xl text-xs font-mono text-slate-800 shadow-xl flex items-center gap-2 border border-white/50">
                <div className="w-2 h-2 rounded-full bg-green-500 animate-pulse"></div>
                Generated in 4.2s
              </div>
            </div>
          </div>
        </div>

        {/* CASE 3: Editing (Left Text, Right UI) */}
        <div className="flex flex-col lg:flex-row items-center gap-16">
          <div className="lg:w-1/2 space-y-6">
            <div className="w-14 h-14 rounded-2xl bg-indigo-100 text-indigo-600 flex items-center justify-center mb-2">
              <AppstoreOutlined style={{ fontSize: 32 }} />
            </div>
            <h3 className="text-3xl font-bold text-slate-900">与 AI 共创，无边画布</h3>
            <p className="text-lg text-slate-600 leading-relaxed">
              在 ChatCanvas 上，您的想法可以任意表达。不仅仅是生成，更支持对画面元素进行精准控制。
              <br/><br/>
              图层分离、主体替换、局部重绘... 就像拥有了一位随叫随到的资深美工，为您实时修改设计稿。
            </p>
            <button className="text-indigo-600 font-bold flex items-center gap-2 hover:gap-4 transition-all group">
              试用编辑器 <ArrowRightOutlined className="text-xl group-hover:translate-x-1 transition-transform" />
            </button>
          </div>
          <div className="lg:w-1/2 w-full">
            {/* Editing UI Mockup */}
            <div className="bg-[#1e293b] rounded-3xl p-3 shadow-2xl border border-slate-700 relative overflow-hidden group">
              {/* Toolbar */}
              <div className="absolute top-8 left-8 flex flex-col gap-3 z-20">
                <div className="w-12 h-12 rounded-xl bg-white/10 backdrop-blur text-white/70 flex items-center justify-center hover:bg-blue-600 hover:text-white transition-all cursor-pointer border border-white/10">
                  <AimOutlined style={{ fontSize: 20 }} />
                </div>
                <div className="w-12 h-12 rounded-xl bg-blue-600 text-white flex items-center justify-center shadow-lg shadow-blue-500/40 border border-white/20">
                  <AppstoreOutlined style={{ fontSize: 20 }} />
                </div>
                <div className="w-12 h-12 rounded-xl bg-white/10 backdrop-blur text-white/70 flex items-center justify-center hover:bg-blue-600 hover:text-white transition-all cursor-pointer border border-white/10">
                  <StarOutlined style={{ fontSize: 20 }} />
                </div>
              </div>

              {/* Canvas Content */}
              <div className="relative rounded-2xl overflow-hidden aspect-video bg-[#0f172a] flex items-center justify-center border border-white/5">
                {/* Checkboard pattern for transparency */}
                <div className="absolute inset-0 opacity-20" style={{ backgroundImage: 'radial-gradient(#475569 1px, transparent 1px)', backgroundSize: '20px 20px' }}></div>
                
                {/* Layer visualization */}
                <div className="relative w-2/3 aspect-[3/4] flex items-center justify-center">
                  {/* Back Layer */}
                  <img 
                    src="https://images.unsplash.com/photo-1544531586-fde5298cdd40?ixlib=rb-4.0.3&auto=format&fit=crop&w=600&q=80" 
                    className="w-full h-full object-cover rounded-lg shadow-2xl opacity-40 blur-[2px] transition-all duration-500 group-hover:blur-0 group-hover:opacity-100"
                    alt="Background" 
                  />
                  {/* Front Layer (Popped) */}
                  <div className="absolute top-1/2 left-1/2 -translate-x-1/2 -translate-y-1/2 w-[110%] h-[110%] flex items-center justify-center transition-all duration-700 group-hover:translate-x-8 group-hover:-translate-y-4">
                    <img 
                      src="https://images.unsplash.com/photo-1620916566398-39f1143ab7be?ixlib=rb-4.0.3&auto=format&fit=crop&w=600&q=80" 
                      className="w-3/4 h-3/4 object-cover rounded-lg shadow-[0_20px_50px_rgba(0,0,0,0.5)] border-2 border-blue-500 z-10"
                      alt="Subject" 
                    />
                    {/* Layer Tag */}
                    <div className="absolute -right-2 top-10 bg-blue-600 text-white text-[10px] font-bold px-3 py-1.5 rounded-full shadow-lg">
                      LAYER 1 · SUBJECT
                    </div>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
};

export default CoreCapabilities;

