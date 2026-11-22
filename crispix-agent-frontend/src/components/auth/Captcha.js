'use client';
import { ReloadOutlined } from '@ant-design/icons';
import { motion } from 'framer-motion';

/**
 * 图形验证码组件
 * 正确渲染后端返回的base64图片
 * @param {Object} props
 * @param {string} props.captchaId - 验证码ID
 * @param {string} props.imageBase64 - Base64图片数据（可能包含或不包含data:image前缀）
 * @param {Function} props.onRefresh - 刷新验证码回调
 */
const Captcha = ({ captchaId, imageBase64, onRefresh }) => {
  console.log('Captcha组件接收到的props:', { captchaId, imageBase64: imageBase64 ? imageBase64.substring(0, 50) + '...' : null });
  
  if (!imageBase64) {
    console.warn('Captcha组件: imageBase64为空');
    return (
      <div
        style={{
          width: 120,
          height: 48,
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
          border: '1.5px solid #E2E8F0',
          borderRadius: 12,
          backgroundColor: '#F8F9FA',
          color: '#94A3B8',
          fontSize: 13,
          fontWeight: 400,
        }}
      >
        加载中...
      </div>
    );
  }

  // 处理base64图片数据
  // 如果后端返回的base64不包含data:image前缀，需要添加
  const getImageSrc = () => {
    if (!imageBase64) {
      console.warn('验证码图片数据为空');
      return '';
    }
    // 如果已经包含 data:image 前缀，直接返回
    if (imageBase64.startsWith('data:image')) {
      console.log('验证码图片数据已包含前缀，长度:', imageBase64.length);
      return imageBase64;
    }
    // 如果后端返回的是纯base64字符串，添加前缀
    console.log('验证码图片数据不包含前缀，添加前缀');
    return `data:image/png;base64,${imageBase64}`;
  };

  return (
    <motion.div
      style={{
        display: 'flex',
        alignItems: 'center',
        cursor: 'pointer',
        border: '1.5px solid #E2E8F0',
        borderRadius: 12,
        padding: '4px 8px',
        backgroundColor: '#FFFFFF',
        height: 48,
        transition: 'all 0.3s',
      }}
      onClick={onRefresh}
      whileHover={{ 
        borderColor: '#3A86FF',
        backgroundColor: '#F8FAFF',
        boxShadow: '0 0 0 3px rgba(58, 134, 255, 0.1)',
      }}
      whileTap={{ scale: 0.98 }}
      transition={{ duration: 0.2 }}
    >
      <img
        src={getImageSrc()}
        alt="验证码"
        style={{
          width: 100,
          height: 40,
          userSelect: 'none',
          objectFit: 'contain',
          display: 'block',
        }}
        onError={(e) => {
          console.error('验证码图片加载失败:', {
            src: getImageSrc()?.substring(0, 50) + '...',
            imageBase64: imageBase64?.substring(0, 50) + '...',
          });
          e.target.style.display = 'none';
        }}
        onLoad={() => {
          console.log('验证码图片加载成功');
        }}
      />
      <motion.div
        whileHover={{ rotate: 180 }}
        transition={{ duration: 0.3 }}
        style={{
          marginLeft: 8,
          display: 'flex',
          alignItems: 'center',
        }}
      >
        <ReloadOutlined
          style={{
            color: '#3A86FF',
            fontSize: 16,
          }}
        />
      </motion.div>
    </motion.div>
  );
};

export default Captcha;

