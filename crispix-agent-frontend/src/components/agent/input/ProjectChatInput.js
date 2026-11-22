import React, { useEffect, useRef, useState } from 'react';
import { Sender } from '@ant-design/x';
import { Flex, message, Tooltip } from 'antd';
import { OpenAIOutlined } from '@ant-design/icons';
import { AttachmentHeader, AttachmentTrigger } from './AttachmentSection';
import ModelPreferencePopover from './ModelPreferencePopover';
import ContextUsageBar from './ContextUsageBar';

const Switch = Sender.Switch;

const AUTO_TOOL_IDS = ['auto'];

const TOOLTIP_PLANNING = '规划模式：开启后 AI 会先规划再执行，适合多步骤或复杂任务';

/**
 * ProjectChatInput - 专门用于 project 页面的输入框组件
 * 与 ChatInput 的区别：
 * 1. 不需要创建项目，直接发送 SSE 请求
 * 2. 确保 fileId 正确提取和传递
 * 3. 简化逻辑，专注于 project 页面的场景
 */
const ProjectChatInput = ({ send, placeholder, inputInfo, loading: sseLoading = false, onStop, contextUsage }) => {
  const [messageApi, contextHolder] = message.useMessage();
  const [value, setValue] = useState("");
  const [loading, setLoading] = useState(false);
  const [open, setOpen] = useState(false);
  const [items, setItems] = useState([]);
  const [deepThink, setDeepThink] = useState(0);
  const [toolIds, setToolIds] = useState(AUTO_TOOL_IDS);
  const [modelAuto, setModelAuto] = useState(true);
  const senderRef = useRef(null);
  const attachmentsRef = useRef(null);
  const lastManualToolIdsRef = useRef([]);

  const isAutoToolIds = (v) => {
    if (v === 'auto') return true;
    if (Array.isArray(v) && v.length === 1 && v[0] === 'auto') return true;
    return false;
  };

  const normalizeManualToolIds = (v) => {
    const arr = Array.isArray(v) ? v : (v ? [v] : []);
    const cleaned = arr.filter((x) => x && x !== 'auto');
    return [...new Set(cleaned.map(String))];
  };

  useEffect(() => {
    const pref = inputInfo?.modelPreference;
    if (pref?.toolIds !== undefined) {
      if (isAutoToolIds(pref.toolIds)) {
        setModelAuto(true);
        setToolIds(AUTO_TOOL_IDS);
      } else {
        setModelAuto(false);
        const manual = normalizeManualToolIds(pref.toolIds);
        setToolIds(manual);
        if (manual.length > 0) lastManualToolIdsRef.current = manual;
      }
      return;
    }

    // 兼容旧结构
    if (pref?.imageGen) {
      const manual = normalizeManualToolIds(pref.imageGen);
      setToolIds(manual);
      if (manual.length > 0) lastManualToolIdsRef.current = manual;
    }
    if (pref?.auto !== undefined) {
      const auto = !!pref.auto;
      setModelAuto(auto);
      if (auto) setToolIds(AUTO_TOOL_IDS);
    }
  }, [inputInfo?.modelPreference?.toolIds, inputInfo?.modelPreference?.imageGen, inputInfo?.modelPreference?.auto]);

  const handleToolIdsChange = (nextToolIds) => {
    if (nextToolIds != null) {
      const manual = normalizeManualToolIds(nextToolIds);
      setToolIds(manual);
      if (manual.length > 0) lastManualToolIdsRef.current = manual;
    }
  };

  const handleModelAutoChange = (auto) => {
    setModelAuto(auto);
    if (auto) {
      setToolIds(AUTO_TOOL_IDS);
    } else {
      setToolIds(lastManualToolIdsRef.current?.length ? lastManualToolIdsRef.current : []);
    }
  };

  const sendMessage = (inputValue) => {
    const fileIds = items
      .filter((item) => item.status === 'done' && item.fileId)
      .map((item) => item.fileId);

    const attachments = items.map((item) => ({
      uid: item.uid,
      name: item.name,
      type: item.type,
      status: item.status,
      size: item.size,
      url: item.url,
      thumbUrl: item.thumbUrl || item.url,
      fileId: item.fileId,
      response: item.response,
    }));

    send({
      __trigger: 'submit',
      message: inputValue,
      fileId: fileIds.length > 0 ? fileIds : undefined,
      deepThink,
      attachments,
      modelPreference: { toolIds: modelAuto ? AUTO_TOOL_IDS : toolIds },
    });

    setValue('');
    setItems([]);
  };

  const handleSubmit = (nextValue) => {
    if (!nextValue.trim() && items.length === 0) return;
    sendMessage(nextValue || "");
    setLoading(true);
  };

  const SwitchTextStyle = {
    display: 'inline-flex',
    width: 28,
    justifyContent: 'center',
    alignItems: 'center',
  };

  const senderHeader = (
    <AttachmentHeader
      items={items}
      setItems={setItems}
      open={open}
      onOpenChange={setOpen}
      attachmentsRef={attachmentsRef}
      getDropContainer={() => senderRef.current?.nativeElement}
      messageApi={messageApi}
    />
  );

  return (
    <div>
      {contextHolder}
      <Sender
        ref={senderRef}
        value={value}
        suffix={false}
        header={senderHeader}
        onChange={setValue}
        loading={sseLoading}
        autoSize={{ minRows: 2, maxRows: 6 }}
        placeholder={placeholder}
        className="w-600 bg-white/90 backdrop-blur-lg rounded-2xl shadow-[0_20px_50px_rgba(0,0,0,0.25)] drop-shadow-2xl border border-white/30"
        footer={(actionNode) => (
          <Flex justify="space-between" align="center">
            <Flex gap="small" align="center">
              <AttachmentTrigger
                open={open}
                onOpenChange={setOpen}
                itemsCount={items.length}
              />
              <ModelPreferencePopover
                toolIds={toolIds}
                onToolIdsChange={handleToolIdsChange}
                modelAuto={modelAuto}
                onModelAutoChange={handleModelAutoChange}
              />
              <Tooltip title={TOOLTIP_PLANNING} placement="top">
                <Switch
                  value={deepThink === 1}
                  checkedChildren={
                    <>规划模式:<span style={SwitchTextStyle}>打开</span></>
                  }
                  unCheckedChildren={
                    <>规划模式:<span style={SwitchTextStyle}>关闭</span></>
                  }
                  onChange={(checked) => {
                    const newDeepThink = checked ? 1 : 0;
                    setDeepThink(newDeepThink);
                  }}
                  icon={<OpenAIOutlined />}
                />
              </Tooltip>
            </Flex>
            {/* 上下文圆形进度条：在发送按钮左边 */}
            <Flex align="center" gap={2}>
              <ContextUsageBar contextUsage={contextUsage} />
              {actionNode}
            </Flex>
          </Flex>
        )}
        onCancel={() => {
          onStop?.();
          setLoading(false);
        }}
        onSubmit={handleSubmit}
        onPasteFile={(files) => {
          for (const file of files) attachmentsRef.current?.upload(file);
          setOpen(true);
        }}
      />
    </div>
  );
};

export default ProjectChatInput;
