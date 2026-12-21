package com.flowmind.ai;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProviderIT {
    private final ModelGateway gateway = new ModelGateway();

    private static String credential(String name) {
        String value = System.getenv(name);
        assertTrue(value != null && !value.isBlank(),"Missing " + name);
        return value;
    }

    private ModelGateway.Endpoint chat() {
        return new ModelGateway.Endpoint("https://api.deepseek.com","deepseek-flash",
                credential("DEEPSEEK_API_KEY"),60000);
    }

    @Test void ordinary() {
        assertFalse(gateway.chat(chat(),"请仅回复 OK").isBlank());
    }

    @Test void streaming() {
        var chat = chat();
        var delta = new StringBuilder();
        String text = gateway.stream(chat,"请从一数到十",delta::append);
        assertFalse(delta.isEmpty());
        assertEquals(text,delta.toString());
        System.out.printf("chat=%s deltaChars=%d%n",chat.model(),delta.length());
    }

    @Test void embedding() {
        var embedding = new ModelGateway.Endpoint("https://dashscope.aliyuncs.com/compatible-mode/v1",
                "text-embedding-v4",credential("DASHSCOPE_API_KEY"),30000);
        float[] vector = gateway.embed(embedding,"FlowMind");
        assertEquals(1024,vector.length);
        double normSquared = 0;
        for (double x : vector) normSquared += x*x;
        assertTrue(Double.isFinite(normSquared) && normSquared > 0);
        System.out.printf("embedding=%s dimensions=%d metric=cosine%n",embedding.model(),vector.length);
    }
}
