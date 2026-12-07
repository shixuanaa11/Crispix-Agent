'use client';

import { Button, Modal, Typography, message } from 'antd';
import {
  BugOutlined,
  CopyOutlined,
  GithubOutlined,
  MailOutlined,
} from '@ant-design/icons';

const { Paragraph, Text } = Typography;

const AUTHOR_EMAIL = '2217855611@qq.com';
const GITHUB_REPO_URL = 'https://github.com/shixuanaa11/Crispix-Agent';
const GITHUB_ISSUES_URL = `${GITHUB_REPO_URL}/issues`;

const ContactUsModal = ({ open, onClose }) => {
  const handleCopyEmail = async () => {
    try {
      await navigator.clipboard.writeText(AUTHOR_EMAIL);
      message.success('作者邮箱已复制');
    } catch {
      message.info(`作者邮箱：${AUTHOR_EMAIL}`);
    }
  };

  return (
    <Modal
      title="联系作者 & 意见反馈"
      open={open}
      onCancel={onClose}
      footer={null}
      width={480}
      centered
      destroyOnClose
    >
      <div className="py-3 space-y-4">
        <Paragraph className="!mb-2 text-slate-600 text-sm leading-relaxed">
          Crispix Agent 是一个开源的 AI 图像创作智能体与工具箱项目。如果你在使用中遇到 Bug、有功能建议或想交流技术，欢迎随时联系作者或提交反馈。
        </Paragraph>

        {/* 作者邮箱卡片 */}
        <div className="rounded-xl border border-slate-200 bg-slate-50/80 p-4 flex items-center justify-between gap-3">
          <div className="flex items-center gap-3 min-w-0">
            <div className="w-10 h-10 rounded-full bg-blue-50 text-blue-600 flex items-center justify-center shrink-0">
              <MailOutlined className="text-lg" />
            </div>
            <div className="min-w-0">
              <div className="text-xs text-slate-500">作者邮箱</div>
              <Text strong className="text-sm text-slate-900 break-all">
                {AUTHOR_EMAIL}
              </Text>
            </div>
          </div>
          <div className="flex items-center gap-1.5 shrink-0">
            <Button size="small" icon={<CopyOutlined />} onClick={handleCopyEmail}>
              复制
            </Button>
            <Button
              size="small"
              type="primary"
              href={`mailto:${AUTHOR_EMAIL}?subject=Crispix%20Agent%20反馈`}
            >
              发邮件
            </Button>
          </div>
        </div>

        {/* 意见反馈 / GitHub Issues 卡片 */}
        <div className="rounded-xl border border-slate-200 bg-slate-50/80 p-4 flex items-center justify-between gap-3">
          <div className="flex items-center gap-3 min-w-0">
            <div className="w-10 h-10 rounded-full bg-neutral-900 text-white flex items-center justify-center shrink-0">
              <BugOutlined className="text-lg" />
            </div>
            <div className="min-w-0">
              <div className="text-xs text-slate-500">意见反馈 & Bug 提交</div>
              <div className="text-sm font-medium text-slate-800">
                GitHub Issues（推荐，响应更快）
              </div>
            </div>
          </div>
          <Button
            size="small"
            icon={<GithubOutlined />}
            href={GITHUB_ISSUES_URL}
            target="_blank"
            rel="noopener noreferrer"
          >
            去反馈
          </Button>
        </div>

        <div className="pt-1 flex justify-end">
          <Button
            icon={<GithubOutlined />}
            href={GITHUB_REPO_URL}
            target="_blank"
            rel="noopener noreferrer"
            style={{
              background: '#171717',
              color: '#ffffff',
              borderColor: '#171717',
              borderRadius: '9999px',
            }}
          >
            访问 GitHub 仓库
          </Button>
        </div>
      </div>
    </Modal>
  );
};

export default ContactUsModal;
