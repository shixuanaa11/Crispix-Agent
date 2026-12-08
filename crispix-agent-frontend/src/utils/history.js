/**
 * 历史消息处理工具
 *
 * 目标：把后端返回的 data.messages[]（扁平 message 列表）转换成前端现有的 chatList 结构，
 * 让 MessageList 能以“每条 user 提问为一个 chat 块”进行渲染。
 */
export class HistoryMessageTransformer {
  /**
   * 将后端 AppDetailVo 转成 chatList[]
   * 兼容两种格式：
   * - 旧：data.messages[]（扁平）
   * - 新：data.messageSegments[].messages[]（分段）
   *
   * @param {Object} appDetail 后端返回的 AppDetailVo
   * @param {Object} [options]
   * @param {string} [options.projectId] project/appId
   * @returns {Array} chats
   */
  static appDetailToChats(appDetail, options = {}) {
    const { projectId } = options;
    const initAttachments = Array.isArray(appDetail?.init?.attachments) ? appDetail.init.attachments : [];
    // 尝试从 appDetail 中获取全局 agentType（作为兜底）
    const globalAgentType = appDetail?.agentType;

    // 新格式：messageSegments（推荐）
    if (Array.isArray(appDetail?.messageSegments) && appDetail.messageSegments.length > 0) {
      const chats = [];
      for (const seg of appDetail.messageSegments) {
        chats.push(...HistoryMessageTransformer.segmentToChats(seg, { projectId, initAttachments, globalAgentType }));
      }
      return chats;
    }
    

    // 旧格式：messages（扁平）
    return HistoryMessageTransformer.messagesToChats(appDetail?.messages, { projectId, initAttachments, globalAgentType });
  }
  /**
   * agentType -> isReactType 映射（与 SSE 实时消息逻辑一致）
   * - 3：普通 react（isReactType = false，不显示 plan/thought）
   * - 5：plan（isReactType = true，显示 plan/thought）
   * 
   * 注意：此映射与 project/page.js 中 SSE 消息处理逻辑保持一致
   * SSE 中：agentType === '5' → isReactType = true
   */
  static agentTypeToIsReactType(agentType) {
    const t = Number(agentType);
    if (t === 3) return false;  // 普通 react，不显示 plan/thought
    if (t === 5) return true;   // plan 模式，显示 plan/thought
    // 未知类型兜底：按非 react 处理（显示 plan/thought），避免误隐藏
    return false;
  }


  /**
   * 将单个消息段（messageSegment）转成 chatList[]
   * segment: { sessionId, agentType, messages[] }
   */
  static segmentToChats(segment, options = {}) {
    const raw = Array.isArray(segment?.messages) ? segment.messages : [];
    // 稳定排序：先 sessionOrder，再原数组顺序（避免 sessionOrder 重复/createdAt 乱序导致渲染错序）
    const sorted = raw
      .map((m, idx) => ({
        ...m,
        _segment: { sessionId: segment?.sessionId, agentType: segment?.agentType },
        _idx: idx,
      }))
      .sort((a, b) => {
        const ao = Number(a?.sessionOrder ?? 0);
        const bo = Number(b?.sessionOrder ?? 0);
        if (ao !== bo) return ao - bo;
        return Number(a?._idx ?? 0) - Number(b?._idx ?? 0);
      });

    // 将 segment.agentType 传递到 options 中，作为兜底
    return HistoryMessageTransformer.messagesToChats(sorted, {
      ...options,
      segmentAgentType: segment?.agentType,
    });
  }

