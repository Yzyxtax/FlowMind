# 可视化 AI 大模型应用编排平台的设计与实现规格说明书

**文档版本**：V2.1
**编写日期**：2026-07-24
**文档状态**：修订版（基于 V2.0 对抗性复审修订，闭合 20 条复审问题）
**前置文档**：《漏洞修复与分层需求方案.md》《规格说明书漏洞.md》

***

## 目录

1. 引言
2. 功能需求
3. 外部接口需求
4. 非功能需求
5. 用户故事
6. 附录

***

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

**技术栈约束**（已全部定死，无待定项）：

- 前端：Vue 3 + Pinia + Vue Router + AntV X6 + Element Plus + Vite
- 后端：Java 21 + SpringBoot 3 + MyBatis + PostgreSQL（含 pgvector 扩展）+ Redis
- AI 中间件：**LangChain4j（已定）**
- 大模型：云端 API（DeepSeek / 通义千问 / OpenAI 兼容协议）

> 存储决策：业务数据与向量数据统一存于 PostgreSQL（pgvector 为其扩展，同库事务一致性好、运维简化），不引入 MySQL；Redis 用于缓存 / 会话 / 限流。详见 §4.7 与《漏洞修复与分层需求方案》§1.2。

### 1.3 术语定义

| 术语 / 缩写                         | 全称 / 含义                                                  |
| ------------------------------- | -------------------------------------------------------- |
| **LLM**                         | Large Language Model，大语言模型                               |
| **RAG**                         | Retrieval-Augmented Generation，检索增强生成                    |
| **画布（Canvas）**                  | 前端拖拽节点、连线的图形化编辑区                                         |
| **节点（Node）**                    | 画布上的最小执行单元                                               |
| **边（Edge）**                     | 连接两个节点的连线，代表执行顺序或数据流动                                    |
| **画布 JSON**                     | 画布数据的序列化格式（nodes + edges + viewport），持久化到数据库             |
| **工作流 / Workflow**              | 由节点与边构成的有向图                                              |
| **应用（App）**                     | 用户搭建的一个完整可发布的 AI 产品，一个应用对应一份画布 JSON                      |
| **流程引擎（Orchestration Engine）**  | 后端解析画布 JSON 并按拓扑顺序执行的核心组件                                |
| **执行上下文（Context）**              | 一次执行过程中贯穿所有节点的变量存储空间                                     |
| **nodeId**                      | 节点实例标识，画布内唯一；变量引用以此为准                                    |
| **Trace / Span**                | Trace 表示一次完整执行，Span 表示其中一个节点执行                           |
| **Function Calling / Tool Use** | LLM 主动调用外部函数（工具）的能力                                      |
| **Agent**                       | 具备自主决策能力的 AI 智能体，能循环调用工具直到完成目标                           |
| **Embedding**                   | 将文本转换为高维向量的过程                                            |
| **Chunk**                       | 文档切片后的一个文本片段                                             |
| **pgvector**                    | PostgreSQL 的向量索引扩展                                       |
| **SSE**                         | Server-Sent Events，服务端单向推送协议                             |
| **JWT**                         | JSON Web Token，无状态令牌鉴权协议                                 |
| **DAG**                         | Directed Acyclic Graph，有向无环图                             |
| **embed token**                 | 嵌入式会话令牌，用于浏览器/iframe 场景调用对外接口的短时鉴权，区别于服务端使用的 app API Key |
| **canvasVersion**               | 画布草稿版本号，乐观锁计数器，保存画布时自增                                   |
| **releaseVersion**              | 发布快照版本号，每次发布自增，回滚切换"当前生效 releaseVersion"                |
| **挂起-恢复（Suspend-Resume）**       | 工作流执行到人工确认节点时暂停推进、持久化上下文、等待外部决策后沿分支继续的机制（见 §2.3.5）        |
| **人工任务（Human Task）**             | 挂起时生成的一条待审批记录，含确认文案、可选分支、超时与状态                            |
| **KEK**                         | Key Encryption Key，加密密钥库中密文所用的主密钥                        |
| **SSRF**                        | Server-Side Request Forgery，服务端请求伪造；平台出站请求须防此攻击          |
| **DOMPurify**                   | 前端 DOM 净化库，用于渲染 LLM/Markdown 输出前剥离恶意 HTML/JS            |
| **append-only**                 | 仅追加模式，数据只增不改不删                                           |
| **MCP**                         | Model Context Protocol，AI 工具/资源接入的开放协议                   |
| **乐观锁**                         | 基于版本号的并发控制机制                                             |

***

## 2. 功能需求

系统共包含 **9 个一级功能模块**，以下按模块逐一描述"输入 -> 处理 -> 输出"。各功能点的引入版本（MVP / V1 / V2 / 完善版）标注于条目末尾，分层总览见 §2.10。

### 2.1 画布编辑器模块

**功能定位**：提供图形化拖拽编排界面，让用户以"画流程图"的方式搭建 AI 应用。

#### 2.1.1 节点面板管理

- **输入**：无（页面加载时触发）
- **处理**：
  1. 前端向后端请求可用节点列表
  2. 按类别分组（基础 / AI / 逻辑 / 工具）展示于画布左侧
  3. 支持按名称搜索节点
- **输出**：分类展示的可拖拽节点列表
- **引入版本**：MVP

#### 2.1.2 节点拖拽与连线

- **输入**：用户鼠标操作（拖拽 / 点击 / 连线 / 移动 / 删除）
- **处理**：
  1. 从左侧面板拖拽节点到画布，生成节点实例（初始化默认配置，分配 nodeId）
  2. 从节点输出端口拖到另一节点输入端口，生成连线；连线时校验端口数据类型兼容性
  3. 支持节点框选、批量移动、批量删除
  4. 支持画布缩放、平移、迷你地图导航
  5. 支持撤销（Ctrl+Z）与重做（Ctrl+Y）
- **输出**：实时更新的画布视图与内部画布 JSON 数据结构
- **引入版本**：MVP（error 端口连线见 V1，§2.2.3）

#### 2.1.3 节点参数配置

- **输入**：用户点击节点后在右侧属性面板填写的表单数据
- **处理**：
  1. 根据节点类型元数据（configSchema）动态渲染表单
  2. 支持文本框、下拉框、Prompt 编辑器、变量选择器等控件
  3. 变量选择器插入引用，语法为 **`{{nodeId.outputKey}}`**，其中 `nodeId` 为节点实例标识，`outputKey` 为节点输出键名（见 §2.2.3 内置节点 outputs schema）
  4. 参数变更实时同步到画布 JSON
- **输出**：更新后的节点配置数据
- **规则**：变量引用**一律以 nodeId 为准**；节点 displayName（中文名）仅供 UI 显示，不可用于引用，避免重名导致歧义。画布 JSON 中节点以 `type` 代码标识（见 §2.2.3 节点 type 代码对照表）。
- **引入版本**：MVP

#### 2.1.4 画布保存与加载

- **输入**：用户点击保存按钮 / 打开已有应用
- **处理**：
  1. 保存：将画布 JSON（nodes + edges + viewport）PUT 到后端持久化，请求携带 `canvasVersion` 实现乐观锁（见 §3.4.2）
  2. 加载：从后端拉取画布 JSON，渲染到画布
- **输出**：保存成功提示（含新 `canvasVersion`）/ 完整还原的画布视图
- **引入版本**：MVP

#### 2.1.5 试运行调试

- **输入**：用户点击"试运行"按钮，弹窗填写测试输入
- **处理**：
  1. 校验画布合法性（无孤立节点、必填参数完整、无环）
  2. 提交至后端 `/debug/run` 接口
  3. 通过 SSE 实时接收执行事件（事件规范见 §3.5）
  4. 高亮当前正在执行的节点，展示每个节点的输入/输出/耗时
- **输出**：完整的执行结果与节点级调试信息
- **引入版本**：MVP

***

### 2.2 节点体系模块

**功能定位**：定义系统内置的各类节点，规定其行为契约。

#### 2.2.1 内置节点清单

| 节点类型    | 分类 | 功能                                  | 引入版本 |
| ------- | -- | ----------------------------------- | ---- |
| Start   | 基础 | 收集用户输入变量，作为流程入口                     | MVP  |
| End     | 基础 | 输出最终结果，作为流程出口                       | MVP  |
| LLM     | AI | 调用大模型生成回答，支持系统/用户提示词、温度、最大 token、流式 | MVP  |
| 知识检索    | AI | 从指定知识库检索 TopK 相关片段                  | MVP  |
| IF/ELSE | 逻辑 | 按条件走不同分支                            | MVP  |
| HTTP 请求 | 扩展 | 发起外部 HTTP 调用（出站经 SSRF 校验，见 §4.2）    | MVP  |
| 问题分类    | AI | 用 LLM 判断用户输入属于哪个预设类别                | V1   |
| 变量聚合    | 逻辑 | 将多个分支的输出合并为一个变量                     | V1   |
| 参数提取    | 扩展 | 用 LLM 从自然语言中抽取结构化字段                 | V1   |
| 代码      | 扩展 | 执行 Aviator 表达式做数据加工（沙箱禁用反射/模块加载，见 §4.2） | V1   |
| 人工确认    | 逻辑 | 危险操作前暂停等待人工审批（挂起-恢复见 §2.3.5）        | V1   |
| Agent   | AI | 自主决策工具调用循环（**核心节点**）                | V2   |
| 迭代      | 逻辑 | 对数组执行循环处理                           | V2   |

