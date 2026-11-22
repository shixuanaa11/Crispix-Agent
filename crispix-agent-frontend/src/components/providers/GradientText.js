export default function GradientText({
    children,
    className = '',
    colors = ['#ffaa40', '#9c40ff', '#ffaa40'],
    animationSpeed = 8,
    showBorder = false
  }) {
    const gradientStyle = {
      backgroundImage: `linear-gradient(to right, ${colors.join(', ')})`,
      animationDuration: `${animationSpeed}s`
    };
  
    return (
      <span
        className={`relative inline-flex items-center justify-center ${className}`}
      >
        {showBorder && (
          <span
            className="absolute inset-0 bg-cover z-0 pointer-events-none animate-gradient rounded-[1.25rem]"
            style={{
              ...gradientStyle,
              backgroundSize: '300% 100%'
            }}
          >
            <span
              className="absolute inset-0 bg-black rounded-[1.25rem]"
              style={{
                width: 'calc(100% - 2px)',
                height: 'calc(100% - 2px)',
                left: '50%',
                top: '50%',
                transform: 'translate(-50%, -50%)',
                zIndex: -1
              }}
            ></span>
          </span>
        )}
        <span
          className="inline-block relative animate-gradient"
          style={{
            ...gradientStyle,
            backgroundClip: 'text',
            WebkitBackgroundClip: 'text',
            WebkitTextFillColor: 'transparent',
            backgroundSize: '300% 100%',
            zIndex: 2
          }}
        >
          {children}
        </span>
      </span>
    );
  }
  
  // tailwind.config.js
  // module.exports = {
  //   theme: {
  //     extend: {
  //       keyframes: {
  //         gradient: {
  //           '0%': { backgroundPosition: '0% 50%' },
  //           '50%': { backgroundPosition: '100% 50%' },
  //           '100%': { backgroundPosition: '0% 50%' },
  //         },
  //       },
  //       animation: {
  //         gradient: 'gradient 8s linear infinite'
  //       },
  //     },
  //   },
  //   plugins: [],
  // };
  