'use client';
import { useState, useEffect, useRef, useCallback } from 'react';
import { Modal, Form, Input, Button, App } from 'antd';
import { MobileOutlined } from '@ant-design/icons';
import { useDispatch, useSelector } from 'react-redux';
import {
  loginByPhone,
  getCaptcha,
  sendSmsCode,
  clearError,
} from '@/store/slices/authSlice';

import LogoIcon from '@/components/layout/LogoIcon';

/**
 * 登录弹窗内容组件（内部组件，使用 App.useApp()）
 */
const LoginModalContent = ({ open, onClose }) => {
  const { message } = App.useApp();
  const dispatch = useDispatch();
  const { isLoading, error, isAuthenticated } = useSelector((state) => state.auth);
  
  const [loginForm] = Form.useForm();
  const [captcha, setCaptcha] = useState(null);
  const [countdown, setCountdown] = useState(0);
  const [captchaLoading, setCaptchaLoading] = useState(false);
  const countdownTimerRef = useRef(null);

  // 获取图形验证码（使用 useCallback 优化）
  const fetchCaptcha = useCallback(async (showError = true) => {
    try {
      setCaptchaLoading(true);
      const result = await dispatch(getCaptcha());
      
      if (getCaptcha.fulfilled.match(result)) {
        const captchaData = result.payload;
        
        // 验证数据结构
        if (captchaData?.captchaId && captchaData?.imageBase64) {
          setCaptcha(captchaData);
        // 清除验证码输入
          loginForm.setFieldsValue({ captchaCode: '' });
        } else {
          console.error('验证码数据结构不正确:', captchaData);
          if (showError) {
            message.error('验证码数据格式错误');
          }
        }
      } else {
        const errorMsg = result.payload || '获取验证码失败';
        if (showError) {
          message.error(errorMsg);
        }
        // 失败时清空验证码
        setCaptcha(null);
      }
    } catch (err) {
      console.error('获取验证码异常:', err);
      if (showError) {
        message.error('获取验证码失败');
      }
      setCaptcha(null);
    } finally {
      setCaptchaLoading(false);
    }
  }, [dispatch, loginForm, message]);

  // 发送短信验证码
  const handleSendSms = async () => {
    try {
      // 先验证表单字段
      const phone = loginForm.getFieldValue('phone');
      const captchaCode = loginForm.getFieldValue('captchaCode');

      // 验证手机号
      if (!phone || !/^1[3-9]\d{9}$/.test(phone)) {
        message.error('请输入正确的手机号');
        loginForm.setFields([{ name: 'phone', errors: ['请输入正确的手机号'] }]);
        return;
      }

      // 验证图形验证码
      if (!captchaCode) {
        message.error('请输入图形验证码');
        loginForm.setFields([{ name: 'captchaCode', errors: ['请输入图形验证码'] }]);
        return;
      }

      if (!captcha?.captchaId) {
        message.error('请先获取图形验证码');
        await fetchCaptcha();
        return;
      }

      const result = await dispatch(
        sendSmsCode({
          phone,
          captchaId: captcha.captchaId,
          captchaCode,
        })
      );

      if (sendSmsCode.fulfilled.match(result)) {
        message.success('验证码已发送');
        // 清除之前的定时器
        if (countdownTimerRef.current) {
          clearInterval(countdownTimerRef.current);
        }
        // 开始倒计时
        setCountdown(60);
        countdownTimerRef.current = setInterval(() => {
          setCountdown((prev) => {
            if (prev <= 1) {
              if (countdownTimerRef.current) {
                clearInterval(countdownTimerRef.current);
                countdownTimerRef.current = null;
              }
              return 0;
            }
            return prev - 1;
          });
        }, 1000);

      } else {
        const errorMsg = result.payload || '发送验证码失败';
        message.error(errorMsg);
        // 验证码错误时刷新图形验证码
        if (errorMsg.includes('验证码') || errorMsg.includes('验证')) {
          await fetchCaptcha(false);
        }
      }
    } catch (err) {
      console.error('发送验证码失败:', err);
      message.error('发送验证码失败');
    }
  };

  // 提交登录
  const handleLogin = async (values) => {
    try {
      const result = await dispatch(
          loginByPhone({
            phone: values.phone,
            code: values.smsCode,
          })
        );

      if (loginByPhone.fulfilled.match(result)) {
        message.success('登录成功');
        handleSuccess();
      } else {
        const errorMsg = result.payload || '登录失败';
        message.error(errorMsg);
        // 登录失败时刷新验证码
        await fetchCaptcha(false);
      }
    } catch (err) {
      console.error('登录失败:', err);
      message.error('登录失败');
      await fetchCaptcha(false);
    }
  };

  // 登录成功后的处理（使用 useCallback 优化）
  const handleSuccess = useCallback(() => {
    // 清除倒计时定时器
    if (countdownTimerRef.current) {
      clearInterval(countdownTimerRef.current);
      countdownTimerRef.current = null;
    }
    // 重置表单和状态
    loginForm.resetFields();
    setCaptcha(null);
    setCountdown(0);
    // 关闭弹窗
    onClose();
  }, [loginForm, onClose]);

  // 弹窗打开时获取验证码
  useEffect(() => {
    if (open) {
      fetchCaptcha(false); // 静默获取，不显示错误提示
      dispatch(clearError());
      // 重置表单
      loginForm.resetFields();
    }
  }, [open, dispatch, fetchCaptcha, loginForm]);

  // 监听登录状态，登录成功后自动关闭弹窗
  useEffect(() => {
    if (isAuthenticated && open) {
      handleSuccess();
    }
  }, [isAuthenticated, open, handleSuccess]);

  // 获取验证码图片 URL
  const getCaptchaImageSrc = useCallback(() => {
    if (!captcha?.imageBase64) return '';
    // 如果已经包含 data:image 前缀，直接返回
    if (captcha.imageBase64.startsWith('data:image')) {
      return captcha.imageBase64;
    }
    // 如果后端返回的是纯base64字符串，添加前缀
    return `data:image/png;base64,${captcha.imageBase64}`;
  }, [captcha]);

  // 弹窗关闭时重置表单
  const handleCancel = () => {
    // 清除倒计时定时器
    if (countdownTimerRef.current) {
      clearInterval(countdownTimerRef.current);
      countdownTimerRef.current = null;
    }
    // 重置表单和状态
    loginForm.resetFields();
    setCaptcha(null);
    setCountdown(0);
    dispatch(clearError());
    onClose();
  };

  // 组件卸载时清理定时器
  useEffect(() => {
    return () => {
      if (countdownTimerRef.current) {
        clearInterval(countdownTimerRef.current);
        countdownTimerRef.current = null;
      }
    };
  }, []);

  return (
    <>
      {/* 登录弹窗 */}
    <Modal
      open={open}
      onCancel={handleCancel}
      footer={null}
        width={1000}
      styles={{
        body: {
          padding: 0,
            height: '680px',
            margin: 0,
        },
          container: {
            borderRadius: '16px',
          overflow: 'hidden',
            padding: 0,
            margin: 0,
          },
        
      
        }}
        classNames={{
          content: '!p-0',
          body: '!p-0',
        }}
        closeIcon={null}
        
      >
        <div className="w-full h-full bg-white flex overflow-hidden relative">

        {/* Left Side: Tech Showcase */}
        <div className="hidden lg:flex lg:w-6/12 relative overflow-hidden flex-col p-8 justify-between" style={{
         background: 'linear-gradient(135deg, hsl(210, 100%, 25%) 0%, hsl(180, 60%, 92%) 100%)'
        }}>
          {/* Animated Background Grids */}
          <div className="absolute inset-0 opacity-15 bg-[linear-gradient(to_right,#ffffff08_1px,transparent_1px),linear-gradient(to_bottom,#ffffff08_1px,transparent_1px)] bg-[size:40px_40px]"></div>
          
          <div className="relative z-10">
            <div className="flex items-center space-x-3 mb-8">
              <LogoIcon size={36} />
              <span className="text-white font-bold text-xl tracking-tight">Crispix</span>
            </div>
            
            <div className="space-y-2 mb-6">
              <h1 className="text-2xl font-bold text-white leading-tight">
                可自主规划的<br />
                <span className="text-cyan-50">AI 智能体</span>
              </h1>
              <p className="text-white/80 text-sm font-medium">Empower Your Vision with Intelligence</p>
            </div>

            <div className="space-y-3">
              {/* Crispix Agent */}
              <div className="p-4 rounded-xl transition-all duration-300 hover:bg-white/10 group border border-white/10">
                <div className="mb-2">
                  <h4 className="text-white font-semibold text-base mb-1">Crispix Agent</h4>
                  <p className="text-white/80 text-xs leading-relaxed">智能对话与任务执行，让AI成为您的得力助手</p>
                </div>
                <div className="flex flex-wrap gap-1.5 mt-2">
                  <span className="px-2.5 py-1 bg-white/20 text-white text-xs font-medium rounded-md border border-white/30">
                    Plan 模式
                  </span>
                  <span className="px-2.5 py-1 bg-white/20 text-white text-xs font-medium rounded-md border border-white/30">
                    ReAct 模式
                  </span>
                </div>
              </div>

              {/* Crispix Tool */}
              <div className="p-4 rounded-xl transition-all duration-300 hover:bg-white/10 group border border-white/10">
                <div className="mb-2">
                  <h4 className="text-white font-semibold text-base mb-1">Crispix Tool</h4>
                  <p className="text-white/80 text-xs leading-relaxed">强大的图像处理工具集，满足您的创作需求</p>
                </div>
                <div className="flex flex-wrap gap-1.5 mt-2">
                  <span className="px-2.5 py-1 bg-white/20 text-white text-xs font-medium rounded-md border border-white/30">
                    图像解耦
                  </span>
                  <span className="px-2.5 py-1 bg-white/20 text-white text-xs font-medium rounded-md border border-white/30">
                    智能超分
                  </span>
                  <span className="px-2.5 py-1 bg-white/20 text-white text-xs font-medium rounded-md border border-white/30">
                    智能扩图
                  </span>
                </div>
              </div>
            </div>
          </div>

          <div className="relative z-10 border-t border-white/10 pt-6 mt-auto">
            <div className="flex items-center space-x-2 text-white/60 text-sm">
              <div className="w-1.5 h-1.5 rounded-full bg-green-400"></div>
              <span>Platform Status: Operational</span>
            </div>
          </div>
        </div>

        {/* Right Side: Login Form */}
        <div className="w-full lg:w-6/12 p-4 sm:p-5 lg:p-6 flex flex-col justify-center bg-white">
          <div className="w-full px-2 sm:px-4">
            <div className="mb-8">
              <h2 className="text-3xl font-bold text-slate-900 mb-2">欢迎回来</h2>
              <p className="text-slate-500">验证身份以开启您的智能代理之旅</p>
        </div>

            <Form
              form={loginForm}
              onFinish={handleLogin}
              layout="vertical"
              size="large"
              className="space-y-5"
            >
              {/* Phone Input */}
              <Form.Item
                label="手机号"
                name="phone"
                rules={[
                  { required: true, message: '请输入手机号' },
                  { pattern: /^1[3-9]\d{9}$/, message: '请输入正确的手机号' },
                ]}
                style={{ marginBottom: 20 }}
              >
                <Input
                  prefix={<MobileOutlined />}
                  placeholder="请输入您的手机号"
                />
              </Form.Item>

              {/* Captcha */}
                  <Form.Item
                label="图形验证码"
                    name="captchaCode"
                    rules={[{ required: true, message: '请输入图形验证码' }]}
                style={{ marginBottom: 20 }}
                  >
                <div className="flex gap-3">
                      <Input
                        placeholder="请输入图形验证码"
                        style={{ flex: 1 }}
                      />
                  <div 
                    onClick={() => fetchCaptcha()}
                    className="flex items-center justify-center px-4 bg-slate-100 rounded-lg cursor-pointer hover:bg-slate-200 transition-colors group relative overflow-hidden"
                    style={{ 
                      height: '40px', 
                      minWidth: '120px',
                      opacity: captchaLoading ? 0.6 : 1,
                      pointerEvents: captchaLoading ? 'none' : 'auto',
                    }}
                  >
                    {captchaLoading ? (
                      <span className="text-sm text-slate-400">加载中...</span>
                    ) : captcha?.imageBase64 ? (
                      // eslint-disable-next-line @next/next/no-img-element
                      <img 
                        src={getCaptchaImageSrc()} 
                        alt="验证码" 
                        className="h-full w-full object-contain"
                        onError={(e) => {
                          console.error('验证码图片加载失败');
                          e.target.style.display = 'none';
                        }}
                      />
                    ) : (
                      <span className="text-sm text-slate-400">点击获取</span>
                    )}
                  </div>
                    </div>
                  </Form.Item>

              {/* SMS Code */}
                  <Form.Item
                label="短信验证码"
                    name="smsCode"
                rules={[
                  { required: true, message: '请输入短信验证码' },
                  { pattern: /^\d{6}$/, message: '请输入6位数字验证码' },
                ]}
                style={{ marginBottom: 20 }}
              >
                <div className="flex gap-3">
                      <Input
                    placeholder="6位验证码"
                    maxLength={6}
                        style={{ flex: 1 }}
                      />
                      <Button
                    type="default"
                    disabled={countdown > 0}
                        onClick={handleSendSms}
                    style={{
                      minWidth: '120px',
                    }}
                  >
                    {countdown > 0 ? `${countdown}s` : '获取验证码'}
                  </Button>
                    </div>
                  </Form.Item>

              {/* 错误提示 */}
              {error && (
                <div className="px-4 py-3 bg-red-50 border border-red-200 rounded-lg text-red-600 text-sm mb-4">
                  {error}
                </div>
              )}

              {/* Submit Button */}
              <Form.Item style={{ marginBottom: 0 }}>
                <Button
                  type="primary"
                  htmlType="submit"
                  disabled={isLoading}
                  loading={isLoading}
                  block
                  style={{
                    height: '48px',
                    fontSize: '16px',
                    fontWeight: 600,
                  }}
                  icon={
                    !isLoading && (
                      <svg className="w-5 h-5" fill="none" viewBox="0 0 24 24" stroke="currentColor">
                        <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2" d="M13 7l5 5m0 0l-5 5m5-5H6" />
                      </svg>
                    )
                  }
                >
                  立即进入
                </Button>
              </Form.Item>
            </Form>

            <div className="mt-8 text-center">
              <p className="text-slate-400 text-sm">
                登录即代表同意 <a href="#" className="text-cyan-500 hover:underline">服务协议</a> 与 <a href="#" className="text-cyan-500 hover:underline">隐私政策</a>
              </p>
            </div>
              </div>
        </div>

        {/* Close Button */}
        <button 
          onClick={handleCancel}
          className="absolute top-6 right-6 z-50 p-2 rounded-full bg-slate-100 hover:bg-slate-200 text-slate-500 hover:text-slate-700 transition-all"
        >
          <svg className="w-6 h-6" fill="none" viewBox="0 0 24 24" stroke="currentColor">
            <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2" d="M6 18L18 6M6 6l12 12" />
          </svg>
          </button>
      </div>
    </Modal>
    </>
  );
};

/**
 * 登录弹窗组件（外部组件，包裹 App 以支持 App.useApp()）
 * 仅支持手机号验证码登录
 * @param {Object} props
 * @param {boolean} props.open - 是否显示弹窗
 * @param {Function} props.onClose - 关闭弹窗回调
 */
const LoginModal = ({ open, onClose }) => {
  return (
    <App>
      <LoginModalContent open={open} onClose={onClose} />
    </App>
  );
};

export default LoginModal;
