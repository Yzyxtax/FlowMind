package com.flowmind;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.flowmind.ai.*;
import com.flowmind.common.Result.Failure;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest
@Transactional
class M2IT {
    @MockitoBean ModelGateway gateway;
    @Autowired ModelRegistry registry;
    @Autowired JdbcTemplate db;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry props) {
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        props.add("FLOWMIND_MODEL_MASTER_KEY", () -> Base64.getEncoder().encodeToString(key));
        props.add("FLOWMIND_MODEL_URLS", () -> "https://mock.invalid");
    }

    @Test void switchAndMask() {
        long user = IdWorker.getId();
        String secret = UUID.randomUUID().toString();
        db.update("insert into sys_user(id,username,password_hash,role) values(?,?,?,'ADMIN')",user,"test"+user,"disabled");
        var chat = ModelRegistry.Kind.CHAT;
        var vector = ModelRegistry.Kind.EMBEDDING;
        var first = new ModelRegistry.Config("a"+user,chat,"chat","https://mock.invalid",secret,1000);
        var second = new ModelRegistry.Config("b"+user,vector,"vector","https://mock.invalid",secret,1000);
        when(gateway.chat(any(),any())).thenReturn("OK");
        when(gateway.embed(any(),any())).thenReturn(new float[1024]).thenThrow(new Failure(42201,"invalid"));
        registry.activate(first,user);
        String id = registry.activate(second,user);
        assertThrows(Failure.class,()->registry.activate(second,user));
        assertEquals(secret,registry.resolve(vector,null).key());
        assertEquals(secret,registry.resolve(chat,null).key());
        assertFalse(registry.list(true).toString().contains(secret));
        assertFalse(registry.list(false).toString().contains("maskedKey"));
        assertNotEquals(secret,db.queryForObject("select api_key_ciphertext from model_config where id=?",String.class,Long.parseLong(id)));
        registry.disable(Long.parseLong(id));
        assertThrows(Failure.class,()->registry.resolve(vector,null));
    }
}
