# 可视化 AI 大模型应用编排平台的设计与实现规格说明书

**文档版本**：V1.0
**编写日期**：2026-07-14
**文档状态**：初稿

---

## 目录

1. 引言
2. 功能需求
3. 外部接口需求
4. 非功能需求
5. 用户故事
6. 附录

---

## 1. 引言

### 1.1 编写目的

本文档为《可视化 AI 大模型应用编排平台》的软件需求规格说明书（SRS），用于：

- **明确项目范围与边界**：定义系统"做什么"与"不做什么"，避免开发过程中的需求蔓延。
- **统一各方认知**：作为需求方、开发人员、答辩评委之间的共同参考依据。
- **指导后续设计与开发**：为概要设计、详细设计、数据库设计、接口设计、测试用例编写提供依据。
- **作为验收依据**：项目交付时对照本文档验证功能是否达成。

**预期读者**：项目开发者本人、指导教师、答辩评委、代码评审者。

### 1.2 项目背景

**项目名称**：可视化 AI 大模型应用编排平台（Visual AI Application Orchestration Platform）

**项目定位**：一款面向开发者与业务人员的**低代码可视化 AI 应用搭建平台**，用户通过拖拽节点、连线编排的方式，快速搭建具备"读私有资料"（RAG）与"调业务接口"（Function Calling / Tool Use）两大核心能力的 AI 应用，并将其发布为 API 或可嵌入的对话窗口，供业务系统集成使用。

**行业现状**：以 Dify、LangFlow、Coze、n8n 为代表的低代码 AI 编排平台已成为 AI 工程化落地的重要形态。目前主流开源方案多基于 Python 技术栈实现，本项目意在探索基于 **Java 21 + SpringBoot 3 + Vue 3 + AntV X6** 全栈技术栈的实现路径，为 Java 生态下的中小团队与个人开发者提供本地化替代方案。

**项目性质**：本科毕业设计。以"核心链路可用、演示效果良好、技术选型有亮点、文档翔实完整"为主要目标，非商业生产系统。

**技术栈约束**：

- 前端：Vue 3 + Pinia + Vue Router + AntV X6 + Element Plus + Vite
- 后端：Java 21 + SpringBoot 3 + MyBatis + MySQL + Redis + PostgreSQL(pgvector)
- AI 中间件：LangChain4j（主）/ Spring AI
- 大模型：云端 API（DeepSeek / 通义千问 / OpenAI 兼容协议）

### 1.3 术语定义

| 术语 / 缩写 | 全称 / 含义 |
|---|---|
| **LLM** | Large Language Model，大语言模型，如 GPT、DeepSeek、通义千问 |
| **RAG** | Retrieval-Augmented Generation，检索增强生成 —— 让 LLM 基于检索到的私有资料回答问题 |
| **画布（Canvas）** | 用户在前端拖拽节点、连线的图形化编辑区 |
| **节点（Node）** | 画布上的最小执行单元，代表一个原子操作（如调用 LLM、检索知识库、发 HTTP 请求） |
| **边（Edge）** | 连接两个节点的连线，代表执行顺序或数据流动 |
| **画布 JSON** | 画布数据的序列化格式（nodes + edges + viewport），持久化到数据库 |
| **工作流 / Workflow** | 由节点与边构成的有向图，代表一个完整的 AI 应用执行流程 |
| **应用（App）** | 用户搭建的一个完整可发布的 AI 产品，一个应用对应一份画布 JSON |
| **流程引擎（Orchestration Engine）** | 后端解析画布 JSON 并按拓扑顺序执行的核心组件 |
| **执行上下文（Context）** | 一次执行过程中贯穿所有节点的变量存储空间 |
| **Trace / Span** | 可观测领域的术语。Trace 表示一次完整执行，Span 表示其中的一个节点执行 |
| **Function Calling / Tool Use** | LLM 主动调用外部函数（工具）的能力 |
| **Agent** | 具备自主决策能力的 AI 智能体，能循环调用工具直到完成目标 |
| **Embedding** | 将文本转换为高维向量的过程，用于语义相似度检索 |
| **Chunk** | 文档切片后的一个文本片段 |
| **pgvector** | PostgreSQL 的向量索引扩展 |
| **SSE** | Server-Sent Events，服务端单向推送协议，用于实现流式输出 |
| **JWT** | JSON Web Token，无状态令牌鉴权协议 |
| **DAG** | Directed Acyclic Graph，有向无环图 |

---

## 2. 功能需求

系统共包含 **9 个一级功能模块**，以下按模块逐一描述"输入 → 处理 → 输出"。

### 2.1 画布编辑器模块

**功能定位**：提供图形化拖拽编排界面，让用户以"画流程图"的方式搭建 AI 应用。

#### 2.1.1 节点面板管理

- **输入**：无（页面加载时触发）
- **处理**：
  1. 前端向后端请求可用节点列表
  2. 按类别分组（基础 / AI / 逻辑 / 工具）展示于画布左侧
  3. 支持按名称搜索节点
- **输出**：分类展示的可拖拽节点列表

