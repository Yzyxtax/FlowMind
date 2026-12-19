package com.flowmind.ai;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProviderIT {
    @Test void live() {
        String deep = System.getenv("DEEPSEEK_API_KEY");
        String dash = System.getenv("DASHSCOPE_API_KEY");
        assertTrue(deep != null && !deep.isBlank() && dash != null && !dash.isBlank(),"Missing provider credentials");
        var gateway = new ModelGateway();
        var chat = new ModelGateway.Endpoint("https://api.deepseek.com","deepseek-flash",deep,60000);
        var embedding = new ModelGateway.Endpoint("https://dashscope.aliyuncs.com/compatible-mode/v1","text-embedding-v4",dash,30000);
        var delta = new StringBuilder();
        String text = gateway.stream(chat,"请从一数到十",delta::append);
        assertFalse(delta.isEmpty());
        assertEquals(text,delta.toString());
        float[] vector = gateway.embed(embedding,"FlowMind");
        assertEquals(1024,vector.length);
        System.out.printf("chat=%s deltaChars=%d embedding=%s dimensions=%d metric=cosine%n",
                chat.model(),delta.length(),embedding.model(),vector.length);
    }
}
