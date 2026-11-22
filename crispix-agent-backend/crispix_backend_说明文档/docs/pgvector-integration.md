# pg + pgvector 长期记忆检索层接入方案

> 状态：**规划落地中** · 目标：为长期记忆 core 增加 **pgvector** 检索后端，与现有
> `sqlite`（本地 FTS）/ `vikingdb`（火山）并列，作为
> **单库免双写** 的本地/自托管向量检索方案。

---

## 一、已完成：本地环境安装

1. **Docker Desktop 已启动**（引擎就绪）。
2. **已用官方镜像拉起 pgvector 容器**：

| 项 | 值 |
|---|---|
| 镜像 | `pgvector/pgvector:pg16` |
| 容器名 | `pgvector-memory` |
| **端口** | **主机 `5433` → 容器 `5432`**（⚠️ 5432 已被 langfuse 占用，故用 5433） |
| 用户名 | `postgres` |
| 密码 | `pgvector123` |
| 数据库 | `memory_core` |

3. **`vector` 扩展已启用**，版本 **0.8.6**（`SELECT extversion ... extname='vector'` 已确认）。

连接串（JDBC）：

```
jdbc:postgresql://localhost:5433/memory_core
user=postgres  password=pgvector123
```

### 冒烟测试（已完成，含 HNSW 索引命名）

PostgreSQL 的 `CREATE INDEX` 在**省略索引名时不能用 `IF NOT EXISTS`**（判断存在性需要名字）。
正确写法是显式给索引命名。PowerShell 不支持 heredoc `<<EOF`，需用 `psql -c "多语句"`
或把 SQL 写成 `.sql` 文件再 `-f` 传入。

```sql
CREATE TABLE IF NOT EXISTS smoke_dense(id bigserial PRIMARY KEY, content text, embedding vector(3));
CREATE INDEX IF NOT EXISTS smoke_dense_emb_hnsw ON smoke_dense USING hnsw (embedding vector_cosine_ops);
INSERT INTO smoke_dense(content, embedding) VALUES ('a','[0.1,0.2,0.3]'), ('b','[0.9,0.8,0.7]');
SELECT content, embedding <-> '[0.1,0.2,0.3]' AS cos_dist FROM smoke_dense ORDER BY embedding <-> '[0.1,0.2,0.3]' LIMIT 2;

CREATE TABLE IF NOT EXISTS smoke_sparse(id bigserial PRIMARY KEY, content text, embedding sparsevec(3));
INSERT INTO smoke_sparse(content, embedding) VALUES ('c','{1:1,2:2,3:3}/3'), ('d','{1:9}/3');
SELECT content, embedding <-> '{1:1,2:2,3:3}/3' AS sp_dist FROM smoke_sparse ORDER BY embedding <-> '{1:1,2:2,3:3}/3' LIMIT 2;
```

---

## 二、核心架构决策：免双写

**双写根源**：vikingdb 是**独立向量服务**，数据体只能放本地 JSONL、向量只能放云端，
被迫双写。

**pgvector 与 sqlite 同构，单库免双写**：

- `PgVectorMemoryStore` **同时实现** `MemoryRecordStore`（数据体 L0/L1 表 + 增删改查）+
  `MemoryVectorStore`（检索），像 `SqliteMemoryStore` 一样「一库两用」。
- 数据体标量列（content/type/priority）+ 向量列（dense `vector` + sparse `sparsevec`）
  **在同一张表、同一次 INSERT**。
- `L1Deduper.syncIndex` 对 pgvector 也 `return`（复用 sqlite 的免双写逻辑，不额外
  `memoryVectorStore.upsert`）。
- JSONL 保留 L0/L1 双写真源（对齐腾讯：DB 为检索引擎，JSONL 可 grep/备份/重建）。

### 能力承接核对（都 ✅）

**数据体层 15 个方法**（upsertL0/searchL0/countL0/countL0BySessionAndRole/listL0After/
listRecentL0/findL0BySourceIds/insertL1/updateL1/deleteL1/mergeL1/listByType/countL1）
→ 全部 SQL 承接。

**检索层 5 个方法**（upsert/search混合/searchKeyword/deleteByWorkspace/closeWorkspace）
→ `vector`+HNSW 语义、`sparsevec` 关键词、`<->`/`<#>` 距离、`workspace_id` 过滤。

**唯一新增复杂度**：`updateL1`/`mergeL1` 需同步更新向量列（sqlite 是重建 FTS）。

---

## 三、Java 生态适配（已核实）

- 官方库 **`com.pgvector:pgvector:0.1.6`**（支持 JDBC/Spring JDBC，含 `PGvector`/
  `PGsparsevec` 类型 + `PGvector.registerTypes(conn)`）。0.1.5 起支持 `sparsevec`。