  /**
   * 将扁平 messages[] 转成 chatList[]（按 user 消息分段）
   */
  static messagesToChats(messages, options = {}) {
    const list = Array.isArray(messages) ? messages : [];
    const { projectId, initAttachments = [], globalAgentType, segmentAgentType } = options;

    /** @type {Array<any>} */
    const chats = [];
    /** @type {any | null} */
    let currentChat = null;

    const startNewChat = (userMsg) => {
      // 多层级获取 agentType：优先从 userMsg，其次从 segment，最后从全局/选项
      const agentType = userMsg?.agentType 
        ?? userMsg?.segment?.agentType 
        ?? segmentAgentType 
        ?? globalAgentType;
      
      // 调试日志（生产环境可移除）
      if (process.env.NODE_ENV === 'development') {
        console.log('agentType 获取:', {
          fromUserMsg: userMsg?.agentType,
          fromUserMsgSegment: userMsg?.segment?.agentType,
          fromSegmentAgentType: segmentAgentType,
          fromGlobal: globalAgentType,
          final: agentType,
          isReactType: HistoryMessageTransformer.agentTypeToIsReactType(agentType),
        });
      }
      // 处理用户附件：历史消息严格按照消息本身的数据处理，有就是有，没有就是没有
      const userAttachments = (Array.isArray(userMsg?.attachments) && userMsg.attachments.length > 0)
        ? userMsg.attachments
        : [];
      currentChat = {
        // 兼容前端：MessageList 用 requestId 做 key（避免同一毫秒多个历史轮次 key 冲突）
        requestId: userMsg?.id || userMsg?.messageId || userMsg?.segment?.sessionId || `history-chat-${chats.length}`,
        projectId,
        agentType,

        // 用户提问
        query: userMsg?.content || '',

        // 用户附件（用于渲染图片/文件）
        attachments: userAttachments,

        // 后端历史消息（assistant/tool 等），MessageList 会追加渲染
        historyMessages: [],

        // 以下字段用于兼容你们现有的 task/plan 渲染逻辑（历史阶段可逐步增强映射）
        tasks: [],
        thought: '',
        plan: null,
        planList: [],
        conclusion: null,
        tip: '',

        loading: false,
        // 历史回放：用 segment.agentType 决定渲染模式
        isReactType: HistoryMessageTransformer.agentTypeToIsReactType(agentType),
        multiAgent: { tasks: [], plan_thought: '' },
      };
      chats.push(currentChat);
    };

    for (const m of list) {
      const normalized = HistoryMessageTransformer.normalizeMessage(m);

      if (normalized.messageType === 'user') {
        startNewChat(normalized);
        continue;
      }

      if (!currentChat) {
        startNewChat({ id: `fallback-${Date.now()}`, content: '', attachments: [] });
      }

      currentChat.historyMessages.push(normalized);
    }

    // 为每个 chat 构建 tasks、plan、thought、conclusion 等字段
    // 参考 SSE 的 handleTaskData 逻辑，统一处理元数据和任务结构
    chats.forEach(chat => {
      const isReactType = chat.isReactType;
      // 与 SSE 逻辑一致：!isReactType 时 deepThink = true
      const deepThink = !isReactType;
      
      // 从历史消息中提取 metadata（plan、thought、conclusion）
      const metadata = HistoryMessageTransformer.extractChatMetadata(chat.historyMessages);
      chat.thought = metadata.thought;
      chat.plan = metadata.plan;
      chat.planList = metadata.planList;
      chat.conclusion = metadata.conclusion;

      // 将历史消息转换为 tasks 结构（参考 handleTaskData 的逻辑）
      chat.tasks = HistoryMessageTransformer.historyMessagesToTasks(chat.historyMessages, deepThink);
    });

    return chats;
  }

  /**
   * 将后端 message 归一化成更适合前端渲染的数据
   */
  static normalizeMessage(m) {
    const messageType = m?.messageType || m?.result?.meta?.messageType;
    const agentType = m?.agentType ?? m?._segment?.agentType;

    const base = {
      id: m?.id || m?.messageId,
      role: m?.role || 'assistant',
      messageType,
      agentType,
      createdAt: m?.createdAt,
      // 统一把 segment 元信息透出（可选）
      segment: m?._segment || null,
      meta: m?.result?.meta || null,
      detail: m?.detail || null,
      raw: m,
    };

    const handler = HistoryMessageTransformer.getHandler(messageType);
    const normalized = handler(m);

    // 统一兜底，避免出现空白气泡
    const content = normalized?.content || HistoryMessageTransformer.getFallbackText(messageType);

    return {
      ...base,
      ...normalized,
      content,
    };
  }