> Agent 节点已由"加分项"升格为"核心节点"，于 V2 引入（见《漏洞修复与分层需求方案》§1.1）。

#### 2.2.2 节点执行契约

- **输入**：`NodeContext ctx`（包含全局变量、上游输出、系统信息、traceId）
- **处理**：各节点实现 `Node.execute(ctx)` 接口，完成其特定逻辑
- **输出**：`NodeOutput`，契约定义如下：

```
NodeOutput {
  status: String,                  // "completed"(默认) | "suspended"(挂起待人工) | "failed"
  outputs: Map<String, Object>,    // 节点产出，写入上下文供下游引用（Agent 的 toolCalls 归入此）
  nextBranch: String,              // 分支选择（IF/ELSE、人工确认用，如 "true"/"false"/"approve"/"reject"）
  error: String,                   // 错误信息；非空则触发 error 端口分支
  suspension: {                    // 仅 status=suspended 时填充（见 §2.3.5）
    taskId: String,                // 人工任务 ID
    prompt: String,                // 展示给人工的确认文案
    resumeToken: String,           // 一次性恢复凭证（恢复后失效）
    branchOptions: [String],       // 可选分支，如 ["approve","reject"]
    timeoutSec: int,               // 超时秒数
    createdAt: ISO8601
  },
  iteration: {                     // 迭代节点专用（引擎调度用）
    inputItems: List,              // 待迭代的输入数组
    currentIndex: int,
    subOutputs: List<Map>          // 每项子上下文的输出
  },
  loop: {                          // Agent 循环专用（引擎调度用）
    round: int,
    maxRound: int,
    shouldContinue: boolean
  }
}
```

- `status` / `outputs` / `nextBranch` 为基础字段，所有节点通用；`iteration` / `loop` 为引擎调度扩展字段，按节点类型按需填充；`suspension` 为挂起扩展字段，仅人工确认节点填充（见 §2.3.5）。
- Agent 的 `toolCalls` 归入 `outputs`（见 §2.2.3），**不在顶层重复定义**，避免双处承载导致下游解析与变量引用歧义。
- **引入版本**：MVP（基础字段）/ V1（error、suspension 同步挂起）/ 完善版（suspension 异步持久化恢复）

#### 2.2.3 节点元数据与内置节点 outputs schema

- **输入**：无（系统启动时扫描）
- **处理**：扫描 `@NodeType` 注解，读取节点的 `displayName / category / inputs[] / outputs[] / configSchema`；`outputs[]` 统一包含可选 error 端口 `{ name: "error", type: "error", label: "错误" }`，用于错误分支连线（见 §2.3.4）。
- **输出**：注册到 `NodeFactory`，同时暴露给前端节点面板。

**内置节点 outputs schema 规范**（规定每个内置节点的输出键名，供变量选择器与画布可移植性使用）：

| 节点      | outputs 键名                                                                |
| ------- | ------------------------------------------------------------------------- |
| Start   | 用户在 config.variables 定义的字段（如 `query`）                                     |
| End     | `output`（最终结果）                                                            |
| LLM     | `text`（回答）、`usage { promptTokens, completionTokens, totalPriceCny }`      |
| 知识检索    | `chunks [{ content, score, metadata { docId, filename, page } }]`、`count` |
| 问题分类    | `className`、`index`                                                       |
| IF/ELSE | `conditionResult`（boolean）                                                |
| 变量聚合    | `merged`（首个 present 分支值）                                                  |
| 迭代      | `items []`（聚合结果数组）                                                       |
| HTTP 请求 | `status`、`body`、`headers`                                                 |
| 参数提取    | 按 config 定义的 schema 输出对应字段                                                |
| 代码      | `result`                                                                  |
| Agent   | `text`、`toolCalls []`、`usage`、`rounds`                                    |
| 人工确认    | `decision`（"approve" / "reject"）、`comment`、`operator`、`decidedAt`        |

> 迭代节点的 `outputs.items`（聚合结果数组）与 NodeOutput 顶层的 `iteration.inputItems`（待迭代输入数组）刻意区分命名，前者是产出、后者是输入。

**节点 type 代码对照表**（画布 JSON `type` 字段使用代码标识，displayName 仅供 UI 显示）：

| displayName | type 代码 | 分类 |
| ----------- | --------------------- | -- |
| Start       | start                 | 基础 |
| End         | end                   | 基础 |
| LLM         | llm                   | AI |
| 知识检索        | knowledgeRetrieval    | AI |
| IF/ELSE     | ifElse                | 逻辑 |
| HTTP 请求     | httpRequest           | 扩展 |
| 问题分类        | questionClassifier    | AI |
| 变量聚合        | variableAggregator   | 逻辑 |
| 参数提取        | parameterExtractor    | 扩展 |
| 代码          | code                  | 扩展 |
| 人工确认        | humanApproval         | 逻辑 |
| Agent       | agent                 | AI |
| 迭代          | iteration             | 逻辑 |

- **引入版本**：MVP（MVP 节点）/ V1（V1 节点）/ V2（Agent、迭代）

***

### 2.3 流程编排引擎模块

**功能定位**：后端核心，负责真正执行画布定义的流程。

#### 2.3.1 画布解析与合法性校验

- **输入**：画布 JSON、执行入参、执行上下文标识（traceId）
- **处理**：
  1. 解析 JSON 为内存 DAG
  2. 校验：**无环**（拓扑序可计算）、Start/End 唯一、所有必填参数已填、连线端口类型兼容
- **输出**：可执行的 DAG 对象 / 校验失败错误列表
- **环与分支语义说明**：
  - DAG 仍要求无环；IF/ELSE 的"跳过分支"通过运行时 `nextBranch` 选择实现，**不构成图上的环**。
  - 变量聚合节点负责合流多分支：未执行分支的输出在上下文中标记为 `absent`，聚合节点取首个 `present` 值（或按配置策略合并）。
  - 合法性校验补充：聚合节点的多入边允许来自不同分支；但禁止"反向边构成环"。
  - **人工确认节点不允许放入迭代/循环节点内部**（编译期校验报错），避免每项生成并行待办导致复杂度爆炸（见 §2.3.5）。
- **引入版本**：MVP

#### 2.3.2 节点调度执行

- **输入**：DAG 对象、执行上下文
- **处理**：
  1. 从 Start 节点开始，按拓扑顺序执行
  2. 每个节点执行前，先解析其配置中的 `{{nodeId.outputKey}}` 变量引用
  3. 调用节点 `execute()` 方法，接收输出写入上下文
  4. 分支节点（IF/ELSE、人工确认）根据 `nextBranch` 选择下游路径，其他路径跳过
  5. 迭代节点为数组每项启动子上下文，聚合 `subOutputs` 为 `items`
  6. 节点返回 `status=suspended` 时挂起工作流（持久化上下文、写人工任务、推送 `workflowSuspended`），释放执行线程；收到恢复信号后从该节点下游继续（见 §2.3.5）
- **输出**：完整执行链路 + 最终结果
- **引入版本**：MVP / V2（迭代）/ 完善版（挂起-恢复）

#### 2.3.3 流式输出

- **输入**：LLM 节点的 token 流
- **处理**：通过 `Flux<ServerSentEvent>` 或 `SseEmitter` 向前端推送事件，事件规范见 §3.5（试运行与对外流式共用同一套规范，但适用事件子集不同，见 §3.4.8、§3.5）
- **输出**：SSE 事件流
- **引入版本**：MVP

#### 2.3.4 错误与超时处理

- **输入**：节点异常、超时信号
- **处理**：
  1. 单节点异常或返回非空 `error` -> 检查该节点是否连出 error 端口 -> **有则走 error 分支**（携带 error 信息，下游可做兜底）-> 无则整体失败并推送 `workflowFailed`
  2. 总执行超时（默认 60s，可配置）-> 中断并推送失败事件
  3. Agent / 迭代循环上限保护（见 §2.6.3、Agent 节点护栏）
  4. 人工确认节点超时：按节点配置 `onTimeout`（`reject` / `approve` / `fail`）自动决策或失败，推送 `workflowTimeout`（见 §2.3.5）
- **输出**：失败事件 + 错误详情写入执行日志
- **引入版本**：MVP（整体失败）/ V1（error 分支）

#### 2.3.5 工作流挂起-恢复机制（人工确认节点，完善版）

