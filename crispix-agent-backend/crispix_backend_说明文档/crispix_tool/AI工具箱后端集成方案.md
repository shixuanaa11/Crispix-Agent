# AI 工具箱后端集成方案

## 📋 方案概述

将静态的工具数据改为从后端动态获取，使用 Next.js 动态路由实现工具列表和详情页。

---

## 🔌 API 接口设计

### 1. 获取工具列表接口

**接口路径**: `GET /tool/list`

**请求参数**:
```javascript
{
  category?: string,  // 可选，分类筛选：'image-processing' | 'style-transfer' | 'creative' | 'utility'
  keyword?: string,  // 可选，搜索关键词
  current?: number,  // 可选，当前页码，默认 1
  size?: number      // 可选，每页数量，默认 20
}
```

**响应格式**:
```javascript
{
  code: 0,
  message: "success",
  data: {
    records: [
      {
        id: "enhance",
        title: "图像变清",
        description: "AI超分辨率技术，一键提升图像清晰度，还原细节",
        category: "image-processing",
        color: "blue",
        imgUrl: "https://example.com/image.jpg",
        badges: ["热门", "专业"],  // 可选，标签数组，支持多个标签，如 ["热门", "专业"]，空数组或 null 表示不显示标签
        icon: "FileImageOutlined",  // 图标名称，前端映射
        features: ["特性1", "特性2"],  // 功能特性列表
        useCases: ["场景1", "场景2"]   // 使用场景列表（在详情页中显示）
      }
    ],
    total: 14,
    current: 1,
    size: 20
  }
}
```

### 2. 获取工具详情接口

**接口路径**: `GET /tool/detail`

**请求参数**:
```javascript
{
  toolId: string  // 工具ID，如 'enhance'
}
```

**响应格式**:
```javascript
{
  code: 0,
  message: "success",
  data: {
    id: "enhance",
    title: "图像变清",
    description: "AI超分辨率技术，一键提升图像清晰度，还原细节",
    category: "image-processing",
    color: "blue",
    imgUrl: "https://example.com/image.jpg",
    badges: ["热门", "专业"],
    icon: "FileImageOutlined",
    features: [
      "支持 2x、4x 超分辨率放大",
      "智能细节还原",
      "支持多种图片格式",
      "批量处理功能"
    ],
    useCases: [
      "修复模糊照片",
      "提升低分辨率图片",
      "放大图片尺寸",
      "增强图片细节"
    ],
    // 表单配置：定义用户需要填写的参数
    formConfig: [
      {
        key: "file",              // 字段标识，用于提交数据
        type: "file",             // 字段类型：file, text, number, select, switch, textarea
        label: "上传图片",         // 字段标签
        required: true,           // 是否必填
        accept: "image/*",        // 文件类型限制（仅 file 类型）
        multiple: false,          // 是否支持多文件（仅 file 类型）
        maxSize: 10485760,        // 最大文件大小（字节，仅 file 类型）
        placeholder: "请选择图片文件",
        helpText: "支持 JPG、PNG、WEBP 格式，最大 10MB"
      },
      {
        key: "scale",
        type: "select",
        label: "放大倍数",
        required: true,
        defaultValue: "2",
        options: [
          { label: "2倍", value: "2" },
          { label: "4倍", value: "4" },
          { label: "8倍", value: "8" }
        ],
        helpText: "选择图像放大倍数"
      },
      {
        key: "format",
        type: "select",
        label: "输出格式",
        required: false,
        defaultValue: "original",
        options: [
          { label: "保持原格式", value: "original" },
          { label: "JPG", value: "jpg" },
          { label: "PNG", value: "png" },
          { label: "WEBP", value: "webp" }
        ]
      },
      {
        key: "quality",
        type: "number",
        label: "图片质量",
        required: false,
        defaultValue: 90,
        min: 1,
        max: 100,
        helpText: "1-100，数值越高质量越好"
      }
    ]
    // 其他详细信息...
  }
}
```

### 3. 使用工具接口

**接口路径**: `POST /tool/use`

**请求参数**:
```javascript
{
  toolId: string,           // 工具ID
  fileId?: string[],        // 上传的文件ID列表（如果 formConfig 中有 file 类型字段）
  params?: {                // 工具特定参数，根据 formConfig 中的字段配置提交
    [key: string]: any      // key 对应 formConfig 中每个字段的 key 值
  }
}
```