  /**
   * 根据 messageType 返回对应的处理函数
   * 每个 handler 只做"解构/转换"，不做最终兜底（兜底统一在 normalizeMessage）
   * 
   * @param {string} messageType 消息类型
   * @returns {Function} 对应的处理函数
   */
  static getHandler(messageType) {
    switch (messageType) {
      case 'user':
        return HistoryMessageTransformer.handleUser;
      case 'plan_thought':
        return HistoryMessageTransformer.handlePlanThought;
      case 'tool_thought':
        return HistoryMessageTransformer.handleToolThought;
      case 'plan':
        return HistoryMessageTransformer.handlePlan;
      case 'task':
        return HistoryMessageTransformer.handleTask;
      case 'task_summary':
        return HistoryMessageTransformer.handleTaskSummary;
      case 'tool_result':
        return HistoryMessageTransformer.handleToolResult;
      case 'image':
        return HistoryMessageTransformer.handleImage;
      case 'image_ocr':
        return HistoryMessageTransformer.handleImageOcr;
      case 'prompt_opt_tool':
        return HistoryMessageTransformer.handlePromptOptTool;
      case 'file':
        return HistoryMessageTransformer.handleFile;
      case 'result':
        return HistoryMessageTransformer.handleResult;
      default:
        return HistoryMessageTransformer.handleDefault;
    }
  }

  /**
   * messageType 的默认兜底文案（避免历史里出现空消息）
   */
  static getFallbackText(messageType) {
    const fallbackMap = {
      result: '结果生成中…',
      plan: '计划已生成',
      plan_thought: '思考中…',
      tool_thought: '思考中…',
      task: '任务执行中…',
      task_summary: '任务已完成',
      tool_result: '工具已调用',
      image: '图片：已生成',
      image_ocr: 'OCR：已完成',
      prompt_opt_tool: '提示词优化：已完成',
      file: '文件：已生成',
      user: '',
    };
    return fallbackMap[messageType] || '';
  }

  // ========================= messageType handlers =========================

  static handleUser(m) {
    // 新格式：userPayload.content + userPayload.attachments
    const content = m?.userPayload?.content || m?.content || '';
    const attachments = m?.userPayload?.attachments || m?.attachments || [];
    return { content, attachments, imageUrl: null };
  }

  static handlePlanThought(m) {
    const content = m?.planThoughtPayload?.thoughtText || m?.content || '';
    return { content, attachments: [], imageUrl: null };
  }

  static handleToolThought(m) {
    const content = m?.toolThoughtPayload?.thoughtText || m?.content || '';
    return { content, attachments: [], imageUrl: null };
  }
  // todo:之后修改
  static handlePlan(m) {
    // 先用 title 做轻量渲染；后续你需要更强 UI，可把 stages/steps/stepStatus 解析成结构化字段
    const title = m?.planPayload?.title || '';
    const content = title || m?.content || '';
    return { content, attachments: [], imageUrl: null, planPayload: m?.planPayload || null };
  }

  static handleTask(m) {
    const content = m?.taskPayload?.taskText || m?.content || '';
    return { content, attachments: [], imageUrl: null };
  }

  static handleTaskSummary(m) {
    const content = m?.taskSummaryPayload?.taskSummary || m?.content || '';
    // fileListJson（如果是 string）可以留给后续进一步解析成附件列表
    return { content, attachments: [], imageUrl: null, taskSummaryPayload: m?.taskSummaryPayload || null };
  }
  
  static handleToolResult(m) {
    const content = m?.toolPayload?.toolResultText || m?.content || '';
    // 图片类工具可能也会在 toolPayload.imageUrl 返回
    const imageUrl = m?.toolPayload?.imageUrl || null;
    return { content, attachments: [], imageUrl, toolPayload: m?.toolPayload || null };
  }

  static handleImage(m) {
    const imageUrl = m?.toolPayload?.imageUrl || null;
    const content = m?.toolPayload?.toolResultText || m?.content || '';
    return { content, attachments: [], imageUrl, toolPayload: m?.toolPayload || null };
  }

  static handleImageOcr(m) {
    // OCR 往往在 toolResultText 或 resultMap 里，这里先显示文本
    const content = m?.toolPayload?.toolResultText || m?.content || '';
    const imageUrl = m?.toolPayload?.imageUrl || null;
    return { content, attachments: [], imageUrl, toolPayload: m?.toolPayload || null };
  }

