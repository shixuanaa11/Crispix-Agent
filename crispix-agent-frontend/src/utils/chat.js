export const combineData = (
  eventData,
  currentChat
) => {
  switch (eventData.messageType) {
    case "plan": {
      handlePlanMessage(eventData, currentChat);
      break;
    }
    case "plan_thought": {
      handlePlanThoughtMessage(eventData, currentChat);
      break;
    }
    case "task": {
      handleTaskMessage(eventData, currentChat);
      break;
    }
    default:
      break;
  }
    console.log("combine处理完的currentChat",currentChat);
  return currentChat;
};

/**
 * 处理计划类型的消息
 * @param eventData 事件数据
 * @param currentChat 当前聊天对象
 */
function handlePlanMessage(
  eventData,
  currentChat
) {
  if (!eventData.taskId) {
    currentChat.multiAgent.plan = {
      taskId: eventData.taskId,
      ...eventData?.resultMap,
    };
  }
}

/**
 * 处理计划思考类型的消息
 * @param eventData 事件数据
 * @param currentChat 当前聊天对象
 */
function handlePlanThoughtMessage(
  eventData,
  currentChat
) {
  if (!currentChat.multiAgent.plan_thought) {
    currentChat.multiAgent.plan_thought = "";
  }
  if (eventData.resultMap.isFinal) {
    currentChat.multiAgent.plan_thought = eventData.resultMap.planThought;
  } else {
    currentChat.multiAgent.plan_thought += eventData.resultMap.planThought;
  }
}

/**
 * 处理任务类型的消息
 * @param eventData 事件数据
 * @param currentChat 当前聊天对象
 */
function handleTaskMessage(
  eventData,
  currentChat
) {
  if (!currentChat.multiAgent.tasks) {
    currentChat.multiAgent.tasks = [];
  }
  const taskIndex = findTaskIndex(currentChat.multiAgent.tasks, eventData.taskId);
  if (eventData.resultMap?.messageType) {
    handleTaskMessageByType(eventData, currentChat, taskIndex);
  }
}

/**
 * 查找工具在指定任务中的索引（按 messageId）
 */
function findToolIndex(tasks, taskIndex, messageId) {
  if (taskIndex === -1) return -1;

  return tasks[taskIndex]?.findIndex(
    (item) => item.messageId === messageId
  );
}

/**
 * 按 callId 查找工具状态卡片（tool_status 与产物事件关联键）
 */
function findToolByCallId(tasks, taskIndex, callId) {
  if (!callId || taskIndex < 0 || !tasks[taskIndex]) return -1;
  return tasks[taskIndex].findIndex(
    (item) => item.callId === callId || item.resultMap?.callId === callId
  );
}

/**
 * skill 产物：将 SSE 正文写入 resultMap.content，并补齐 skillName
 */
function enrichSkillPayload(payload, agentResp, productType) {
  const isSkill = (payload.toolType || productType) === "skill";
  if (!isSkill) return payload;
  const enriched = { ...payload, toolType: "skill" };
  const content = agentResp.toolResult?.toolResult;
  if (content && !enriched.content) {
    enriched.content = content;
  }
  const paramSkillName = agentResp.toolResult?.toolParam?.skill_name;
  if (paramSkillName && !enriched.skillName) {
    enriched.skillName = paramSkillName;
  }
  return enriched;
}

/**
 * 处理 tool_status 事件：按 callId 创建或更新状态卡片
 * 阶段一（success）：关闭 loading；阶段二（产物事件）：由 handleProductMessage 填充 payload
 */
