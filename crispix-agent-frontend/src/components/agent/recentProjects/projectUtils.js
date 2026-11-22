export const PREVIEW_SIZE = 9;
export const MODAL_PAGE_SIZE = 12;

export const CARD_GRADIENTS = [
  'linear-gradient(135deg, #ffb347 0%, #ffcc33 55%, #ffe8a3 100%)',
  'linear-gradient(135deg, #67e8f9 0%, #60a5fa 50%, #818cf8 100%)',
  'linear-gradient(135deg, #f9a8d4 0%, #c084fc 55%, #a78bfa 100%)',
  'linear-gradient(135deg, #6ee7b7 0%, #34d399 50%, #10b981 100%)',
  'linear-gradient(135deg, #fcd34d 0%, #fbbf24 50%, #f59e0b 100%)',
  'linear-gradient(135deg, #93c5fd 0%, #3b82f6 50%, #6366f1 100%)',
];

export const CARD_TAGS = ['插画', '概念图', '产品图', '风景', '人物', '海报'];

export const CARD_DOT_COLORS = [
  ['#f97316', '#fbbf24', '#fde68a'],
  ['#22d3ee', '#60a5fa', '#818cf8'],
  ['#f472b6', '#c084fc', '#a78bfa'],
  ['#34d399', '#10b981', '#6ee7b7'],
];

export const parseProjectsResponse = (response) => {
  let projects = [];
  let total = 0;

  if (response?.data && Array.isArray(response.data)) {
    projects = response.data;
    total = response.total || response.data.length;
  } else if (response?.list && Array.isArray(response.list)) {
    projects = response.list;
    total = response.total || response.list.length;
  } else if (Array.isArray(response)) {
    projects = response;
    total = response.length;
  } else if (response?.records && Array.isArray(response.records)) {
    projects = response.records;
    total = response.total || 0;
  }

  return { projects, total };
};

export const getProjectId = (project) => project.appId || project.id || project.projectId;

export const getProjectTitle = (project) =>
  project.query || project.title || project.name || '未命名项目';

export const getProjectImageCount = (project) =>
  project.imageCount ?? project.imageNum ?? project.images?.length ?? 1;

export const getProjectTag = (project, index) =>
  project.category || project.type || project.tag || CARD_TAGS[index % CARD_TAGS.length];

export const formatRelativeTime = (dateStr) => {
  if (!dateStr) return '';
  const date = new Date(dateStr);
  const diffMs = Date.now() - date.getTime();
  const diffMins = Math.floor(diffMs / 60000);
  const diffHours = Math.floor(diffMs / 3600000);
  const diffDays = Math.floor(diffMs / 86400000);

  if (diffMins < 1) return '刚刚';
  if (diffMins < 60) return `${diffMins} 分钟前`;
  if (diffHours < 24) return `${diffHours} 小时前`;
  if (diffDays < 30) return `${diffDays} 天前`;
  return date.toLocaleDateString('zh-CN');
};