  static handlePromptOptTool(m) {
    const content = m?.toolPayload?.toolResultText || m?.content || '';
    return { content, attachments: [], imageUrl: null, toolPayload: m?.toolPayload || null };
  }

  static handleFile(m) {
    const content = m?.toolPayload?.toolResultText || m?.content || '';
    return { content, attachments: [], imageUrl: null, toolPayload: m?.toolPayload || null };
  }

  static handleResult(m) {
    const content = m?.resultPayload?.resultText || m?.content || '';
    // resultPayload.fileListJson 里可能有 url（可后续解析成附件/图片）
    return { content, attachments: [], imageUrl: null, resultPayload: m?.resultPayload || null };
  }

  static handleDefault(m) {
    const content = m?.content || '';
    const imageUrl =
      m?.toolPayload?.imageUrl ||
      m?.result?.imageUrl ||
      m?.result?.image_url ||
      m?.result?.url ||
      null;
    const attachments = m?.attachments || [];
    return { content, attachments, imageUrl };
  }

  /**
   * 将 messageSegments[] 扁平化并保证顺序（sessionOrder 升序）
   * @param {Array} segments
   * @returns {Array}
   */
  static flattenSegments(segments) {
    if (!Array.isArray(segments)) return [];
    const all = [];
    for (const seg of segments) {
      const msgs = Array.isArray(seg?.messages) ? seg.messages : [];
      // 补充 segment 元信息，方便后续扩展
      for (let i = 0; i < msgs.length; i++) {
        const m = msgs[i];
        all.push({
          ...m,
          _segment: {
            sessionId: seg?.sessionId,
            agentType: seg?.agentType,
          },
          _idx: i,
        });
      }
    }
    // 稳定排序：sessionOrder -> 原顺序（避免 sessionOrder 重复导致乱序）
    all.sort((a, b) => {
      const ao = Number(a?.sessionOrder ?? 0);
      const bo = Number(b?.sessionOrder ?? 0);
      if (ao !== bo) return ao - bo;
      return Number(a?._idx ?? 0) - Number(b?._idx ?? 0);
    });
    return all;
  }

  /**
   * 将历史消息转换为 Bubble.List 需要的格式
   * 处理 messageType 到 role 的映射、key 生成等逻辑
   * 
   * 注意：如果消息会被包含在 tasks 时间轴中，则不在 historyMessages 中单独渲染，避免重复
   * 
   * @param {Array} messages 历史消息数组
   * @returns {Array} Bubble.List items 格式的数组
   */
  static historyMessagesToBubbleItems(messages = []) {
    if (!Array.isArray(messages) || messages.length === 0) return [];

    // 这些消息类型会被包含在 tasks 时间轴中，不应该在 historyMessages 中单独渲染
    const TASK_RELATED_TYPES = [
      'task',
      'tool_result',
      'tool_thought',
      'image',
      'image_ocr',
      'prompt_opt_tool',
      'skill',
      'knowledge',
      'report',
      'task_summary',
    ];

    // messageType 到 role 的映射表（与 SSE 消息处理逻辑一致）
    const messageTypeToRole = {
      // 用户消息
      user: 'user',
      // 思考相关 -> tasks（使用自定义messageRender）
      plan_thought: 'plan_thought',
      tool_thought: 'tool_thought',
      // 工具结果 -> thought（使用自定义messageRender）
      tool_result: 'thought',
      // 计划相关 -> plan
      plan: 'plan',
      // 结果相关 -> conclusion
      result: 'conclusion',
      // 其他消息类型 -> assistant
      image: 'assistant',
      image_ocr: 'assistant',
      prompt_opt_tool: 'assistant',
      file: 'assistant',
      task: 'assistant',
      task_summary: 'assistant',
      knowledge: 'assistant',
      report: 'assistant',
    };

    // 有自定义 messageRender 的角色列表（这些角色需要传入字符串，让 Bubble.List 使用 messageRender 渲染）
    const rolesWithCustomRender = ['thought', 'tasks','result'];

    return messages
      .filter(Boolean)
      // 过滤掉会被 tasks 包含的消息类型（避免重复渲染）
      // 同时过滤掉 plan_thought（它会被提取为 thought 单独渲染）
      // 但保留 result（作为 conclusion 单独渲染）
      .filter((m) => {
        const messageType = m?.messageType || m?.role || 'assistant';
        // result 类型应该保留（作为 conclusion 单独渲染）
        if (messageType === 'result') {
          return true;
        }
        // plan_thought 会被提取为 thought，在 buildMessageItems 中单独渲染，所以过滤掉
        if (messageType === 'plan_thought') {
          return false;
        }
        // 如果消息类型在 TASK_RELATED_TYPES 中，则过滤掉（它们会在 tasks 中渲染）
        return !TASK_RELATED_TYPES.includes(messageType);
      })
      .map((m, idx) => {
        // 根据 messageType 映射到对应的 role
        const messageType = m?.messageType || m?.role || 'assistant';
        const role = messageTypeToRole[messageType] || 'assistant';
        
        // key 需要保证唯一性，使用 id 或 messageId，若无则使用组合key
        const uniqueKey = m?.id || m?.messageId || `history-${messageType}-${idx}`;
        
        // 判断是否需要使用自定义 messageRender
        const useCustomRender = rolesWithCustomRender.includes(role) && !m?.imageUrl;
        
        return {
          
          key: uniqueKey,
          role: role,
          placement: (role === 'user' ? 'end' : 'start'),
          // 标记是否需要使用自定义渲染，以及原始消息数据
          _useCustomRender: useCustomRender,
          _message: m,
          _messageType: messageType,
        };
      });
  }

