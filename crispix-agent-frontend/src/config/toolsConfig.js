/**
 * 工具统一配置：13 个工具页的配置与提交逻辑
 * 供动态路由 /zh/tool/[toolId] 使用
 */
import {
  executeRecraftCrispUpscale,
  executeClarityUpscaler,
  executeSeedVr2,
  executeQwenImageLayered,
  executeProductRefinement,
  executeCharacterSettingSheet,
  executeFloatingIsland3DModel,
  executeChristmasOrnament3DCharacter,
  executeCharacterToFigurine,
  executeEcommercePromotionPoster,
  executeProductDetailImage,
  executeEcommerceSceneImage,
  executeEmojiSticker,
} from '@/api/tool';

/** 图标名 -> 组件映射，在页面中按需解析 */
export const TOOL_ICON_NAMES = {
  FileImageOutlined: 'FileImageOutlined',
  ThunderboltOutlined: 'ThunderboltOutlined',
  AppstoreOutlined: 'AppstoreOutlined',
  ShoppingOutlined: 'ShoppingOutlined',
  IdcardOutlined: 'IdcardOutlined',
  CrownOutlined: 'CrownOutlined',
  GlobalOutlined: 'GlobalOutlined',
  GiftOutlined: 'GiftOutlined',
  SmileOutlined: 'SmileOutlined',
  PictureOutlined: 'PictureOutlined',
  ProfileOutlined: 'ProfileOutlined',
  EnvironmentOutlined: 'EnvironmentOutlined',
};
// 轮询默认配置
const POLL_OPTIONS = { maxAttempts: 36, interval: 5000 };

/**
 * 13 个工具的完整配置
 */