#### 2.1.2 节点拖拽与连线

- **输入**：用户鼠标操作（拖拽 / 点击 / 连线 / 移动 / 删除）
- **处理**：
  1. 从左侧面板拖拽节点到画布，生成节点实例（初始化默认配置）
  2. 从节点输出端口拖到另一节点输入端口，生成连线；连线时校验端口数据类型兼容性
  3. 支持节点框选、批量移动、批量删除
  4. 支持画布缩放、平移、迷你地图导航
  5. 支持撤销（Ctrl+Z）与重做（Ctrl+Y）
- **输出**：实时更新的画布视图与内部画布 JSON 数据结构

#### 2.1.3 节点参数配置

- **输入**：用户点击节点后在右侧属性面板填写的表单数据
- **处理**：
  1. 根据节点类型元数据（configSchema）动态渲染表单
  2. 支持文本框、下拉框、Prompt 编辑器、变量选择器等控件
  3. 变量选择器提供 `{{node_id.output_key}}` 语法插入上游节点输出
  4. 参数变更实时同步到画布 JSON
- **输出**：更新后的节点配置数据

#### 2.1.4 画布保存与加载

- **输入**：用户点击保存按钮 / 打开已有应用
- **处理**：
  1. 保存：将画布 JSON（nodes + edges + viewport）POST 到后端持久化
  2. 加载：从后端拉取画布 JSON，渲染到画布
- **输出**：保存成功提示 / 完整还原的画布视图

#### 2.1.5 试运行调试

- **输入**：用户点击"试运行"按钮，弹窗填写测试输入
- **处理**：
  1. 校验画布合法性（无孤立节点、必填参数完整）
  2. 提交至后端 `/debug/run` 接口
  3. 通过 SSE 实时接收执行事件
  4. 高亮当前正在执行的节点，展示每个节点的输入/输出/耗时
- **输出**：完整的执行结果与节点级调试信息

---

### 2.2 节点体系模块

**功能定位**：定义系统内置的各类节点，规定其行为契约。

#### 2.2.1 内置节点清单

| 节点类型 | 分类 | 功能 |
|---|---|---|
| Start | 基础 | 收集用户输入变量，作为流程入口 |
| End | 基础 | 输出最终结果，作为流程出口 |
| LLM | AI | 调用大模型生成回答，支持系统提示词 / 用户提示词 / 温度 / 最大 token / 流式 |
| 知识检索 | AI | 从指定知识库检索 TopK 相关片段 |
| 问题分类 | AI | 用 LLM 判断用户输入属于哪个预设类别 |
| IF/ELSE | 逻辑 | 按条件走不同分支 |
| 变量聚合 | 逻辑 | 将多个分支的输出合并为一个变量 |
| 迭代 | 逻辑 | 对数组执行循环处理 |
| HTTP 请求 | 扩展 | 发起外部 HTTP 调用 |
| 参数提取 | 扩展 | 用 LLM 从自然语言中抽取结构化字段 |
| 代码 | 扩展 | 执行 Aviator 表达式做数据加工 |
| Agent（加分） | AI | 自主决策工具调用循环 |
| 人工确认（加分） | 逻辑 | 危险操作前暂停等待人工审批 |

#### 2.2.2 节点执行契约

- **输入**：`NodeContext ctx`（包含全局变量、上游输出、系统信息）
- **处理**：各节点实现 `Node.execute(ctx)` 接口，完成其特定逻辑
- **输出**：`NodeOutput { outputs: Map<String, Object>, nextBranch: String, error: String }`

#### 2.2.3 节点元数据

- **输入**：无（系统启动时扫描）
- **处理**：扫描 `@NodeType` 注解，读取节点的 `displayName / category / inputs[] / outputs[] / configSchema`
- **输出**：注册到 `NodeFactory`，同时暴露给前端节点面板

---

### 2.3 流程编排引擎模块

**功能定位**：后端核心，负责真正执行画布定义的流程。

#### 2.3.1 画布解析与合法性校验

- **输入**：画布 JSON、执行入参、执行上下文标识（trace_id）
- **处理**：
  1. 解析 JSON 为内存 DAG
  2. 校验：无环、Start/End 唯一、所有必填参数已填、连线端口类型兼容
- **输出**：可执行的 DAG 对象 / 校验失败错误列表

#### 2.3.2 节点调度执行

- **输入**：DAG 对象、执行上下文
- **处理**：
  1. 从 Start 节点开始，按拓扑顺序执行
  2. 每个节点执行前，先解析其配置中的 `{{}}` 变量引用
  3. 调用节点 `execute()` 方法，接收输出写入上下文
  4. 分支节点（IF/ELSE）根据 `nextBranch` 选择下游路径，其他路径跳过
  5. 迭代节点为数组每项启动子上下文
- **输出**：完整执行链路 + 最终结果

#### 2.3.3 流式输出

- **输入**：LLM 节点的 token 流
- **处理**：通过 `Flux<ServerSentEvent>` 或 `SseEmitter` 向前端推送事件（`workflow_started / node_started / text_chunk / node_finished / workflow_finished`）
- **输出**：SSE 事件流