**请求参数说明**:
- `fileId`: 如果工具需要上传文件，先调用文件上传接口获取文件ID，然后将文件ID数组传入
- `params`: 根据工具详情接口返回的 `formConfig` 配置，提交对应的参数值
  - 例如：如果 `formConfig` 中有 `{key: "scale", type: "select", ...}`，则 `params.scale` 应该是对应的选项值

**示例**:
```javascript
// 假设工具详情返回的 formConfig 为：
// [
//   { key: "file", type: "file", ... },
//   { key: "scale", type: "select", options: [{value: "2"}, {value: "4"}] },
//   { key: "format", type: "select", ... }
// ]

// 使用工具时的请求：
{
  toolId: "enhance",
  fileId: ["file-id-1", "file-id-2"],  // 先上传文件获取的ID
  params: {
    scale: "4",      // 对应 formConfig 中 key="scale" 的字段
    format: "png"    // 对应 formConfig 中 key="format" 的字段
  }
}
```

**响应格式**:
```javascript
{
  code: 0,
  message: "success",
  data: {
    taskId: "xxx",  // 任务ID，用于查询处理结果
    status: "processing"  // 处理状态
  }
}
```

---

## 📁 前端实现方案

### 1. API 函数定义

**文件**: `src/api/tool.js`

```javascript
import request from "@/utils/request";

/**
 * 获取工具列表
 * @param {Object} params
 * @param {string} params.category - 分类筛选
 * @param {string} params.keyword - 搜索关键词
 * @param {number} params.current - 当前页码
 * @param {number} params.size - 每页数量
 */
export const getToolList = async ({ category, keyword, current = 1, size = 20 } = {}) => {
  const params = { current, size };
  if (category) params.category = category;
  if (keyword) params.keyword = keyword;
  
  const response = await request.get('/tool/list', { params });
  return response.data;
};

/**
 * 获取工具详情
 * @param {string} toolId - 工具ID
 */
export const getToolDetail = async (toolId) => {
  const response = await request.get('/tool/detail', {
    params: { toolId }
  });
  return response.data;
};

/**
 * 使用工具
 * @param {Object} params
 * @param {string} params.toolId - 工具ID
 * @param {string[]} params.fileId - 文件ID列表
 * @param {Object} params.params - 工具特定参数
 */
export const useTool = async ({ toolId, fileId, params }) => {
  const response = await request.post('/tool/use', {
    toolId,
    fileId,
    params
  });
  return response.data;
};
```

### 2. 图标映射工具

**文件**: `src/utils/toolIcons.js`

```javascript
import {
  FileImageOutlined,
  AppstoreOutlined,
  StarOutlined,
  ToolOutlined,
  ThunderboltOutlined,
  ScissorOutlined,
  BgColorsOutlined,
  PictureOutlined,
  ExpandOutlined,
  MergeCellsOutlined,
  SwapOutlined,
  CompressOutlined,
  FormatPainterOutlined
} from '@ant-design/icons';

const iconMap = {
  FileImageOutlined,
  AppstoreOutlined,
  StarOutlined,
  ToolOutlined,
  ThunderboltOutlined,
  ScissorOutlined,
  BgColorsOutlined,
  PictureOutlined,
  ExpandOutlined,
  MergeCellsOutlined,
  SwapOutlined,
  CompressOutlined,
  FormatPainterOutlined
};

/**
 * 根据图标名称获取图标组件
 * @param {string} iconName - 图标名称
 * @returns {React.Component} 图标组件
 */
export const getIcon = (iconName) => {
  const IconComponent = iconMap[iconName];
  return IconComponent ? <IconComponent /> : <FileImageOutlined />;
};
```

### 3. 工具列表页面改造

**文件**: `src/app/zh/tool/page.js`

**主要改动**:
1. 使用 `useState` 和 `useEffect` 获取工具列表
2. 从 API 获取数据，替换静态数据
3. 处理加载状态和错误状态
4. 支持分页（如果需要）