- 另加 `org.postgresql:postgresql` 驱动。
- `SparseVector(Map<String,Float>)` → `PGsparsevec` 需转换：词项
  stable hash → int 下标，映射到 `Map<Integer,Float>`。
- 适配度 9/10；`SqliteMemoryStore` 纯 JDBC 骨架可几乎原样迁移。

### pgvector-java 关键 API

```java
PGvector.registerTypes(conn);                                  // 注册自定义类型
PGvector vec = new PGvector(float[]);                          // dense
PGsparsevec sparse = new PGsparsevec(Map<Integer,Float>, dim); // sparse（Map 非零元 + 总维度）
ps.setObject(1, vec);                                          // 写入
rs.getObject("embedding", PGvector.class);                     // 读出
```

---

## 四、表结构（设计）

同一张表同时承载数据体 + 向量（单库免双写）：

```sql
CREATE TABLE IF NOT EXISTS l0_conversations (
    record_id      TEXT PRIMARY KEY,
    workspace_id   TEXT NOT NULL,
    session_key    TEXT NOT NULL,
    role           TEXT NOT NULL,
    message_text   TEXT NOT NULL,
    conversation_id TEXT,
    recorded_at    BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS l1_records (
    record_id         TEXT PRIMARY KEY,
    workspace_id      TEXT NOT NULL,
    content           TEXT NOT NULL,
    type              TEXT NOT NULL,
    priority          INTEGER DEFAULT 0,
    scene_name        TEXT,
    conversation_id   TEXT,
    source_message_ids TEXT,
    timestamps        TEXT,
    created_at        BIGINT NOT NULL,
    updated_at        BIGINT NOT NULL,
    embedding         vector(1024),          -- dense，写入时由 EmbeddingClient 填充
    sparse            sparsevec               -- sparse，写入时由 SparseBM25Encoder 填充
);

CREATE INDEX IF NOT EXISTS idx_l1_workspace ON l1_records (workspace_id);
CREATE INDEX IF NOT EXISTS idx_l1_hnsw ON l1_records USING hnsw (embedding vector_cosine_ops);

-- L0 检索（对齐 sqlite FTS5 trigram）
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE INDEX IF NOT EXISTS idx_l0_workspace ON l0_conversations (workspace_id);
CREATE INDEX IF NOT EXISTS idx_l0_message_trgm ON l0_conversations USING gin (message_text gin_trgm_ops);
```

> 维度 `1024` 对齐 `embedding.dimension`。若配置变化需重建索引。

### L0 检索策略

| 路径 | 条件 | SQL 策略 |
|---|---|---|
| 主路 | 查询 token 长度 ≥ 3 | `ILIKE` + `similarity(message_text, ?)` 排序（GIN trigram 索引加速） |
| 兜底 | 短词（< 3 字符）或主路未凑满 topN | 纯 `ILIKE %token%`，按 `recorded_at DESC` |

与 sqlite 侧 `FTS5 trigram + LIKE` 同构；`pg_trgm` 扩展不可用时自动降级为 ILIKE 全表扫。

---

## 五、待办清单（落地步骤）

1. **pom.xml** 加两个依赖：
   - `org.postgresql:postgresql`（版本由 Spring Boot BOM 管理）
   - `com.pgvector:pgvector:0.1.6`
2. **新建 `PgVectorMemoryStore`**（`store/vector/` 包）：复制 `SqliteMemoryStore` 骨架，
   同时实现 `MemoryRecordStore` + `MemoryVectorStore`，单库免双写。表结构见 §四。
3. **`vectorStore` 枚举** 加 `PGVECTOR("pgvector")`。
4. **`VectorStoreDispatcher` + `MemoryRecordStoreDispatcher`** 各加 pgvector 分支。
5. **`L1Deduper.syncIndex` / `CoreMemoryPipeline`** 对 pgvector 走 sqlite 的 `return` 免双写逻辑。
6. **`application.yml`** 加 pgvector 配置段（url/user/password/collection 表名），
   `provider` 注释加 pgvector。
7. 编译 + 单元测试 + 本地连容器验证。

---

## 六、关键文件与决策参考

| 文件 | 作用 |
|---|---|
| `store/vector/SqliteMemoryStore.java` | 参考骨架（一库两用范式） |
| `store/MemoryRecordStore.java` | 数据体接口（15 方法） |
| `store/vector/MemoryVectorStore.java` | 检索接口（5 方法） |
| `L1Deduper.syncIndex` | 双写判定点（对 sqlite `return`） |
| `CoreMemoryPipeline#captureInterruptSummary` | 断点记忆（`if (!"sqlite")` 才 upsert） |
| `manager/vector/VikingDbManager` | sparse 词项 hash 思路参考 |

- 连接池：项目已有 `HikariCP`，可复用。
- 隔离键：`workspaceId`（userId 主，匿名回退 sessionId），单库 + `workspace_id` 行级过滤。