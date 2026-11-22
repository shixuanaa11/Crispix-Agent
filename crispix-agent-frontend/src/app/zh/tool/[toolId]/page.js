'use client';

import { useState, useEffect, useMemo, useRef, useCallback } from 'react';
import { useRouter, usePathname, useSearchParams, useParams } from 'next/navigation';
import { Card, Tag, message, Typography, Spin } from 'antd';
import {
  FileImageOutlined,
  ThunderboltOutlined,
  AppstoreOutlined,
  ShoppingOutlined,
  IdcardOutlined,
  CrownOutlined,
  GlobalOutlined,
  GiftOutlined,
  SmileOutlined,
  PictureOutlined,
  ProfileOutlined,
  EnvironmentOutlined,
} from '@ant-design/icons';
import { motion } from 'framer-motion';
import ToolForm from '@/components/tool/ToolForm';
import ToolResult from '@/components/tool/ToolResult';
import { getToolTaskStatus } from '@/api/tool';
import { outputResultToToolResult } from '@/utils/toolDetailForm';
import { getToolConfig } from '@/config/toolsConfig';
import { POLL_OPTIONS_CONST } from '@/config/toolsConfig';
import BlurGradientBackground from '@/components/tool/BlurGradientBackground';

/**
 * 拉取任务详情：若接口返回的 toolId 与当前路由不一致则重定向到正确工具页，否则回填表单与结果
 * @returns {Promise<{ redirected?: boolean }>} 若发生重定向则 resolved 带 { redirected: true }，否则正常回填
 */
const loadTaskDetail = async ({
  detailId,
  currentToolId,
  tool,
  router,
  getIsCancelled,
  setDetailFormState,
  setResult,
  setResultError,
  setTaskId,
  setProcessing,
}) => {
  const data = await getToolTaskStatus(detailId);
  if (getIsCancelled()) return {};

  const apiToolId = data?.toolId;
  if (apiToolId && apiToolId !== currentToolId) {
    router.replace(`/zh/tool/${encodeURIComponent(apiToolId)}?id=${encodeURIComponent(detailId)}`);
    return { redirected: true };
  }

  const status = data?.status;
  const inputParams = data?.inputParams ?? {};
  const outResult = data?.outputResult ?? {};
  const errorMessage = data?.errorMessage;
  setDetailFormState({ initialInputParams: inputParams || {} });

  if (status === 'success') {
    setResultError(null);
    if (outResult?.files?.length) {
      const toolResult = outputResultToToolResult(outResult, tool.resultDescription);
      if (toolResult) setResult(toolResult);
    } else {
      setResult(null);
    }
    return {};
  }
  if (String(status).toLowerCase() === 'failed') {
    setResult(null);
    setResultError(errorMessage || '处理失败');
    return {};
  }
  // pending 或其它未终态：清空结果与错误，开启轮询
  setResult(null);
  setResultError(null);
  if (setTaskId && setProcessing) {
    setTaskId(detailId);
    setProcessing(true);
  }
  return {};
};

const { Title, Text } = Typography;

const ICON_MAP = {
  FileImageOutlined,
  ThunderboltOutlined,
  AppstoreOutlined,
  ShoppingOutlined,
  IdcardOutlined,
  CrownOutlined,
  GlobalOutlined,
  GiftOutlined,
  SmileOutlined,
  PictureOutlined,
  ProfileOutlined,
  EnvironmentOutlined,
};

const COLOR_STYLES = {
  blue: { border: 'border-blue-200', iconBg: 'bg-blue-100', iconText: 'text-blue-600', tag: 'blue', gradient: 'from-blue-400/20 via-cyan-300/18 to-teal-400/15', grid: 'rgba(59,130,246,0.2)' },
  purple: { border: 'border-purple-200', iconBg: 'bg-purple-100', iconText: 'text-purple-600', tag: 'purple', gradient: 'from-purple-400/20 via-pink-300/18 to-rose-400/15', grid: 'rgba(168,85,247,0.2)' },
  green: { border: 'border-green-200', iconBg: 'bg-green-100', iconText: 'text-green-600', tag: 'green', gradient: 'from-green-400/20 via-emerald-300/18 to-teal-400/15', grid: 'rgba(34,197,94,0.2)' },
  orange: { border: 'border-orange-200', iconBg: 'bg-orange-100', iconText: 'text-orange-600', tag: 'orange', gradient: 'from-orange-400/20 via-amber-300/18 to-yellow-400/15', grid: 'rgba(251,146,60,0.2)' },
  yellow: { border: 'border-yellow-200', iconBg: 'bg-yellow-100', iconText: 'text-yellow-600', tag: 'gold', gradient: 'from-yellow-400/20 via-orange-300/18 to-pink-400/15', grid: 'rgba(234,179,8,0.2)' },
  red: { border: 'border-red-200', iconBg: 'bg-red-100', iconText: 'text-red-600', tag: 'red', gradient: 'from-red-400/20 via-rose-300/18 to-amber-400/15', grid: 'rgba(239,68,68,0.2)' },
};