**关键代码**:
```javascript
import { useState, useEffect } from 'react';
import { getToolList } from '@/api/tool';
import { getIcon } from '@/utils/toolIcons';

export default function ToolPage() {
  const [tools, setTools] = useState([]);
  const [loading, setLoading] = useState(true);
  const [activeCategory, setActiveCategory] = useState('all');
  const [searchText, setSearchText] = useState('');

  // 获取工具列表
  useEffect(() => {
    const fetchTools = async () => {
      setLoading(true);
      try {
        const data = await getToolList({
          category: activeCategory === 'all' ? null : activeCategory,
          keyword: searchText || null
        });
        
        if (data?.records) {
          // 处理图标映射
          const toolsWithIcons = data.records.map(tool => ({
            ...tool,
            icon: getIcon(tool.icon)
          }));
          setTools(toolsWithIcons);
        }
      } catch (error) {
        console.error('获取工具列表失败:', error);
        message.error('获取工具列表失败');
      } finally {
        setLoading(false);
      }
    };

    fetchTools();
  }, [activeCategory, searchText]);

  // ... 其他代码
}
```

### 4. 工具详情页面改造

**文件**: `src/app/zh/tool/[toolId]/page.js`

**主要改动**:
1. 使用 `useParams` 获取工具ID
2. 使用 `useEffect` 获取工具详情
3. 处理加载状态和404情况

**关键代码**:
```javascript
import { useParams } from 'next/navigation';
import { useState, useEffect } from 'react';
import { getToolDetail } from '@/api/tool';
import { getIcon } from '@/utils/toolIcons';

export default function ToolDetailPage() {
  const params = useParams();
  const toolId = params.toolId;
  const [tool, setTool] = useState(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    const fetchToolDetail = async () => {
      if (!toolId) return;
      
      setLoading(true);
      try {
        const data = await getToolDetail(toolId);
        if (data) {
          // 处理图标映射
          setTool({
            ...data,
            icon: getIcon(data.icon)
          });
        }
      } catch (error) {
        console.error('获取工具详情失败:', error);
        message.error('获取工具详情失败');
      } finally {
        setLoading(false);
      }
    };

    fetchToolDetail();
  }, [toolId]);

  if (loading) {
    return <Spin size="large" className="flex justify-center items-center min-h-screen" />;
  }

  if (!tool) {
    return (
      <Result
        status="404"
        title="工具不存在"
        subTitle="抱歉，您访问的工具不存在或已被删除"
        extra={
          <Button type="primary" onClick={() => router.push('/zh/tool')}>
            返回工具箱
          </Button>
        }
      />
    );
  }

  // ... 渲染工具详情
}
```