#### 2.3.4 错误与超时处理

- **输入**：节点异常、超时信号
- **处理**：
  1. 单节点异常 → 检查是否有 `on_error` 分支 → 有则走该分支，无则整体失败
  2. 总执行超时（默认 60s，可配置）→ 中断并推送失败事件
  3. Agent / 迭代循环上限保护
- **输出**：失败事件 + 错误详情写入执行日志

---

### 2.4 模型接入层模块

**功能定位**：统一封装多家 LLM 的接入，屏蔽差异。

#### 2.4.1 模型配置管理

- **输入**：管理员在配置页填写的 provider / baseUrl / apiKey / model 信息
- **处理**：
  1. AES 加密 apiKey 存入 数据库
  2. 保存后立即发起"测试连通"请求验证
- **输出**：可用模型列表，供画布 LLM 节点选择

#### 2.4.2 大模型调用

- **输入**：Prompt 消息数组、模型参数（温度 / max_tokens / stream）、可选工具列表
- **处理**：
  1. 根据 provider 走对应 LangChain4j `ChatModel` 实现
  2. 若有工具列表，添加 `tools` 参数启用 Function Calling
  3. 若开启流式，返回 `Flux<ChatResponse>`
  4. 请求失败按 429/5xx 走 Resilience4j 指数退避重试
- **输出**：完整响应文本 / 流式 token / 工具调用请求 / Token 使用量

#### 2.4.3 Prompt 模板渲染

- **输入**：模板字符串 + 变量字典
- **处理**：使用简单模板引擎替换 `{{var}}`，支持 system/user/assistant 多角色分段
- **输出**：渲染后的消息数组

---

### 2.5 知识库 / RAG 模块

**功能定位**：让 AI 应用能读用户上传的私有资料。

#### 2.5.1 知识库管理

- **输入**：用户创建的知识库名称、描述、Embedding 模型选择
- **处理**：MySQL 存储元数据，pgvector 中创建对应集合
- **输出**：知识库列表

#### 2.5.2 文档上传与解析

- **输入**：PDF / Word / TXT / Markdown 文件
- **处理**：
  1. 文件存储到本地目录（或对象存储）
  2. 异步任务用 Apache Tika / PDFBox 提取纯文本
  3. 更新文档状态：等待解析 → 解析中 → 切片中 → 向量化中 → 就绪 / 失败
- **输出**：文档条目 + 状态

#### 2.5.3 切片与向量化

- **输入**：解析后的纯文本、切片策略（固定长度 / 递归 / 段落）、chunk size、overlap
- **处理**：
  1. 按策略切片
  2. 每段调用 Embedding API 得到向量
  3. 写入 pgvector 表：`(chunk_id, doc_id, kb_id, text, vector, metadata)`
- **输出**：切片列表 + 向量索引

#### 2.5.4 检索

- **输入**：查询文本、知识库 ID、TopK、相似度阈值、是否启用重排
- **处理**：
  1. 查询文本向量化
  2. 在 pgvector 中做余弦相似度检索（可选 BM25 混合）
  3. 可选 rerank 模型二次排序取 TopN
- **输出**：召回片段列表（含相似度分、原文出处）

#### 2.5.5 命中测试

- **输入**：用户在管理页输入测试问题
- **处理**：直接调用 2.5.4 检索
- **输出**：召回结果与得分可视化

---

### 2.6 工具与插件系统模块

**功能定位**：让 AI 能主动调用业务系统接口执行操作。

#### 2.6.1 工具注册

- **输入**：
  - 方式 A：Java 类使用 `@Tool` 注解声明
  - 方式 B：用户手动填表（名称 / 描述 / URL / 方法 / 请求头 / 参数 JSON Schema）
  - 方式 C：上传 OpenAPI/Swagger JSON 批量导入
- **处理**：
  1. 校验 JSON Schema 合法性
  2. 加密存储凭证
  3. 打分级标签：只读 / 读写 / 危险
- **输出**：工具列表

#### 2.6.2 工具调用

- **输入**：工具名 + 参数（由 LLM 决定）
- **处理**：
  1. 按名称查找工具定义
  2. 用 JSON Schema 校验参数
  3. 组装 HTTP 请求发出
  4. 危险工具触发人工确认节点
  5. 记录审计日志
- **输出**：工具返回结果 → 回传给 LLM 继续对话

#### 2.6.3 安全护栏

- **输入**：Agent 循环调用工具的过程
- **处理**：
  1. 单次执行工具调用总数上限（默认 10）
  2. Agent 循环最大轮次（默认 8）
  3. 危险工具必须经过人工确认
  4. 参数校验不通过直接拒绝，不发外部请求
- **输出**：合规调用或拒绝错误

---

### 2.7 应用发布与运行时模块

**功能定位**：把搭建好的应用变成可被外部调用的服务。

#### 2.7.1 应用发布