function handleToolStatusMessage(eventData, currentChat, taskIndex) {
  const agentResp = eventData.resultMap || {};
  const statusEvt = agentResp.resultMap || {};
  const {
    callId,
    status,
    toolType,
    displayName,
    message,
    errorMessage,
    paramSummary,
  } = statusEvt;

  const tasks = currentChat.multiAgent.tasks;
  const toolIndex = findToolByCallId(tasks, taskIndex, callId);

  const buildPatch = () => ({
    taskId: eventData.taskId,
    messageId: eventData.messageId,
    messageType: "tool_status",
    callId,
    toolStatus: status,
    toolType,
    displayName,
    statusMessage: message,
    errorMessage,
    paramSummary,
    resultMap: {
      ...statusEvt,
      isFinal: status !== "running",
    },
  });

  if (taskIndex === -1) {
    tasks.push([buildPatch()]);
    return;
  }

  if (toolIndex === -1) {
    tasks[taskIndex].push(buildPatch());
    return;
  }

  const existing = tasks[taskIndex][toolIndex];
  const preservedProduct = {
    url: existing.resultMap?.url,
    name: existing.resultMap?.name,
    content: existing.resultMap?.content,
    skillName: existing.resultMap?.skillName,
    data: existing.resultMap?.data,
    picSize: existing.resultMap?.picSize,
  };
  const preservedMessageType =
    existing.messageType !== "tool_status" ? existing.messageType : undefined;
  const preservedToolResult = existing.toolResult;

  Object.assign(existing, buildPatch());

  if (preservedMessageType) {
    existing.messageType = preservedMessageType;
    existing.toolResult = preservedToolResult;
    existing.resultMap = {
      ...existing.resultMap,
      ...Object.fromEntries(
        Object.entries(preservedProduct).filter(([, v]) => v != null)
      ),
      isFinal: true,
    };
  }
}

/**
 * 处理工具产物事件：优先按 callId 合并到已有状态卡片，否则独立创建（历史回放兜底）
 */
function handleProductMessage(eventData, currentChat, taskIndex) {
  const agentResp = eventData.resultMap || {};
  const productType = agentResp.messageType;
  const callId = agentResp.toolResult?.callId;
  const rawPayload = agentResp.resultMap || {};
  const payload =
    productType === "skill" || rawPayload.toolType === "skill"
      ? enrichSkillPayload(rawPayload, agentResp, productType)
      : rawPayload;
  const tasks = currentChat.multiAgent.tasks;

  const isFailed = payload.status === "failed";
  const applyProduct = (item) => {
    Object.assign(item, {
      messageType: payload.toolType || productType,
      toolStatus: isFailed ? "failed" : "success",
      toolType: payload.toolType || productType || item.toolType,
      displayName:
        productType === "skill" ? "Skill 调用" : payload.displayName || item.displayName,
      errorMessage: isFailed
        ? payload.errorMessage || agentResp.toolResult?.toolResult
        : item.errorMessage,
      toolResult: agentResp.toolResult,
      callId: callId || item.callId,
      resultMap: {
        ...(item.resultMap || {}),
        ...payload,
        isFinal: agentResp.isFinal !== false,
      },
    });
  };

  if (callId) {
    const statusIndex = findToolByCallId(tasks, taskIndex, callId);
    if (statusIndex !== -1) {
      applyProduct(tasks[taskIndex][statusIndex]);
      return;
    }
  }

  const newItem = {
    taskId: eventData.taskId,
    messageId: eventData.messageId,
    messageType: payload.toolType || productType,
    toolStatus: isFailed ? "failed" : "success",
    toolType: payload.toolType || productType,
    displayName: productType === "skill" ? "Skill 调用" : payload.displayName,
    errorMessage: isFailed
      ? payload.errorMessage || agentResp.toolResult?.toolResult
      : undefined,
    toolResult: agentResp.toolResult,
    callId,
    resultMap: {
      ...payload,
      isFinal: agentResp.isFinal !== false,
    },
  };

  if (taskIndex === -1) {
    tasks.push([newItem]);
  } else {
    tasks[taskIndex].push(newItem);
  }
}

/**
 * 根据消息类型处理任务消息
 */
function handleTaskMessageByType(
  eventData,
  currentChat,
  taskIndex
) {
  const messageType = eventData.resultMap.messageType;
  const toolIndex = findToolIndex(
    currentChat.multiAgent.tasks,
    taskIndex,
    eventData.messageId
  );

  switch (messageType) {
    case "tool_status":
      handleToolStatusMessage(eventData, currentChat, taskIndex);
      break;
    case "tool_thought":
      handleToolThoughtMessage(eventData, currentChat, taskIndex, toolIndex);
      break;
    case "image":
    case "image_ocr":
    case "skill":
    case "file":
    case "prompt_opt_tool":
    case "ask_user_question":
    case "tool_result":
      handleProductMessage(eventData, currentChat, taskIndex);
      break;
    default:
      handleNonStreamingMessage(eventData, currentChat, taskIndex);
      break;
  }
}

