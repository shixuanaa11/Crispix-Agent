"use client";

import { useState, useEffect } from "react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import {
  Button,
  Dropdown,
  Avatar,
  message,
  Tooltip,
  Badge,
  Tag,
  Typography,
} from "antd";
import {
  UserOutlined,
  LogoutOutlined,
  CopyOutlined,
  GiftOutlined,
  DownOutlined,
  BellOutlined,
  QuestionCircleOutlined,
  SettingOutlined,
  CustomerServiceOutlined,
  MailOutlined,
  DashboardOutlined,
  HistoryOutlined,
  GithubOutlined,
} from "@ant-design/icons";
import { useSelector, useDispatch } from "react-redux";
import { logout } from "@/store/slices/authSlice";
import LoginModal from "@/components/auth/LoginModal";
import InviteCodeModal from "@/components/layout/modal/InviteCodeModal";
import AccountManagementModal from "@/components/layout/modal/AccountManagementModal";
import AdminManagementModal from "@/components/layout/modal/AdminManagementModal";
import ToolUsageModal from "@/components/layout/modal/ToolUsageModal";
import ContactUsModal from "@/components/layout/modal/ContactUsModal";
import { IS_AUTH_ENABLED } from "@/config/auth";

const Navbar = () => {
  const [isScrolled, setIsScrolled] = useState(false);
  const [loginModalOpen, setLoginModalOpen] = useState(false);
  const [inviteCodeModalOpen, setInviteCodeModalOpen] = useState(false);
  const [accountManagementModalOpen, setAccountManagementModalOpen] =
    useState(false);
  const [adminManagementModalOpen, setAdminManagementModalOpen] =
    useState(false);
  const [toolUsageModalOpen, setToolUsageModalOpen] = useState(false);
  const [contactUsModalOpen, setContactUsModalOpen] = useState(false);
  const pathname = usePathname();
  const dispatch = useDispatch();
  const { user, isAuthenticated } = useSelector((state) => state.auth);

  useEffect(() => {
    const handleScroll = () => {
      setIsScrolled(window.scrollY > 20);
    };

    window.addEventListener("scroll", handleScroll);
    return () => window.removeEventListener("scroll", handleScroll);
  }, []);

  // 监听Token过期事件和显示登录弹窗事件（仅商业版启用）
  useEffect(() => {
    if (!IS_AUTH_ENABLED) {
      return;
    }

    const handleAuthExpired = () => {
      setLoginModalOpen(true);
    };

    const handleShowLogin = () => {
      setLoginModalOpen(true);
    };

    window.addEventListener("auth:expired", handleAuthExpired);
    window.addEventListener("auth:showLogin", handleShowLogin);
    return () => {
      window.removeEventListener("auth:expired", handleAuthExpired);
      window.removeEventListener("auth:showLogin", handleShowLogin);
    };
  }, []);

  // 处理登出
  const handleLogout = async () => {
    await dispatch(logout());
  };

  // 处理消息通知
  const handleNotificationClick = () => {
    // TODO: 实现消息通知功能
    message.info("消息通知功能开发中");
  };

  // 处理帮助反馈
  const handleHelpClick = () => {
    // TODO: 实现帮助反馈功能
    message.info("帮助反馈功能开发中");
  };

  // 处理打开邀请码弹窗
  const handleOpenInviteCodeModal = () => {
    setInviteCodeModalOpen(true);
  };

  // 处理提交邀请码（激活成功后回调）
  const handleSubmitInviteCode = (code) => {
    // 邀请码激活成功后的回调
    // 可以在这里刷新用户信息或其他后续操作
    console.log("邀请码激活成功:", code);
  };

  // 处理关闭邀请码弹窗
  const handleCloseInviteCodeModal = () => {
    setInviteCodeModalOpen(false);
  };

  // 处理账号管理
  const handleAccountManagement = () => {
    setAccountManagementModalOpen(true);
  };

  // 处理联系我们
  const handleContactUs = () => {
    setContactUsModalOpen(true);
  };

  // 处理打开管理后台
  const handleOpenAdminManagement = () => {
    setAdminManagementModalOpen(true);
  };

  const navItems = [
    { href: "/zh", label: "首页" },
    { href: "/zh/agent", label: "AI智能体" },
    { href: "/zh/tool", label: "工具箱" },
    { href: "/zh/pricing", label: "价格方案" },
  ];

  return (
    <>
      <nav
        className={`fixed top-0 left-0 right-0 z-50 transition-all duration-500 navbar-entrance ${
          isScrolled ? "glass-navbar backdrop-blur-xl" : "bg-transparent"
        }`}
      >
        <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
          <div className="flex justify-between items-center h-16">
            {/* Logo - 强化品牌标识性 */}
            <Link href="/zh" className="flex items-center space-x-3 group">
              <div className="relative">
                <div className="logo-container">
                  <span className="logo-text font-bold text-sm relative z-10">
                    C
                  </span>
                </div>
              </div>
              <span className="text-xl font-bold text-slate-800 group-hover:text-blue-600 transition-colors duration-300">
                Crispix
              </span>
            </Link>

            {/* Navigation Items - 增强交互反馈 */}
            <div className="hidden md:flex items-center space-x-8">
              {navItems.map((item) => {
                const isActive = pathname === item.href;
                return (
                  <Link
                    key={item.href}
                    href={item.href}
                    className="nav-item relative py-2 transition-all duration-300"
                  >
                    <Typography.Text
                      className={`${
                        isActive
                          ? "text-blue-600"
                          : "text-slate-700 hover:text-blue-600"
                      }`}
                      strong={isActive}
                      style={{
                        fontSize: '14px',
                        fontWeight: isActive ? 600 : 400,
                      }}
                    >
                      {item.label}
                    </Typography.Text>
                    {isActive && <div className="nav-active-indicator" />}
                  </Link>
                );
              })}
            </div>

            {/* User Actions - 分层设计 */}
            <div className="flex items-center space-x-2">
              {isAuthenticated ? (
                <>
                  {/* 工具使用详情按钮 */}
                  <Tooltip title="工具使用详情">
                    <button
                      onClick={() => setToolUsageModalOpen(true)}
                      className="flex items-center justify-center w-9 h-9 rounded-full hover:bg-gray-100 transition-colors cursor-pointer"
                      aria-label="工具使用详情"
                    >
                      <HistoryOutlined className="text-gray-600 text-lg" style={{ color: "rgba(0, 0, 0, 0.45)" }} />
                    </button>
                  </Tooltip>
                  {/* 消息通知按钮 */}
                  <div className="relative">
                    <Tooltip title="项目动态：查看每个版本的更新内容">
                      <button
                        onClick={handleNotificationClick}
                        className="flex items-center justify-center w-9 h-9 rounded-full hover:bg-gray-100 transition-colors cursor-pointer"
                        aria-label="项目动态"
                      >
                        <Badge dot showZero={true} >
                          <BellOutlined className="text-gray-600 text-lg " style={{ color: "rgba(0, 0, 0, 0.45)" }} />
                        </Badge>
                      </button>
                    </Tooltip>
                  </div>

                  {/* 帮助反馈按钮 */}
                  <Tooltip title="反馈：有什么问题可以点击这里向我反馈">
                    <button
                      onClick={handleHelpClick}
                      className="flex items-center justify-center w-9 h-9 rounded-full hover:bg-gray-100 transition-colors cursor-pointer"
                      aria-label="反馈"
                    >
                      <MailOutlined className="text-gray-600 text-lg"  style={{ color: "rgba(0, 0, 0, 0.45)" }} />
                    </button>
                  </Tooltip>
                  {/* 分隔线 */}
                  <div className="h-6 w-px bg-gray-200"></div>

                  {/* 开源版直接展示黑色 GitHub 按钮；商业版保留用户头像下拉菜单 */}
                  {!IS_AUTH_ENABLED ? (
                    <Tooltip title="GitHub 开源仓库 — 欢迎 Star">
                      <a
                        href="https://github.com/shixuanaa11/Crispix-Agent"
                        target="_blank"
                        rel="noopener noreferrer"
                        className="inline-flex items-center gap-2 h-9 px-4 rounded-full bg-neutral-900 text-white text-sm font-medium hover:bg-black transition-colors shadow-sm no-underline"
                        aria-label="GitHub 开源仓库"
                      >
                        <GithubOutlined className="text-base" />
                        <span>GitHub</span>
                      </a>
                    </Tooltip>
                  ) : (
                    <>
                      <Tooltip title="GitHub 开源仓库 — 欢迎 Star">
                        <a
                          href="https://github.com/shixuanaa11/Crispix-Agent"
                          target="_blank"
                          rel="noopener noreferrer"
                          className="inline-flex items-center gap-1.5 h-9 px-3.5 rounded-full bg-neutral-900 text-white text-sm font-medium hover:bg-black transition-colors shadow-sm no-underline"
                          aria-label="GitHub 开源仓库"
                        >
                          <GithubOutlined className="text-base" />
                          <span className="hidden sm:inline">GitHub</span>
                        </a>
                      </Tooltip>

                      <Dropdown
                        menu={{
                          items: [
                            {
                          key: "user-info",
                          label: (
                            <div className="px-2 py-2 min-w-[280px]">
                              {/* 用户名字 */}
                              <div className="mb-3">
                                <div className="text-base font-semibold text-gray-900">
                                  {user?.nickname || user?.phone || "未知用户"}
                                </div>
                              </div>

                              {/* 会员状态 */}
                              <div className="mb-3">
                                <div className="flex items-center justify-between">
                                  <span className="text-sm text-gray-600">
                                    会员等级
                                  </span>
                                  <Tag
                                    color={
                                      user?.memberLevel === 0
                                        ? "default"
                                        : user?.memberLevel === 1
                                        ? "blue"
                                        : user?.memberLevel === 2
                                        ? "purple"
                                        : "default"
                                    }
                                    style={{
                                      fontSize: "12px",
                                      padding: "2px 8px",
                                      fontWeight: 500,
                                    }}
                                  >
                                    {user?.memberLevelName ||
                                      (user?.memberLevel === 0
                                        ? "非会员"
                                        : user?.memberLevel === 1
                                        ? "普通会员"
                                        : user?.memberLevel === 2
                                        ? "高级会员"
                                        : "非会员")}
                                  </Tag>
                                </div>
                              </div>
                            </div>
                          ),
                          disabled: true,
                        },
                        ...(IS_AUTH_ENABLED
                          ? [
                              {
                                type: "divider",
                              },
                              {
                                key: "invite-code",
                                label: "填写邀请码",
                                icon: <GiftOutlined />,
                                onClick: handleOpenInviteCodeModal,
                              },
                              {
                                type: "divider",
                              },
                              {
                                key: "account-management",
                                label: "账号管理",
                                icon: <SettingOutlined />,
                                onClick: handleAccountManagement,
                              },
                              ...(user?.role === 1
                                ? [
                                    {
                                      key: "admin-management",
                                      label: "管理",
                                      icon: <DashboardOutlined />,
                                      onClick: handleOpenAdminManagement,
                                    },
                                  ]
                                : []),
                            ]
                          : [{ type: "divider" }]),
                        {
                          key: "contact-us",
                          label: "联系我们",
                          icon: <CustomerServiceOutlined />,
                          onClick: handleContactUs,
                        },
                        ...(IS_AUTH_ENABLED
                          ? [
                              {
                                type: "divider",
                              },
                              {
                                key: "logout",
                                label: "登出",
                                icon: <LogoutOutlined />,
                                onClick: handleLogout,
                              },
                            ]
                          : []),
                      ],
                    }}
                    placement="bottomRight"
                  >
                        <div className="flex items-center bg-white rounded-full px-3 py-2 cursor-pointer hover:bg-gray-50 transition-colors shadow-sm border border-gray-100">
                          <Avatar
                            size="default"
                            style={{ backgroundColor: "#87d068" }}
                            icon={<UserOutlined />}
                          >
                            {user?.nickname?.[0] ||
                              user?.phone?.[user.phone.length - 1] ||
                              "U"}
                          </Avatar>
                          <span className="text-sm font-medium text-gray-700 ml-2">
                            {user?.nickname || user?.phone || "用户"}
                          </span>
                          <DownOutlined className="text-gray-400 text-xs ml-1.5" />
                        </div>
                      </Dropdown>
                    </>
                  )}
                </>
              ) : (
                <>
                  <Tooltip title="GitHub 开源仓库 — 欢迎 Star">
                    <a
                      href="https://github.com/shixuanaa11/Crispix-Agent"
                      target="_blank"
                      rel="noopener noreferrer"
                      className="inline-flex items-center gap-1.5 h-9 px-3.5 rounded-full bg-neutral-900 text-white text-sm font-medium hover:bg-black transition-colors shadow-sm no-underline"
                      aria-label="GitHub 开源仓库"
                    >
                      <GithubOutlined className="text-base" />
                      <span className="hidden sm:inline">GitHub</span>
                    </a>
                  </Tooltip>
                  <Button size="middle" onClick={() => setLoginModalOpen(true)}>
                    登录
                  </Button>
                  <Button
                    type="primary"
                    size="middle"
                    className="start-btn"
                    onClick={() => setLoginModalOpen(true)}
                  >
                    开始使用
                  </Button>
                </>
              )}
            </div>
          </div>
        </div>

        {/* 装饰细节 - 渐变分割线 */}
        <div className="navbar-divider" />
      </nav>

      {/* 登录弹窗 */}
      <LoginModal
        open={loginModalOpen}
        onClose={() => setLoginModalOpen(false)}
      />

      {/* 邀请码弹窗 */}
      <InviteCodeModal
        open={inviteCodeModalOpen}
        onClose={handleCloseInviteCodeModal}
        onSubmit={handleSubmitInviteCode}
      />

      {/* 账号管理弹窗 */}
      <AccountManagementModal
        open={accountManagementModalOpen}
        onClose={() => setAccountManagementModalOpen(false)}
      />

      {/* 管理后台弹窗 */}
      <AdminManagementModal
        open={adminManagementModalOpen}
        onClose={() => setAdminManagementModalOpen(false)}
      />

      {/* 工具使用详情弹窗 */}
      <ToolUsageModal
        open={toolUsageModalOpen}
        onClose={() => setToolUsageModalOpen(false)}
      />

      {/* 联系我们弹窗 */}
      <ContactUsModal
        open={contactUsModalOpen}
        onClose={() => setContactUsModalOpen(false)}
      />
    </>
  );
};

export default Navbar;
