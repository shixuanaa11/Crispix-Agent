import React from "react";
import { Button, Space, Divider, Typography, Tooltip } from "antd";
import {
  SettingOutlined,
  DownloadOutlined,
  ExpandOutlined,
  ClearOutlined,
  MessageOutlined,
  HistoryOutlined,
  EyeOutlined,
  GithubOutlined,
} from "@ant-design/icons";
import LogoIcon from "../layout/LogoIcon";

const { Text } = Typography;

const TopNavBar = ({
  chatTitle = "AI 对话",
  onDownload,
  onEnhance,
  onExpand,
  onAddToChat,
  onHistory,
  onPreview,
  onSettings,
  hasImage = false,
  leftPanelWidth = "40%", // 新增：左侧面板宽度比例
}) => {
  return (
    <div
      style={{
        height: "60px",
        background: "white",
        borderBottom: "1px solid #f0f0f0",
        display: "flex",
        position: "sticky",
        top: 0,
        zIndex: 1000,
      }}
    >
      {/* 左侧区域：图标 + 会话标题 */}
      <div
        style={{
          width: leftPanelWidth,
          padding: "0 24px",
          display: "flex",
          alignItems: "center",
        }}
      >
        <LogoIcon size={36} />
        <Divider  orientation="vertical" style={{ height: "20px" }} />
        <Text style={{ marginLeft: 12, fontSize: 16, color: "#111827" }}>
          {chatTitle}
        </Text>
      </div>
      {/* 右侧区域：工作空间功能 */}
      <div
        style={{
          flex: 1,
          padding: "0 24px",
          display: "flex",
          alignItems: "center",
          justifyContent: "space-between",
        }}
      >
        {/* 左侧按钮组：历史记录、图片信息、扩图、变清 */}
        <Space size="small">
          <Tooltip title="历史记录">
            <Button
              type="text"
              size="small"
              icon={<HistoryOutlined />}
              onClick={onHistory}
            />
          </Tooltip>

          {true && (
            <>
              <Tooltip title="图片信息">
                <Button
                  type="text"
                  size="small"
                  icon={<EyeOutlined />}
                  onClick={onPreview}
                />
              </Tooltip>

              <Tooltip title="扩图">
                <Button
                  type="text"
                  size="small"
                  icon={<ExpandOutlined />}
                  onClick={onExpand}
                />
              </Tooltip>

              <Tooltip title="变清">
                <Button
                  type="text"
                  size="small"
                  icon={<ClearOutlined />}
                  onClick={onEnhance}
                />
              </Tooltip>
            </>
          )}
        </Space>

        {/* 右侧按钮组：GitHub 开源、加入对话、下载 */}
        <Space size="small">
          <Tooltip title="GitHub 开源仓库">
            <Button
              icon={<GithubOutlined style={{ fontSize: 15 }} />}
              href="https://github.com/shixuanaa11/Crispix-Agent"
              target="_blank"
              rel="noopener noreferrer"
              style={{
                background: "#171717",
                color: "#ffffff",
                borderColor: "#171717",
                borderRadius: "9999px",
              }}
            >
              GitHub
            </Button>
          </Tooltip>

          {true && (
            <>
              <Tooltip title="加入对话">
                <Button
                  icon={<MessageOutlined />}
                  onClick={onAddToChat}
                >
                  加入对话
                </Button>
              </Tooltip>

              <Tooltip title="下载">
                <Button
                  type="primary"
                  icon={<DownloadOutlined />}
                  onClick={onDownload}
                >
                  下载
                </Button>
              </Tooltip>
            </>
          )}
        </Space>
      </div>
    </div>
  );
};

export default TopNavBar;