/**
 * 查找任务在任务数组中的索引
 * @param tasks 任务数组
 * @param taskId 任务ID
 * @returns 任务索引，如果未找到则返回-1
 */
function findTaskIndex(tasks, taskId) {
  return tasks.findIndex(
    (item) => item[0]?.taskId === taskId
  );
}

/**
 * 处理工具思考消息
 * @param eventData 事件数据
 * @param currentChat 当前聊天项
 * @param taskIndex 任务索引
 * @param toolIndex 工具索引
 */
function handleToolThoughtMessage(
  eventData,
  currentChat,
  taskIndex,
  toolIndex
) {
  const { tasks } = currentChat.multiAgent;
  const { taskId, resultMap } = eventData;
  const { toolThought, isFinal } = resultMap;

  if (taskIndex === -1) {
    tasks.push([createNewTask(taskId, resultMap)]);
    return;
  }

  if (toolIndex === -1) {
    tasks[taskIndex].push(createNewTask(taskId, resultMap));
    return;
  }

  updateToolThought(tasks[taskIndex][toolIndex], toolThought || '', isFinal);
}

/**
 * 创建新任务对象
 * @param taskId 任务ID
 * @param resultMap 结果映射
 * @returns 新任务对象
 */
function createNewTask(taskId, resultMap){
  return {
    taskId,
    ...resultMap,
  };
}

/**
 * 更新工具思考内容
 * @param tool 工具对象
 * @param newThought 新的思考内容
 * @param isFinal 是否为最终结果
 */
function updateToolThought(tool, newThought, isFinal) {
  if (isFinal) {
    tool.toolThought = newThought;
  } else {
    tool.toolThought = (tool.toolThought || '') + newThought;
  }
}

/**
 * 处理内容消息
 * @param eventData 事件数据
 * @param currentChat 当前聊天
 * @param taskIndex 任务索引
 * @param toolIndex 工具索引
 */
function handleContentMessage(
  eventData,
  currentChat,
  taskIndex,
  toolIndex
) {
  if (taskIndex !== -1) {
    // 更新
    if (toolIndex !== -1) {
      // 已完成
      if (eventData.resultMap.resultMap.isFinal) {
        currentChat.multiAgent.tasks[taskIndex][toolIndex].resultMap =
                    {
                      ...eventData.resultMap.resultMap,
                      codeOutput: eventData.resultMap.resultMap.data,
                    };
      } else {
        // 进行中
        currentChat.multiAgent.tasks[taskIndex][
          toolIndex
        ].resultMap.isFinal = false;

        currentChat.multiAgent.tasks[taskIndex][
          toolIndex
        ].resultMap.codeOutput +=
                    eventData.resultMap.resultMap?.data || "";
      }
    } else {
      eventData.resultMap.resultMap = initializeResultMap(eventData.resultMap.resultMap);

      // 添加tool
      currentChat.multiAgent.tasks[taskIndex].push({
        taskId: eventData.taskId,
        ...eventData.resultMap,
      });
    }
  } else {

    eventData.resultMap.resultMap = initializeResultMap(eventData.resultMap.resultMap);

    // 添加任务及tool
    currentChat.multiAgent.tasks.push([
      {
        taskId: eventData.taskId,
        ...eventData.resultMap,
      },
    ]);
  }
}

/**
 * 初始化结果映射
 * @param originalResultMap 原始结果映射
 * @returns 初始化后的结果映射
 */
export function initializeResultMap(originalResultMap) {
  return {
    ...originalResultMap,
    codeOutput: originalResultMap.codeOutput || originalResultMap.data || '',
    fileInfo: originalResultMap.fileInfo || [],
  };
}

/**
 * 处理现有任务
 * @param currentChat 当前聊天
 * @param taskIndex 任务索引
 * @param toolIndex 工具索引
 * @param eventData 事件数据
 * @param resultMap 结果映射
 */
