# Crispix Agent Backend — Java 17 + Spring Boot 项目守则与编码规范

本文件是 `crispix-agent-backend/` 的后端开发守则与 Java 编码规范。跨端规则请先阅读根目录 [../AGENTS.md](../AGENTS.md)。

---

## 1. 技术栈与分层规范

- **运行时**：Java `17`、Spring Boot `3.2.2`、Maven `3.8+`
- **持久化与缓存**：MyBatis-Flex、MySQL `8+`、Redis `6+`（可选 pgvector）
- **上游底座**：基于 `jd-opensource/joyagent-jdgenie` 二次开发，基础包名为 `com.jd.genie`

### 严格分层职责
```text
com.jd.genie/
├── controller/    # 仅做参数接收、基础校验、鉴权注解与响应封装，禁止写复杂业务逻辑
├── interceptor/   # 横切关注点：限流 (1) -> 认证 (2) -> 权限 (3)
├── config/        # Spring 配置与 @ConfigurationProperties（如 AuthProperties、WebConfig）
├── service/       # 业务编排与事务边界（接口 + impl 实现）
├── manager/       # 第三方外部服务封装（COS 对象存储、短信、图片上传模板等）
├── agent/         # 多智能体核心：agent/、memory/、skill/、tool/、llm/、stream/
├── data/          # Entity（数据库实体）与 Mapper（MyBatis-Flex）
├── model/         # req/（入参）、vo/（出参）、enums/（枚举）、response/
├── common/        # BaseResponse、ResultUtils、ErrorCode
└── exception/     # BesinessException、ThrowUtils、全局异常处理
```
- **分层禁令**：禁止 `Controller` 直接操作 `Mapper` 写复杂 SQL；禁止 `Entity` 直接作为 `Controller` 出参暴露敏感字段（统一转 `VO`）。

---

## 2. Java 编码与注释规范（阿里手册基线）

完整注释规范以 [JAVA_COMMENT_STANDARD.md](JAVA_COMMENT_STANDARD.md) 为准，核心守则如下：

1. **命名与语法**：
   - 类名 `UpperCamelCase`，方法/变量 `lowerCamelCase`，常量 `UPPER_SNAKE_CASE`。
   - 优先使用 Java 17 特性与不可变集合/枚举替代魔法值；禁止在代码里硬编码状态数字，统一使用 `model/enums/` 下的枚举。
   - 合理使用 Lombok（`@Slf4j`、`@Data`、`@Builder`、`@Getter`），**禁止使用 `System.out.println`**，一律使用 `log.info / warn / error`。
2. **注释守则**：
   - 注释统一使用**中文与中文标点**（`，。：；`），解释**“为什么”**而不是重复代码在做什么。
   - 新增或重构类/接口必须包含 Javadoc，标明职责、`@author axuan` 与 `@since 1.0.0`；接口写清注释，实现类用 `@Override` 不重复粘贴。
   - 对外方法写清 `@param`（含非空/范围约束）、`@return`（含 `null` 边界）与 `@throws`。
   - 字段注释写明**含义 + 单位**（如毫秒/秒）及枚举取值。
   - `TODO` / `FIXME` 必须标注日期或负责人；**禁止保留注释掉的废代码**（用 Git 历史追溯）。

---

## 3. 统一响应、异常与鉴权守则

### 3.1 响应与异常处理
- 普通 REST 接口统一返回 `BaseResponse<T>`，通过 `ResultUtils.success(...)` 构造。
- 业务校验失败统一抛出 `BesinessException(ErrorCode.XXX, "清晰可读的中文描述")` 或使用 `ThrowUtils`。
- **严禁静默吞掉异常**（空的 `catch` 块）；捕获异常时必须记录带关键上下文（如 `requestId`、`sessionId`、`userId`）的日志。

### 3.2 统一鉴权与拦截器顺序（不可破坏）
- 所有开源版 / 商业版鉴权判断统一注入 `AuthProperties`（`isAuthRequired()` / `isOpensource()`），**禁止**在各处分散使用 `@Value("${crispix.auth...}")`。
- `WebConfig.java` 拦截器执行顺序严格固定：
  1. `RateLimitInterceptor`（`order(1)`）：限流，`USER` 维度在未登录时自动回退客户端 IP。
  2. `AuthInterceptor`（`order(2)`）：商业版校验 Bearer JWT；开源版直接注入 `authProperties.getOpensourceUserId()` 放行。
  3. `PermissionInterceptor`（`order(3)`）：商业版校验 `@RequireMember` 与 `@RequireAdmin`；开源版放行 `@RequireMember`，**仍严格拦截 `@RequireAdmin`**。
- **严禁删除** `AuthController`、`JwtUtil`、`SmsCodeService`、`MemberService`、`InviteCodeController` 等商业版模块。

---

## 4. 并发、SSE 与多智能体引擎守则

1. **SSE 与线程安全**：
   - 异步执行统一使用项目线程池（如 `ThreadUtil.execute`），**禁止在请求链路中随意 `new Thread()`**。
   - 所有 `SseEmitter` 必须设置明确超时、心跳保活，并在 `onCompletion`、`onTimeout`、`onError` 中及时取消心跳任务与释放资源，防止线程与连接泄漏。
2. **Agent 调度与上下文保护**：
   - `deepThink == 0` 走 `ReactImplAgent`，否则走 `PlanningAgent + ExecutorAgent`（经 `AgentHandlerFactory` 分发）。
   - 修改 `BaseAgent` 主循环或 `agent/memory/` 时，**必须保留**两级上下文压缩（Observation Masking + 75% 阈值自动摘要）与 Redis L1 / MySQL L2 双缓存一致性，避免长对话爆窗或记忆丢失。
3. **独立工具线与 Agent 工具解耦**：
   - `ToolController`（`/tool/*`）与 `agent/tool/` 互不直接耦合；若需让 Agent 调用某个能力，应封装独立 `BaseTool` 并做好失败状态 `ToolOutput.failed` 标记。

---

## 5. Skill、数据库与配置规范

- **Skill 规范**：遵循 [skills/README.md](skills/README.md)，分别置于 `skills/general/`（默认启用）与 `skills/selectable/`（按需覆盖）；安全校验会拒绝符号链接、路径越界与超过 `256KB` 的文件。
- **数据库规范**：表结构变更必须同步更新 `sql/create_table.sql`；核心会话表 `user_id` 为 `VARCHAR(128)`，需保持对开源版默认字符串 `demo-user` 的兼容。
- **配置与构建**：
  - `src/main/resources/application.yml` 已 gitignore，**严禁提交真实密钥**；新增配置项必须同步更新 `application.yml.example`。
  - 常用命令：`mvn clean compile` / `mvn clean package -DskipTests`。
