'use client';

import React, { useRef, useState, useEffect } from 'react';
import { Sender } from '@ant-design/x';
import { Flex, Button, message, Tooltip } from 'antd';
import { OpenAIOutlined } from '@ant-design/icons';
import { AttachmentHeader, AttachmentTrigger, extractFileId } from './AttachmentSection';
import ModelPreferencePopover from './ModelPreferencePopover';

const Switch = Sender.Switch;

const AUTO_TOOL_IDS = ['auto'];

const SwitchTextStyle = {
  display: 'inline-flex',
  width: 28,
  justifyContent: 'center',
  alignItems: 'center',
};

const TOOLTIP_PLANNING = '规划模式：开启后 AI 会先规划再执行，适合多步骤或复杂任务';

export default function ChatInput({ send, placeholder, inputInfo }) {
  const [messageApi, contextHolder] = message.useMessage();
  const [value, setValue] = useState('');
  const [loading, setLoading] = useState(false);
  const [attachmentOpen, setAttachmentOpen] = useState(false);
  const [items, setItems] = useState([]);
  const [deepThink, setDeepThink] = useState(0);
  const [toolIds, setToolIds] = useState(AUTO_TOOL_IDS);
  const [modelAuto, setModelAuto] = useState(true);
  const lastManualToolIdsRef = useRef([]);

  const senderRef = useRef(null);
  const attachmentsRef = useRef(null);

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

  // 从父组件 inputInfo 同步模型偏好初始值
  useEffect(() => {
    const pref = inputInfo?.modelPreference;
    // 新结构：toolIds === ['auto']（推荐）或历史兼容 'auto' / string[]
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

    // 兼容旧结构：imageGen/imageEdit/auto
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

  const collectFileIds = () =>
    items
      .filter((item) => {
        if (item.status !== 'done') return false;
        if (!item.fileId) {
          const id = extractFileId(item.response);
          if (id) {
            item.fileId = id;
            return true;
          }
          return false;
        }
        return true;
      })
      .map((item) => item.fileId);

  const collectAttachments = () =>
    items.map((item) => {
      const fileId = item.fileId ?? extractFileId(item.response);
      return {
        uid: item.uid,
        name: item.name,
        type: item.type,
        status: item.status,
        size: item.size,
        url: item.url,
        thumbUrl: item.thumbUrl || item.url,
        fileId,
        response: item.response,
      };
    });

  const sendMessage = (inputValue) => {
    const fileIds = collectFileIds();
    const attachments = collectAttachments();

    send({
      __trigger: 'submit',
      message: inputValue,
      fileId: fileIds,
      deepThink,
      attachments,
      modelPreference: { toolIds: modelAuto ? AUTO_TOOL_IDS : toolIds },
    });

    setValue('');
    setItems([]);
  };

  const handleSubmit = (nextValue) => {
    if (!nextValue?.trim() && items.length === 0) return;
    sendMessage(nextValue ?? '');
    setLoading(true);
  };

  const senderHeader = (
    <AttachmentHeader
      items={items}
      setItems={setItems}
      open={attachmentOpen}
      onOpenChange={setAttachmentOpen}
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
        rootClassName="pre-message-sender"
        value={value}
        suffix={false}
        header={senderHeader}
        onChange={setValue}
        autoSize={{ minRows: 4, maxRows: 6 }}
        placeholder={placeholder}
        footer={(actionNode) => (
          <Flex justify="space-between" align="center">
            <Flex gap="small" align="center">
              <AttachmentTrigger
                open={attachmentOpen}
                onOpenChange={setAttachmentOpen}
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
                    <>
                      规划模式:<span style={SwitchTextStyle}>打开</span>
                    </>
                  }
                  unCheckedChildren={
                    <>
                      规划模式:<span style={SwitchTextStyle}>关闭</span>
                    </>
                  }
                  onChange={(checked) => {
                    const newDeepThink = checked ? 1 : 0;
                    setDeepThink(newDeepThink);
                  }}
                  icon={<OpenAIOutlined />}
                />
              </Tooltip>
            </Flex>
            {actionNode}
          </Flex>
        )}
        onCancel={() => setLoading(false)}
        onSubmit={handleSubmit}
        onPasteFile={(files) => {
          files?.forEach((file) => attachmentsRef.current?.upload(file));
          setAttachmentOpen(true);
        }}
      />
    </div>
  );
}