- **输入**：应用 ID + 当前画布 JSON
- **处理**：
  1. 冻结当前画布为版本快照
  2. 生成对外 API Key（前缀 `app-` + 随机字符串）
  3. 生成 iframe 嵌入代码
- **输出**：API 地址 + API Key + iframe 代码

#### 2.7.2 对外调用 API

- **输入**：外部系统的 HTTP 请求（含 API Key、用户输入）
- **处理**：
  1. 网关校验 API Key、限流（Redis 令牌桶）
  2. 加载对应应用的画布版本快照
  3. 交给流程引擎执行
  4. 记录调用日志
- **输出**：
  - 阻塞模式：JSON 结果
  - 流式模式：SSE 事件流

#### 2.7.3 iframe 对话窗口

- **输入**：`<iframe src="/chat/embed?app_id=xxx">`
- **处理**：加载内置聊天前端，通过 API Key 调用应用
- **输出**：可交互的聊天窗口

#### 2.7.4 版本管理

- **输入**：用户选择切换版本、回滚
- **处理**：更新"当前生效版本"字段
- **输出**：立即生效的版本变更

---

### 2.8 可观测与调试模块

**功能定位**：记录每一次执行的详细过程，便于调试与审计。

#### 2.8.1 执行日志记录

- **输入**：引擎在节点执行前后的打点事件
- **处理**：异步写入 `execution_log` 表，包含 trace_id / node_id / 输入 / 输出 / 耗时 / 状态 / 错误堆栈 / Token 消耗
- **输出**：结构化日志

#### 2.8.2 执行详情查看

- **输入**：用户在管理页选择某次执行 trace_id
- **处理**：查询该 trace 下所有 span，按时间轴组织
- **输出**：可视化的执行时间轴 + 每个节点的完整输入输出

#### 2.8.3 Token 与成本统计

- **输入**：LLM 节点返回的 usage 字段
- **处理**：按应用 / 用户 / 时间维度聚合
- **输出**：统计图表（ECharts）

#### 2.8.4 审计日志

- **输入**：工具调用、发布操作、危险操作
- **处理**：写入独立审计表，不可篡改
- **输出**：审计日志查询页

---

### 2.9 平台基础模块

**功能定位**：提供用户、权限、密钥等通用底座能力。

#### 2.9.1 用户认证

- **输入**：用户名 + 密码
- **处理**：Sa-Token 校验，签发 JWT
- **输出**：登录令牌

#### 2.9.2 RBAC 权限管理

- **输入**：管理员配置的用户 - 角色 - 菜单 - 按钮关系
- **处理**：请求拦截时校验当前用户是否拥有该 API 或菜单的权限
- **输出**：允许 / 拒绝

#### 2.9.3 密钥库

- **输入**：模型 API Key、工具凭证
- **处理**：AES-256 加密后存 MySQL，使用时解密
- **输出**：安全的密钥读写能力

#### 2.9.4 系统设置

- **输入**：管理员在系统设置页修改的默认模型、默认 Embedding、限流阈值等
- **处理**：写入配置表，热加载
- **输出**：全局生效的配置

---

## 3. 外部接口需求

### 3.1 接口总体约定

| 项目 | 约定 |
|---|---|
| **协议** | HTTP/1.1、HTTPS（生产）；SSE 用于流式；WebSocket 不使用 |
| **架构风格** | RESTful（资源命名）+ RPC 风格补充（工作流触发等动作型接口） |
| **数据格式** | 请求与响应统一 JSON，字符编码 UTF-8；文件上传 `multipart/form-data` |
| **接口前缀** | 平台内部：`/api/v1/**`；对外应用：`/openapi/v1/**` |
| **时间格式** | ISO 8601（`2026-07-14T10:30:00+08:00`） |
| **命名风格** | 请求参数与响应字段一律 **CamelCase** |
| **API 文档** | Knife4j 自动生成，路径 `/doc.html` |

### 3.2 认证方式

系统采用**双轨认证**：

#### 3.2.1 平台内部接口（管理台使用）

- **协议**：JWT Bearer Token
- **实现**：Sa-Token
- **获取方式**：`POST /api/v1/auth/login`
- **传递方式**：`Authorization: Bearer <jwt_token>`
- **有效期**：Access Token 2 小时，Refresh Token 7 天

#### 3.2.2 对外应用调用接口（业务系统集成）

- **协议**：App API Key
- **格式**：`app-<32位随机字符>`
- **传递方式**：`Authorization: Bearer <app_api_key>`
- **粒度**：每个已发布应用一个（多个）API Key，可独立启用/禁用/限流

### 3.3 统一响应结构

所有非流式接口统一响应体：

```json
{
  "code": 0,
  "message": "success",
  "data": { },
  "trace_id": "tr_2026071410000001"
}
```

**状态码约定**：

| code | 含义 |
|---|---|
| 0 | 成功 |
| 40001 | 参数错误 |
| 40101 | 未登录 / Token 失效 |
| 40301 | 无权限 |
| 40401 | 资源不存在 |
| 42901 | 限流 |
| 50001 | 服务端异常 |
| 50002 | 上游 LLM 服务异常 |

