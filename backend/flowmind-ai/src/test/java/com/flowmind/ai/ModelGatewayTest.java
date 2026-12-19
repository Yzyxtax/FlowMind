package com.flowmind.ai;

import com.flowmind.common.Result.Failure;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class ModelGatewayTest {
    private final ModelGateway gateway = new ModelGateway();
    private final AtomicInteger requests = new AtomicInteger();
    private HttpServer server;
    private String url;
    private volatile int status = 200;
    private volatile String body = "";
    private volatile int delay;

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.incrementAndGet();
                exchange.getRequestBody().readAllBytes();
                try { Thread.sleep(delay); } catch (InterruptedException ignored) { return; }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type",body.startsWith("data:")?"text/event-stream":"application/json");
                exchange.sendResponseHeaders(status,bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        url = "http://127.0.0.1:"+server.getAddress().getPort()+"/v1";
    }

    @AfterEach void stop() { server.stop(0); }

    ModelGateway.Endpoint endpoint(int ms) {
        return new ModelGateway.Endpoint(url,"mock",UUID.randomUUID().toString(),ms);
    }

    @Test void chatAndVectors() {
        body = """
                {"choices":[{"message":{"role":"assistant","content":"OK"},"finish_reason":"stop","index":0}]}
                """;
        assertEquals("OK",gateway.chat(endpoint(8000),"test"));
        body = "{\"data\":[{\"index\":0,\"embedding\":["+"0.1,".repeat(1023)+"0.2]}]}";
        assertEquals(1024,gateway.embed(endpoint(5000),"text").length);
        body = "{\"data\":[{\"index\":0,\"embedding\":[0.1]}]}";
        assertEquals(42201, assertThrows(Failure.class,()->gateway.embed(endpoint(5000),"text")).code);
    }

    @Test void streaming() {
        body = """
                data: {"choices":[{"index":0,"delta":{"role":"assistant","content":"A"}}]}

                data: {"choices":[{"index":0,"delta":{"content":"B"},"finish_reason":"stop"}]}

                data: [DONE]

                """;
        var parts = new ArrayList<String>();
        assertEquals("AB",gateway.stream(endpoint(8000),"test",parts::add));
        assertEquals(List.of("A","B"),parts);
    }

    @Test void truncatedStream() {
        body = "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"A\"}}]}\n\n";
        var parts = new ArrayList<String>();
        assertEquals(50202,assertThrows(Failure.class,()->gateway.stream(endpoint(5000),"test",parts::add)).code);
        assertEquals(List.of("A"),parts);
        assertEquals(1,requests.get());
    }

    @Test void failures() {
        status = 401;
        body = "{}";
        assertEquals(50201,assertThrows(Failure.class,()->gateway.chat(endpoint(8000),"test")).code);
        assertEquals(1,requests.get());
        status = 429;
        assertEquals(42902,assertThrows(Failure.class,()->gateway.chat(endpoint(5000),"test")).code);
        assertEquals(4,requests.get());
        status = 503;
        assertEquals(50203,assertThrows(Failure.class,()->gateway.chat(endpoint(5000),"test")).code);
        assertEquals(7,requests.get());
        delay = 500;
        assertEquals(50401,assertThrows(Failure.class,()->gateway.chat(endpoint(80),"test")).code);
    }

    @Test void encryptedSecretsAreBoundToDestination() {
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        var secrets = new ModelSecrets(Base64.getEncoder().encodeToString(key));
        String plain = UUID.randomUUID().toString();
        String encoded = secrets.encrypt(1,url,plain);
        assertFalse(encoded.contains(plain));
        assertNotEquals(encoded,secrets.encrypt(1,url,plain));
        assertEquals(plain,secrets.decrypt(1,url,encoded));
        assertThrows(Failure.class,()->secrets.decrypt(1,url+"/other",encoded));
    }
}
