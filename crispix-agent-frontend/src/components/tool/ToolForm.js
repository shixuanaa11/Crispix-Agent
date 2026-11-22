"use client";

import { Form, Input, InputNumber, Select, Checkbox, Slider, Button, Card } from "antd";
import { useCallback, useState, useEffect, useMemo } from "react";
import SingleFileUpload from "./SingleFileUpload";
import MultiFileUpload from "./MultiFileUpload";
import { matchInputParamsToForm } from "@/utils/toolDetailForm";

/**
 * 动态表单组件
 * 根据 formConfig 配置动态渲染表单字段。
 * 传入 initialInputParams（详情接口的 inputParams）时，表单会根据 formConfig 中各字段的 paramKey 自行解构回填。
 * formConfig 中文件字段可配置 paramKey，如 { key: 'fileId', type: 'single_file', paramKey: 'image' } 表示后端参数名为 image。
 */
export default function ToolForm({ formConfig, onSubmit, loading, initialInputParams }) {
  const [form] = Form.useForm();

  // 由 initialInputParams + formConfig 解构出的回填数据（paramKeyMap 从 formConfig 的 paramKey 生成）
  const parsed = useMemo(() => {
    if (!initialInputParams || !formConfig?.length) return null;
    const paramKeyMap = formConfig.reduce((acc, f) => {
      if (f.paramKey) acc[f.paramKey] = f.key;
      return acc;
    }, {});
    return matchInputParamsToForm(formConfig, initialInputParams, paramKeyMap);
  }, [initialInputParams, formConfig]);

  const [fileId, setFileId] = useState({});
  const [fileIds, setFileIds] = useState({});

  // 从详情回填：有 parsed 时同步到表单和上传状态
  useEffect(() => {
    if (!parsed) return;
    if (Object.keys(parsed.formValues).length > 0) {
      form.setFieldsValue(parsed.formValues);
    }
    if (Object.keys(parsed.fileId).length > 0) {
      setFileId((prev) => ({ ...prev, ...parsed.fileId }));
    }
    if (Object.keys(parsed.fileIds).length > 0) {
      setFileIds((prev) => ({ ...prev, ...parsed.fileIds }));
    }
  }, [form, parsed]);

  // 监听表单值变化，实时显示（包含所有字段的值）
  const formValues = Form.useWatch([], form);

  // 处理单图上传字段值变化
  const handleSingleFileChange = useCallback((fieldKey, value) => {
    setFileId((prev) => ({
      ...prev,
      [fieldKey]: value,
    }));
  }, []);

  // 处理多图上传字段值变化
  const handleMultiFileChange = useCallback((fieldKey, value) => {
    setFileIds((prev) => ({
      ...prev,
      [fieldKey]: value,
    }));
  }, []);




  const renderFormField = (field) => {
    const { key, type, label, required, defaultValue, placeholder, helpText, showWhen, ...rest } = field;
    
    // 检查条件显示
    if (showWhen) {
      const watchValue = formValues?.[showWhen.field];
      if (watchValue !== showWhen.value) {
        return null;
      }
    }
    
    switch (type) {
      case "single_file":
        return (
          <Form.Item
            key={key}
            label={label}
            help={helpText}
            style={{ marginBottom: "36px" }}
            required={required}
          >
            <SingleFileUpload
              label={label}
              accept={rest.accept || "image/*"}
              maxSize={rest.maxSize}
              onChange={(value) => handleSingleFileChange(key, value)}
              initialValue={parsed?.fileIdPreview?.[key]}
            />
          </Form.Item>
        );        
      case "multi_file":
        return (
          <Form.Item
            key={key}
            label={label}
            help={helpText}
            style={{ marginBottom: "36px" }}
            required={required}
          >
            <MultiFileUpload
              label={label}
              accept={rest.accept || "image/*"}
              maxSize={rest.maxSize}
              maxCount={rest.maxCount || 5}
              onChange={(value) => handleMultiFileChange(key, value)}
              initialValue={parsed?.fileIdsPreview?.[key]}
            />
          </Form.Item>
        );
        
      case "text":
      case "textarea":
        // 构建验证规则：如果有自定义 rules，合并它们；否则只使用 required 规则
        const textRules = [];
        if (required) {
          textRules.push({ required: true, message: `请输入${label}` });
        }
        if (rest.rules && Array.isArray(rest.rules)) {
          textRules.push(...rest.rules);
        }
        
        return (
          <Form.Item
            key={key}
            name={key}
            label={label}
            rules={textRules.length > 0 ? textRules : undefined}
            help={helpText}
            style={{ marginBottom: "36px" }}
          >
            {type === "textarea" ? (
              <Input.TextArea placeholder={placeholder} rows={4} />
            ) : (
              <Input placeholder={placeholder} />
            )}
          </Form.Item>
        );
        
      case "number":
        return (
          <Form.Item
            key={key}
            name={key}
            label={label}
            rules={[{ required, message: `请输入${label}` }]}
            help={helpText}
            style={{ marginBottom: "36px" }}
          >
            <InputNumber
              placeholder={placeholder}
              min={rest.min}
              max={rest.max}
              step={rest.step}
              style={{ width: "100%" }}
            />
          </Form.Item>
        );
        
      case "select":
        return (
          <Form.Item
            key={key}
            name={key}
            label={label}
            rules={[{ required, message: `请选择${label}` }]}
            help={helpText}
            style={{ marginBottom: "36px" }}
          >
            <Select placeholder={placeholder}>
              {rest.options?.map((option) => (
                <Select.Option key={option.value} value={option.value}>
                  {option.label}
                </Select.Option>
              ))}
            </Select>
          </Form.Item>
        );
        
      case "Checkbox":
        return (
          <Form.Item
            key={key}
            name={key}
            valuePropName="checked"
            help={helpText}
            style={{ marginBottom: "45px" }}
          >
            <Checkbox>{label}</Checkbox>
          </Form.Item>
        );
        
      case "slider":
        return (
          <Form.Item
            key={key}
            name={key}
            label={label}
            help={helpText}
            style={{ marginBottom: "36px" }}
          >
            <Slider
              min={rest.min}
              max={rest.max}
              range={rest.range}
              marks={rest.marks}
            />
          </Form.Item>
        );
        
      default:
        return null;
    }
  };

  // 初始化默认值（formConfig 默认 + 详情回填的 formValues）
  const defaultFromConfig = formConfig?.reduce((acc, field) => {
    if (field.defaultValue !== undefined && field.type !== "single_file" && field.type !== "multi_file") {
      acc[field.key] = field.defaultValue;
    }
    return acc;
  }, {}) || {};
  const initialValues = { ...defaultFromConfig, ...(parsed?.formValues || {}) };

  // 处理表单提交 - 合并表单值和上传字段值
  const handleFormFinish = useCallback(
    (values) => {
      // 合并表单值和上传字段值
      const finalValues = {
        ...values,
        ...fileId,
        ...fileIds,
      };
      
      onSubmit(finalValues);
    },
    [onSubmit, fileId, fileIds]
  );

  // 合并表单值和上传字段值用于显示
  const displayValues = {
    ...formValues,
    ...fileId,
    ...fileIds,
  };

  return (
    <>
      <Form
        form={form}
        layout="vertical"
        initialValues={initialValues}
        onFinish={handleFormFinish}
      >
        {formConfig?.map((field) => renderFormField(field))}
        <Form.Item style={{ marginBottom: 0, marginTop: "32px" }}>
          <Button
            type="primary"
            htmlType="submit"
            size="large"
            block
            loading={loading}
          >
            开始处理
          </Button>
        </Form.Item>
      </Form>
      
      {/* 显示表单值 */}
      <Card
        title="表单值（实时预览）"
        size="small"
        style={{ marginTop: "24px" }}
      >
        <pre
          style={{
            margin: 0,
            padding: "12px",
            background: "#f5f5f5",
            borderRadius: "4px",
            fontSize: "12px",
            maxHeight: "300px",
            overflow: "auto",
            whiteSpace: "pre-wrap",
            wordBreak: "break-word",
          }}
        >
          {JSON.stringify(displayValues || {}, null, 2)}
        </pre>
      </Card>
    </>
  );
}