HTTP 状态码：正常 200；参数错误 400；未登录 401；无权限 403；资源不存在 404；限流 429；服务端错误 500。

### 3.4 关键接口示例

以下按模块列出**代表性接口**，完整列表见 Knife4j。

#### 3.4.1 用户登录

```
POST /api/v1/auth/login
Content-Type: application/json

Request:
{
  "username": "admin",
  "password": "xxxxxx"
}

Response 200:
{
  "code": 0,
  "message": "success",
  "data": {
    "access_token": "eyJhbGci...",
    "refresh_token": "eyJhbGci...",
    "expires_in": 7200,
    "user": { "id": 1, "username": "admin", "role": "admin" }
  }
}
```

#### 3.4.2 保存画布

```
PUT /api/v1/apps/{app_id}/canvas
Authorization: Bearer <jwt>
Content-Type: application/json

Request:
{
  "canvas_json": {
    "nodes": [
      { "id": "n1", "type": "start", "position": {"x":100,"y":100}, "config": {"variables":[{"name":"query","type":"string"}]} },
      { "id": "n2", "type": "llm",   "position": {"x":400,"y":100}, "config": {"model":"deepseek-chat","prompt":"回答：{{n1.query}}"} },
      { "id": "n3", "type": "end",   "position": {"x":700,"y":100}, "config": {"output":"{{n2.text}}"} }
    ],
    "edges": [
      { "source":"n1","target":"n2" },
      { "source":"n2","target":"n3" }
    ],
    "viewport": {"zoom":1, "x":0, "y":0}
  }
}

Response 200:
{ "code": 0, "message": "success", "data": { "version": 3, "saved_at": "2026-07-14T10:30:00+08:00" } }
```

#### 3.4.3 试运行（SSE 流式）

```
POST /api/v1/apps/{app_id}/debug/run
Authorization: Bearer <jwt>
Accept: text/event-stream
Content-Type: application/json

Request:
{ "inputs": { "query": "介绍下我们公司的请假制度" } }

Response 200 (Content-Type: text/event-stream):
event: workflow_started
data: {"trace_id":"tr_20260714_001","started_at":"..."}

event: node_started
data: {"node_id":"n2","node_type":"llm","started_at":"..."}

event: text_chunk
data: {"node_id":"n2","text":"根据"}

event: text_chunk
data: {"node_id":"n2","text":"公司的请假"}

event: node_finished
data: {"node_id":"n2","output":{"text":"根据公司的请假制度..."},"usage":{"prompt_tokens":120,"completion_tokens":85},"elapsed_ms":1820}

event: workflow_finished
data: {"trace_id":"tr_20260714_001","result":{"answer":"..."},"total_elapsed_ms":2100}
```

#### 3.4.4 知识库上传文档

```
POST /api/v1/knowledge/{kb_id}/documents
Authorization: Bearer <jwt>
Content-Type: multipart/form-data

form-data:
  file: <binary>
  split_strategy: "recursive"
  chunk_size: 500
  chunk_overlap: 50

Response 200:
{
  "code": 0,
  "message": "success",
  "data": {
    "doc_id": "doc_2026071400001",
    "filename": "员工手册.pdf",
    "status": "parsing",
    "size_bytes": 204800
  }
}
```

#### 3.4.5 知识检索命中测试

```
POST /api/v1/knowledge/{kb_id}/retrieval-test
Authorization: Bearer <jwt>
Content-Type: application/json

Request:
{
  "query": "年假有几天",
  "top_k": 5,
  "score_threshold": 0.5,
  "rerank_enabled": true
}

Response 200:
{
  "code": 0,
  "message": "success",
  "data": {
    "records": [
      {
        "chunk_id": "ck_001",
        "doc_id": "doc_2026071400001",
        "content": "员工入职满一年可享受5天年假……",
        "score": 0.87,
        "metadata": { "filename": "员工手册.pdf", "page": 12 }
      }
    ]
  }
}
```

#### 3.4.6 发布应用

```
POST /api/v1/apps/{app_id}/publish
Authorization: Bearer <jwt>

Response 200:
{
  "code": 0,
  "message": "success",
  "data": {
    "version": 3,
    "api_key": "app-a1b2c3d4e5f6...",
    "endpoint": "https://xxx.com/openapi/v1/chat-messages",
    "iframe_snippet": "<iframe src='https://xxx.com/chat/embed?app_id=xxx' width='400' height='600'></iframe>"
  }
}
```

#### 3.4.7 对外调用应用（阻塞模式）

```
POST /openapi/v1/chat-messages
Authorization: Bearer app-a1b2c3d4e5f6...
Content-Type: application/json

Request:
{
  "app_id": "app_20260714_001",
  "inputs": { "query": "帮我查一下1001号订单" },
  "user": "external_user_001",
  "response_mode": "blocking",
  "conversation_id": null
}

Response 200:
{
  "code": 0,
  "message": "success",
  "data": {
    "answer": "订单1001已于昨日发货，物流单号SF123456。",
    "conversation_id": "conv_20260714_abc",
    "message_id": "msg_20260714_001",
    "metadata": {
      "usage": {"prompt_tokens":210,"completion_tokens":42,"total_price_cny":0.003},
      "retriever_resources": []
    },
    "created_at": "2026-07-14T10:35:00+08:00"
  }
}
```

