# FlowMind

v1.1.0 在毕业设计交付版 v1.0.0 上扩展工作流节点，按[本地启动](#本地启动)运行单实例后端即可演示，无需公网部署。范围与验收条件见[开发计划](docs/development/05-开发计划.md)和[前端 UI/UX 设计说明书](docs/design/06-前端UI与交互设计说明书.md)。分批验证见 [M9 验收教程](docs/development/M9-验收教程.md)。

本地综合验收见 [M8 验收教程](docs/development/M8-验收教程.md)。使用单实例后端，重启时保留原数据卷、文档目录和加密主密钥。请勿在开发库执行停用在用模型、吊销在用密钥等破坏性测试。

## M10 · v1.1.0 工作流节点扩展

工作流从 7 类节点扩展到 11 类，沿用原画布格式和本地启动方式。[阶段计划](docs/development/M10-开发计划.md)列出范围与兼容性要求。[整体验收入口](docs/development/M10-验收教程.md#m10-7)汇总分项记录与整体确认结果。

M10-6 综合复核已通过。校园设备借用助手用独立副本串联四类新增节点，按固定库存判断可借数量。新旧流程对照与公开流式调用记录见 [M10 验收教程第 7 节](docs/development/M10-验收教程.md)。

在「编辑草稿 → 数据处理 → 模板转换」中插入上游变量，生成可复用的字符串 `text`。该节点不调用模型，输入中的模板标记不会再次求值。操作示例见 [M10 验收教程第 2 节](docs/development/M10-验收教程.md)。此功能尚未包含在 v1.0.0 中。

M10-3 已通过验收。在「编辑草稿 → 数据处理 → JSON 解析」中选择上游文本、对象或数组，按路径声明输出字段。例如把 `data.items[0].available` 映射为数字 `stock`，供条件分支和模板转换引用。输入最多 1 MiB、32 层。见 [M10 验收教程第 4 节](docs/development/M10-验收教程.md)。

M10-5 已通过验收。在「编辑草稿 → 智能处理 → 问题分类器」配置聊天模型、分类问题与 1～8 个类别，分别连接各类别及固定的“其他”出口。每次只执行命中路径，模型返回未知类别时运行失败。试运行和正式调用都可能计费。V12 将分类器纳入模型引用与退役通知。见 [M10 验收教程第 6 节](docs/development/M10-验收教程.md)。

M10-4 已通过验收。在「编辑草稿 → 智能处理 → 参数提取器」选择聊天模型并声明字段，可将“借两台投影仪，用三天”提取成设备名称、数量和天数。试运行和正式调用都可能计费。Flyway V11 已支持参数提取器，更新模型引用视图和通知函数。见 [M10 验收教程第 5 节](docs/development/M10-验收教程.md)。

## M7 发布与外部调用（v0.8.0）

在[我的应用](http://127.0.0.1:5173/#/apps)选择「发布与日志」，发布已保存的草稿。首次发布时请立即将一次性密钥保存到业务服务端。应用只存摘要和前缀，密钥丢失或泄露时请增发并吊销旧密钥。回滚只切换生效版本，保留草稿和密钥，已启动的调用继续使用原快照。

业务服务端通过 Bearer 应用密钥调用 `POST /openapi/v1/chat-messages`，提交 `inputs` 和 `responseMode`（`blocking` 或 `streaming`）。默认每把密钥每分钟 60 次。JSON 和 SSE 响应显式声明 UTF-8。仅当结束节点直接引用单个模型的文本时转发增量。凭 traceId 查询调用日志，节点详情保留 7 天，摘要保留 30 天。

继续使用数据库 V6 和画布协议 1.0。启动时会标记上次中断的运行，同一数据库仅启动一个后端实例。操作步骤、密钥轮换和调用示例见 [M7 验收教程](docs/development/M7-验收教程.md)。

## M6 分支、HTTP 与聚合（v0.7.0）

在[我的应用](http://127.0.0.1:5173/#/apps)编辑草稿。条件分支右上为真、右下为假。两条路径分别接到变量聚合节点，为每条入边选择一个完整变量引用。结束节点读取聚合结果，例如 `{{variableAggregator.merged}}`。试运行时，未选中的路径显示 SKIPPED，不调用模型、检索或业务接口。

管理员通过后端环境变量 `FLOWMIND_HTTP_URLS` 配置逗号分隔的完整公网 HTTPS 地址，默认不允许访问任何目标。精确匹配到路径，查询参数单独填写。仅支持 GET 和 POST，不跟随重定向，不重试。请勿在画布中填写凭据。单次请求最长 30 秒，受工作流剩余时间限制。沿用画布协议 1.0 和数据库 V6。

详见 [M6 验收教程](docs/development/M6-验收教程.md)及[订单回归样本](backend/flowmind-server/src/test/resources/m6-order.json)。样本中的模型 ID 和地址仅供模拟测试。

## M5 知识库与 RAG（v0.6.0）

启动单实例后端，Flyway 自动应用 V6。配置可持久化的 FLOWMIND_STORAGE 目录（默认 ~/.flowmind/documents），备份时同时保留原文件、数据库与模型主密钥。管理员准备 1024 维向量模型和聊天模型。

进入[知识库](http://127.0.0.1:5173/#/knowledge)创建库并上传 PDF、DOCX、TXT 或 MD，单文件最多 50 MB。文档就绪后测试检索。在工作流中连接开始 → 知识检索 → 大语言模型 → 结束，将问题和 chunks 插入提示词。模型到期后查看[站内通知](http://127.0.0.1:5173/#/notices)，在知识库中选择目标模型并确认迁移。切片正文将发送给目标服务，可能产生费用。

操作、异常恢复和集成测试见 [M5 验收教程](docs/development/M5-验收教程.md)。开发环境的 /v3/api-docs 包含知识库、文档、检索、迁移和通知接口。

## M4 可视化编辑与试运行（v0.5.0）

[M10-2a](docs/development/M10-验收教程.md) 已通过验收。编辑器直接试运行当前画布，旧客户端仍可按已保存版本调试。从 v1.0.0 升级时，首次启动后端将按顺序应用 Flyway V10～V12，日志列表和详情通过 debugLocal 区分临时画布和已保存草稿。

启动服务后从[我的应用](http://127.0.0.1:5173/#/apps)进入「编辑草稿」。添加开始、大语言模型、结束三个节点，依次连接右侧输出和左侧输入端口。选择聊天模型，在提示词插入开始变量，在结束模板插入模型文本。填写试运行输入，点击「开始试运行」。试运行不保存修改。主动保存时先校验版本，内容变化才升版。发生冲突时可取消重新加载，保留本地画布继续试运行。

详见 [M4 验收教程](docs/development/M4-验收教程.md)和[示例画布](frontend/src/workflow/sample.json)。真实模型调用可能计费。

## M3 工作流调试

开发者保存 Start → LLM → End 草稿后，使用登录令牌调用 `POST /api/v1/apps/{appId}/debug/run`，提交最新 canvasVersion 和 inputs。编辑器额外提交完整 canvas，此时 canvasVersion 表示加载时的基线，允许落后于已保存版本。使用首个 SSE 事件中的 traceId 调用 `GET /api/v1/logs/traces/{traceId}`。示例画布与失败用例见 [M3 验收教程](docs/development/M3-验收教程.md)。

## M2 模型管理

初次执行 scripts/init-env.ps1 会生成本地模型主密钥。已有 .env 且尚未设置主密钥时，在项目根目录运行一次 `./scripts/init-model-key.ps1`，然后重启后端。生产通过环境注入 FLOWMIND_MODEL_MASTER_KEY（32 个随机字节的 Base64 编码）。安全备份该值，丢失后无法解密已保存的供应商凭据。

管理员打开「模型管理」，选择用途，填写唯一配置名、模型 ID、服务地址和 API Key。测试连接只调用供应商，验证并设为默认会重新请求，均可能计费。两类配置均可并存。设为默认不改变已有绑定。开发者通过 GET /api/v1/models/available 获取可新绑定的 ACTIVE 配置。

管理员在已保存配置中查看依赖数，可计划停用、撤销、紧急停用或验证后重新启用。计划停用默认项时需选择替代项。宽限期内已有绑定仍能调用，到期拒绝新请求。紧急停用会尝试中断本进程在途请求。重新验证可能计费。刷新列表可核对最新状态。

POST /api/v1/models/{id}/lifecycle 使用列表返回的 planVersion，冲突时刷新后再操作。已有知识库保留原绑定，停用后需手动迁移。

FLOWMIND_MODEL_URLS 为逗号分隔的 HTTPS 服务根地址白名单，精确匹配。默认允许 https://api.deepseek.com 和 https://dashscope.aliyuncs.com/compatible-mode/v1 。若使用独立工作空间地址，须由部署方先核对并加入白名单。

### M2 验证

日常 scripts/check.ps1 使用本地模拟供应商。启动开发数据库及 Redis 后可按下文 M1 测试命令把 `-Dtest=M1IT` 改为 `"-Dtest=M1IT,M2IT"`，同时验证模型权限和数据库事务。

真实联调需向测试进程注入 DEEPSEEK_API_KEY 和 DASHSCOPE_API_KEY。以下命令会发起付费调用，不使用数据库中的密钥。仅记录非敏感字段，成功后将摘要补入开发计划。

```powershell
mvn -B -ntp -f backend/pom.xml -pl flowmind-ai -am -Dtest=ProviderIT "-Dsurefire.failIfNoSpecifiedTests=false" test
```

| 用途 | 实测模型 ID | 预期检查 | 实测状态 |
|---|---|---|---|
| DeepSeek 聊天 | deepseek-flash | 普通回答非空，增量拼接等于完整回答 | 2026-12-21 通过，增量共 20 字符 |
| 通义向量 | text-embedding-v4 | 1024 维，检索采用余弦相似度 | 2026-12-21 通过，向量范数有限且非零 |

## OpenAPI 与 Apifox

启动或重启 dev 后端后，在 [Knife4j](http://127.0.0.1:8080/doc.html) 查看接口。Apifox 桌面端进入「项目设置 → 导入数据 → 定时导入（绑定数据源）」，选择 OpenAPI 和本地客户端，填写 [JSON 数据源](http://127.0.0.1:8080/v3/api-docs)。若更改端口，同步修改数据源和环境前置 URL。生产环境关闭文档。

本地环境前置 URL 为 `http://127.0.0.1:8080`，路径已含 /api/v1。先调用 POST /api/v1/auth/login，将返回的 data.token 保存为本地私密变量 token，在 Bearer 认证中填写 `{{token}}`，避免重复添加 Bearer。健康检查与登录无需认证。请勿把凭证保存到共享示例。

首次启动时 Flyway 按顺序执行当前版本附带的迁移，已有库只应用待执行的迁移。应用检查切片表访问权限和 Redis PING。/api/health 仅表示 HTTP 服务可响应。

## 本地启动

首次启动前，在执行 java -jar 的 PowerShell 进程中注入 FLOWMIND_ADMIN_PASSWORD（12～128 个字符）。可使用以下命令避免密码写入命令历史。

~~~powershell
$env:FLOWMIND_ADMIN_PASSWORD = [Net.NetworkCredential]::new('', (Read-Host '首次管理员密码' -AsSecureString)).Password
~~~

没有管理员时，启动程序用此密码创建 admin。已有管理员不会重置密码。首次启动后从启动环境移除该变量，后续启动无需注入。未配置时跳过初始化。请勿把密码写入仓库。

使用 PowerShell 7、Docker Desktop（Linux 容器）、JDK 21、Maven 3.9、Node.js 24 和 pnpm 11.5.2。已有实例请保留 .env、模型主密钥和文档目录，启动前确认 5432、6379、8080、5173 端口没有冲突。同一开发库只启动一个后端。以下命令从仓库根目录执行。

```powershell
# 首次启动需要 Docker Desktop Linux 引擎。已有 .env 时保留原密码。
if (!(Test-Path .env)) { ./scripts/init-env.ps1 }
docker compose --env-file .env -f deploy/compose.yaml up -d --wait
if ($LASTEXITCODE) { throw 'Compose startup failed' }
mvn -f backend/pom.xml verify
if ($LASTEXITCODE) { throw 'Backend build failed' }
java -jar backend/flowmind-server/target/flowmind-server-0.1.0-SNAPSHOT.jar
```

在另一个终端启动前端。

```powershell
Set-Location frontend
pnpm install --frozen-lockfile
pnpm dev
```

打开 http://127.0.0.1:5173 登录。首次使用时，管理员配置并验证聊天模型和向量模型，设置默认项并创建开发者账号。切换开发者后按 [M9 演示步骤](docs/development/M9-验收教程.md#81-复验入口与输入) 操作。演示数据需在本地创建，真实调用可能计费。开发环境由 Vite 代理 /api，后端默认监听 127.0.0.1:8080。访问 /api/health 检查进程，访问 /doc.html 查看开发接口文档。

## 配置与验证

参照 .env.example 将变量设置到对应进程环境中。Spring 默认使用 dev，测试显式使用 test，prod 关闭文档与静态资源。修改 SERVER_PORT 时同步调整前端 API_TARGET。

在 PowerShell 运行 `./scripts/check.ps1` 执行 Maven 验证、锁文件安装、ESLint、Vitest、类型检查和生产构建。后端测试与 Maven 共用 JVM，避免当前 Windows 环境的测试子进程启动失败。

## 里程碑交付

使用 PowerShell 7、Git 2.38+ 和已启动的本地 Compose 服务。每次提交前手动关闭 FlowMind 后端。检查脚本发现打包 JAR 被占用时会提示，不会关闭进程或更改目录结构。

1. 确认整阶段人工验收通过，更新验收记录。核对当前功能分支、开发计划版本和所有待交付差异，仅暂存已审查的文件。未暂存的 Markdown 可留在工作区。其他未暂存或未跟踪的代码会阻止交付。
2. 运行准备命令。下例为参数格式，实际执行时替换为已验收的功能分支与计划版本。

```powershell
$release = @{ Feature = 'feature/m7-1-release'; Version = 'v0.8.0' }
./scripts/release.ps1 @release -Prepare
```

3. 准备通过后按任务提交，执行 `git status -sb` 和 `git diff --stat main...HEAD` 核对范围。脚本不自动暂存和提交。下列第一条命令会实际推送、合并和创建附注标签，第二条仅核验远程。

```powershell
./scripts/release.ps1 @release -Accepted
./scripts/release.ps1 @release -VerifyOnly
```

准备阶段运行 `scripts/check.ps1` 和 `scripts/check-integration.ps1`。完整验证记录位于本地 Git 元数据目录，绑定功能分支、版本、Git 文件树和环境指纹，有效期 4 小时。变更验证范围或过期后重新全量检查。集成到 develop 后运行 `./scripts/check-integration.ps1 -Smoke`，覆盖 StartupTest 和 M6IT。若合并内容与已验收的文件树不同，先回到功能分支处理差异并复验。

集成脚本使用本地 .env、临时 PostgreSQL 数据库和 Redis 逻辑库 14，请预留该库。完整回归发现后端的 M数字IT 测试，排除付费 ProviderIT。M5IT 仅在脚本创建的临时测试库中创建并清理随机 schema。仅在开发环境执行。

推送失败时脚本立即停止。按照输出先查远程引用，若提交已到达就跳过手动推送，否则执行给出的单条 `git push`。远程分歧时先核对，切勿强推。确认成功后以相同参数重新运行 `-Accepted`，已完成的步骤不会重复合并。可用 `./scripts/test-release.ps1` 在临时本地仓库演练失败和接续，不访问 GitHub。

## 数据服务

开发环境在仓库根目录启动，dev 自动读取 .env 中的三个密码，prod 从进程环境注入。数据库 flowmind 使用 PostgreSQL 17、pgvector 1.0.0 和 UTF-8，迁移账号 postgres，业务账号 flowmind。Redis 7.4 使用密码与 AOF。端口仅绑定 127.0.0.1。数据库和缓存分别保存在 flowmind_pgdata、flowmind_redisdata 命名卷。

首次初始化时 deploy/init.sql 创建业务账号，Flyway 迁移后授权。不要将 .env 提交到仓库或在已有卷上重新生成密码。修改 .env 不会重置数据库账号。已应用的迁移保持不变，后续变更追加新版本。

下列命令依次用于查看状态、验证已构建的后端和前端代理，以及按需停止服务。验证前确保 8080、5173 空闲，脚本结束时关闭其启动的两个进程。停止服务保留数据卷，勿追加 -v。

```powershell
docker compose --env-file .env -f deploy/compose.yaml ps
./scripts/verify-dev.ps1
docker compose --env-file .env -f deploy/compose.yaml down
```

## 2026-12-18 环境记录

Git 2.51.0、Java 21.0.4、Maven 3.9.8、Node 24.15.0、pnpm 11.5.2。Docker Desktop 4.103.0、Engine 29.10.2、Compose 5.8.1，WSL 2 后端可连接。检查时 5173、8080、5432、6379 未监听。

Spring Boot 3.5.12、Springdoc 2.8.16 和 Knife4j UI 4.5.0 通过 MockMvc 测试。X6 3.1.8 和 Vue Shape 3.0.2 通过 jsdom 节点注册和创建测试，尚未验证浏览器画布交互。Windows curl 访问 Maven Central 时吊销检查离线，Maven 实际构建通过。

M0 本地验收通过。PostgreSQL 17.12、vector 1.0.0、Redis 7.4.12。四次版本迁移创建 11 张业务表，容器重启后 Redis 临时键可读并已清除，数据库保留四条成功记录，应用再次启动无需迁移。5173 到 8080 的健康请求通过。CI 待托管平台确定。

## M1 验收

管理员在“开发者管理”创建账号。开发者在“我的应用”创建应用，进入“编辑草稿”保存画布。可在两个标签页打开同一版本，先后保存，后保存的页面应提示冲突并保留本地画布。记录修改后再重新加载。登录凭证按标签页保存，有效期 8 小时。每个账号 15 分钟内连续失败 5 次后限制登录，成功登录清零。

启动本地 Compose 后，在仓库根目录单独运行以下集成测试。仅在开发数据库运行，测试创建随机账号和应用并在 finally 中清理。不要为测试设置首次管理员密码。

~~~powershell
$env:SPRING_CONFIG_ADDITIONAL_LOCATION="file:$((Resolve-Path .env).Path.Replace('\','/'))[.properties]"
try {
    mvn -B -ntp -f backend/pom.xml -Dtest=M1IT "-Dsurefire.failIfNoSpecifiedTests=false" test
} finally {
    Remove-Item Env:SPRING_CONFIG_ADDITIONAL_LOCATION
}
~~~