**功能定位**：人工确认节点是工作流的同步/挂起点，引擎到此暂停推进、等待人工决策后沿对应分支继续。**V1 提供试运行场景的同步暂停-恢复**（SSE 流内弹出确认框、用户决策后同一流继续，上下文不持久化、不支持跨进程恢复）；**完善版提供异步持久化挂起-恢复**（跨请求、跨进程、跨重启，含人工任务待办与超时）。

**输入**：上游变量 + 节点配置（确认文案模板 `prompt`、超时 `timeoutSec` 默认 86400(24h)、超时策略 `onTimeout` ∈ {reject, approve, fail}、可选分支 `branchOptions`）

**处理**：

（1）**挂起 Suspend**：

1. 人工节点 `execute()` 返回 `NodeOutput{status:"suspended", suspension:{taskId, prompt, resumeToken, branchOptions, timeoutSec, createdAt}}`
2. 引擎捕获 suspended：
   - 持久化运行上下文快照至 PostgreSQL `workflow_run_state`（runId、挂起 nodeId、contextSnapshot JSONB、createdAt），保证重启可恢复
   - 写人工任务记录 `human_task`（taskId、runId、appId、nodeId、prompt、branchOptions、status=pending、deadline、createdAt）
   - Redis 写 `suspend:{taskId}`（TTL=timeoutSec）用于活跃索引与超时探测
   - 推送 SSE `workflowSuspended`（含 traceId、taskId、prompt），前端弹确认框
   - `workflow_run.status` 置 `suspended`，释放执行线程

（2）**恢复 Resume**：

1. 人工提交 `POST /api/v1/workflow-runs/{runId}/resume`（见 §3.4.13）：`{taskId, decision, comment, resumeToken, modifiedInputs?}`
2. 引擎校验：`resumeToken` 一次性且匹配（用后失效，防重放）；`taskId` 属于该 run 且状态 pending；操作人具该 app 操作权（RBAC）
3. 恢复执行：反序列化 `workflow_run_state` 上下文 -> 将 `decision`/`comment`/`operator`/`decidedAt` 写入人工节点 outputs -> `nextBranch=decision` -> 人工任务状态置 approved/rejected -> `workflow_run.status` 置 `running` -> 从人工节点下游继续拓扑执行 -> 推送 `workflowResumed`

（3）**超时 Timeout**：

- Redis key 过期或定时任务扫到 deadline -> 按 `onTimeout` 自动产生 decision（reject/approve）走对应分支，或直接 failed -> 推送 `workflowTimeout`

**输出**：人工节点 outputs = `{decision:"approve"|"reject", comment, operator, decidedAt}`，`nextBranch=decision`

**数据模型**（新增表，概要设计细化）：

| 表 | 关键字段 |
| -- | ----- |
| `workflow_run` | runId、appId、releaseVersion、status(running/suspended/succeeded/failed/terminated)、traceId、startedAt、suspendedAt、endedAt、totalElapsedMs |
| `workflow_run_state` | runId、suspendNodeId、contextSnapshot(JSONB)、createdAt（仅挂起时写，恢复成功后清理） |
| `human_task` | taskId、runId、appId、nodeId、prompt、branchOptions、status(pending/approved/rejected/timeout)、operator、comment、deadline、createdAt、decidedAt |

**接口**：见 §3.4.13（恢复）、§3.4.14（待办列表）、§3.4.15（取消）。

**边界与约束（完善版简化）**：

- 人工确认节点**不允许放入迭代/循环节点内部**（§2.3.1 编译期校验），避免并行待办爆炸
- **单审批人**单次决策，不支持会签/或签多级审批（留路线图）
- `contextSnapshot` 序列化后 ≤ 1MB，超限拒绝挂起并 failed
- 恢复幂等：`resumeToken` 一次性，重复提交返回 40901
- 服务重启恢复：平台启动时扫描 `status=suspended` 的 run，重建 Redis 索引与超时探测

**引入版本**：V1（同步暂停-恢复，试运行 SSE 流内）/ 完善版（异步持久化挂起-恢复、人工任务待办、超时策略、跨重启）

***

### 2.4 模型接入层模块

**功能定位**：统一封装多家 LLM 的接入，屏蔽差异。

#### 2.4.1 模型配置管理

- **输入**：管理员在配置页填写的 provider / baseUrl / apiKey / model 信息
- **处理**：
  1. AES 加密 apiKey 存入数据库
  2. 保存后立即发起"测试连通"请求验证
- **输出**：可用模型列表，供画布 LLM 节点选择
- **引入版本**：MVP（单 provider）/ V1（多 provider、能力标签）

#### 2.4.2 大模型调用

- **输入**：Prompt 消息数组、模型参数（温度 / maxTokens / stream）、可选工具列表
- **处理**：
  1. 根据 provider 走对应 LangChain4j `ChatModel` 实现
  2. 若有工具列表，添加 `tools` 参数启用 Function Calling
  3. 若开启流式，返回 `Flux<ChatResponse>`
  4. 请求失败按 429/5xx 走 Resilience4j 指数退避重试（最多 3 次），400 不重试
- **输出**：完整响应文本 / 流式 token / 工具调用请求 / Token 使用量
- **引入版本**：MVP

#### 2.4.3 Prompt 模板渲染

- **输入**：模板字符串 + 变量字典
- **处理**：使用简单模板引擎替换 `{{var}}`，支持 system/user/assistant 多角色分段
- **输出**：渲染后的消息数组
- **引入版本**：MVP

***

### 2.5 知识库 / RAG 模块

**功能定位**：让 AI 应用能读用户上传的私有资料。

#### 2.5.1 知识库管理

- **输入**：用户创建的知识库名称、描述、Embedding 模型选择
- **处理**：PostgreSQL 存储元数据；在 pgvector 中**创建对应向量表**（非"集合"）
- **输出**：知识库列表
- **向量表建表策略**：按 Embedding 模型分表，表名 `kb_chunks_{modelSlug}`（如 `kb_chunks_bge_m3`），每张表维度固定，`embedding vector(dim)` 列维度与模型一致；共享业务列 `(kbId, docId, chunkId, content, metadata)`。知识库元数据记录其 Embedding 模型，检索时路由到对应分表。按模型分表可避免可变维度列，保证 HNSW/IVFFlat 索引性能。
- **引入版本**：MVP

#### 2.5.2 文档上传与解析

- **输入**：PDF / Word / TXT / Markdown 文件
- **处理**：
  1. 文件存储到本地目录（或对象存储）
  2. 异步任务（`@Async` + 线程池）用 Apache Tika / PDFBox 提取纯文本
  3. 更新文档状态：等待解析 -> 解析中 -> 切片中 -> 向量化中 -> 就绪 / 失败
- **输出**：文档条目 + 状态
- **引入版本**：MVP

#### 2.5.3 切片与向量化

- **输入**：解析后的纯文本、切片策略（固定长度 / 递归 / 段落）、chunkSize、chunkOverlap
- **处理**：
  1. 按策略切片
  2. 每段调用 Embedding API 得到向量
  3. 写入 pgvector 分表：`(chunkId, docId, kbId, content, embedding, metadata)`
- **输出**：切片列表 + 向量索引
- **递归切片语义**：参考 LangChain `RecursiveCharacterTextSplitter` 语义，按分隔符层级 `['\n\n', '\n', '。', ' ', '']` 递归切分，直至每块 ≤ `chunkSize`，相邻块保留 `chunkOverlap` 重叠。
- **引入版本**：MVP（固定切片）/ V1（递归、段落）

#### 2.5.4 检索

- **输入**：查询文本、知识库 ID、topK、相似度阈值、是否启用重排
- **处理**：
  1. 查询文本向量化
  2. 在 pgvector 对应分表中做余弦相似度检索（V1 可选 BM25 混合）
  3. V1 可选 rerank 模型二次排序取 TopN
- **输出**：召回片段列表（含相似度分、原文出处）
- **引入版本**：MVP（向量检索）/ V1（混合检索、rerank）

#### 2.5.5 命中测试

- **输入**：用户在管理页输入测试问题
- **处理**：直接调用 §2.5.4 检索
- **输出**：召回结果与得分可视化
- **引入版本**：MVP

***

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
  3. 打分级标签：只读 / 写入 / 危险
- **输出**：工具列表
- **引入版本**：V1

#### 2.6.2 工具调用

- **输入**：工具名 + 参数（由 LLM 决定）
- **处理**：
  1. 按名称查找工具定义
  2. 用 JSON Schema 校验参数
  3. 组装 HTTP 请求发出，**出站 URL 经 SSRF 校验**（§4.2：白名单 + 禁私网/元数据 IP + DNS 重绑定防护）
  4. 危险工具触发人工确认节点（§2.3.5 挂起-恢复）
  5. 记录审计日志
- **输出**：工具返回结果 -> 回传给 LLM 继续对话
- **引入版本**：V1（确定性 Function Calling）/ V2（Agent 自主调用）