export const TOOLS_CONFIG = [
  // image-upscale
  {
    id: 'image-upscale',
    title: '图像超分',
    taskId: '02e91bc8-178e-47ba-ac58-0db1b19d90b6', 
    description: 'AI超分辨率技术，一键提升图像清晰度，还原细节，让模糊照片焕然一新',
    category: 'image-processing',
    color: 'blue',
    icon: 'FileImageOutlined',
    categoryTag: '图像处理',
    features: ['2x超分辨率放大', '智能细节还原', '保持原始色彩和风格'],
    formConfig: [
      { key: 'fileId', type: 'single_file', label: '上传图片', required: true, accept: 'image/*', maxSize: 10485760, helpText: '支持 JPG、PNG、WEBP 格式，最大 10MB' },
    ],
    executeApi: executeRecraftCrispUpscale,
    buildSubmitParams: (values) => ({ fileId: values.fileId }),
    resultDescription: '图像超分处理完成',
    submitSuccessMessage: '任务已提交，正在处理中...',
    fileRequiredMessage: '请上传图片',
  },
  // seedvr2
  {
    id: 'seedvr2',
    taskId:'5f7da931-13ae-4704-8ca6-8f3c5fcda5cf',
    title: '超清增强',
    description: '比图像超分更进一步（SeedVR2）：清晰度增强、降噪、去伪影，支持 2K/4K/8K，支持自选输出格式',
    category: 'image-processing',
    color: 'blue',
    icon: 'ThunderboltOutlined',
    categoryTag: '图像处理',
    features: ['2K/4K/8K 多档分辨率', '智能降噪与去伪影', '纹理细节增强'],
    formConfig: [
      { key: 'fileId', type: 'single_file', label: '上传图片', required: true, accept: 'image/*', maxSize: 10485760, helpText: '支持 JPG、PNG、WEBP 格式，最大 10MB' },
      { key: 'resolution', type: 'select', label: '目标分辨率', required: true, defaultValue: '4k', options: [{ label: '2K', value: '2k' }, { label: '4K', value: '4k' }, { label: '8K', value: '8k' }], helpText: '可选 2K、4K、8K' },
      { key: 'outputFormat', type: 'select', label: '输出格式', required: true, defaultValue: 'jpeg', options: [{ label: 'JPEG', value: 'jpeg' }, { label: 'WEBP', value: 'webp' }, { label: 'PNG', value: 'png' }], helpText: '可选 JPEG、WEBP、PNG' },
    ],
    executeApi: executeSeedVr2,
    buildSubmitParams: (values) => ({ fileId: values.fileId, resolution: values.resolution, outputFormat: values.outputFormat }),
    resultDescription: '超清增强处理完成',
    submitSuccessMessage: '任务已提交，正在处理中...',
    fileRequiredMessage: '请上传图片',
  },
  // image-layered
  {
    id: 'image-layered',
    title: '图像分层',
    description: '智能语义分割，自动分离主体与背景，支持精细编辑和图层管理',
    category: 'image-processing',
    color: 'green',
    icon: 'AppstoreOutlined',
    categoryTag: '图像处理',
    features: ['智能主体识别，精准分离', '精确边缘处理，无锯齿', '支持多图层导出（PNG透明背景）', '背景替换功能', '支持复杂场景分割'],
    formConfig: [
      { key: 'fileId', type: 'single_file', label: '上传图片', required: true, accept: 'image/*', maxSize: 10485760, helpText: '支持 JPG、PNG、WEBP 格式，最大 10MB' },
      { key: 'description', type: 'text', label: '描述', required: true, defaultValue: 'auto', helpText: '对图像的描述，如无需描述默认auto即可' },
      { key: 'numLayers', type: 'number', label: '图层数量', required: true, defaultValue: 4, min: 1, max: 10, helpText: '图层数量，范围1-10，默认4' },
      { key: 'outputFormat', type: 'select', label: '输出格式', required: true, defaultValue: 'jpg', options: [{ label: 'PNG', value: 'png' }, { label: 'JPG', value: 'jpg' }, { label: 'WEBP', value: 'webp' }], helpText: '图像输出格式支持PNG、JPG、WEBP格式' },
    ],
    executeApi: executeQwenImageLayered,
    buildSubmitParams: (values) => {
      const params = { fileId: values.fileId };
      if (values.outputFormat) params.outputFormat = values.outputFormat;
      if (values.numLayers !== undefined) params.numLayers = values.numLayers;
      if (values.description !== undefined) params.description = values.description;
      return params;
    },
    resultDescription: '图像分层处理完成',
    submitSuccessMessage: '任务已提交，正在处理中...',
    fileRequiredMessage: '请上传图片',
  },
  // product-refinement
  {
    id: 'product-refinement',
    title: '电商产品精修',
    taskId:'bad62006-1195-4462-b1b0-0e9f4b923e2d',
    description: '生成用户上传图片产品的白底正视图，让产品变得更有质感和崭新',
    category: 'image-processing',
    color: 'orange',
    icon: 'ShoppingOutlined',
    categoryTag: '图像处理',
    features: ['智能产品识别与提取', '自动生成白底正视图', '增强产品质感和细节', '支持多种长宽比选择', '自定义分辨率设置'],
    formConfig: [
      { key: 'fileId', type: 'single_file', label: '上传图片', required: true, accept: 'image/*', maxSize: 10485760, helpText: '支持 JPG、PNG、WEBP 格式，最大 10MB' },
      { key: 'size', type: 'select', label: '图像分辨率', required: false, defaultValue: '2K', options: [{ label: '2K', value: '2K' }, { label: '4K', value: '4K' }], helpText: '选择图像分辨率，可选2K或4K' },
      { key: 'aspectRatio', type: 'select', label: '宽高比', required: true, defaultValue: 'match_input_image', options: [{ label: '匹配原图', value: 'match_input_image' }, { label: '1:1 (方形)', value: '1:1' }, { label: '4:3 (标准显示器)', value: '4:3' }, { label: '3:4 (竖版)', value: '3:4' }, { label: '16:9 (宽屏)', value: '16:9' }, { label: '9:16 (竖屏/人像)', value: '9:16' }, { label: '3:2 (经典照片)', value: '3:2' }, { label: '2:3 (竖版照片)', value: '2:3' }, { label: '21:9 (超宽屏)', value: '21:9' }], helpText: '选择输出图像的长宽比，默认匹配原图' },
      { key: 'extraDescription', type: 'text', label: '额外描述', required: false, placeholder: '对识别的产品进行描述，以便于模型更好的识别', helpText: '可选，对产品进行描述以帮助模型更好地识别和处理，如无描述模型自动识别' },
    ],
    executeApi: executeProductRefinement,
    buildSubmitParams: (values) => {
      const params = { fileId: values.fileId };
      if (values.size) {
        if (values.size === 'custom' && values.customSize) params.size = values.customSize;
        else if (values.size !== 'custom') params.size = values.size;
      }
      if (values.aspectRatio) params.aspectRatio = values.aspectRatio;
      if (values.extraDescription) params.extraDescription = values.extraDescription;
      return params;
    },
    resultDescription: '电商产品精修处理完成',
    submitSuccessMessage: '任务已提交，正在处理中...',
    fileRequiredMessage: '请上传图片',
  },
  // super-resolution
  {
    id: 'super-resolution',
    title: '超清实感',
    taskId: '5e867438-5644-40ed-bb8b-320185030337', 
    description: '采用先进的AI算法，将低分辨率图像转换为超高清图像，还原真实细节和质感',
    category: 'image-processing',
    color: 'blue',
    icon: 'ThunderboltOutlined',
    categoryTag: '图像处理',
    features: ['智能细节增强，还原真实质感', '支持人像、风景等多种现实场景', '自动降噪处理', '保持自然色彩过渡', '支持批量处理'],
    formConfig: [
      { key: 'fileId', type: 'single_file', label: '上传图片', required: true, accept: 'image/*', maxSize: 10485760, helpText: '支持 JPG、PNG、WEBP 格式，最大 10MB' },
      { key: 'outputFormat', type: 'select', label: '输出格式', required: true, defaultValue: 'jpg', options: [{ label: 'PNG', value: 'png' }, { label: 'JPG', value: 'jpg' }, { label: 'WEBP', value: 'webp' }], helpText: '图像输出格式支持PNG、JPG、WEBP格式' },
    ],
    executeApi: executeClarityUpscaler,
    buildSubmitParams: (values) => ({ fileId: values.fileId, outputFormat: values.outputFormat }),
    resultDescription: '超清实感处理完成',
    submitSuccessMessage: '任务已提交，正在处理中...',
    fileRequiredMessage: '请上传图片',
  },
  // character-setting-sheet
  {
    id: 'character-setting-sheet',
    title: '角色设定图',
    taskId:'bf1060a0-eb63-441c-bf34-0fbd27a85c80',
    description: '将上传的动漫人物等角色生成规范的人物设定图，便于设定统一与二次创作',
    category: 'style-transfer',
    color: 'purple',
    icon: 'IdcardOutlined',
    categoryTag: '风格转换',
    features: ['一键生成角色设定图', '支持多种长宽比', '可补充描述优化效果'],
    formConfig: [
      { key: 'fileId', type: 'single_file', label: '上传角色参考图', required: true, accept: 'image/*', maxSize: 10485760, helpText: '必填：支持 JPG、PNG、WEBP，最大 10MB' },
      { key: 'size', type: 'select', label: '分辨率', required: false, defaultValue: '2K', options: [{ label: '1K', value: '1K' }, { label: '2K', value: '2K' }], helpText: '默认 2K' },
      { key: 'aspectRatio', type: 'select', label: '长宽比', required: false, defaultValue: 'match_input_image', options: [{ label: '匹配原图（默认）', value: 'match_input_image' }, { label: '1:1（方形）', value: '1:1' }, { label: '4:3（标准显示器）', value: '4:3' }, { label: '3:4（竖版）', value: '3:4' }, { label: '16:9（宽屏）', value: '16:9' }, { label: '9:16（竖屏/人像）', value: '9:16' }, { label: '3:2（经典照片）', value: '3:2' }, { label: '2:3（竖版照片）', value: '2:3' }, { label: '21:9（超宽屏）', value: '21:9' }], helpText: '不填则默认匹配输入图片的长宽比' },
      { key: 'outputFormat', type: 'select', label: '输出格式', required: false, defaultValue: 'png', options: [{ label: 'PNG', value: 'png' }, { label: 'JPG', value: 'jpg' }], helpText: '图像输出格式' },
      { key: 'extraDescription', type: 'textarea', label: '额外描述', required: false, placeholder: '对角色进行描述，便于模型更好识别，如发型、服饰、表情等', helpText: '可选，补充角色特征有助于生成更贴合的人物设定图' },
    ],
    executeApi: executeCharacterSettingSheet,
    buildSubmitParams: (values) => {
      const params = { fileId: values.fileId, outputFormat: values.outputFormat ?? 'png' };
      if (values.aspectRatio) params.aspectRatio = values.aspectRatio;
      if (values.extraDescription) params.extraDescription = values.extraDescription;
      return params;
    },
    resultDescription: '角色设定图生成完成',
    submitSuccessMessage: '任务已提交，正在生成…',
    fileRequiredMessage: '请上传角色参考图',
  },
  // character-to-figurine
  {
    id: 'character-to-figurine',
    title: '人物转手办',
    description: '将人物图片变成可爱的 3D 手办风格角色，适合头像、周边与收藏',
    category: 'style-transfer',
    color: 'purple',
    icon: 'CrownOutlined',
    categoryTag: '风格转换',
    features: ['一键转 3D 手办风格', '支持 NanoBanana / SeedDream 模型', '多种长宽比与分辨率'],
    formConfig: [
      { key: 'fileId', type: 'single_file', label: '上传人物参考图', required: true, accept: 'image/*', maxSize: 10485760, helpText: '必填：支持 JPG、PNG、WEBP，最大 10MB，建议人物清晰、正面或半身' },
      { key: 'model', type: 'select', label: '使用模型', required: true, defaultValue: 'seedDream', options: [{ label: 'NanoBanana', value: 'banana' }, { label: 'SeedDream4.5', value: 'seedDream' }], helpText: 'banana 人物一致性高；seedDream 创意性高，支持 2K/4K' },
      { key: 'aspectRatio', type: 'select', label: '长宽比', required: false, defaultValue: 'match_input_image', options: [{ label: '匹配原图（默认）', value: 'match_input_image' }, { label: '1:1（方形）', value: '1:1' }, { label: '4:3', value: '4:3' }, { label: '3:4', value: '3:4' }, { label: '16:9', value: '16:9' }, { label: '9:16', value: '9:16' }, { label: '3:2', value: '3:2' }, { label: '2:3', value: '2:3' }, { label: '21:9', value: '21:9' }], helpText: '不填则默认匹配输入图片长宽比' },
      { key: 'extraDescription', type: 'textarea', label: '额外描述', required: false, placeholder: '可选：补充人物特征、风格、服饰等', helpText: '可选，补充描述有助于生成更贴合的手办风格' },
      { key: 'outputFormat', type: 'select', label: '输出格式', required: false, defaultValue: 'jpg', options: [{ label: 'PNG', value: 'png' }, { label: 'JPG', value: 'jpg' }], helpText: 'banana模型独有', showWhen: { field: 'model', value: 'banana' } },
      { key: 'size', type: 'select', label: '图像分辨率', required: false, defaultValue: '2K', options: [{ label: '2K (2048 像素)', value: '2K' }, { label: '4K (4096 像素)', value: '4K' }], helpText: 'seedDream 模型独有', showWhen: { field: 'model', value: 'seedDream' } },
    ],
    executeApi: executeCharacterToFigurine,
    buildSubmitParams: (values) => {
      const params = { fileId: values.fileId, model: values.model ?? 'banana' };
      if (values.aspectRatio) params.aspectRatio = values.aspectRatio;
      if (values.extraDescription) params.extraDescription = values.extraDescription;
      if (values.model === 'banana' && values.outputFormat) params.outputFormat = values.outputFormat;
      if (values.model === 'seedDream' && values.size) params.size = values.size;
      return params;
    },
    resultDescription: '人物转手办生成完成',
    submitSuccessMessage: '任务已提交，正在生成手办风格…',
    fileRequiredMessage: '请先上传人物参考图',
  },
  // floating-island-3d-model
  {
    id: 'floating-island-3d-model',
    title: '漂浮岛立体模型',
    taskId:'777450dd-b7e4-4731-a333-38930e69aa65',
    description: '输入国家/城市/地标，生成包含标志性建筑与文化元素的 3D 漂浮微型岛屿',
    category: 'creative',
    color: 'purple',
    icon: 'GlobalOutlined',
    categoryTag: '创意生成',
    features: ['支持纯文生图：只输入地点即可生成漂浮岛', '支持参考图：上传图片可更贴近目标风格/元素', '岛屿形状会尽量贴合地点特征', '可选择分辨率与长宽比'],
    formConfig: [
      { key: 'location', type: 'text', label: '地点/岛屿形状描述', required: true, placeholder: '例如：东京 / 埃菲尔铁塔 / 中国长城', helpText: '必填：用于生成漂浮岛的地点与形状特征描述' },
      { key: 'fileId', type: 'single_file', label: '参考图（可选）', required: false, accept: 'image/*', maxSize: 10485760, helpText: '可选：上传参考图可让岛屿风格/元素更贴近目标' },
      { key: 'size', type: 'select', label: '图像分辨率', required: false, defaultValue: '2K', options: [{ label: '2K (2048 像素)', value: '2K' }, { label: '4K (4096 像素)', value: '4K' }], helpText: '输出分辨率，默认 2K' },
      { key: 'aspectRatio', type: 'select', label: '长宽比', required: false, defaultValue: '9:16', options: [{ label: '1:1（方形）', value: '1:1' }, { label: '4:3', value: '4:3' }, { label: '3:4', value: '3:4' }, { label: '16:9', value: '16:9' }, { label: '9:16（竖屏/人像）', value: '9:16' }, { label: '3:2', value: '3:2' }, { label: '2:3', value: '2:3' }, { label: '21:9', value: '21:9' }], helpText: '输出长宽比' },
      { key: 'extraDescription', type: 'textarea', label: '额外描述', required: false, placeholder: '例如：赛博朋克夜景、樱花季、和风街道', helpText: '可选：补充建筑/文化/材质/氛围等' },
    ],
    executeApi: executeFloatingIsland3DModel,
    buildSubmitParams: (values) => {
      const location = values.location?.trim();
      const params = { location };
      if (values.fileId) params.fileId = values.fileId;
      if (values.size) params.size = values.size;
      if (values.aspectRatio) params.aspectRatio = values.aspectRatio;
      if (values.extraDescription) params.extraDescription = values.extraDescription;
      return params;
    },
    resultDescription: '漂浮岛立体模型生成完成',
    submitSuccessMessage: '任务已提交，正在生成…',
    fileRequiredMessage: null,
    validateBeforeSubmit: (values) => {
      if (!values.location?.trim()) return '请输入地点/岛屿形状描述';
      return null;
    },
  },
  // christmas-ornament-3d-character
  {
    id: 'christmas-ornament-3d-character',
    title: '圣诞装饰品 3D 人物',
    taskId:'c05991d5-31ca-452d-ba54-95d909d6300d',
    description: '把人物照片变成可爱的 3D 小人，装进圣诞装饰球中，适合作为头像与节日礼物',
    category: 'creative',
    color: 'purple',
    icon: 'GiftOutlined',
    categoryTag: '创意生成',
    features: ['一键生成圣诞球 3D 人物', '支持 2K/4K 与多种长宽比', '可补充描述优化效果'],
    formConfig: [
      { key: 'fileId', type: 'single_file', label: '上传人物参考图', required: true, accept: 'image/*', maxSize: 10485760, helpText: '必填：上传人物照片或插画头像，支持 JPG/PNG/WEBP，最大 10MB' },
      { key: 'size', type: 'select', label: '分辨率', required: false, defaultValue: '2K', options: [{ label: '2K', value: '2K' }, { label: '4K', value: '4K' }], helpText: '默认 2K，如需特定尺寸可选择自定义并填写宽x高' },
      { key: 'aspectRatio', type: 'select', label: '长宽比', required: false, defaultValue: 'match_input_image', options: [{ label: '匹配原图（默认）', value: 'match_input_image' }, { label: '1:1（方形）', value: '1:1' }, { label: '4:3', value: '4:3' }, { label: '3:4', value: '3:4' }, { label: '16:9', value: '16:9' }, { label: '9:16', value: '9:16' }, { label: '3:2', value: '3:2' }, { label: '2:3', value: '2:3' }, { label: '21:9', value: '21:9' }], helpText: '不填则默认匹配输入图片的长宽比' },
      { key: 'extraDescription', type: 'textarea', label: '额外描述', required: false, placeholder: '对角色进行描述，便于模型更好识别，如发型、服饰、表情等', helpText: '可选，补充角色特征有助于生成更贴合的人物设定图' },
    ],
    executeApi: executeChristmasOrnament3DCharacter,
    buildSubmitParams: (values) => {
      const params = { fileId: values.fileId };
      if (values.size) {
        if (values.size === 'custom' && values.customSize) params.size = values.customSize;
        else if (values.size !== 'custom') params.size = values.size;
      } else params.size = '2K';
      if (values.aspectRatio) params.aspectRatio = values.aspectRatio;
      if (values.extraDescription) params.extraDescription = values.extraDescription;
      return params;
    },
    resultDescription: '圣诞装饰品 3D 人物生成完成',
    submitSuccessMessage: '任务已提交，正在生成圣诞 3D 角色…',
    fileRequiredMessage: '请先上传人物参考图',
  },
  // emoji-sticker
  {
    id: 'emoji-sticker',
    taskId: 'f1ba7528-e836-4e97-8ca9-dc2cb4d41fbe', 
    title: '一键生成表情包',
    description: '上传人物/角色图片，一键生成一组有趣的表情包，适合社交分享、群聊斗图',
    category: 'creative',
    color: 'yellow',
    icon: 'SmileOutlined',
    categoryTag: '创意生成',
    features: ['一键生成多个有趣表情', '支持真人、动漫、卡通等多种风格', '适合微信群聊、社交分享', '可选不同输出格式'],
    formConfig: [
      { key: 'fileId', type: 'single_file', label: '上传人物/角色图片', required: true, accept: 'image/*', maxSize: 10485760, helpText: '必填：支持 JPG、PNG、WEBP，最大 10MB，建议人物面部清晰' },
      { key: 'aspectRatio', type: 'select', label: '长宽比', required: false, defaultValue: '16:9', options: [{ label: '16:9（宽屏）', value: '16:9' }, { label: '9:16（竖屏）', value: '9:16' }], helpText: '表情包通常使用 16:9 宽屏或 9:16 竖屏' },
      { key: 'outputFormat', type: 'select', label: '输出格式', required: false, defaultValue: 'png', options: [{ label: 'PNG', value: 'png' }, { label: 'jpeg', value: 'jpeg' }], helpText: '图像输出格式，可选 PNG 或 JPEG，默认PNG' },
    ],
    executeApi: executeEmojiSticker,
    buildSubmitParams: (values) => {
      const params = { fileId: values.fileId };
      if (values.aspectRatio) params.aspectRatio = values.aspectRatio;
      if (values.outputFormat) params.outputFormat = values.outputFormat;
      return params;
    },
    resultDescription: '表情包生成完成',
    submitSuccessMessage: '任务已提交，正在生成表情包…',
    fileRequiredMessage: '请先上传人物/角色图片',
  },
  // ecommerce-promotion-poster
  {
    id: 'ecommerce-promotion-poster',
    title: '电商宣传海报',
    taskId:'349c042f-755f-452e-bea4-8f77e8dfad7f',
    description: '上传产品图，一键生成高端大气、视觉冲击力强的电商宣传海报，突出产品质感与材质',
    category: 'ecommerce',
    color: 'orange',
    icon: 'PictureOutlined',
    categoryTag: '电商工具',
    features: ['一键生成高端电商宣传海报', '自动突出产品质感与材质细节', '支持多种长宽比，适配不同平台', '可补充额外描述优化生成效果'],
    formConfig: [
      { key: 'fileId', type: 'single_file', label: '上传产品图', required: true, accept: 'image/*', maxSize: 10485760, helpText: '必填：支持 JPG、PNG、WEBP，最大 10MB' },
      { key: 'aspectRatio', type: 'select', label: '长宽比', required: false, defaultValue: '9:16', options: [{ label: '1:1（方形，主图）', value: '1:1' }, { label: '4:3（标准横版）', value: '4:3' }, { label: '3:4（标准竖版）', value: '3:4' }, { label: '16:9（宽屏横幅）', value: '16:9' }, { label: '9:16（竖屏/手机）', value: '9:16' }, { label: '3:2（经典横版）', value: '3:2' }, { label: '2:3（经典竖版）', value: '2:3' }, { label: '21:9（超宽屏）', value: '21:9' }], helpText: '选择海报尺寸比例' },
      { key: 'outputFormat', type: 'select', label: '输出格式', required: false, defaultValue: 'png', options: [{ label: 'PNG', value: 'png' }, { label: 'JPEG', value: 'jpeg' }], helpText: '图像输出格式，可选 PNG 或 JPEG，默认PNG' },
      { key: 'extraDescription', type: 'textarea', label: '额外描述', required: false, placeholder: '可选：补充产品特点、风格偏好等，如"科技感、简约风、节日促销"', helpText: '追加到固定提示词后，帮助生成更符合需求的海报' },
    ],
    executeApi: executeEcommercePromotionPoster,
    buildSubmitParams: (values) => {
      const params = { fileId: values.fileId };
      if (values.aspectRatio) params.aspectRatio = values.aspectRatio;
      if (values.outputFormat) params.outputFormat = values.outputFormat;
      if (values.extraDescription) params.extraDescription = values.extraDescription;
      return params;
    },
    resultDescription: '电商宣传海报生成完成',
    submitSuccessMessage: '任务已提交，正在生成海报…',
    fileRequiredMessage: '请先上传产品图',
  },
  // product-detail-image
  {
    id: 'product-detail-image',
    title: '商品详情图',
    taskId:'ab81008d-0828-41c5-ad20-1d95b30937f7',
    description: '上传产品图，生成适用于电商详情页的精美展示图，支持自定义内容描述',
    category: 'ecommerce',
    color: 'orange',
    icon: 'ProfileOutlined',
    categoryTag: '电商工具',
    features: ['一键生成电商详情页展示图', '支持自定义内容描述，精准控制生成效果', '多种长宽比适配不同详情页布局', '高质量输出，提升商品转化率'],
    formConfig: [
      { key: 'fileId', type: 'single_file', label: '上传产品图', required: true, accept: 'image/*', maxSize: 10485760, helpText: '必填：支持 JPG、PNG、WEBP，最大 10MB' },
      { key: 'aspectRatio', type: 'select', label: '长宽比', required: false, defaultValue: '3:4', options: [{ label: '1:1（方形）', value: '1:1' }, { label: '4:3（横版）', value: '4:3' }, { label: '3:4（竖版，详情页常用）', value: '3:4' }, { label: '16:9（宽屏）', value: '16:9' }, { label: '9:16（竖屏长图）', value: '9:16' }, { label: '2:3（竖版）', value: '2:3' }], helpText: '选择详情图尺寸比例，默认9:16' },
      { key: 'outputFormat', type: 'select', label: '输出格式', required: false, defaultValue: 'png', options: [{ label: 'PNG', value: 'png' }, { label: 'JPEG', value: 'jpeg' }], helpText: '图像输出格式，可选 PNG 或 JPEG，默认PNG' },
      { key: 'content', type: 'textarea', label: '内容描述', required: false, placeholder: '描述产品卖点、使用场景等，如"防水耐磨、适合户外运动"', helpText: '可选填，留空时由模型自行搜索内容补充' },
    ],
    executeApi: executeProductDetailImage,
    buildSubmitParams: (values) => {
      const params = { fileId: values.fileId };
      if (values.content) params.content = values.content;
      if (values.aspectRatio) params.aspectRatio = values.aspectRatio;
      if (values.outputFormat) params.outputFormat = values.outputFormat;
      if (values.extraDescription) params.extraDescription = values.extraDescription;
      return params;
    },
    resultDescription: '商品详情图生成完成',
    submitSuccessMessage: '任务已提交，正在生成详情图…',
    fileRequiredMessage: '请先上传产品图',
  },
  // ecommerce-scene-image
  {
    id: 'ecommerce-scene-image',
    taskId: 'af4c7e43-e741-4289-b917-0870315bf3c9', 
    title: '电商场景图',
    description: '将产品图融入真实使用场景，生成生活化、有代入感的电商场景图，提升购买欲望',
    category: 'ecommerce',
    color: 'orange',
    icon: 'EnvironmentOutlined',
    categoryTag: '电商工具',
    features: ['一键将产品融入真实使用场景', 'AI 自动匹配适合的场景风格', '支持多种长宽比，适配不同电商平台', '生活化展示，提升用户购买欲望'],
    formConfig: [
      { key: 'fileId', type: 'single_file', label: '上传产品图', required: true, accept: 'image/*', maxSize: 10485760, helpText: '必填：支持 JPG、PNG、WEBP，最大 10MB' },
      { key: 'aspectRatio', type: 'select', label: '长宽比', required: false, defaultValue: 'match_input_image', options: [{ label: '匹配原图', value: 'match_input_image' }, { label: '1:1（方形）', value: '1:1' }, { label: '4:3（横版）', value: '4:3' }, { label: '3:4（竖版）', value: '3:4' }, { label: '16:9（宽屏横幅）', value: '16:9' }, { label: '9:16（竖屏/手机）', value: '9:16' }], helpText: '选择场景图尺寸比例' },
      { key: 'outputFormat', type: 'select', label: '输出格式', required: false, defaultValue: 'png', options: [{ label: 'PNG', value: 'png' }, { label: 'JPEG', value: 'jpeg' }], helpText: '图像输出格式，可选 PNG 或 JPEG，默认PNG' },
      { key: 'extraDescription', type: 'textarea', label: '额外描述', required: false, placeholder: '可选：指定场景类型，如"厨房场景、户外野餐、办公桌面"', helpText: '追加到固定提示词后，帮助 AI 生成更符合需求的场景' },
    ],
    executeApi: executeEcommerceSceneImage,
    buildSubmitParams: (values) => {
      const params = { fileId: values.fileId };
      if (values.aspectRatio) params.aspectRatio = values.aspectRatio;
      if (values.outputFormat) params.outputFormat = values.outputFormat;
      if (values.extraDescription) params.extraDescription = values.extraDescription;
      return params;
    },
    resultDescription: '电商场景图生成完成',
    submitSuccessMessage: '任务已提交，正在生成场景图…',
    fileRequiredMessage: '请先上传产品图',
  },
];

export const POLL_OPTIONS_CONST = POLL_OPTIONS;

/** 根据 toolId 获取工具配置 */
export function getToolConfig(toolId) {
  return TOOLS_CONFIG.find((t) => t.id === toolId) ?? null;
}

/** 获取所有工具 id 列表（供路由校验） */
export function getToolIds() {
  return TOOLS_CONFIG.map((t) => t.id);
}