  /**
   * 从 planPayload 转换为 planList 格式（用于 PlanSection 组件）
   * @param {Object} planPayload 
   * @returns {Array} planList 格式
   */
  static planPayloadToPlanList(planPayload) {
    if (!planPayload?.stages || !planPayload?.steps) return [];
    
    return planPayload.stages.reduce((result, stage, index) => {
      const group = result.find((item) => item.name === stage);
      if (group) {
        group.list.push(planPayload.steps[index] || "");
      } else {
        result.push({
          name: stage,
          list: [planPayload.steps[index] || ""],
        });
      }
      return result;
    }, []);
  }

  /**
   * 将历史消息转换为 tasks 结构（用于时间轴渲染）
   * 参考 SSE 的 handleTaskData 逻辑，将扁平的历史消息按 taskId 组织成 tasks 结构
   * 
   * @param {Array} messages 历史消息数组
   * @param {boolean} deepThink 是否为深度思考模式（影响 tasks 结构）
   * @returns {Array} tasks 结构（二维数组，格式：[[{task: 'xxx', children: [tool1, tool2]}]]）
   */
  static historyMessagesToTasks(messages = [], deepThink = true) {
    if (!Array.isArray(messages) || messages.length === 0) return [];

    // 需要组织到 tasks 中的消息类型（与 SSE 逻辑一致，排除 result）
    const TASK_RELATED_TYPES = [
      'task',
      'tool_result',
      'tool_thought',
      'image',
      'image_ocr',
      'prompt_opt_tool',
      'skill',
      'knowledge',
      'report',
      'task_summary',
    ];

    // 过滤出与 task 相关的消息（明确排除 result，result 单独处理为 conclusion）
    const taskMessages = messages.filter(m => {
      const messageType = m?.messageType;
      return TASK_RELATED_TYPES.includes(messageType);
    });

    if (taskMessages.length === 0) {
      // 如果没有 deepThink，返回一个默认结构（与 SSE 逻辑一致）
      if (!deepThink) {
        return [[
          {
            hidden: false,
            children: [],
          },
        ]];
      }
      return [];
    }

    // 按 taskId 分组（参考 SSE 的按 taskId 分组逻辑）
    const taskGroups = HistoryMessageTransformer.groupMessagesByTaskId(taskMessages);

    // 转换为 tasks 结构（参考 handleTaskData 的逻辑）
    const chatList = !deepThink
      ? [[
          {
            hidden: false,
            children: [],
          },
        ]]
      : Array.from({ length: taskGroups.length }, () => []);

    taskGroups.forEach((groupMessages, groupIndex) => {
      // deepThink 关闭时 chatList 只有一组，所有消息归入 chatList[0]（与 handleTaskData 一致）
      const targetGroupIndex = !deepThink ? 0 : groupIndex;

      groupMessages.forEach((msg, msgIndex) => {
        const messageType = msg?.messageType;
        const time = msg?.createdAt || msg?.messageTime || Date.now().toString();
        const id = `${time}-${msgIndex}`;

        // 构建 resultMap
        const resultMap = HistoryMessageTransformer.buildResultMapFromMessage(msg);
        
        // 构建处理后的信息（参考 handleTaskData 的 processedInfo）
        // 将 resultMap 中的字段展开到顶层，与 SSE 实时消息的结构保持一致
        const processedInfo = {
          ...msg,
          ...resultMap, // 展开 resultMap，使 toolThought 等字段在顶层
          id,
          messageType,
          resultMap, // 同时保留 resultMap 引用，用于其他需要的地方
          // 历史无 tool_status 中间态；展示元数据优先读 toolPayload / skillPayload 独立列
          toolStatus:
            resultMap?.status === "failed" || msg?.toolPayload?.status === "failed"
              ? "failed"
              : ["image", "image_ocr", "skill", "file", "prompt_opt_tool", "ask_user_question", "tool_result"].includes(
                    messageType
                  )
                ? "success"
                : undefined,
          callId: resultMap?.callId || msg?.toolPayload?.callId,
          errorMessage: resultMap?.errorMessage || msg?.toolPayload?.errorMessage,
          toolType:
            messageType === "skill"
              ? "skill"
              : resultMap?.toolType || msg?.toolPayload?.toolType || messageType,
          displayName:
            messageType === "skill"
              ? "Skill 调用"
              : resultMap?.displayName || msg?.toolPayload?.displayName,
        };

        // 参考 handleTaskData 的逻辑：task 类型创建新任务项，其他类型添加到 children
        if (messageType === 'task') {
          chatList[targetGroupIndex].push({
            ...processedInfo,
            task: msg?.taskPayload?.taskText || msg?.content || '任务',
            hidden: false,
            children: [],
          });
        } else if (messageType !== 'result') {
          // result 类型不进入 tasks（与 SSE 逻辑一致）
          const lastTaskItem = chatList[targetGroupIndex]?.at(-1);
          if (lastTaskItem) {
            lastTaskItem.children.push(processedInfo);
          } else {
            // 如果没有任务项，创建默认任务项（与 SSE 逻辑一致，不设置 task 字段）
            // 注意：只有在 deepThink = true 时才会显示任务名称，此时会有 task 类型的消息创建任务项
            chatList[targetGroupIndex].push({
              hidden: false,
              children: [processedInfo],
            });
          }
        }
      });
    });

    return chatList;
  }