export function handleExistingTask(
  currentChat,
  taskIndex,
  toolIndex,
  eventData,
  resultMap
) {
  if (toolIndex !== -1) {
    updateExistingTool(currentChat, taskIndex, toolIndex, resultMap);
  } else {
    addNewTool(currentChat, taskIndex, eventData, resultMap);
  }
}

/**
 * 更新现有工具
 * @param currentChat 当前聊天
 * @param taskIndex 任务索引
 * @param toolIndex 工具索引
 * @param resultMap 结果映射
 */
function updateExistingTool(
  currentChat,
  taskIndex,
  toolIndex,
  resultMap
) {
  const tool = currentChat.multiAgent.tasks[taskIndex][toolIndex];
  if (resultMap.isFinal) {
    tool.resultMap = {
      ...resultMap,
      codeOutput: resultMap.data
    };
  } else {
    tool.resultMap.isFinal = false;
    tool.resultMap.codeOutput += resultMap.data || '';
  }
}

/**
 * 添加新工具
 * @param currentChat 当前聊天
 * @param taskIndex 任务索引
 * @param eventData 事件数据
 * @param resultMap 结果映射
 */
function addNewTool(
  currentCha,
  taskIndex,
  eventData,
  resultMap
) {
  currentChat.multiAgent.tasks[taskIndex].push({
    taskId: eventData.taskId,
    resultMap: resultMap,
  });
}

/**
 * 处理新任务
 * @param currentChat 当前聊天
 * @param eventData 事件数据
 * @param resultMap 结果映射
 */
export function handleNewTask(
  currentChat,
  eventData,
  resultMap
) {
  currentChat.multiAgent.tasks.push([
    {
      taskId: eventData.taskId,
      resultMap: resultMap,
    } ,
  ]);
}

/**
 * 处理深度搜索消息
 * @param eventData 事件数据
 * @param currentChat 当前聊天
 * @param taskIndex 任务索引
 * @param toolIndex 工具索引
 */
function handleDeepSearchMessage(
  eventData,
  currentChat,
  taskIndex,
  toolIndex
) {
  const resultMap = eventData.resultMap.resultMap;

  if (taskIndex !== -1) {
    if (toolIndex !== -1) {
      updateExistingTaskTool(currentChat, taskIndex, toolIndex, resultMap);
    } else {
      addNewToolToExistingTask(currentChat, taskIndex, eventData);
    }
  } else {
    addNewTask(currentChat, eventData);
  }
}

/**
 * 更新现有任务和工具的结果
 */
function updateExistingTaskTool(
  currentChat,
  taskIndex,
  toolIndex,
  resultMap
) {
  const targetTool = currentChat.multiAgent.tasks[taskIndex][toolIndex];
  targetTool.resultMap.isFinal = resultMap?.isFinal;
  targetTool.resultMap.messageType = resultMap?.messageType;
  updateSearchResult(targetTool.resultMap, resultMap?.searchResult);
  targetTool.resultMap.answer += resultMap?.answer || "";
}

/**
 * 添加新工具到现有任务
 */
function addNewToolToExistingTask(
  currentChat,
  taskIndex,  
  eventData
) {
  const resultMap = eventData.resultMap.resultMap;

  resultMap.answer = resultMap?.answer || "";
  ensureSearchResult(resultMap);

  currentChat.multiAgent.tasks[taskIndex].push({
    taskId: eventData.taskId,
    ...eventData.resultMap,
  });
}

/**
 * 添加新任务
 */
function addNewTask(currentChat, eventData) {
  const resultMap = eventData.resultMap.resultMap;

  resultMap.answer = resultMap?.answer || "";
  ensureSearchResult(resultMap);

  currentChat.multiAgent.tasks.push([
    {
      taskId: eventData.taskId,
      ...eventData.resultMap,
    },
  ]);
}

/**
 * 更新搜索结果
 */
function updateSearchResult(target, source) {
  if (source?.query?.length) {
    target.searchResult.query = source.query;
  }
  if (source?.docs?.length) {
    target.searchResult.docs = source.docs;
  }
}

/**
 * 确保搜索结果存在
 */
