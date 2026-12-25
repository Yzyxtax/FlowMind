package com.flowmind;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.*;
import com.flowmind.ai.ModelGateway;
import com.flowmind.knowledge.Indexer;
import com.flowmind.node.HttpRequestNode;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static java.net.http.HttpRequest.BodyPublishers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "FLOWMIND_HTTP_URLS=" + M6Test.URL,
                "FLOWMIND_MODEL_URLS=https://mock.invalid"})
class M8IT {
    @TempDir static Path storage;
    @LocalServerPort int port;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper mapper;
    @MockitoBean Indexer indexer; // 只验收上传，不让后台任务向量化边界文件。
    @MockitoBean ModelGateway gateway;
    @MockitoBean HttpRequestNode.Transport transport;
    private final HttpClient client = HttpClient.newHttpClient();
    private final long id = IdWorker.getId();
    private String token;

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry properties) {
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        properties.add("FLOWMIND_MODEL_MASTER_KEY", () -> Base64.getEncoder().encodeToString(key));
        properties.add("flowmind.storage", () -> storage.toString());
    }

    @AfterEach void close() {
        client.close();
    }

    private JsonNode call(String method, String path, String credential, Object body, int status) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json");
        if (credential != null) request.header("Authorization", "Bearer " + credential);
        request.method(method, body == null ? noBody() : ofByteArray(mapper.writeValueAsBytes(body)));
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(status, response.statusCode(), path);
        var json = mapper.readTree(response.body());
        assertTrue(json.hasNonNull("traceId"));
        return json;
    }

    private String login(String username, String password) throws Exception {
        return call("POST", "/api/v1/auth/login", null, Map.of("username", username, "password", password), 200)
                .at("/data/token").asText();
    }

    @BeforeEach void developer() throws Exception {
        assertTrue(db.queryForObject("select current_database()", String.class).startsWith("flowmind_test_"));
        token = createAccount(id, "DEVELOPER");
    }

    private String createAccount(long userId, String role) throws Exception {
        String password = UUID.randomUUID().toString();
        var encoder = new Pbkdf2PasswordEncoder("", 16, 600000,
                Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256);
        db.update("insert into sys_user(id,username,password_hash,role) values(?,?,?,?)",
                userId, "m8" + userId, encoder.encode(password), role);
        return login("m8" + userId, password);
    }

    @Test void multipartFileLimitIncludesExactlyFiftyMiB() throws Exception {
        db.update("""
                insert into model_config(id,name,model_type,model_name,base_url,api_key_ciphertext,key_version,
                    timeout_ms,dimension,created_by) values(?,?,'EMBEDDING','mock','https://mock.invalid','unused','v1',5000,1024,?)
                """, id, "m8" + id, id);
        db.update("insert into knowledge_base(id,owner_id,name,embedding_model_id) values(?,?,'M8',?)", id, id, id);
        var url = URI.create("http://127.0.0.1:" + port + "/api/v1/knowledge/" + id + "/documents");
        var file = storage.resolve("limit.txt");
        int limit = 50 * 1024 * 1024;
        try (var out = Files.newOutputStream(file)) {
            var block = " ".repeat(8192).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            block[0] = 'A';
            for (int n = 0; n < limit; n += block.length) out.write(block);
        }
        for (int size : new int[]{limit, limit + 1}) {
            if (size > limit) Files.writeString(file, "B", StandardOpenOption.APPEND);
            var request = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(45))
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "multipart/form-data; boundary=FlowMindBoundary")
                    .POST(concat(ofString("--FlowMindBoundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"limit.txt\"\r\n\r\n"),
                            ofFile(file), ofString("\r\n--FlowMindBoundary--\r\n"))).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(size == limit ? 200 : 413, response.statusCode());
            var json = mapper.readTree(response.body());
            assertTrue(json.hasNonNull("traceId"));
            if (size == limit) assertTrue(json.at("/data/docId").isTextual());
            else {
                assertEquals(41301, json.path("code").asInt());
                assertTrue(json.path("message").asText().contains("50 MB"));
            }
        }
        assertEquals(1, db.queryForObject("select count(*) from knowledge_document where kb_id=?", Integer.class, id));
    }

    private String activate(String admin, String name) throws Exception {
        var input = Map.of("name", name + id, "type", "CHAT", "modelName", name,
                "baseUrl", "https://mock.invalid", "apiKey", UUID.randomUUID().toString(), "timeoutMs", 5000);
        return call("POST", "/api/v1/models", admin, input, 200).at("/data/id").asText();
    }

    @Test void disabledBranchRecoversOnlyAfterRepublishing() throws Exception {
        String admin = createAccount(IdWorker.getId(), "ADMIN");
        when(gateway.chat(any(), anyString())).thenReturn("OK");
        when(gateway.stream(any(), anyString(), isNull(), isNull(), isNull(), any()))
                .thenAnswer(call -> new ModelGateway.Completion(call.getArgument(1, String.class), 3));
        when(transport.send(eq(URI.create(M6Test.URL + "?id=0012")), eq("GET"), any(), isNull(), anyInt()))
                .thenReturn(M6Test.reply(200, "{\"status\":\"已发货\"}"));
        String a = activate(admin, "A"), b = activate(admin, "B");
        String path = "/api/v1/apps/" + call("POST", "/api/v1/apps", token, Map.of("name", "订单"), 200)
                .at("/data/appId").asText();
        var draft = M6Test.order();
        M6Test.at(draft, "/nodes/3/config").put("modelId", b);
        M6Test.at(draft, "/nodes/4/config").put("modelId", a);
        call("PUT", path + "/canvas", token, Map.of("canvasVersion", 0, "canvas", draft), 200);
        String key = call("POST", path + "/publish", token, Map.of("canvasVersion", 1), 200).at("/data/apiKey").asText();
        String chat = "/openapi/v1/chat-messages";
        var empty = Map.of("responseMode", "blocking", "inputs", Map.of());
        var order = Map.of("responseMode", "blocking", "inputs", Map.of("orderId", "0012"));
        assertEquals("请用户提供订单号。", call("POST", chat, key, empty, 200).at("/data/answer").asText());
        call("POST", "/api/v1/models/" + a + "/lifecycle", admin, Map.of("action", "DISABLE", "planVersion", 0), 200);
        var failed = call("POST", chat, key, empty, 503);
        var ok = call("POST", chat, key, order, 200);
        assertEquals("说明订单状态：已发货", ok.at("/data/answer").asText());
        for (var run : List.of(failed, ok)) {
            String trace = run.required("traceId").asText();
            var log = call("GET", "/api/v1/logs/traces/" + trace, token, null, 200).required("data");
            assertEquals(trace, log.path("traceId").asText());
            assertFalse(log.toString().contains(key));
            assertEquals(run == failed ? "FAILED" : "SUCCEEDED", log.path("status").asText());
            if (run == failed) assertEquals("MODEL_DISABLED", log.path("code").asText());
        }
        M6Test.at(draft, "/nodes/4/config").put("modelId", b);
        call("PUT", path + "/canvas", token, Map.of("canvasVersion", 1, "canvas", draft), 200);
        var overview = call("GET", path + "/releases", token, null, 200).required("data");
        assertTrue(overview.required("issues").isEmpty());
        assertTrue(overview.at("/history/0/issues").size() > 0);
        call("POST", chat, key, empty, 503);
        call("POST", path + "/publish", token, Map.of("canvasVersion", 2), 200);
        call("POST", path + "/rollback", token, Map.of("releaseVersion", 1), 409);
        assertEquals("请用户提供订单号。", call("POST", chat, key, empty, 200).at("/data/answer").asText());
    }
}
