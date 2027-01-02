package com.flowmind;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StartupTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    org.springframework.jdbc.core.JdbcTemplate db;
    @Test
    void healthAndDocs(@Autowired MockMvc mvc) throws Exception {
        mvc.perform(get("/api/health")).andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/v3/api-docs")).andExpect(jsonPath("$.openapi").exists());
        mvc.perform(get("/doc.html")).andExpect(status().isOk());
    }

    @Test
    void openApiContract(@Autowired MockMvc mvc, @Autowired ObjectMapper mapper) throws Exception {
        var response = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse();
        var spec = mapper.readTree(response.getContentAsByteArray());
        assertEquals("bearer", spec.at("/components/securitySchemes/loginToken/scheme").asText());
        var ids = new HashSet<String>();
        var paths = spec.get("paths");
        assertTrue(paths.get("/api/v1/knowledge/{kbId}/documents").at("/post/requestBody/content").has("multipart/form-data"));
        var limit = paths.get("/api/v1/knowledge/{kbId}/documents").at("/post/responses/413");
        assertTrue(limit.path("description").asText().contains("41301"));
        assertEquals("#/components/schemas/ErrorResult", limit.at("/content/application~1json/schema/$ref").asText());
        assertTrue(spec.at("/components/schemas/HitsResult/properties/data/items").toString().contains("Hit"));
        assertTrue(spec.at("/components/schemas/Source/properties/docId/type").asText().equals("string"));
        assertEquals("int64",spec.at("/components/schemas/BaseView/properties/documentCount/format").asText());
        var migration=paths.get("/api/v1/knowledge/{kbId}/migrations").get("post");
        assertEquals("migrateKnowledge",migration.path("operationId").asText());
        assertEquals("kbId",migration.at("/parameters/0/name").asText());
        assertTrue(migration.at("/responses/409").isObject());
        assertTrue(migration.at("/requestBody/content").toString().contains("MigrationInput"));
        var preview=paths.get("/api/v1/knowledge/{kbId}/migrations/preview").get("post");
        assertEquals("previewKnowledgeMigration",preview.path("operationId").asText());
        assertEquals("知识库管理",preview.at("/tags/0").asText());
        assertTrue(preview.at("/responses/200/content/application~1json/schema/$ref").asText().endsWith("/PreviewResult"));
        assertTrue(preview.path("security").toString().contains("loginToken"));
        assertTrue(spec.at("/components/schemas/MigrationInput/properties/previewId").isObject());
        var allRead=paths.get("/api/v1/knowledge/notices/read-all").get("post");
        assertEquals("readAllNotices",allRead.path("operationId").asText());
        assertEquals("知识库管理",allRead.at("/tags/0").asText());
        assertTrue(allRead.at("/responses/200/content/application~1json/schema/$ref").asText().endsWith("/EmptyResult"));
        assertEquals("listNotices",paths.get("/api/v1/knowledge/notices").at("/get/operationId").asText());
        assertEquals("key",paths.get("/api/v1/knowledge/notices/read").at("/post/parameters/0/name").asText());
        var retrieval=paths.get("/api/v1/knowledge/{kbId}/retrieval-test").get("post");
        assertEquals("testRetrieval",retrieval.path("operationId").asText());
        assertEquals("知识库管理",retrieval.at("/tags/0").asText());
        assertEquals("kbId",retrieval.at("/parameters/0/name").asText());
        assertTrue(retrieval.at("/responses/200/content").toString().contains("HitsResult"));
        var debug = paths.get("/api/v1/apps/{appId}/debug/run").get("post");
        assertEquals("debugWorkflow",debug.path("operationId").asText());
        assertEquals("工作流调试",debug.at("/tags/0").asText());
        assertEquals("appId",debug.at("/parameters/0/name").asText());
        assertTrue(debug.at("/responses/200/content").has("text/event-stream"));
        assertTrue(debug.at("/security/0").has("loginToken"));
        for(String token:java.util.List.of("SKIPPED","conditionResult","merged","HTTP_TIMEOUT","HTTP_TARGET_DENIED"))
            assertTrue(debug.at("/responses/200/description").asText().contains(token));
        assertTrue(debug.at("/responses/409/description").asText().contains("40901"));
        assertTrue(debug.at("/requestBody/content/application~1json/schema/$ref").asText().endsWith("/Request"));
        var schemas=spec.at("/components/schemas");
        var requestSchema=schemas.path("Request");
        assertTrue(requestSchema.at("/properties/canvas").toString().contains("Canvas"),requestSchema::toString);
        assertEquals(java.util.Set.of("canvasVersion","inputs"),
                mapper.convertValue(requestSchema.path("required"),java.util.Set.class));
        for(String name:java.util.List.of("Trace","RunSummary"))
            assertEquals("boolean",schemas.path(name).at("/properties/debugLocal/type").asText());
        assertTrue(paths.at("/~1api~1v1~1apps~1{id}~1canvas/put/description").asText().contains("原版本"));
        assertEquals("bearer",spec.at("/components/securitySchemes/appKey/scheme").asText());
        var chat=paths.get("/openapi/v1/chat-messages").get("post");
        var console=paths.get("/api/v1/apps/{appId}/call-test");
        assertEquals("getConsoleCallForm",console.at("/get/operationId").asText());
        assertEquals("runConsoleCall",console.at("/post/operationId").asText());
        assertTrue(console.at("/post/responses/200/content").has("text/event-stream"));
        for(String code:Set.of("403","409","429","503"))assertTrue(console.at("/post/responses").has(code));
        assertEquals("previewModelReplacements",paths.get("/api/v1/apps/model-replacements/preview").at("/post/operationId").asText());
        assertEquals("applyModelReplacements",paths.get("/api/v1/apps/model-replacements/apply").at("/post/operationId").asText());
        assertEquals("chatMessages",chat.path("operationId").asText());
        assertTrue(chat.path("description").asText().contains("UTF-8"));
        assertTrue(chat.at("/security/0").has("appKey"));
        assertFalse(chat.toString().contains("loginToken"));
        assertTrue(chat.at("/responses/200/content").has("text/event-stream"));
        assertTrue(chat.at("/responses/200/content/application~1json/schema/$ref").asText().endsWith("/ChatResult"));
        for(String status:Set.of("400","401","429","503")) assertTrue(chat.path("responses").has(status));
        for(String action:Set.of("publish","rollback","keys","releases","keys/{keyId}")) {
            var endpoint=paths.get("/api/v1/apps/{appId}/"+action)
                    .get(action.equals("releases")?"get":action.contains("{")?"delete":"post");
            assertEquals("应用发布与密钥",endpoint.at("/tags/0").asText());
            assertEquals("appId",endpoint.at("/parameters/0/name").asText());
            assertTrue(endpoint.at("/responses/200/content").has("application/json"));
            if(endpoint.has("requestBody")) assertTrue(endpoint.path("responses").has("409"));
        }
        assertEquals("summary",paths.get("/api/v1/apps/{appId}/releases").at("/get/parameters/1/name").asText());
        assertEquals("listWorkflowRuns",paths.get("/api/v1/logs").at("/get/operationId").asText());
        assertEquals("string",spec.at("/components/schemas/KeyInfo/properties/id/type").asText());
        assertTrue(spec.at("/components/schemas/Trace/properties/releaseVersion").isObject());
        var trace = paths.get("/api/v1/logs/traces/{traceId}").get("get");
        assertEquals("getDebugTrace",trace.get("operationId").asText());
        assertEquals("traceId",trace.at("/parameters/0/name").asText());
        assertTrue(trace.at("/responses/200/content/application~1json/schema/$ref").asText().endsWith("/TraceResult"));
        paths.properties().forEach(path -> path.getValue().forEach(op -> {
            String id = op.path("operationId").asText();
            assertFalse(id.isBlank());
            assertTrue(ids.add(id), id);
            assertFalse(op.path("summary").asText().isBlank(), id);
            assertFalse(op.path("tags").isEmpty(), id);
            if (Set.of("login","health").contains(id)) {
                assertTrue(op.path("security").isEmpty(), id);
            } else if (path.getKey().startsWith("/api/v1/")) {
                assertTrue(op.at("/security/0").has("loginToken"), id);
                assertTrue(op.path("responses").has("401"), id);
            }
        }));
        assertTrue(ids.containsAll(Set.of("health","login","logout","listDevelopers","createDeveloper",
                "disableDeveloper","listApps","createApp","getApp","updateApp","deleteApp","getCanvas","saveCanvas")));
        assertTrue(ids.containsAll(Set.of("listModels","availableModels","testModel","activateModel","disableModel")));
        assertTrue(spec.at("/components/schemas/ModelInput/properties/apiKey/writeOnly").asBoolean());
        assertTrue(paths.get("/api/v1/models/test").at("/post/responses/422/description").asText().contains("1024"));
        var op = paths.get("/api/v1/models/{id}/lifecycle").get("post");
        assertEquals("changeModelLifecycle",op.path("operationId").asText());
        assertEquals("模型管理",op.at("/tags/0").asText());
        assertEquals("id",op.at("/parameters/0/name").asText());
        assertTrue(op.at("/requestBody/content/application~1json/schema/$ref").asText().endsWith("/Change"));
        for (String code : Set.of("200","400","403","404","409","422","429","502","503","504"))
            assertTrue(op.get("responses").has(code));
        assertTrue(op.at("/responses/200/content/application~1json/schema/$ref").asText().endsWith("/EmptyResult"));
        assertTrue(spec.at("/components/schemas/ModelView/properties/status/enum").toString().contains("DEPRECATING"));
        var save = paths.get("/api/v1/apps/{id}/canvas").get("put");
        assertTrue(save.path("description").asText().contains("GET/POST"));
        assertTrue(save.at("/security/0").has("loginToken"));
        assertTrue(save.at("/responses/409/description").asText().contains("40901"));
        assertEquals("enableDeveloper",paths.get("/api/v1/users/{id}/enable").at("/post/operationId").asText());
        assertEquals("getModelImpact",paths.get("/api/v1/models/{id}/impact").at("/get/operationId").asText());
        assertEquals("setEmbeddingPrice",paths.get("/api/v1/models/{id}/price").at("/put/operationId").asText());
        assertTrue(schemas.at("/Change/properties").has("reminders"));
        assertTrue(schemas.at("/ModelView/properties").has("unitPrice"));
        assertTrue(schemas.at("/Notice/properties").has("targets"));
        assertTrue(schemas.at("/Impact/properties").has("references"));
        assertTrue(schemas.at("/Canvas/properties").has("viewport"));
        for(String token:java.util.List.of("questionClassifier","categories","categoryId","parameterExtractor","config.modelId","description","jsonParse","config.input","config.fields","templateTransform","config.template","ifElse","variableAggregator","edgeId","httpRequest"))
            assertTrue(schemas.at("/Canvas/properties/nodes/description").asText().contains(token));
        assertTrue(schemas.at("/Canvas/properties/edges/description").asText().contains("other"));
        assertTrue(schemas.at("/Canvas/properties/edges/description").asText().contains("parameterExtractor"));
        assertTrue(schemas.at("/Canvas/properties/edges/description").asText().contains("sourcePort"));
        assertTrue(schemas.at("/NodeTrace/properties/status/enum").toString().contains("SKIPPED"));
        assertTrue(schemas.at("/Credentials/properties/password/writeOnly").asBoolean());
        assertTrue(schemas.at("/LoginResult/properties/data").toString().contains("/Login"), schemas.get("LoginResult")::toString);
        assertTrue(schemas.at("/AppsResult/properties/data").toString().contains("/ApplicationInfo"));
        assertTrue(schemas.at("/DraftResult/properties/data").toString().contains("/DraftView"));
        assertTrue(schemas.at("/DraftView/properties/bindings/items").toString().contains("/Binding"));
        assertTrue(schemas.at("/Binding/properties").has("disableAt"));
    }
}
