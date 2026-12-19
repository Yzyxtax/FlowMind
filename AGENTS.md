# FlowMind 开发约定

- 使用中文沟通，先阅读 docs/development 和相关设计文档。
- Java 21，模块依赖遵循概要设计。前端使用 pnpm、Vue 3 和严格 TypeScript。
- 密钥仅由环境注入，禁止提交真实凭据。SQL 使用参数绑定。
- 提交前运行 scripts/check.ps1，说明未执行或失败的检查。

## OpenAPI 文档维护

- 每次新增、变更、废弃或删除 HTTP 接口，在同一次改动中同步更新 Springdoc 注解、数据模型和契约测试。以生成的 /v3/api-docs 为准，保留稳定且全局唯一的 operationId，避免 Apifox 同步时产生重复接口。
- 使用 @Tag 或 @Operation(tags) 指定中文业务分组，填写中文 summary 和 description，说明权限、前置条件及版本冲突等业务规则。路径和查询参数用 @Parameter，DTO 字段用 @Schema，注明类型、必填性、约束、枚举和安全示例。业务 ID 在 JSON 中使用字符串。
- 登录凭证使用 @SecurityRequirement(name = "loginToken")。公开接口不声明登录要求，外部应用密钥使用独立安全方案。密码仅写，示例、日志和导出文件不得包含真实凭据。
- 使用 @ApiResponse 描述成功及可预期的失败状态、业务码和处理建议。明确 Result.data 的具体结构，区分列表、对象和 null。上传、流式响应须标注实际媒体类型和事件结构。修改响应时同步检查文档模型和实际序列化结果。
- 运行 scripts/check.ps1，针对变更核验生成文档中的路径、方法、分组、参数、鉴权和响应。同步调整 StartupTest 的契约断言。仅在开发环境提供 Apifox 导入地址，保持生产环境文档关闭。