#### 3.4.8 对外调用应用（流式模式）

```
POST /openapi/v1/chat-messages
Authorization: Bearer app-a1b2c3d4e5f6...
Accept: text/event-stream

Request: { ..., "response_mode": "streaming" }

Response 200 (Content-Type: text/event-stream):
event: message
data: {"event":"message","answer":"订单","conversation_id":"conv_xxx"}

event: message
data: {"event":"message","answer":"1001已"}

event: message_end
data: {"event":"message_end","conversation_id":"conv_xxx","message_id":"msg_xxx","usage":{...}}
```

#### 3.4.9 查询执行日志

```
GET /api/v1/logs/traces/{trace_id}
Authorization: Bearer <jwt>

Response 200:
{
  "code": 0,
  "message": "success",
  "data": {
    "trace_id": "tr_20260714_001",
    "app_id": "app_20260714_001",
    "status": "success",
    "total_elapsed_ms": 2100,
    "spans": [
      {
        "node_id": "n1", "node_type": "start",
        "input": {}, "output": {"query":"..."},
        "elapsed_ms": 5, "status": "success"
      },
      {
        "node_id": "n2", "node_type": "llm",
        "input": {...}, "output": {"text":"..."},
        "usage": {"prompt_tokens":120,"completion_tokens":85},
        "elapsed_ms": 1820, "status": "success"
      }
    ]
  }
}
```

### 3.5 SSE 事件规范

对外调用与试运行接口的 SSE 事件遵循统一格式（借鉴 Dify Service API 协议）：

| event 类型 | 说明 |
|---|---|
| `workflow_started` | 工作流开始 |
| `node_started` | 节点开始执行 |
| `text_chunk` | LLM 逐字输出片段 |
| `node_finished` | 节点执行完成，含耗时与 usage |
| `workflow_finished` | 整体执行完成 |
| `workflow_failed` | 执行失败 |
| `agent_thought` | Agent 思考过程（可选） |
| `tool_call` | 工具调用事件（可选） |
| `ping` | 心跳（每 15s） |

### 3.6 前后端通信整体拓扑

```
浏览器 ──HTTPS/JSON──► SpringBoot 平台 API (JWT 鉴权)
浏览器 ──SSE────────► SpringBoot 试运行 API
外部业务系统 ──HTTPS/JSON──► SpringBoot 对外 API (API Key 鉴权)
外部业务系统 ──SSE────────► SpringBoot 对外流式 API
SpringBoot ──HTTP───► 云端 LLM API（DeepSeek / 通义等）
SpringBoot ──JDBC──► MySQL / PostgreSQL(pgvector) / Redis
```

---

## 4. 非功能需求

### 4.1 性能需求

| 指标 | 目标值 | 说明 |
|---|---|---|
| LLM 流式首字延迟 | ≤ 2s（P95） | 从收到请求到吐出第一个 token |
| 知识库检索响应 | ≤ 500ms（万级片段，P95） | 单次向量检索 |
| 画布保存响应 | ≤ 200ms（P95） | 单份画布 JSON < 1MB |
| 简单工作流端到端 | ≤ 3s（1 个 LLM 节点） | 不含 LLM 生成时间 |
| 单机并发 | 支持 ≥ 20 并发执行 | 毕设演示级 |
| 文档解析 | 100 页 PDF ≤ 60s | 异步任务 |

### 4.2 安全性需求

- **传输安全**：生产环境强制 HTTPS，禁用 TLS 1.0/1.1。
- **认证鉴权**：JWT + Sa-Token；对外接口 API Key + 独立启停控制。
- **权限控制**：RBAC 四级（用户-角色-菜单-按钮），最小权限原则。
- **密钥保护**：所有 API Key、模型密钥 AES-256 加密存储；日志脱敏，不打印明文。
- **输入校验**：所有请求参数使用 Spring Validation；SQL 使用 MyBatis 预编译，禁止字符串拼接。
- **参数注入防护**：Prompt 中的用户输入做安全过滤，工具参数强 JSON Schema 校验。
- **危险操作护栏**：分级标签（只读/写入/危险），危险工具必须人工确认。
- **审计追溯**：所有工具调用、发布、权限变更、危险操作留痕，日志不可删除。
- **限流防刷**：对外接口按 API Key 限流（默认 60 QPM），登录接口按 IP 限流。
- **文件上传**：白名单扩展名（pdf/docx/txt/md）、大小限制（≤ 50MB）、病毒特征简单校验。
- **CORS**：管理台按白名单，对外接口默认允许（可按 App 配置来源域）。

### 4.3 可靠性需求