#### 2.6.3 安全护栏

- **输入**：Agent 循环调用工具的过程
- **处理**：
  1. 单次执行工具调用总数上限（默认 10）
  2. Agent 循环最大轮次（默认 8）
  3. 危险工具必须经过人工确认
  4. 参数校验不通过直接拒绝，不发外部请求
- **输出**：合规调用或拒绝错误
- **引入版本**：V1（人工确认、参数校验）/ V2（循环上限）

#### 2.6.4 MCP 协议兼容（完善版）

**功能定位**：平台作为 MCP Client，接入外部 MCP Server 暴露的能力。

- **输入**：MCP Server 连接配置（传输方式 stdio / SSE、命令、URL、凭证）
- **处理**：
  1. 按 MCP 规范完成握手、能力协商
  2. 发现远端 tools / resources / prompts
  3. 自动注册为平台工具，纳入工具管理、操作分级与护栏
  4. 调用时按 MCP 协议封装请求并解析响应
- **输出**：可在画布与 Agent 中使用的 MCP 工具集
- **范围**：完善版优先实现 Client 侧；Server 侧（平台工具暴露给其他 MCP Client）留路线图。
- **验收**：能接入至少 1 个标准 MCP Server 并调用其工具即达标。
- **引入版本**：完善版

***

### 2.7 应用发布与运行时模块

**功能定位**：把搭建好的应用变成可被外部调用的服务。

#### 2.7.1 应用发布

- **输入**：应用 ID + 当前画布 JSON
- **处理**：
  1. 冻结当前画布为版本快照（生成新 `releaseVersion`）
  2. 生成对外 API Key（前缀 `app-` + 随机字符串）
  3. 生成 iframe 嵌入代码（采用 embed token 鉴权，见 §2.7.3）
- **输出**：API 地址 + API Key + iframe 代码
- **引入版本**：MVP / 完善版（灰度发布）

#### 2.7.2 对外调用 API

- **输入**：外部系统的 HTTP 请求（含 API Key 或 embed token、用户输入）
- **处理**：
  1. 网关校验鉴权凭证、限流（Redis 令牌桶）
  2. 加载对应应用的画布版本快照
  3. 交给流程引擎执行
  4. 记录调用日志
- **输出**：
  - 阻塞模式：JSON 结果
  - 流式模式：SSE 事件流（规范见 §3.5）
- **鉴权双轨**：服务端调用用 `app-` API Key（CORS 禁止）；浏览器/iframe 直调用 embed token（CORS 按来源域白名单）。详见 §4.2。
- **引入版本**：MVP

#### 2.7.3 iframe 对话窗口与 embed token 鉴权

**功能定位**：提供可嵌入网页的聊天窗口，且不在浏览器暴露永久 API Key。

- **输入**：接入方在**服务端**用 `appId` 换取 embed token
- **处理**（embed token 流程）：
  1. 接入方服务端调用 `POST /openapi/v1/embed/token`（见 §3.4.10），用 `app-` API Key 鉴权，校验 `appId` 与来源域白名单，签发短时 `embedToken`（JWT，有效期 5min，可续期见 §3.4.12）
  2. iframe 前端通过 URL hash 或 `postMessage` 携带 `embedToken`（**不放 URL query**，避免日志/Referer 泄露）
  3. iframe 内聊天调用 `/openapi/v1/chat-messages` 时用 `Authorization: Bearer <embedToken>`；**服务端二次校验 embedToken 内绑定的 `origin` 与请求 `Origin` 头一致**，限流按 embedToken 维度更严
  4. **`app-`** **API Key 严禁出现在浏览器前端代码**，仅限服务端到服务端调用
- **输出**：可交互的聊天窗口
- **引入版本**：MVP（iframe 容器）/ V1（embed token 鉴权流程）

#### 2.7.4 版本管理

- **输入**：用户选择切换版本、回滚
- **处理**：更新"当前生效 `releaseVersion`"字段（画布草稿 `canvasVersion` 不受影响）
- **输出**：立即生效的版本变更
- **引入版本**：MVP（回滚）/ 完善版（灰度）

#### 2.7.5 多轮对话记忆（V2）

**功能定位**：对话型应用跨请求维持上下文。

- **输入**：用户消息、`conversationId`（可空）
- **处理**：
  1. `conversationId` 为空时服务端生成并返回；非空时加载该会话历史
  2. 按应用配置的记忆策略组装上下文：
     - **窗口策略**：保留最近 N 轮（默认 10）
     - **摘要策略**：超阈值轮次由 LLM 压缩为摘要前置
     - **Token 预算策略**：按模型上下文上限裁剪，超限触发摘要或截断
  3. 会话历史持久化至 PostgreSQL，热数据缓存至 Redis
- **输出**：含上下文的回答、`conversationId`、`messageId`
- **应用配置**：应用级"单轮 / 多轮"模式开关；多轮模式可选记忆策略与参数
- **隐私与生命周期**：会话保留期可配（默认 30 天），超期异步清理
- **引入版本**：V2

***

### 2.8 可观测与调试模块

**功能定位**：记录每一次执行的详细过程，便于调试与审计。

#### 2.8.1 执行日志记录

- **输入**：引擎在节点执行前后的打点事件
- **处理**：异步写入 `execution_log` 表，包含 traceId / nodeId / 输入 / 输出 / 耗时 / 状态 / 错误堆栈 / Token 消耗
- **输出**：结构化日志
- **引入版本**：MVP

#### 2.8.2 执行详情查看

- **输入**：用户在管理页选择某次执行 traceId
- **处理**：查询该 trace 下所有 span，按时间轴组织
- **输出**：可视化的执行时间轴 + 每个节点的完整输入输出
- **引入版本**：MVP

#### 2.8.3 Token 与成本统计

- **输入**：LLM 节点返回的 usage 字段
- **处理**：按应用 / 用户 / 时间维度聚合
- **输出**：统计图表（ECharts）
- **引入版本**：V1

#### 2.8.4 审计日志

- **输入**：工具调用、发布操作、危险操作
- **处理**：写入独立审计表，采用\*\*仅追加（append-only）\*\*模式--应用层不提供修改/删除接口；数据库层面不做 WORM 级防篡改保证。如需更强防篡改可未来接入只读存储或哈希链。
- **输出**：审计日志查询页
- **引入版本**：V1

***

### 2.9 平台基础模块

**功能定位**：提供用户、权限、密钥等通用底座能力。

#### 2.9.1 用户认证

- **输入**：用户名 + 密码
- **处理**：采用 **Sa-Token 的** **`jwt-simple`** **模式**--Sa-Token 生成 JWT 格式 token，无状态校验，不依赖 Redis 存会话；Refresh Token 同为 JWT，其 `jti` 存 Redis 用于吊销（黑名单）与旋转刷新（见 §3.2.1）
- **输出**：登录令牌
- **已知限制**：无状态模式下 access token 不入存储，泄露后只能等其自然过期（2h）无法主动吊销；对高危操作（发布、密钥修改、危险工具确认）强制更短 access TTL 或二次验证。
- **引入版本**：MVP（登录）/ V1（refresh 旋转、黑名单）

#### 2.9.2 RBAC 权限管理

- **输入**：管理员配置的用户 - 角色 - 菜单 - 按钮关系
- **处理**：请求拦截时校验当前用户是否拥有该 API 或菜单的权限；用户可持多角色，权限取并集
- **输出**：允许 / 拒绝
- **引入版本**：MVP（简化）/ V1（完整四级）

#### 2.9.3 密钥库

- **输入**：模型 API Key、工具凭证
- **处理**：AES-256 加密后存 PostgreSQL，使用时解密；日志脱敏不打印明文
- **主密钥（KEK）管理**：KEK 从环境变量 `APP_KEK` 注入，**不落 `application.yml` 明文、不与密文同库**，不提供硬编码默认值；支持通过环境变量轮换。
- **输出**：安全的密钥读写能力
- **引入版本**：MVP

#### 2.9.4 系统设置

- **输入**：管理员在系统设置页修改的默认模型、默认 Embedding、限流阈值等
- **处理**：写入配置表，热加载
- **输出**：全局生效的配置
- **引入版本**：MVP

***

### 2.10 版本分层与交付路线

**功能定位**：明确项目规模上限与递进路径，控制毕设范围。

> **重要认知**：完善版是理论目标态/上限，非交付承诺。每层是"可演示、可交付"的完整子集；真正交付落在哪一层由毕设周期决定。分层让"逼近目标"有明确路径。

