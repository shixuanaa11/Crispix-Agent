import React from 'react';


const FeatureItem = ({ title, description, icon }) => {
  return (
    <div className="flex items-start space-x-4 p-4 rounded-2xl transition-all duration-300 hover:bg-white/10 group">
      <div className="p-2 bg-white/20 rounded-xl text-cyan-200 group-hover:bg-cyan-400 group-hover:text-slate-900 transition-colors duration-300 shadow-lg shadow-cyan-900/20">
        {icon}
      </div>
      <div>
        <h4 className="text-white font-semibold text-lg">{title}</h4>
        <p className="text-cyan-100/70 text-sm mt-0.5 leading-relaxed">{description}</p>
      </div>
    </div>
  );
};

export default FeatureItem;