function ensureSearchResult(resultMap) {
  if (resultMap.searchResult) {
    resultMap.searchResult.query = resultMap.searchResult?.query || [];
    resultMap.searchResult.docs = resultMap.searchResult?.docs || [];
  } else {
    resultMap.searchResult = {
      query: [],
      docs: []
    };
  }
}

function handleNonStreamingMessage(
  eventData,
  currentChat,
  taskIndex,
) {
  if (taskIndex !== -1) {
    currentChat.multiAgent.tasks[taskIndex].push({
      taskId: eventData.taskId,
      ...eventData.resultMap,
    });
  } else {
    currentChat.multiAgent.tasks.push([
      {
        taskId: eventData.taskId,
        ...eventData.resultMap,
      },
    ]);
  }

}

/**
 * 处理多智能体任务数据，整合聊天、计划和任务信息
 * @param currentChat 当前聊天对象
 * @param deepThink 深度思考
 * @param multiAgent 多智能体数据
 * @returns 处理后的数据对象
 */
export const handleTaskData = (
  currentChat,
  deepThink,
  multiAgent
) => {
  const {
    plan: fullPlan,
    tasks: fullTasks,
    plan_thought: planThought,
  } = multiAgent ?? {};

  const TOOL_TYPES = [
    "tool_result",
    "knowledge",
    "result",
    "task_summary",
    "image",
    "report"
  ];
  console.log("计划思考",planThought);
  
  currentChat.thought = planThought || "";

  let conclusion;
  let plan = fullPlan;
  const taskList = [];

  const validTasks = fullTasks?.filter(
    (item) => item && item?.length > 0
  ) ?? [];

  // todo : 
  const chatList = !deepThink
    ? [
      [
        {
          hidden: false,
          children: [],
        },
      ],
    ]
    : Array.from({ length: validTasks?.length || 0 }, () => []);

  validTasks?.forEach((taskGroup, groupIndex) => {
    taskGroup?.forEach((task, taskIndex) => {
      const time = task.messageTime;
      const id = time?.concat(String(taskIndex));

      let processedInfo = [
        {
          ...task,
          id,
        },
      ];

      if (task.messageType === "task") {
        chatList[groupIndex].push({
          ...task,
          task: task.task,
          hidden: false,
          children: [],
        });
      } else if (task?.messageType !== "result") {
        chatList[groupIndex]?.at(-1)?.children.push(...processedInfo);
      }

      if (TOOL_TYPES.includes(task?.messageType)) {
        taskList.push(...processedInfo);
      }

      if (task?.messageType === "plan") {
        plan = task.plan;
      }

      if (task?.messageType === "result") {
        conclusion = task;
      }
    });
  });

  currentChat.tasks = chatList;
  currentChat.plan = plan;
  currentChat.conclusion = conclusion;
  currentChat.planList = plan?.stages?.reduce(
    (result, stage, index) => {
      const group = result.find((item) => item.name === stage);
      if (group) {
        group.list.push(plan?.steps[index] || "");
      } else {
        result.push({
          name: stage,
          list: [plan?.steps[index] || ""],
        });
      }
      return result;
    },
    []
  );

  return {
    currentChat,
    plan,
    taskList,
    chatList,
  };
};

/**
 * 处理深度搜索任务的辅助函数
 * @param task 深度搜索任务
 * @param baseId 基础ID
 * @returns 处理后的任务信息数组
 */
function processDeepSearchTask(task, baseId) {
  const showTypes = ['extend', 'search'];
  if (task.resultMap.messageType === "report") {
    return [
      {
        ...task,
        id: baseId,
      },
    ];
  }

  if (showTypes.includes(task.resultMap.messageType)) {
    return task.resultMap.searchResult.query.map((query, index) => {
      const clonedTask = structuredClone({
        ...task,
        id: baseId.concat(String(index)),
      });

      const searchResult = {
        query: query,
        docs: task.resultMap.searchResult?.docs?.[index] ?? [],
      };

      clonedTask.resultMap.searchResult = searchResult;
      return clonedTask;
    });
  }

  return [
    {
      ...task,
      id: baseId,
    },
  ];
}