  /**
   * 按 taskId 将消息分组
   * @param {Array} messages 消息数组
   * @returns {Array} 分组后的消息数组（二维数组）
   */
  static groupMessagesByTaskId(messages) {
    const taskGroupsMap = new Map();
    
    messages.forEach((msg, index) => {
      // 尝试从多个可能的位置获取 taskId（参考 SSE 的 taskId 获取逻辑）
      const taskId = msg?.taskId 
        || msg?.taskPayload?.taskId 
        || msg?.toolPayload?.taskId
        || msg?.raw?.taskId
        || `default-task-${Math.floor(index / 10)}`; // 如果没有 taskId，每10条消息一组
      
      if (!taskGroupsMap.has(taskId)) {
        taskGroupsMap.set(taskId, []);
      }
      taskGroupsMap.get(taskId).push(msg);
    });

    // 转换为数组格式（与 SSE 的 multiAgent.tasks 结构一致）
    return Array.from(taskGroupsMap.values());
  }

  /**
   * 从历史消息中构建 resultMap（用于 ToolItem 渲染）
   * @param {Object} msg 消息对象
   * @returns {Object} resultMap 对象
   */
  static buildResultMapFromMessage(msg) {
    // 如果已有 resultMap，直接使用
    if (msg?.resultMap) {
      return {
        ...msg.resultMap,
        isFinal: true, // 历史消息都是最终状态
      };
    }

    const messageType = msg?.messageType;

    // 特殊处理 tool_thought 类型（需要提取 toolThought 字段）
    if (messageType === 'tool_thought') {
      const toolThought = msg?.toolThoughtPayload?.thoughtText || msg?.content || '';
      return {
        toolThought,
        messageType: 'tool_thought',
        isFinal: true,
      };
    }

    // 从 skillPayload 构建
    if (msg?.skillPayload) {
      let resultMap = {};
      if (typeof msg.skillPayload.resultMap === 'string') {
        try {
          resultMap = JSON.parse(msg.skillPayload.resultMap);
        } catch (e) {
          resultMap = {};
        }
      } else if (msg.skillPayload.resultMap) {
        resultMap = msg.skillPayload.resultMap;
      }
      const skillName = msg.skillPayload.skillName || resultMap.skillName;
      const content = msg.skillPayload.content || resultMap.content;
      return {
        skillName,
        content,
        toolType: 'skill',
        displayName: 'Skill 调用',
        ...resultMap,
        isFinal: true,
      };
    }

    // 从 toolPayload 构建
    if (msg?.toolPayload) {
      // 处理 toolPayload.resultMap 可能是字符串的情况
      let resultMap = {};
      if (typeof msg.toolPayload.resultMap === 'string') {
        try {
          resultMap = JSON.parse(msg.toolPayload.resultMap);
        } catch (e) {
          resultMap = {};
        }
      } else {
        resultMap = msg.toolPayload.resultMap || {};
      }

      const resolvedUrl =
        resultMap.url || msg.toolPayload.imageUrl || msg.imageUrl || null;
      return {
        ...msg.toolPayload,
        ...resultMap,
        url: resolvedUrl,
        name: resultMap.name || msg.toolPayload.displayName || '生成图片',
        callId: msg.toolPayload.callId || resultMap.callId,
        toolType: msg.toolPayload.toolType || resultMap.toolType || messageType,
        displayName: msg.toolPayload.displayName || resultMap.displayName,
        status: msg.toolPayload.status || resultMap.status,
        errorMessage: msg.toolPayload.errorMessage || resultMap.errorMessage,
        toolResultText: msg.toolPayload.toolResultText || msg.content || '',
        imageUrl: resolvedUrl,
        isFinal: true,
      };
    }

    // 从 taskPayload 构建
    if (msg?.taskPayload) {
      return {
        taskText: msg.taskPayload.taskText || msg.content || '',
        isFinal: true,
      };
    }

    // 默认构建
    return {
      content: msg.content || '',
      isFinal: true,
    };
  }