- **服务可用性**：核心 API 目标 99% 可用（毕设级别，非严格 SLA）。
- **上游容错**：LLM 调用失败自动重试（Resilience4j 指数退避，最多 3 次），仅对 429/5xx/超时重试。
- **超时保护**：单节点执行、整体执行、外部 HTTP 调用均设超时，防止长时间挂起。
- **循环上限**：Agent 循环、迭代节点、工具调用总数均有硬上限，防止逃逸。
- **数据一致性**：画布保存采用版本号乐观锁，并发编辑不覆盖。
- **备份恢复**：MySQL 定时全量备份；上传文档保留原文件。

### 4.4 可维护性需求

- **代码规范**：后端遵循阿里 Java 开发手册；前端遵循 Vue 官方风格指南 + ESLint + Prettier。
- **分层架构**：Controller / Service / Repository 严格分层；节点作为 SPI 插件式扩展。
- **配置外置**：所有可变配置放 `application.yml` 或数据库配置表，不硬编码。
- **接口文档**：Knife4j 自动同步；关键接口手写示例。
- **日志规范**：SLF4J + Logback，MDC 携带 trace_id；异常统一处理器。
- **测试覆盖**：核心引擎单元测试覆盖率 ≥ 60%（毕设级别）。

### 4.5 可扩展性需求

- **节点热插拔**：新增节点只需实现 `Node` 接口 + 加 `@NodeType` 注解，无需改动引擎。
- **模型可扩展**：新接一家 LLM 只需实现 `ChatModel` 或走 OpenAI 兼容协议配置。
- **工具可扩展**：支持三种注册方式（注解 / 手动 / OpenAPI 导入），业务侧零改动。
- **向量库可替换**：Repository 层抽象接口，可从 pgvector 切换到 Milvus。

### 4.6 可观测性需求

- **执行追踪**：每次执行完整 Trace / Span 记录，UI 时间轴可视化。
- **系统监控**：Micrometer 暴露 `/actuator/prometheus`，可对接 Grafana。
- **健康检查**：`/actuator/health` 包含 DB / Redis / pgvector / 上游 LLM 连通性。
- **成本可视**：Token 消耗按应用 / 用户 / 时段聚合展示。

### 4.7 兼容性需求

- **浏览器**：Chrome 100+、Edge 100+、Firefox 100+；不支持 IE。
- **屏幕**：管理台桌面端 1366×768 起；iframe 对话窗口支持移动端自适应。
- **数据库**：MySQL 8.0+、PostgreSQL 15+（含 pgvector 0.5+）、Redis 6+。
- **JDK**：Java 21 LTS。

---

## 5. 用户故事

### 5.1 用户角色定义

| 角色 | 说明 |
|---|---|
| **平台管理员**（Admin） | 负责用户管理、模型配置、系统设置、审计查看 |
| **应用开发者**（Developer） | 平台主要使用者，搭建 AI 应用、管理知识库、发布应用 |
| **业务系统**（BizSystem） | 已发布应用的调用方，通过 API Key 调用能力 |
| **终端用户**（EndUser） | 通过 iframe 或业务系统前端与 AI 应用交互 |

### 5.2 用户故事

#### 故事 1：管理员配置系统首次可用（Admin）

> 老张是公司 IT 主管，刚部署完平台。他用初始账号 `admin/admin` 登录后台，先修改了密码；然后进入"模型管理"，添加了公司买的 **DeepSeek Chat** 与 **通义 text-embedding-v3**，各自填入 baseUrl 和 apiKey，系统立即测试连通性，均显示"✅ 可用"。他把 DeepSeek Chat 设为默认聊天模型、text-embedding-v3 设为默认 Embedding 模型。接着他在"用户管理"里为团队三位同事创建账号，并赋予 `developer` 角色。至此平台就绪，可以交付使用。

#### 故事 2：搭建一个"读了公司规章制度"的智能客服（Developer）

> 小王是应用开发者。她登录平台后：
>
> 1. 在"知识库"新建一个叫"公司规章"的知识库，选用默认 Embedding 模型；
> 2. 上传《员工手册.pdf》和《请假制度.docx》，系统异步解析、切片、向量化，几分钟后状态变为"就绪"；
> 3. 在"命中测试"里输入"年假有几天"，系统召回 3 个高相关片段，她确认效果满意；
> 4. 回到"应用管理"，新建一个应用叫"HR 智能助手"；
> 5. 进入画布：拖入 Start 节点（定义 `query` 输入变量）→ 拖入知识检索节点（选中"公司规章"知识库，TopK=5）→ 拖入 LLM 节点（Prompt 里写"基于以下资料回答问题：{{知识检索.chunks}}\n\n问题：{{start.query}}"）→ 拖入 End 节点（输出 `{{llm.text}}`），用连线依次串起来；
> 6. 点"试运行"，输入"我入职半年可以请年假吗"，SSE 实时看到检索命中、LLM 逐字回答"根据员工手册第4章……"；
> 7. 点"发布"，系统返回 API 地址和 API Key；
> 8. 她复制 iframe 代码到公司内网 HR 页面，几分钟后员工就能在页面上直接问 AI 请假问题了。