**表单渲染示例**:
```javascript
import { Form, Upload, Input, InputNumber, Select, Switch, Slider, Button, message } from 'antd';
import { UploadOutlined } from '@ant-design/icons';

// 根据 formConfig 动态渲染表单字段
const renderFormField = (field, form) => {
  const { key, type, label, required, defaultValue, placeholder, helpText, ...rest } = field;
  
  switch (type) {
    case 'file':
      return (
        <Form.Item
          key={key}
          name={key}
          label={label}
          rules={[{ required, message: `请${label}` }]}
          help={helpText}
        >
          <Upload
            accept={rest.accept}
            multiple={rest.multiple}
            maxCount={rest.maxCount}
            beforeUpload={(file) => {
              // 文件大小验证
              if (rest.maxSize && file.size > rest.maxSize) {
                message.error(`文件大小不能超过 ${rest.maxSize / 1024 / 1024}MB`);
                return false;
              }
              // 阻止自动上传，手动处理
              return false;
            }}
          >
            <Button icon={<UploadOutlined />}>{label}</Button>
          </Upload>
        </Form.Item>
      );
      
    case 'text':
    case 'textarea':
      return (
        <Form.Item
          key={key}
          name={key}
          label={label}
          rules={[{ required, message: `请输入${label}` }]}
          help={helpText}
        >
          {type === 'textarea' ? (
            <Input.TextArea placeholder={placeholder} rows={4} />
          ) : (
            <Input placeholder={placeholder} />
          )}
        </Form.Item>
      );
      
    case 'number':
      return (
        <Form.Item
          key={key}
          name={key}
          label={label}
          rules={[{ required, message: `请输入${label}` }]}
          help={helpText}
        >
          <InputNumber
            placeholder={placeholder}
            min={rest.min}
            max={rest.max}
            step={rest.step}
            style={{ width: '100%' }}
          />
        </Form.Item>
      );
      
    case 'select':
      return (
        <Form.Item
          key={key}
          name={key}
          label={label}
          rules={[{ required, message: `请选择${label}` }]}
          help={helpText}
        >
          <Select placeholder={placeholder}>
            {rest.options?.map(option => (
              <Select.Option key={option.value} value={option.value}>
                {option.label}
              </Select.Option>
            ))}
          </Select>
        </Form.Item>
      );
      
    case 'switch':
      return (
        <Form.Item
          key={key}
          name={key}
          label={label}
          valuePropName="checked"
          help={helpText}
        >
          <Switch />
        </Form.Item>
      );
      
    case 'slider':
      return (
        <Form.Item
          key={key}
          name={key}
          label={label}
          help={helpText}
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

// 在组件中使用
const [form] = Form.useForm();

// 提交表单
const handleSubmit = async (values) => {
  try {
    // 分离文件和其他参数
    const fileIds = [];
    const params = {};
    
    Object.keys(values).forEach(key => {
      const field = tool.formConfig?.find(f => f.key === key);
      if (field?.type === 'file') {
        // 处理文件上传，获取文件ID
        // fileIds.push(...uploadedFileIds);
      } else {
        params[key] = values[key];
      }
    });
    
    // 调用使用工具接口
    await useTool({
      toolId: tool.id,
      fileId: fileIds,
      params
    });
    
    message.success('工具使用成功');
  } catch (error) {
    message.error('工具使用失败');
  }
};

// 渲染表单
{tool.formConfig && tool.formConfig.length > 0 && (
  <Form
    form={form}
    layout="vertical"
    initialValues={tool.formConfig.reduce((acc, field) => {
      if (field.defaultValue !== undefined) {
        acc[field.key] = field.defaultValue;
      }
      return acc;
    }, {})}
    onFinish={handleSubmit}
  >
    {tool.formConfig.map(field => renderFormField(field, form))}
    <Form.Item>
      <Button type="primary" htmlType="submit" size="large" block>
        开始处理
      </Button>
    </Form.Item>
  </Form>
)}
```

---

## 🔄 数据流设计

```
用户访问 /zh/tool
    ↓
页面加载，显示 Loading
    ↓
调用 getToolList() API
    ↓
后端返回工具列表数据
    ↓
前端处理数据（图标映射、格式化等）
    ↓
渲染工具卡片列表
    ↓
用户点击工具卡片
    ↓
跳转到 /zh/tool/[toolId]
    ↓
页面加载，显示 Loading
    ↓
调用 getToolDetail(toolId) API
    ↓
后端返回工具详情数据
    ↓
渲染工具详情页面
```

---

## 🎯 实现步骤

### Phase 1: 后端接口开发

1. **创建工具实体类**
   - 定义工具数据结构
   - 包含所有必要字段

2. **实现工具列表接口**
   - 支持分类筛选
   - 支持关键词搜索
   - 支持分页

3. **实现工具详情接口**
   - 根据 toolId 查询工具详情
   - 返回完整工具信息

4. **数据库设计**（如果需要）
   - 工具表结构
   - 分类表结构
   - 关联关系

### Phase 2: 前端 API 集成

1. **创建 API 文件**
   - `src/api/tool.js` - 工具相关 API

2. **创建工具函数**
   - `src/utils/toolIcons.js` - 图标映射工具

3. **更新工具列表页面**
   - 集成 API 调用
   - 处理加载和错误状态

4. **更新工具详情页面**
   - 集成 API 调用
   - 处理404情况

### Phase 3: 优化和增强

1. **缓存策略**
   - 使用 React Query 或 SWR 缓存数据
   - 减少重复请求

2. **错误处理**
   - 统一错误处理
   - 友好的错误提示

3. **性能优化**
   - 图片懒加载
   - 虚拟滚动（如果工具很多）

4. **SEO 优化**（可选）
   - 使用 Next.js 的 `generateStaticParams` 预生成静态页面
   - 或使用 `generateMetadata` 动态生成 meta 信息

---

## 📊 数据结构设计

### 工具数据模型