  /**
   * 从历史消息中提取 plan、thought、conclusion 等信息
   * 参考 SSE 的 handleTaskData 逻辑，提取元数据
   * 
   * @param {Array} messages 历史消息数组
   * @returns {Object} 包含 plan, thought, conclusion, planList 的对象
   */
  static extractChatMetadata(messages = []) {
    if (!Array.isArray(messages) || messages.length === 0) {
      return {
        plan: null,
        thought: '',
        conclusion: null,
        planList: [],
      };
    }

    let plan = null;
    let thought = '';
    let conclusion = null;

    // 遍历消息，提取元数据（参考 handleTaskData 的逻辑）
    messages.forEach(msg => {
      const messageType = msg?.messageType;

      // 提取 plan（参考 handleTaskData 中 plan 的处理）
      if (messageType === 'plan') {
        plan = msg?.planPayload || msg?.plan || null;
      }

      // 提取 thought（plan_thought，参考 handlePlanThoughtMessage 的逻辑）
      if (messageType === 'plan_thought') {
        const thoughtText = msg?.planThoughtPayload?.thoughtText || msg?.content || '';
        thought = thoughtText;
      }

      // 提取 conclusion（result，参考 handleTaskData 中 conclusion 的处理）
      if (messageType === 'result' && !conclusion) {
        conclusion = {
          messageType: 'result',
          resultMap: {
            taskSummary: msg?.resultPayload?.resultText || msg?.content || '',
          },
          result: msg?.resultPayload?.resultText || msg?.content || '',
        };
      }
    });

    // 构建 planList（参考 handleTaskData 中 planList 的构建）
    const planList = plan ? HistoryMessageTransformer.planPayloadToPlanList(plan) : [];

    return {
      plan,
      thought,
      conclusion,
      planList,
    };
  }
}