#### 故事 3：搭建"能查订单的业务助手"（Developer + BizSystem）

> 老李负责公司 MES 系统。他希望员工能用自然语言查订单状态。
>
> 1. 老李先在"工具管理"里点"导入 OpenAPI"，上传 MES 系统的 Swagger JSON，平台自动识别并注册了 12 个 REST 接口作为工具，他为 `queryOrderById` 打上"只读"标签，为 `updateOrderStatus` 打上"危险"标签；
> 2. 新建应用"订单助手"，画布：Start → 参数提取节点（用 LLM 从用户输入中抽取 `order_id`）→ IF/ELSE（判断是否成功抽到）→ 是则接 HTTP 请求节点调 `queryOrderById` → LLM 节点把 JSON 结果整理成自然语言 → End；否则接一个 LLM 节点回复"请提供订单号" → End；
> 3. 试运行输入"查一下1001号订单"，看到完整链路走通；
> 4. 发布，得到 API Key，交给业务系统的前端同事嵌入；
> 5. 之后员工在 MES 系统右下角小窗输入"我上周提的采购单啥情况了"，AI 就能自动查询并给出结果。

#### 故事 4：让 AI 能"帮我改数据"，但要人工确认（Developer）

> 小王进一步希望 AI 能改订单状态，但担心 AI 误操作。
>
> 1. 她在原"订单助手"应用中加入 Agent 节点，绑定 `queryOrderById`（只读）和 `updateOrderStatus`（危险）两个工具；
> 2. 因为 `updateOrderStatus` 是危险级，系统自动强制在其前面接一个"人工确认节点"；
> 3. 当员工说"把 1001 订单标记为已完成"时，Agent 决定调用 `updateOrderStatus`，执行到人工确认节点时暂停，前端弹出确认框显示"AI 请求执行：更新订单 1001 状态为 completed，是否允许？"，员工点"同意"后继续执行；
> 4. 每次操作在"审计日志"里都能查到：谁 / 何时 / 让 AI 做了什么 / 是否确认 / 结果。

#### 故事 5：出问题时定位（Developer）

> 有员工反馈"HR 助手回答不准"。小王进入"执行日志"，按用户 ID 筛选到该条会话的 trace_id，点开详情：
>
> - 时间轴显示：知识检索节点耗时 320ms，召回了 5 段，最高分只有 0.42（低于阈值 0.5）；
> - LLM 节点因为没拿到有效资料，只能兜底回答；
> - 小王判断是知识库切片粒度问题，回到知识库调整 chunk size 从 500 改为 300，重新向量化，再命中测试确认得分提升到 0.78，问题解决。

#### 故事 6：业务系统集成调用（BizSystem + EndUser）

> 公司官网前端同事拿到"HR 智能助手"的 API Key 后：
>
> 1. 在官网页面右下角加一个悬浮聊天窗；
> 2. 用户点开输入问题，前端调用 `POST /openapi/v1/chat-messages`，设 `response_mode: streaming`；
> 3. 用户在页面上看到 AI 逐字回答，体验流畅；
> 4. 平台后台记录每次调用的 Token 消耗，月末老张能看到成本报表。

#### 故事 7：版本回滚（Developer）

> 小王为"HR 助手"改了 Prompt 想试试新效果，发布了 v4 版本。但线上反馈变差，她进入"版本管理"，一键回滚到 v3，业务系统无感知继续使用。

---

## 6. 附录

### 6.1 相关开源项目参考

| 项目 | 参考点 |
|---|---|
| Dify | 产品形态、Chatflow/Workflow、Service API 协议、SSE 事件规范 |
| LangFlow | 节点即组件的编辑器交互 |
| n8n | 工作流执行引擎设计、凭证管理 |
| LangChain4j | Java LLM 中间件、Tools、RAG 流水线 |
| Spring AI | 官方 LLM 集成规范 |
| Langfuse | Trace / Span / Generation 可观测模型 |
| RuoYi-Vue3 | 后台脚手架 |

### 6.2 待定问题（TBD）

| 编号 | 问题 | 影响 | 计划决策时点 |
|---|---|---|---|
| TBD-01 | LLM 中间件采用 LangChain4j 还是 Spring AI | 编码规范与工具体系差异 | 概要设计前 |
| TBD-02 | 是否支持多租户 | 数据表需增加 tenant_id | 数据库设计前 |
| TBD-03 | 消息队列是否引入（如 RocketMQ） | 影响文档解析异步能力 | 若毕设范围允许再决定 |
| TBD-04 | 是否实现 MCP（Model Context Protocol）兼容 | 加分项 | 核心链路完成后评估 |
| TBD-05 | Agent 节点作为核心还是加分项 | 影响里程碑排期 | 需求评审时确认 |

### 6.3 缩略语索引（同 1.3）

见"术语定义"章节。

### 6.4 修订记录

| 版本 | 日期 | 修订内容 | 修订人 |
|---|---|---|---|
| V1.0 | 2026-07-14 | 初稿 | 作者 |

---

**文档结束**
