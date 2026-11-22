## 多agent系统的思考

为什么说要有多agent，多agent有上面优势，参考anthropic的文章 

[何时使用多智能体系统（何时不使用） |克洛德](https://claude.com/blog/building-multi-agent-systems-when-and-how-to-use-them)

满足以下三种情况用子agent的效益更高，或者说适合开发agent

```json
Context pollution（上下文污染）
Parallel execution（并行任务）
Specialization（工具/能力专精）
```

考虑使用[工具搜索工具](https://docs.anthropic.com/en/docs/agents-and-tools/tool-use/tool-search-tool)这使得Claude能够按需动态发现工具，而无需一开始加载所有定义。这可以[代币使用率可降低多达85%](https://www.anthropic.com/engineering/advanced-tool-use)同时提升工具选择的准确性。

# Multi-agent coordination patterns 多agent协调模式

[Multi-agent coordination patterns: Five approaches and when to use them | Claude](https://claude.com/blog/multi-agent-coordination-patterns)