| 层级      | 定位                   | 一句话目标                                       | 演示故事覆盖          |
| ------- | -------------------- | ------------------------------------------- | --------------- |
| **MVP** | 核心闭环（地板）             | 可视化编排 + 引擎执行 + LLM + RAG 问答 + 发布为 API，单轮确定性 | 故事 1、2，故事 3 简化版 |
| **V1**  | 节点完善 + 工具系统 + 安全     | 补全逻辑/扩展节点、工具注册与调用、人工确认（同步）、on\_error 错误分支、审计、iframe 鉴权、rerank | 故事 3 完整版、故事 4（同步确认）、故事 6 |
| **V2**  | Agent + 多轮记忆 + 高级控制流 | Agent 自主决策、迭代、多轮对话与会话管理        | 故事 4（Agent 部分）            |
| **完善版** | 天花板（MCP + 监控 + 灰度 + 异步挂起）   | MCP 兼容、语义切片、灰度发布、Prometheus 可观测、人工确认异步挂起-恢复（跨重启）             | 故事 7 + 探索性能力    |

各功能点的引入版本已标注于 §2.1–§2.9 各条目末尾。**完善版 = 全部层需求之和**。

**不纳入完善版（留路线图）**：多租户、Milvus 切换、MQ 接入、Agent 多模型协作、MCP Server 侧、人工确认多级会签。

***

## 3. 外部接口需求

### 3.1 接口总体约定

| 项目         | 约定                                                 |
| ---------- | -------------------------------------------------- |
| **协议**     | HTTP/1.1、HTTPS（生产）；SSE 用于流式；WebSocket 不使用          |
| **架构风格**   | RESTful（资源命名）+ RPC 风格补充（工作流触发等动作型接口）               |
| **数据格式**   | 请求与响应统一 JSON，字符编码 UTF-8；文件上传 `multipart/form-data` |
| **接口前缀**   | 平台内部：`/api/v1/**`；对外应用：`/openapi/v1/**`            |
| **时间格式**   | ISO 8601（`2026-07-24T10:30:00+08:00`）              |
| **命名风格**   | 请求参数与响应字段一律 **camelCase**（内部与对外统一）；节点 `type` 代码为枚举标识符，可含驼峰多词（见 §2.2.3） |
| **API 文档** | Knife4j 自动生成，路径 `/doc.html`                        |

### 3.2 认证方式

系统采用**双轨认证**：

#### 3.2.1 平台内部接口（管理台使用）

- **协议**：JWT Bearer Token
- **实现**：Sa-Token `jwt-simple` 模式
- **获取方式**：`POST /api/v1/auth/login`
- **刷新方式**：`POST /api/v1/auth/refresh`（携带 refreshToken，旋转签发新 access/refresh token，旧 refresh 失效；refresh 的 `jti` 存 Redis 支持吊销）
- **传递方式**：`Authorization: Bearer <accessToken>`
- **有效期**：Access Token 2 小时，Refresh Token 7 天

#### 3.2.2 对外应用调用接口（业务系统集成）

对外接口鉴权分两类：

**(a) 服务端调用**：

- **协议**：App API Key
- **格式**：`app-<32位随机字符>`
- **传递方式**：`Authorization: Bearer <appApiKey>`
- **粒度**：**应用 : API Key = 1:N**（一个应用可持多个 Key，每个 Key 反查唯一应用），可独立启用/禁用/限流
- **CORS**：默认禁止跨域（服务端调用无需 CORS）

**(b) 浏览器 / iframe 直调**：

- **协议**：embed token（短时 JWT，见 §2.7.3）
- **获取方式**：接入方服务端调用 `POST /openapi/v1/embed/token`
- **传递方式**：`Authorization: Bearer <embedToken>`
- **CORS**：按应用配置的来源域白名单放行
- **约束**：`app-` API Key 严禁出现在浏览器前端代码

> 应用 : API Key = 1:N，Key 反查唯一应用，故对外调用请求体不再传 `appId`（见 §3.4.7）。

### 3.3 统一响应结构

所有非流式接口统一响应体：

```json
{
  "code": 0,
  "message": "success",
  "data": { },
  "traceId": "tr_2026072410000001"
}
```

**traceId 格式**：`tr_` + yyyyMMdd + 8 位日序列，如 `tr_2026072410000001`（全文统一此一种格式）。

**状态码约定（双通道映射）**：HTTP 状态码语义化返回（REST 合规），业务 code 在 body 提供更细粒度，二者一一映射。

| HTTP | 业务 code | 含义             |
| ---- | ------- | -------------- |
| 200  | 0       | 成功             |
| 400  | 40001   | 参数错误           |
| 401  | 40101   | 未登录 / Token 失效 |
| 403  | 40301   | 无权限            |
| 404  | 40401   | 资源不存在          |
| 409  | 40901   | 版本冲突（乐观锁）/ 已恢复 |
| 429  | 42901   | 限流             |
| 500  | 50001   | 服务端异常          |
| 502  | 50002   | 上游 LLM 服务异常    |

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
    "accessToken": "eyJhbGci...",
    "refreshToken": "eyJhbGci...",
    "expiresIn": 7200,
    "user": { "id": 1, "username": "admin", "roles": ["admin"] }
  },
  "traceId": "tr_2026072410000001"
}
```

> `roles` 为数组以匹配 RBAC 多角色（§2.9.2），MVP 单角色场景数组长度为 1。

#### 3.4.2 保存画布

```
PUT /api/v1/apps/{appId}/canvas
Authorization: Bearer <accessToken>
Content-Type: application/json