```typescript
interface Tool {
  id: string;                    // 工具ID，唯一标识
  title: string;                 // 工具名称
  description: string;          // 工具描述
  category: string;              // 分类：'image-processing' | 'style-transfer' | 'creative' | 'utility'
  color: string;                 // 颜色主题：'blue' | 'purple' | 'orange' | 'green'
  imgUrl?: string;               // 工具图片URL（可选）
  badges?: string[];             // 标签数组（可选），支持多个标签，如 ['热门', '专业']，空数组或 null 表示不显示标签
  icon: string;                  // 图标名称，前端映射
  features: string[];            // 功能特性列表（在详情页中显示）
  useCases: string[];            // 使用场景列表（在详情页中显示）
  formConfig?: FormField[];      // 表单配置（可选），定义用户需要填写的参数
  status?: 'active' | 'coming-soon' | 'deprecated';  // 工具状态
  memberLevel?: number;          // 所需会员等级（0-非会员，1-普通会员，2-高级会员）
  createdAt?: string;            // 创建时间
  updatedAt?: string;            // 更新时间
}

// 表单字段配置
interface FormField {
  key: string;                   // 字段标识，用于提交数据
  type: 'file' | 'text' | 'number' | 'select' | 'switch' | 'textarea' | 'slider';  // 字段类型
  label: string;                 // 字段标签
  required?: boolean;            // 是否必填，默认 false
  defaultValue?: any;           // 默认值
  placeholder?: string;         // 占位符（text, number, textarea 类型）
  helpText?: string;            // 帮助文本
  
  // file 类型专用
  accept?: string;              // 文件类型限制，如 "image/*", ".jpg,.png"
  multiple?: boolean;           // 是否支持多文件，默认 false
  maxSize?: number;             // 最大文件大小（字节）
  maxCount?: number;            // 最大文件数量（multiple=true 时）
  
  // number 类型专用
  min?: number;                 // 最小值
  max?: number;                 // 最大值
  step?: number;                // 步长
  
  // select 类型专用
  options?: Array<{              // 选项列表
    label: string;              // 显示文本
    value: any;                 // 选项值
  }>;
  
  // switch 类型专用
  checked?: boolean;           // 默认是否选中
  
  // slider 类型专用
  range?: boolean;              // 是否为范围选择
  marks?: Record<number, string>;  // 刻度标记
  
  // 验证规则
  rules?: Array<{
    type?: 'required' | 'min' | 'max' | 'pattern' | 'custom';
    message?: string;
    value?: any;
    validator?: (value: any) => boolean | string;
  }>;
}
```

---

## 🎯 Java 后端实现示例

### 实体类

```java
package com.crispix.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;
import java.util.List;

/**
 * AI工具实体类
 */
@Data
@TableName("tool")
public class Tool {
    /**
     * 工具ID
     */
    private String id;
    
    /**
     * 工具名称
     */
    private String title;
    
    /**
     * 工具描述
     */
    private String description;
    
    /**
     * 分类：image-processing, style-transfer, creative, utility
     */
    private String category;
    
    /**
     * 颜色主题：blue, purple, orange, green
     */
    private String color;
    
    /**
     * 工具图片URL
     */
    private String imgUrl;
    
    /**
     * 标签列表，支持多个标签，如 ["热门", "专业"]
     * 使用 JSON 类型存储，需要配置类型处理器
     */
    @TableField(typeHandler = com.crispix.config.ListTypeHandler.class)
    private List<String> badges;
    
    /**
     * 图标名称，前端映射为图标组件
     */
    private String icon;
    
    /**
     * 功能特性列表
     */
    @TableField(typeHandler = com.crispix.config.ListTypeHandler.class)
    private List<String> features;
    
    /**
     * 使用场景列表
     */
    @TableField(typeHandler = com.crispix.config.ListTypeHandler.class)
    private List<String> useCases;
    
    /**
     * 表单配置：定义用户需要填写的参数
     * JSON 格式，存储表单字段配置数组
     * 示例：[{"key":"file","type":"file","label":"上传图片","required":true}]
     */
    @TableField(typeHandler = com.crispix.config.JsonTypeHandler.class)
    private String formConfig;
    
    /**
     * 工具状态：active, coming-soon, deprecated
     */
    private String status;
    
    /**
     * 所需会员等级：0-非会员，1-普通会员，2-高级会员
     */
    private Integer memberLevel;
    
    /**
     * 创建时间
     */
    private LocalDateTime createdAt;
    
    /**
     * 更新时间
     */
    private LocalDateTime updatedAt;
}
```

### 类型处理器（处理 JSON 字段）