export default function ToolDynamicPage() {
  const params = useParams();
  const router = useRouter();
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const toolId = params?.toolId;
  const detailId = searchParams.get('id');

  const toolConfig = useMemo(() => getToolConfig(toolId), [toolId]);

  const [detailLoading, setDetailLoading] = useState(!!detailId);
  const [detailFormState, setDetailFormState] = useState(null);
  const [result, setResult] = useState(null);
  const [resultError, setResultError] = useState(null);
  const [processing, setProcessing] = useState(false);
  const [taskId, setTaskId] = useState(null);

  const pollingTimerRef = useRef(null);
// 获取默认工具配置
  const tool = useMemo(() => {
    if (!toolConfig) return null;
    const IconComponent = ICON_MAP[toolConfig.icon] || AppstoreOutlined;
    return {
      ...toolConfig,
      taskId: toolConfig.taskId ?? undefined,
      icon: <IconComponent />,
    };
  }, [toolConfig]);

// 获取默认颜色配置 
  const colors = useMemo(() => COLOR_STYLES[tool?.color] || COLOR_STYLES.blue, [tool?.color]);

  // 清理轮询定时器
  const clearPolling = useCallback(() => {
    if (pollingTimerRef.current) {
      clearInterval(pollingTimerRef.current);
      pollingTimerRef.current = null;
    }
  }, []);

  // 开始轮询任务状态
  const startPolling = useCallback(() => {
    if (!taskId || !tool) return;
    let attempts = 0;
    const { interval: pollInterval, maxAttempts } = POLL_OPTIONS_CONST;
    pollingTimerRef.current = setInterval(async () => {
      try {
        attempts += 1;
        const res = await getToolTaskStatus(taskId);
        const status = res?.status;
        const errorMessage = res?.errorMessage;

        if (status === 'success') {
          clearPolling();
          const outResult = res?.outputResult ?? {};
          const toolResult = outResult?.files?.length
            ? outputResultToToolResult(outResult, tool.resultDescription)
            : null;
          if (toolResult) setResult(toolResult);
          setResultError(null);
          setProcessing(false);
          message.success('处理完成');
          return;
        }
        if (status === 'failed') {
          clearPolling();
          setResult(null);
          setResultError(errorMessage || '处理失败');
          setProcessing(false);
          message.error(errorMessage || '处理失败');
          return;
        }
        if (attempts >= maxAttempts) {
          clearPolling();
          setResult(null);
          setResultError('任务执行超时');
          setProcessing(false);
          message.error('任务执行超时');
        }
      } catch (err) {
        clearPolling();
        setResult(null);
        setResultError(err?.message ?? '查询任务状态失败');
        setProcessing(false);
        message.error(err?.message ?? '查询任务状态失败');
      }
    }, pollInterval);
  }, [taskId, tool, clearPolling]);


  // 未找到配置则 404（由上层 notFound 或重定向处理）
  useEffect(() => {
    if (toolId && !toolConfig) {
      message.error('未找到该工具');
      router.replace('/zh/tool');
    }
  }, [toolId, toolConfig, router]);

  // 进入页面时若 URL 无 id，自动跳转为带 tool.taskId 的地址
  useEffect(() => {
    if (!tool) return;
    if (detailId != null && detailId !== '') return;
    if (!tool.taskId) return;
    router.push(`${pathname}?id=${encodeURIComponent(tool.taskId)}`);
  }, [pathname, detailId, router, tool?.taskId, tool]);

  // 根据 URL ?id= 拉取任务详情并回填表单与结果（以接口返回的 toolId 为准，不匹配则重定向到对应工具页）
  useEffect(() => {
    if (!detailId || !tool) return;
    let isCancelled = false;
    const getIsCancelled = () => isCancelled;
    if (detailId !== taskId) setDetailLoading(true);
    loadTaskDetail({
      detailId,
      currentToolId: toolId,
      tool,
      router,
      getIsCancelled,
      setDetailFormState,
      setResult,
      setResultError,
      setTaskId,
      setProcessing,
    })
      .catch((e) => {
        if (!isCancelled) message.error(e?.message || '获取任务详情失败');
      })
      .finally(() => {
        if (!isCancelled) setDetailLoading(false);
      });
    return () => { isCancelled = true; };
  }, [detailId, taskId, toolId, router, tool?.id, tool]);

  // 轮询任务状态：有 taskId 且 processing 时开始轮询，卸载或结束时清理定时器
  useEffect(() => {
    if (!taskId || !processing || !tool) return;
    startPolling();
    return () => clearPolling();
  }, [taskId, processing, tool, startPolling, clearPolling]);

  // 表单提交任务
  /**
   * 工具表单提交处理函数
   * 1. 校验前置条件（如必填项与自定义校验）
   * 2. 调用工具的参数构建与接口
   * 3. 路由跳转到新生成的任务ID
   * 4. 错误处理与状态更新
   */
  const handleSubmit = async (values) => {
    if (!tool) return; // 若未获取到工具配置则不提交

    try {
      setProcessing(true);
      setResult(null);
      setResultError(null);

      // 自定义校验函数存在时优先校验（如参数依赖/多文件判断等，部分工具需自定义校验）
      if (tool.validateBeforeSubmit) {
        const err = tool.validateBeforeSubmit(values);
        if (err) {
          message.error(err);      // 显示自定义校验报错信息
          setProcessing(false);
          return;
        }
      // 否则检查是否有文件必填提示且未上传图片
      } else if (tool.fileRequiredMessage && !values.fileId) {
        message.error(tool.fileRequiredMessage); // 显示文件必填提示
        setProcessing(false);
        return;
      }

      // 构建提交参数
      const params = tool.buildSubmitParams(values);
      // 执行工具后端API
      const res = await tool.executeApi(params);
      // 获取任务ID（部分接口返回在data内）
      console.log("res",res);
      console.log("res.data",res.data);
      
      
      const id = res?.taskId;
      if (id) {
        setTaskId(id); // 保存任务ID到状态
        setDetailFormState(null); // 清空回填状态，避免 URL 变为新 id 时 ToolForm 用旧任务的 initialInputParams 重新挂载导致显示第一次的图片
        router.push(`${pathname}?id=${encodeURIComponent(id)}`);
        message.success(tool.submitSuccessMessage); // 显示提交成功提示
      } else {
        // 未拿到任务ID则抛出异常
        throw new Error('提交任务失败：未返回任务ID');
      }
    } catch (err) {
      // 优先取后端响应的 message 或错误对象自带的 message
      const msg = err?.response?.data?.message || err?.message || '使用工具失败';
      message.error(msg);
      setProcessing(false); // 清除处理中状态
    }
  };

  if (!tool) {
    return (
      <div className="min-h-screen flex items-center justify-center">
        <Spin size="large" />
      </div>
    );
  }

  const backgroundPreset = ['blue', 'green', 'orange', 'purple', 'yellow'].includes(tool.color) ? tool.color : 'blue';

  return (
    <div className="w-full overflow-x-hidden min-h-screen relative bg-white">
      <BlurGradientBackground preset={backgroundPreset} />
      <div className="fixed inset-0 pointer-events-none z-0 opacity-[0.04]">
        <div
          className="absolute inset-0"
          style={{
            backgroundImage: `linear-gradient(${colors.grid} 1px, transparent 1px), linear-gradient(90deg, ${colors.grid} 1px, transparent 1px)`,
            backgroundSize: '80px 80px',
          }}
        />
      </div>

      <div className="relative max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 pt-24 pb-8 z-10">
        <motion.div initial={{ opacity: 0, y: -20 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.3 }} className="mb-8">
          <div className="flex items-start gap-4">
            <div className={`w-14 h-14 rounded-xl ${colors.iconBg} ${colors.iconText} flex items-center justify-center text-3xl flex-shrink-0`}>
              {tool.icon}
            </div>
            <div className="flex-1">
              <div className="flex items-center gap-3 mb-2">
                <Title level={1} className="!mb-0 !text-3xl">{tool.title}</Title>
                <Tag color={colors.tag}>{tool.categoryTag}</Tag>
              </div>
              <Text type="secondary">{tool.description}</Text>
            </div>
          </div>
        </motion.div>

        <div className="grid grid-cols-1 lg:grid-cols-2 gap-6 mb-8">
          <motion.div initial={{ opacity: 0, x: -20 }} animate={{ opacity: 1, x: 0 }} transition={{ duration: 0.5 }}>
            <Card
              title="参数设置"
              className={`border-2 ${colors.border} rounded-2xl shadow-lg bg-white/80 backdrop-blur-md`}
              styles={{ body: { padding: '24px' } }}
            >
              <Spin spinning={detailLoading}>
                <ToolForm
                  formConfig={tool.formConfig}
                  onSubmit={handleSubmit}
                  loading={processing}
                  initialInputParams={detailFormState?.initialInputParams}
                />
              </Spin>
            </Card>
          </motion.div>
          <motion.div initial={{ opacity: 0, x: 20 }} animate={{ opacity: 1, x: 0 }} transition={{ duration: 0.5 }}>
            <Card
              title="生成结果"
              className="h-full border-2 border-slate-200 rounded-2xl shadow-lg bg-white/80 backdrop-blur-md"
            >
              <ToolResult
                status={
                  processing
                    ? 'pending'
                    : resultError
                      ? 'failed'
                      : result?.images?.length
                        ? 'success'
                        : 'idle'
                }
                result={result}
                errorMessage={resultError}
              />
            </Card>
          </motion.div>
        </div>

        {tool.features?.length > 0 && (
          <motion.div initial={{ opacity: 0, y: 20 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.5, delay: 0.2 }}>
            <Card title="功能说明" className="rounded-2xl border border-slate-200 bg-white/80 backdrop-blur-md">
              <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                {tool.features.map((f, i) => (
                  <div key={i} className="flex items-start gap-2">
                    <div className={`w-1.5 h-1.5 rounded-full ${colors.iconBg} mt-2 flex-shrink-0`} />
                    <span className="text-slate-700">{f}</span>
                  </div>
                ))}
              </div>
            </Card>
          </motion.div>
        )}
      </div>
    </div>
  );
}