Request:
{
  "canvasVersion": 2,
  "canvasJson": {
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
{
  "code": 0,
  "message": "success",
  "data": { "canvasVersion": 3, "savedAt": "2026-07-24T10:30:00+08:00" },
  "traceId": "tr_2026072410000002"
}

Response 409（版本冲突）:
{
  "code": 40901,
  "message": "画布版本冲突，请刷新后重试",
  "data": { "currentCanvasVersion": 3, "savedAt": "2026-07-24T10:29:00+08:00" },
  "traceId": "tr_2026072410000003"
}
```

> `canvasVersion` 为画布草稿乐观锁字段（区别于发布快照 `releaseVersion`，见 §3.4.6）：首次保存不传；请求 `canvasVersion` 与服务端不匹配返回 40901；匹配或首次保存成功后返回新 `canvasVersion`。节点 `type` 代码见 §2.2.3。

#### 3.4.3 试运行（SSE 流式）

```
POST /api/v1/apps/{appId}/debug/run
Authorization: Bearer <accessToken>
Accept: text/event-stream
Content-Type: application/json

Request:
{ "inputs": { "query": "介绍下我们公司的请假制度" } }

Response 200 (Content-Type: text/event-stream):
event: workflowStarted
data: {"traceId":"tr_2026072410000011","startedAt":"..."}

event: nodeStarted
data: {"nodeId":"n2","nodeType":"llm","startedAt":"..."}

event: textChunk
data: {"nodeId":"n2","text":"根据"}

event: textChunk
data: {"nodeId":"n2","text":"公司的请假"}

event: nodeFinished
data: {"nodeId":"n2","output":{"text":"根据公司的请假制度..."},"usage":{"promptTokens":120,"completionTokens":85},"elapsedMs":1820}

event: workflowFinished
data: {"traceId":"tr_2026072410000011","result":{"answer":"..."},"totalElapsedMs":2100}
```

> 试运行推送全部事件（含节点级事件，带 `nodeId`）；对外流式仅推送工作流级事件与 textChunk，见 §3.4.8、§3.5。

#### 3.4.4 知识库上传文档

```
POST /api/v1/knowledge/{kbId}/documents
Authorization: Bearer <accessToken>
Content-Type: multipart/form-data

form-data:
  file: <binary>
  splitStrategy: "recursive"
  chunkSize: 500
  chunkOverlap: 50

Response 200:
{
  "code": 0,
  "message": "success",
  "data": {
    "docId": "doc_2026072400001",
    "filename": "员工手册.pdf",
    "status": "parsing",
    "sizeBytes": 204800
  },
  "traceId": "tr_2026072410000004"
}
```

#### 3.4.5 知识检索命中测试

```
POST /api/v1/knowledge/{kbId}/retrieval-test
Authorization: Bearer <accessToken>
Content-Type: application/json

Request:
{
  "query": "年假有几天",
  "topK": 5,
  "scoreThreshold": 0.5,
  "rerankEnabled": true
}

Response 200:
{
  "code": 0,
  "message": "success",
  "data": {
    "records": [
      {
        "chunkId": "ck_001",
        "docId": "doc_2026072400001",
        "content": "员工入职满一年可享受5天年假……",
        "score": 0.87,
        "metadata": { "filename": "员工手册.pdf", "page": 12 }
      }
    ]
  },
  "traceId": "tr_2026072410000005"
}
```

#### 3.4.6 发布应用

```
POST /api/v1/apps/{appId}/publish
Authorization: Bearer <accessToken>

Response 200:
{
  "code": 0,
  "message": "success",
  "data": {
    "releaseVersion": 3,
    "apiKey": "app-a1b2c3d4e5f6...",
    "endpoint": "https://xxx.com/openapi/v1/chat-messages",
    "embedEndpoint": "https://xxx.com/openapi/v1/embed/token",
    "iframeSnippet": "<iframe src='https://xxx.com/chat/embed' width='400' height='600'></iframe>"
  },
  "traceId": "tr_2026072410000006"
}
```

> `releaseVersion` 为发布快照版本号，与画布草稿 `canvasVersion`（§3.4.2）为不同计数器。iframe 不再在 URL 携带 appId / apiKey；接入方需通过 §3.4.10 获取 embed token 后以 hash/postMessage 注入 iframe。

#### 3.4.7 对外调用应用（阻塞模式）

```
POST /openapi/v1/chat-messages
Authorization: Bearer app-a1b2c3d4e5f6...
Content-Type: application/json

Request:
{
  "inputs": { "query": "帮我查一下1001号订单" },
  "user": "external_user_001",
  "responseMode": "blocking",
  "conversationId": null
}

Response 200:
{
  "code": 0,
  "message": "success",
  "data": {
    "appId": "app_20260724_001",
    "answer": "订单1001已于昨日发货，物流单号SF123456。",
    "conversationId": "conv_20260724_abc",
    "messageId": "msg_20260724_001",
    "metadata": {
      "usage": {"promptTokens":210,"completionTokens":42,"totalPriceCny":0.003},
      "retrieverResources": []
    },
    "createdAt": "2026-07-24T10:35:00+08:00"
  },
  "traceId": "tr_2026072410000007"
}
```

> 请求体不再传 `appId`（应用 : API Key = 1:N，Key 反查唯一应用）；响应可返回 `appId` 供调用方确认。

#### 3.4.8 对外调用应用（流式模式）

```
POST /openapi/v1/chat-messages
Authorization: Bearer app-a1b2c3d4e5f6...   (服务端调用)
Accept: text/event-stream

Request: { ..., "responseMode": "streaming" }

Response 200 (Content-Type: text/event-stream):
event: workflowStarted
data: {"traceId":"tr_2026072410000013","startedAt":"..."}

event: textChunk
data: {"text":"订单"}

event: textChunk
data: {"text":"1001已"}

event: workflowFinished
data: {"traceId":"tr_2026072410000013","conversationId":"conv_xxx","messageId":"msg_xxx","result":{"answer":"订单1001已发货..."},"totalElapsedMs":1500}
```

> 对外流式仅推送工作流级事件（`workflowStarted` / `workflowFinished` / `workflowFailed`）与 `textChunk`（仅 `text` 文本块，**不含 nodeId**）；`nodeStarted` / `nodeFinished` / `agentThought` / `toolCall` 等节点级事件仅在试运行（§3.4.3）推送，避免向外部调用方暴露内部编排结构（节点数/类型/usage）。统一 SSE 事件规范见 §3.5。

#### 3.4.9 查询执行日志

```
GET /api/v1/logs/traces/{traceId}
Authorization: Bearer <accessToken>

Response 200:
{
  "code": 0,
  "message": "success",
  "data": {
    "traceId": "tr_2026072410000011",
    "appId": "app_20260724_001",
    "status": "success",
    "totalElapsedMs": 2100,
    "spans": [
      {
        "nodeId": "n1", "nodeType": "start",
        "input": {}, "output": {"query":"..."},
        "elapsedMs": 5, "status": "success"
      },
      {
        "nodeId": "n2", "nodeType": "llm",
        "input": {...}, "output": {"text":"..."},
        "usage": {"promptTokens":120,"completionTokens":85},
        "elapsedMs": 1820, "status": "success"
      }
    ]
  },
  "traceId": "tr_2026072410000008"
}
```

#### 3.4.10 获取嵌入式会话令牌（embed token）

```
POST /openapi/v1/embed/token
Authorization: Bearer app-a1b2c3d4e5f6...
Content-Type: application/json

Request:
{
  "appId": "app_20260724_001",
  "origin": "https://hr.example.com"
}

Response 200:
{
  "code": 0,
  "message": "success",
  "data": {
    "embedToken": "eyJhbGci...",
    "expiresIn": 300
  },
  "traceId": "tr_2026072410000009"
}
```

> 接入方须在**服务端**用 `app-` API Key 鉴权调用此接口（不在浏览器暴露 API Key）；返回的 embedToken 供浏览器/iframe 调用 §3.4.7/§3.4.8。`origin` 须在应用配置的来源域白名单内，且会被绑定进 embedToken；后续 `/openapi/v1/chat-messages` 端会二次校验请求 `Origin` 头与 token 内绑定 origin 一致（见 §2.7.3）。

#### 3.4.11 刷新令牌

```
POST /api/v1/auth/refresh
Authorization: Bearer <refreshToken>

Response 200:
{
  "code": 0,
  "message": "success",
  "data": {
    "accessToken": "eyJhbGci...",
    "refreshToken": "eyJhbGci...",
    "expiresIn": 7200
  },
  "traceId": "tr_2026072410000010"
}
```

> 旋转刷新：签发新 access/refresh token，旧 refresh token 失效（`jti` 加入 Redis 黑名单）。

#### 3.4.12 刷新嵌入式会话令牌

```
POST /openapi/v1/embed/refresh
Authorization: Bearer <embedToken>
Content-Type: application/json

Response 200:
{
  "code": 0,
  "message": "success",
  "data": {
    "embedToken": "eyJhbGci...",
    "expiresIn": 300
  },
  "traceId": "tr_2026072410000012"
}
```

> 携带尚未过期的 embedToken 换取新 token（绑定同一 origin）；接入方也可直接重新调用 §3.4.10 重新签发。

#### 3.4.13 提交人工确认决策（恢复工作流）

```
POST /api/v1/workflow-runs/{runId}/resume
Authorization: Bearer <accessToken>
Content-Type: application/json

Request:
{
  "taskId": "ht_202607240001",
  "decision": "approve",
  "comment": "同意更新订单状态",
  "resumeToken": "rt_abc123def456",
  "modifiedInputs": {}
}

Response 200:
{
  "code": 0,
  "message": "success",
  "data": {
    "runId": "run_20260724_001",
    "status": "running",
    "taskId": "ht_202607240001",
    "decidedAt": "2026-07-24T10:36:00+08:00"
  },
  "traceId": "tr_2026072410000014"
}

Response 409（已恢复 / 任务非 pending / resumeToken 失效）:
{
  "code": 40901,
  "message": "任务已处理或 resumeToken 失效",
  "data": { "taskId": "ht_202607240001", "currentStatus": "approved" },
  "traceId": "tr_2026072410000014"
}
```

> `resumeToken` 一次性，恢复成功后立即失效（防重放）；`decision` 须在节点 `branchOptions` 内；恢复流程见 §2.3.5。

#### 3.4.14 人工任务待办列表

```
GET /api/v1/human-tasks?status=pending&page=1&size=20
Authorization: Bearer <accessToken>

Response 200:
{
  "code": 0,
  "message": "success",
  "data": {
    "total": 1,
    "list": [
      {
        "taskId": "ht_202607240001",
        "runId": "run_20260724_001",
        "appId": "app_20260724_001",
        "appName": "订单助手",
        "nodeId": "nApprove",
        "prompt": "AI 请求执行：更新订单 1001 状态为 completed，是否允许？",
        "branchOptions": ["approve","reject"],
        "status": "pending",
        "deadline": "2026-07-25T10:35:00+08:00",
        "createdAt": "2026-07-24T10:35:00+08:00"
      }
    ]
  },
  "traceId": "tr_2026072410000015"
}
```

#### 3.4.15 取消挂起的工作流

```
POST /api/v1/human-tasks/{taskId}/cancel
Authorization: Bearer <accessToken>
Content-Type: application/json

Request: { "reason": "操作有误，取消" }

Response 200:
{
  "code": 0,
  "message": "success",
  "data": { "runId": "run_20260724_001", "status": "terminated" },
  "traceId": "tr_2026072410000016"
}
```

> 取消后 `workflow_run.status` 置 `terminated`，对应 `human_task` 置 `rejected`（reason=取消）。

### 3.5 SSE 事件规范

对外调用与试运行接口的 SSE 事件遵循**统一格式**（不再区分两套），但**适用事件子集不同**：试运行推送全部事件；对外流式仅推送工作流级事件与 `textChunk`（见 §3.4.8）。

| event 类型             | 说明                      | 适用场景    | 引入版本 |
| ------------------ | ----------------------- | ------- | ---- |
| `workflowStarted`  | 工作流开始（含 traceId）        | 试运行 + 对外 | MVP  |
| `nodeStarted`      | 节点开始（含 nodeId）          | 试运行     | MVP  |
| `textChunk`        | LLM 逐字输出（试运行含 nodeId / 对外仅 text） | 试运行 + 对外 | MVP  |
| `nodeFinished`     | 节点完成（含 nodeId、usage）    | 试运行     | MVP  |
| `workflowFinished` | 整体完成（含 traceId）          | 试运行 + 对外 | MVP  |
| `workflowFailed`   | 执行失败（含 traceId）         | 试运行 + 对外 | MVP  |
| `workflowSuspended`| 挂起待人工（含 traceId、taskId、prompt） | 试运行 + 对外 | V1   |
| `workflowResumed`  | 恢复继续（含 traceId）         | 试运行 + 对外 | V1   |
| `workflowTimeout` | 人工确认超时（含 traceId）       | 试运行 + 对外 | 完善版  |
| `agentThought`     | Agent 思考（含 nodeId）      | 试运行     | V2   |
| `toolCall`         | 工具调用事件（含 nodeId）        | 试运行     | V2   |
| `ping`             | 心跳（每 15s）               | 试运行 + 对外 | MVP  |

事件名一律 camelCase。**工作流级事件**（`workflowStarted` / `workflowFinished` / `workflowFailed` / `workflowSuspended` / `workflowResumed` / `workflowTimeout`）data 含 `traceId`；**节点级事件**（`nodeStarted` / `textChunk`（试运行）/ `nodeFinished` / `agentThought` / `toolCall`）不含 `traceId`，归属其外层工作流。

**鉴权失败处理**：建连前鉴权失败返回 HTTP 401（不建连）；建连后业务错误推送 `workflowFailed` 事件。

### 3.6 前后端通信整体拓扑

```
浏览器 ──HTTPS/JSON──► SpringBoot 平台 API (JWT 鉴权)
浏览器 ──SSE────────► SpringBoot 试运行 API
外部业务系统 ──HTTPS/JSON──► SpringBoot 对外 API (API Key 鉴权, CORS 禁止)
浏览器/iframe ──HTTPS/JSON──► SpringBoot 对外 API (embed token 鉴权, CORS 白名单)
浏览器/iframe ──SSE────────► SpringBoot 对外流式 API
SpringBoot ──HTTP───► 云端 LLM API（DeepSeek / 通义等）
SpringBoot ──JDBC──► PostgreSQL（业务数据 + pgvector 向量）/ Redis（缓存/会话/限流/挂起索引）
```

***

## 4. 非功能需求

### 4.1 性能需求

| 指标       | 目标值               | 说明                          |
| -------- | ----------------- | --------------------------- |
| 平台侧处理开销  | ≤ 200ms（P95）      | 从收到请求到向上游 LLM 发出首个请求的耗时，可验收 |
| 端到端首字延迟  | 监控指标，不作为验收硬指标     | 含上游 LLM，受网络与模型影响            |
| 知识库检索响应  | ≤ 500ms（万级片段，P95） | 单次向量检索                      |
| 画布保存响应   | ≤ 200ms（P95）      | 单份画布 JSON < 1MB             |
| 简单工作流端到端 | ≤ 3s（1 个 LLM 节点）  | 不含 LLM 生成时间                 |
| 单机并发     | 支持 ≥ 20 并发执行      | 毕设演示级                       |
| 文档解析     | 100 页 PDF ≤ 60s   | 异步任务                        |

### 4.2 安全性需求

- **传输安全**：生产环境强制 HTTPS，禁用 TLS 1.0/1.1。
- **认证鉴权**：JWT + Sa-Token（jwt-simple 模式）；对外接口双轨鉴权（API Key 服务端 / embed token 浏览器）。
- **权限控制**：RBAC 四级（用户-角色-菜单-按钮），最小权限原则，多角色取并集。
- **密钥保护**：所有 API Key、模型密钥 AES-256 加密存储；日志脱敏，不打印明文。**`app-`** **API Key 严禁出现在浏览器前端代码**。KEK 从环境变量注入，不落盘、不与密文同库（见 §2.9.3）。
- **输入校验**：所有请求参数使用 Spring Validation；SQL 使用 MyBatis 预编译，禁止字符串拼接。
- **参数注入防护**：Prompt 中的用户输入做安全过滤，工具参数强 JSON Schema 校验。
- **SSRF 防护**：HTTP 请求节点、工具调用、Agent 自主调用工具等**所有出站请求**统一经 `OutboundRequestValidator`：出站 URL 须命中应用/全局白名单；禁止私网（`10/8`、`172.16/12`、`192.168/16`、`127/8`）与元数据地址（`169.254.169.254`）、`file`/`localhost`；DNS 解析后二次校验解析 IP（防 DNS 重绑定）；出站超时硬上限 30s。
- **输出侧 XSS 防护**：iframe 聊天窗渲染 LLM/Markdown 输出前，统一经 DOMPurify 净化（白名单标签/属性）；RAG 召回内容拼入 Prompt 前同样净化；默认按受限 Markdown 渲染，禁用原始 HTML 与内联脚本。
- **代码节点沙箱**：Aviator 表达式执行禁用反射（`USE_REFLECT`）、模块加载（`LOAD_MODULE`）、系统方法与 `Runtime`/`Process` 访问，仅开放纯计算与字符串函数（配置白名单函数表），防表达式注入导致 RCE。
- **危险操作护栏**：分级标签（只读/写入/危险），危险工具必须人工确认。
- **审计追溯**：所有工具调用、发布、权限变更、危险操作留痕；审计日志采用 append-only 模式，应用层不提供修改/删除接口，数据库层面不做 WORM 级防篡改保证。
- **限流防刷**：对外接口按 API Key / embedToken 限流（默认 60 QPM），登录接口按 IP 限流。
- **文件上传**：扩展名白名单（pdf/docx/txt/md）+ MIME 类型一致性校验 + 大小限制 ≤ 50MB；**不进行病毒扫描**（如需可未来集成 ClamAV）。
- **CORS**：管理台按白名单；对外接口按鉴权类型分--服务端调用（API Key）默认禁止跨域，浏览器直调（embed token）按应用配置的来源域白名单放行。
- **iframe 鉴权**：iframe 不在 URL 携带 appId/apiKey；通过 §3.4.10 获取短时 embed token，以 hash/postMessage 注入；详见 §2.7.3。

### 4.3 可靠性需求

- **服务可用性**：核心 API 目标 99% 可用（毕设级别，非严格 SLA）。
- **上游容错**：LLM 调用失败自动重试（Resilience4j 指数退避，最多 3 次），仅对 429/5xx/超时重试，400 不重试。
- **超时保护**：单节点执行、整体执行、外部 HTTP 调用、人工确认挂起均有超时，防止长时间挂起。
- **循环上限**：Agent 循环、迭代节点、工具调用总数均有硬上限，防止逃逸。
- **数据一致性**：画布保存采用版本号乐观锁（请求体 `canvasVersion` 字段实现 If-Match 语义），并发编辑不覆盖；冲突返回 40901。
- **挂起可恢复性**：完善版人工确认挂起时上下文持久化至 PostgreSQL，服务重启后可重建挂起索引并恢复（见 §2.3.5）。
- **备份恢复**：PostgreSQL 定时全量备份；上传文档保留原文件。

### 4.4 可维护性需求

- **代码规范**：后端遵循阿里 Java 开发手册；前端遵循 Vue 官方风格指南 + ESLint + Prettier。
- **分层架构**：Controller / Service / Repository 严格分层；节点作为 SPI 插件式扩展。
- **配置外置**：所有可变配置放 `application.yml` 或数据库配置表，不硬编码。
- **接口文档**：Knife4j 自动同步；关键接口手写示例。
- **日志规范**：SLF4J + Logback，MDC 携带 traceId；异常统一处理器。
- **测试覆盖**：**核心引擎类（流程引擎、节点执行、变量解析、DAG 校验、挂起-恢复）JaCoCo 行覆盖率 ≥ 60%**；服务层不强制；统计以 JaCoCo 报告为准。

### 4.5 可扩展性需求

- **节点热插拔**：新增节点只需实现 `Node` 接口 + 加 `@NodeType` 注解，无需改动引擎。
- **模型可扩展**：新接一家 LLM 只需实现 `ChatModel` 或走 OpenAI 兼容协议配置。
- **工具可扩展**：支持三种注册方式（注解 / 手动 / OpenAPI 导入）+ MCP 接入，业务侧零改动。
- **向量库可替换**：Repository 层抽象接口，可从 pgvector 切换到 Milvus（路线图）。

### 4.6 可观测性需求

- **执行追踪**：每次执行完整 Trace / Span 记录，UI 时间轴可视化；挂起-恢复过程同样纳入 Trace。
- **系统监控**：Micrometer 暴露 `/actuator/prometheus`，可对接 Grafana（完善版）。
- **健康检查**：`/actuator/health` 包含 PostgreSQL / Redis / pgvector / 上游 LLM 连通性。
- **端点鉴权**：`/actuator/**` 端点纳入 RBAC 鉴权或仅内网放行；`/actuator/health` 可降级为仅暴露 `status`（不含组件详情）供探活；生产禁止裸暴露 prometheus / health 详情。
- **成本可视**：Token 消耗按应用 / 用户 / 时段聚合展示。

### 4.7 兼容性需求

- **浏览器**：Chrome 120+、Edge 120+、Firefox 120+；不支持 IE。
- **屏幕**：管理台桌面端 1366×768 起；iframe 对话窗口支持移动端自适应。
- **数据库**：PostgreSQL 15+（含 pgvector 0.5+）、Redis 6+。
- **JDK**：Java 21 LTS。

***

## 5. 用户故事

### 5.1 用户角色定义

| 角色                   | 说明                          |
| -------------------- | --------------------------- |
| **平台管理员**（Admin）     | 负责用户管理、模型配置、系统设置、审计查看       |
| **应用开发者**（Developer） | 平台主要使用者，搭建 AI 应用、管理知识库、发布应用 |
| **业务系统**（BizSystem）  | 已发布应用的调用方，通过 API Key 调用能力   |
| **终端用户**（EndUser）    | 通过 iframe 或业务系统前端与 AI 应用交互  |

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
> 5. 进入画布：拖入 Start 节点（定义 `query` 输入变量，nodeId 为 `nStart`）-> 拖入知识检索节点（nodeId 为 `nRetrieve`，选中"公司规章"知识库，topK=5）-> 拖入 LLM 节点（nodeId 为 `nLlm`，Prompt 里写"基于以下资料回答问题：`{{nRetrieve.chunks}}`\n\n问题：`{{nStart.query}}`"）-> 拖入 End 节点（输出 `{{nLlm.text}}`），用连线依次串起来；
> 6. 点"试运行"，输入"我入职半年可以请年假吗"，SSE 实时看到检索命中、LLM 逐字回答"根据员工手册第4章……"；
> 7. 点"发布"，系统返回 API 地址和 API Key；
> 8. 她在服务端用 API Key 换取 embed token 注入 iframe，把 iframe 代码贴到公司内网 HR 页面，几分钟后员工就能在页面上直接问 AI 请假问题了。

#### 故事 3：搭建"能查订单的业务助手"（Developer + BizSystem）

> 老李负责公司 MES 系统。他希望员工能用自然语言查订单状态。
>
> 1. 老李先在"工具管理"里点"导入 OpenAPI"，上传 MES 系统的 Swagger JSON，平台自动识别并注册了 12 个 REST 接口作为工具，他为 `queryOrderById` 打上"只读"标签，为 `updateOrderStatus` 打上"危险"标签；
> 2. 新建应用"订单助手"，画布：Start -> 参数提取节点（用 LLM 从用户输入中抽取 `orderId`）-> IF/ELSE（判断是否成功抽到）-> 是则接 HTTP 请求节点调 `queryOrderById` -> LLM 节点把 JSON 结果整理成自然语言 -> End；否则接一个 LLM 节点回复"请提供订单号" -> End；
> 3. 试运行输入"查一下1001号订单"，看到完整链路走通；
> 4. 发布，得到 API Key，交给业务系统的前端同事嵌入；
> 5. 之后员工在 MES 系统右下角小窗输入"我上周提的采购单啥情况了"，AI 就能自动查询并给出结果。

#### 故事 4：让 AI 能"帮我改数据"，但要人工确认（Developer）

> 小王进一步希望 AI 能改订单状态，但担心 AI 误操作。
>
> 1. 她在原"订单助手"应用中加入 Agent 节点，绑定 `queryOrderById`（只读）和 `updateOrderStatus`（危险）两个工具；
> 2. 因为 `updateOrderStatus` 是危险级，系统自动强制在其前面接一个"人工确认节点"；
> 3. 当员工说"把 1001 订单标记为已完成"时，Agent 决定调用 `updateOrderStatus`，执行到人工确认节点时暂停，前端弹出确认框显示"AI 请求执行：更新订单 1001 状态为 completed，是否允许？"，员工点"同意"后继续执行（试运行场景为 SSE 流内同步暂停-恢复；完善版支持异步挂起、人工待办与超时，见 §2.3.5）；
> 4. 每次操作在"审计日志"里都能查到：谁 / 何时 / 让 AI 做了什么 / 是否确认 / 结果。

#### 故事 5：出问题时定位（Developer）

> 有员工反馈"HR 助手回答不准"。小王进入"执行日志"，按用户 ID 筛选到该条会话的 traceId，点开详情：
>
> - 时间轴显示：知识检索节点耗时 320ms，召回了 5 段，最高分只有 0.42（低于阈值 0.5）；
> - LLM 节点因为没拿到有效资料，只能兜底回答；
> - 小王判断是知识库切片粒度问题，回到知识库调整 chunkSize 从 500 改为 300，重新向量化，再命中测试确认得分提升到 0.78，问题解决。

#### 故事 6：业务系统集成调用（BizSystem + EndUser）

> 公司官网前端同事拿到"HR 智能助手"的 API Key 后：
>
> 1. 在官网后端用 API Key 调用 embed token 接口换取短时 token，注入页面右下角悬浮聊天窗；
> 2. 用户点开输入问题，前端用 embed token 调用 `POST /openapi/v1/chat-messages`，设 `responseMode: streaming`；
> 3. 用户在页面上看到 AI 逐字回答，体验流畅；
> 4. 平台后台记录每次调用的 Token 消耗，月末老张能看到成本报表。

#### 故事 7：版本回滚（Developer）

> 小王为"HR 助手"改了 Prompt 想试试新效果，发布了 v4 版本。但线上反馈变差，她进入"版本管理"，一键回滚到 v3，业务系统无感知继续使用。

***

## 6. 附录

### 6.1 相关开源项目参考

| 项目          | 参考点                                            |
| ----------- | ---------------------------------------------- |
| Dify        | 产品形态、Chatflow/Workflow、Service API 协议、SSE 事件规范 |
| LangFlow    | 节点即组件的编辑器交互                                    |
| n8n         | 工作流执行引擎设计、凭证管理、人工节点（Wait/Human）                |
| LangChain4j | Java LLM 中间件、Tools、RAG 流水线                     |
| Langfuse    | Trace / Span / Generation 可观测模型                |
| RuoYi-Vue3  | 后台脚手架（持久层改 PG 适配）                              |

### 6.2 已决策记录表（原 TBD，全部裁决）

| 编号    | 问题                               | 裁决                            | 依据              |
| ----- | -------------------------------- | ----------------------------- | --------------- |
| 决策-01 | LLM 中间件 LangChain4j 还是 Spring AI | **LangChain4j**               | 已定，无待定          |
| 决策-02 | 是否支持多租户                          | **否**（留路线图）                   | 毕设单组织场景         |
| 决策-03 | 是否引入消息队列                         | **否**，用 `@Async`+线程池          | 毕设级异步足够         |
| 决策-04 | 是否实现 MCP 兼容                      | **纳入完善版**                     | 探索性能力           |
| 决策-05 | Agent 核心还是加分                     | **核心**（V2 引入）                 | 项目最大亮点          |
| 决策-06 | 存储方案                             | **PostgreSQL 统一**（含 pgvector） | 运维简化            |
| 决策-07 | 命名风格                             | **统一 camelCase**              | Java/Jackson 原生 |
| 决策-08 | 人工确认节点挂起-恢复层级                    | **V1 同步（试运行流内）/ 完善版异步持久化（跨重启）** | V1 保可演示、完善版达完整 | 

### 6.3 缩略语索引（同 1.3）

见"术语定义"章节。

### 6.4 修订记录

| 版本   | 日期         | 修订内容                                                                                                                                                                                                         | 修订人 |
| ---- | ---------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | --- |
| V1.0 | 2026-07-14 | 初稿                                                                                                                                                                                                           | 杨志宇 |
| V1.1 | 2026-07-24 | 漏洞修复方案与分层需求方案                                                                                                                                                                                                | 杨志宇 |
| V2.0 | 2026-07-24 | 按漏洞修复方案全量修订：统一 camelCase、存储 PG 统一、中间件 LangChain4j 定死、补 refresh/embed token 接口与 version 乐观锁、状态码双通道映射、SSE 事件统一、NodeOutput 契约扩展与内置节点 outputs schema、Agent 核心化、新增多轮对话记忆与 MCP 兼容、新增版本分层路线、审计措辞降级、浏览器基线提升、TBD 全部裁决 | 杨志宇 |
| V2.1 | 2026-07-24 | 基于 V2.0 对抗性复审修订（闭合 20 条）：拆分 canvasVersion/releaseVersion；统一 traceId 格式；澄清 API Key 1:N 措辞；消除 SSE traceId 与 error 分支版本矛盾；NodeOutput 增 status/suspension 并去 toolCalls 双处定义、iteration.items 改名；补节点 type 代码表、login roles 多值；新增 §2.3.5 人工确认挂起-恢复机制（完善版）与 resume/待办/取消接口、SSE 挂起/恢复/超时事件；补 SSRF/XSS 输出/Aviator 沙箱/KEK/actuator 鉴权等基础安全缓解；闭合 embed token 链路（Auth 头/origin 双校验/refresh 端点）；对外流式脱敏 nodeId | 杨志宇 |

***

**文档结束**