```java
package com.crispix.config;

import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedJdbcTypes;
import org.apache.ibatis.type.MappedTypes;
import java.util.List;

/**
 * List<String> 类型处理器（用于 badges、features、useCases 字段）
 */
@MappedTypes({List.class})
@MappedJdbcTypes(JdbcType.VARCHAR)
public class ListTypeHandler extends JacksonTypeHandler {
    public ListTypeHandler(Class<?> type) {
        super(type);
    }
}

/**
 * JSON 类型处理器（用于 formConfig 字段）
 * 将 JSON 字符串与 Map/List 对象相互转换
 */
@MappedTypes({Object.class})
@MappedJdbcTypes(JdbcType.VARCHAR)
public class JsonTypeHandler extends JacksonTypeHandler {
    public JsonTypeHandler(Class<?> type) {
        super(type);
    }
}
```

### Controller 层

```java
package com.crispix.controller;

import com.crispix.common.Result;
import com.crispix.entity.Tool;
import com.crispix.service.ToolService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * AI工具箱控制器
 */
@RestController
@RequestMapping("/tool")
@RequiredArgsConstructor
public class ToolController {
    
    private final ToolService toolService;
    
    /**
     * 获取工具列表
     * @param category 分类筛选（可选）
     * @param keyword 搜索关键词（可选）
     * @param current 当前页码，默认1
     * @param size 每页数量，默认20
     * @return 工具列表（分页）
     */
    @GetMapping("/list")
    public Result<Map<String, Object>> getToolList(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") Long current,
            @RequestParam(defaultValue = "20") Long size
    ) {
        Map<String, Object> result = toolService.getToolList(category, keyword, current, size);
        return Result.success(result);
    }
    
    /**
     * 获取工具详情
     * @param toolId 工具ID
     * @return 工具详情
     */
    @GetMapping("/detail")
    public Result<Tool> getToolDetail(@RequestParam String toolId) {
        Tool tool = toolService.getToolDetail(toolId);
        if (tool == null) {
            return Result.error("工具不存在");
        }
        return Result.success(tool);
    }
}
```

### Service 层

```java
package com.crispix.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.crispix.entity.Tool;
import com.crispix.mapper.ToolMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.Map;

/**
 * AI工具箱服务
 */
@Service
@RequiredArgsConstructor
public class ToolService {
    
    private final ToolMapper toolMapper;
    
    /**
     * 获取工具列表（分页）
     */
    public Map<String, Object> getToolList(String category, String keyword, Long current, Long size) {
        // 构建查询条件
        LambdaQueryWrapper<Tool> queryWrapper = new LambdaQueryWrapper<>();
        
        // 分类筛选
        if (StringUtils.hasText(category)) {
            queryWrapper.eq(Tool::getCategory, category);
        }
        
        // 关键词搜索（搜索标题和描述）
        if (StringUtils.hasText(keyword)) {
            queryWrapper.and(wrapper -> wrapper
                .like(Tool::getTitle, keyword)
                .or()
                .like(Tool::getDescription, keyword)
            );
        }
        
        // 只返回激活状态的工具
        queryWrapper.eq(Tool::getStatus, "active");
        
        // 排序：按创建时间倒序
        queryWrapper.orderByDesc(Tool::getCreatedAt);
        
        // 分页查询
        Page<Tool> page = new Page<>(current, size);
        Page<Tool> result = toolMapper.selectPage(page, queryWrapper);
        
        // 构建返回结果
        Map<String, Object> response = new HashMap<>();
        response.put("records", result.getRecords());
        response.put("total", result.getTotal());
        response.put("current", result.getCurrent());
        response.put("size", result.getSize());
        
        return response;
    }
    
    /**
     * 获取工具详情
     */
    public Tool getToolDetail(String toolId) {
        return toolMapper.selectById(toolId);
    }
}
```

### Mapper 层

```java
package com.crispix.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.crispix.entity.Tool;
import org.apache.ibatis.annotations.Mapper;

/**
 * AI工具箱Mapper
 */
@Mapper
public interface ToolMapper extends BaseMapper<Tool> {
    // MyBatis-Plus 提供了基础的 CRUD 方法
    // 如需自定义查询，可在此添加方法
}
```

### 数据库表结构（MySQL）

