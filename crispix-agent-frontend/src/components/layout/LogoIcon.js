import React from "react";

function LogoIcon({ size = 36 }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 36 36"
      xmlns="http://www.w3.org/2000/svg"
      className="block"
    >
      <defs>
        <linearGradient id="crispixLogoGrad" x1="0" y1="0" x2="36" y2="36" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stopColor="#E0F4FF" />
          <stop offset="100%" stopColor="#FFFFFF" />
        </linearGradient>
      </defs>
      <rect x="0" y="0" width="36" height="36" rx="10" fill="url(#crispixLogoGrad)" />
      <rect x="0.5" y="0.5" width="35" height="35" rx="10" stroke="rgba(255, 255, 255, 0.6)" fill="none" />
      <text
        x="18"
        y="18"
        textAnchor="middle"
        dominantBaseline="middle"
        style={{ fontWeight: 700, fontSize: 14 }}
        fill="#60A5FA"
      >
        C
      </text>
    </svg>
  );
}

export default LogoIcon;