/**
 * 构建任务动作信息
 * @param task 任务对象
 * @returns 包含action、tool和name的动作信息对象
 */
export const buildAction = (task) => {
  // 定义消息类型常量
  const MESSAGE_TYPES = {
    TOOL_RESULT: "tool_result",
    PLAN_THOUGHT: "plan_thought",
    PLAN: "plan",
    KNOWLEDGE: "knowledge",
    REPORT: "report",
    IMAGE: "image",
    IMAGE_OCR: "image_ocr",
  };

  const TOOL_NAMES = {
    WEB_SEARCH: "web_search",
    INTERNAL_SEARCH: "internal_search",
    CODE_INTERPRETER: "code_interpreter",
    IMAGE: "image",
  };

  switch (task.messageType) {
    case "tool_status":
      return {
        action:
          task.toolStatus === "running"
            ? "执行中"
            : task.toolStatus === "failed"
              ? "执行失败"
              : "已完成",
        tool: task.toolType || task.resultMap?.toolType || "",
        name: task.displayName || task.resultMap?.displayName || "",
      };

    case MESSAGE_TYPES.TOOL_RESULT:
      return handleToolResult(task);

    case MESSAGE_TYPES.PLAN_THOUGHT:
      return {
        action: "正在思考下一步计划",
        tool: "",
        name: ""
      };

    case MESSAGE_TYPES.PLAN:
      return {
        action: "更新任务列表",
        tool: "",
        name: ""
      };

    case MESSAGE_TYPES.KNOWLEDGE:
      return {
        action: "正在调用知识库",
        tool: "文件编辑器",
        name: "查询知识库"
      };


    case MESSAGE_TYPES.REPORT:
      return {
        action: "正在生成报告",
        tool: "报告生成器",
        name: ""
      };
    case MESSAGE_TYPES.IMAGE:
      return {
        action: "正在生成图片",
        tool: "图片生成",
        name: task?.resultMap?.commend || ""
      };
    case MESSAGE_TYPES.IMAGE_OCR:
      return {
        action: "正在识别图片",
        tool: "图片识别",
        name: task?.resultMap?.commend || ""
      };


    default:
      return {
        action: "正在处理",
        tool: "",
        name: ""
      };
  }

  function handleToolResult(task) {
    const toolName = task?.toolResult?.toolName;

    switch (toolName) {
      case TOOL_NAMES.WEB_SEARCH:
      case TOOL_NAMES.INTERNAL_SEARCH:
        return {
          action: "正在搜索",
          tool: "网络查询",
          name: task?.toolResult?.toolParam?.query || ""
        };

      case TOOL_NAMES.CODE_INTERPRETER:
        return {
          action: "正在执行代码",
          tool: "编辑器",
          name: "执行代码"
        };

      default:
        return {
          action: "正在调用工具",
          tool: toolName || "",
          name: toolName || ""
        };
    }
  }
};

const IconType = {
  PLAN: 'plan',
  PLAN_THOUGHT: 'plan_thought',
  TOOL_RESULT: 'tool_result',
  IMAGE: 'image',
}

const ICON_MAP = {
  [IconType.PLANs]: 'icon-renwu',
  [IconType.PLAN_THOUGHT]: 'icon-juli',
  [IconType.TOOL_RESULT]: 'icon-tiaoshi',
  [IconType.IMAGE]: 'icon-tupian',
};

/**
 * 默认图标
 */
const DEFAULT_ICON = 'icon-tiaoshi';

/**
 * 根据指定的类型获取对应的图标名称
 * @param type - 图标类型，可以是 IconType 枚举中的值或其他字符串
 * @returns 对应的图标名称，如果类型不存在则返回默认图标
 */
export const getIcon = (type) => {
  if (type in ICON_MAP) {
    return ICON_MAP;
  }
  return DEFAULT_ICON;
};

export const buildAttachment = (fileList) => {
  const result = fileList?.map((item) => {
    const { domainUrl, fileName, fileSize } = item;
    const extension = fileName?.split(".").pop();
    return {
      name: fileName,
      url: domainUrl,
      type: extension,
      size: fileSize,
    };
  });
  return result;
};