```sql
CREATE TABLE `tool` (
  `id` VARCHAR(64) NOT NULL COMMENT '工具ID',
  `title` VARCHAR(255) NOT NULL COMMENT '工具名称',
  `description` TEXT COMMENT '工具描述',
  `category` VARCHAR(50) NOT NULL COMMENT '分类：image-processing, style-transfer, creative, utility',
  `color` VARCHAR(20) NOT NULL DEFAULT 'blue' COMMENT '颜色主题：blue, purple, orange, green',
  `img_url` VARCHAR(500) COMMENT '工具图片URL',
  `badges` JSON COMMENT '标签列表，JSON数组，如 ["热门", "专业"]',
  `icon` VARCHAR(100) NOT NULL COMMENT '图标名称，前端映射',
  `features` JSON COMMENT '功能特性列表，JSON数组',
  `use_cases` JSON COMMENT '使用场景列表，JSON数组',
  `form_config` JSON COMMENT '表单配置，JSON数组，定义用户需要填写的参数',
  `status` VARCHAR(20) NOT NULL DEFAULT 'active' COMMENT '工具状态：active, coming-soon, deprecated',
  `member_level` INT NOT NULL DEFAULT 0 COMMENT '所需会员等级：0-非会员，1-普通会员，2-高级会员',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_category` (`category`),
  KEY `idx_status` (`status`),
  KEY `idx_created_at` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI工具箱表';
```

### 统一响应格式

```java
package com.crispix.common;

import lombok.Data;

/**
 * 统一响应结果
 */
@Data
public class Result<T> {
    private Integer code;
    private String message;
    private T data;
    
    public static <T> Result<T> success(T data) {
        Result<T> result = new Result<>();
        result.setCode(0);
        result.setMessage("success");
        result.setData(data);
        return result;
    }
    
    public static <T> Result<T> error(String message) {
        Result<T> result = new Result<>();
        result.setCode(1);
        result.setMessage(message);
        return result;
    }
}
```

---

## 🔧 技术实现细节

### 1. 图标处理方案

**方案A: 后端返回图标名称，前端映射**
- 优点：灵活，易于扩展
- 缺点：需要维护映射表

**方案B: 后端返回图标组件路径，动态导入**
- 优点：更灵活
- 缺点：实现复杂

**推荐**: 方案A，简单可靠

### 2. 分类处理

```javascript
// 分类常量
const CATEGORIES = {
  'image-processing': { label: '图像处理', icon: '🖼️' },
  'style-transfer': { label: '风格转换', icon: '🎨' },
  'creative': { label: '创意生成', icon: '✨' },
  'utility': { label: '实用工具', icon: '🔧' }
};
```

### 3. 错误处理策略

```javascript
// 统一错误处理
try {
  const data = await getToolList();
} catch (error) {
  if (error.response?.status === 404) {
    // 处理404
  } else if (error.response?.status === 500) {
    // 处理服务器错误
  } else {
    // 处理其他错误
  }
}
```

### 4. 加载状态管理

```javascript
const [loading, setLoading] = useState(true);
const [error, setError] = useState(null);

// 在请求开始时设置 loading
// 在请求成功/失败时清除 loading
// 在失败时设置 error
```

---

## 🚀 部署注意事项

1. **API 路径配置**
   - 确保后端接口路径正确
   - 开发环境和生产环境可能需要不同的 baseURL

2. **CORS 配置**
   - 确保后端允许前端域名访问

3. **错误监控**
   - 添加错误日志记录
   - 监控 API 调用失败率

4. **性能监控**
   - 监控 API 响应时间
   - 优化慢查询

---

## 📝 后续扩展

1. **工具使用统计**
   - 记录工具使用次数
   - 显示热门工具

2. **用户收藏功能**
   - 允许用户收藏常用工具
   - 显示收藏的工具

3. **工具推荐**
   - 基于用户行为推荐工具
   - 显示相关工具

4. **工具版本管理**
   - 支持工具版本更新
   - 显示更新日志

---

## ✅ 检查清单

- [ ] 后端接口开发完成
- [ ] 前端 API 函数实现
- [ ] 工具列表页面集成
- [ ] 工具详情页面集成
- [ ] 图标映射功能
- [ ] 错误处理完善
- [ ] 加载状态显示
- [ ] 404 页面处理
- [ ] 响应式适配
- [ ] 性能优化

