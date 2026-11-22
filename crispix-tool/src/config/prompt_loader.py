"""
Prompt 加载器 —— 启动时从 prompts/ 目录的 YAML 文件加载所有 Agent Prompt，运行时 O(1) 获取。

设计原则：
1. YAML 管理，代码加载 —— Prompt 不写死在 Python 字符串里
2. 单例模式 —— 启动时一次性加载全部 YAML
3. 不可变对象 —— AgentPrompt 是 frozen dataclass，防止运行时篡改
4. 校验友好 —— variables 字段列出模板中所有占位符

使用方式：
    from src.config.prompt_loader import prompts
    p = prompts.get("web_search")
    print(p.system)          # 系统提示词
    print(p.user_template)   # 用户消息模板
    print(p.variables)       # ['query', 'max_results']
"""

import yaml
from pathlib import Path
from dataclasses import dataclass, field

# Prompt YAML 文件所在目录
_PROMPT_DIR = Path(__file__).resolve().parent.parent / "prompts"


@dataclass(frozen=True)
class AgentPrompt:
    """
    单个 agent 的 Prompt 定义。

    frozen=True 确保 Prompt 在加载后不可修改，防止运行时意外篡改。
    """

    name: str
    """Prompt 唯一标识，如 'web_search' / 'image_search' / 'fetch'"""

    description: str
    """一句话说明，供调试和工具列表展示"""

    system: str
    """系统提示词（多行文本）"""

    user_template: str
    """用户消息模板，使用 {variable} 占位符"""

    variables: list[str] = field(default_factory=list)
    """模板中所有占位符的列表，用于校验 template.format() 参数"""


class PromptLoader:
    """
    Prompt 加载器 —— 单例模式。

    启动时遍历 src/prompts/*.yaml，加载全部 Prompt 到内存。
    运行时通过 get("web_search") 直接获取，O(1) 查询。
    """

    _instance = None

    def __new__(cls):
        if cls._instance is None:
            cls._instance = super().__new__(cls)
            cls._instance._prompts: dict[str, AgentPrompt] = {}
            cls._instance._load_all()
        return cls._instance

    def _load_all(self):
        """
        遍历 prompts/ 目录下所有 .yaml 文件，解析后存入 _prompts。

        每个 YAML 文件必须包含：name, description, system, user
        可选包含：variables
        """
        yaml_files = list(_PROMPT_DIR.glob("*.yaml"))
        for yaml_file in yaml_files:
            with open(yaml_file, "r", encoding="utf-8") as f:
                data = yaml.safe_load(f)

            prompt = AgentPrompt(
                name=data["name"],
                description=data["description"],
                system=data["system"],
                user_template=data["user"],
                variables=data.get("variables", []),
            )
            self._prompts[prompt.name] = prompt

    def get(self, name: str) -> AgentPrompt:
        """
        按名称获取 Prompt。

        参数：
        - name: Prompt 名称，如 'web_search'

        返回：
        - AgentPrompt 对象

        异常：
        - KeyError: 如果名称不存在
        """
        if name not in self._prompts:
            raise KeyError(
                f"Prompt '{name}' not found. Available: {list(self._prompts.keys())}"
            )
        return self._prompts[name]

    def list_all(self) -> dict[str, str]:
        """列出所有已加载的 Prompt（名称 + 描述），供调试/监控使用"""
        return {k: v.description for k, v in self._prompts.items()}


# 全局单例，模块导入时自动加载所有 YAML
prompts = PromptLoader()