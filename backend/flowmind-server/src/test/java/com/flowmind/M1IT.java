package com.flowmind;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

@SpringBootTest
@AutoConfigureMockMvc
class M1IT {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    final String prefix = UUID.randomUUID().toString();
    final String password = UUID.randomUUID().toString();

    JsonNode call(String method,String path,String token,Object body,int expected) throws Exception {
        var req = request(HttpMethod.valueOf(method),"/api/v1"+path).contentType("application/json");
        if (token != null) req.header("Authorization","Bearer "+token);
        if (body != null) req.content(json.writeValueAsBytes(body));
        var response = mvc.perform(req).andReturn().getResponse();
        assertEquals(expected,response.getStatus());
        var result = json.readTree(response.getContentAsByteArray());
        assertTrue(result.hasNonNull("traceId"));
        return result;
    }

    Object credentials(String suffix) {
        return Map.of("username",prefix+suffix,"password",password);
    }

    String login(String suffix) throws Exception {
        return call("POST","/auth/login",null,credentials(suffix),200).at("/data/token").asText();
    }

    @Test void acceptance() throws Exception {
        var encoder = new Pbkdf2PasswordEncoder("",16,600000,Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256);
        db.update("insert into sys_user(id,username,password_hash,role) values(?,?,?,'ADMIN')",IdWorker.getId(),prefix,encoder.encode(password));
        try {
            String admin = login("");
            for (String name : List.of("a","b")) call("POST","/users",admin,credentials(name),200);
            String a = login("a"), b = login("b");
            call("GET","/users",b,null,403);
            var change = Map.of("action","DEFAULT","planVersion",0);
            call("POST","/models/1/lifecycle",b,change,403);
            call("POST","/models/1/lifecycle",null,change,401);
            call("POST","/models/1/lifecycle",admin,Map.of("action","DEFAULT"),400);
            call("GET","/models",b,null,403);
            call("GET","/models/available",b,null,200);
            call("GET","/models",admin,null,200);
            call("GET","/models",null,null,401);
            var config = Map.of("type","CHAT","name","test","modelName","mock",
                    "apiKey",password,"baseUrl","https://blocked.invalid","timeoutMs",3000);
            call("POST","/models/test",b,config,403);
            call("POST","/models/test",admin,config,400);
            call("POST","/apps",a,Map.of("name"," "),400);
            String app = "/apps/"+call("POST","/apps",a,Map.of("name","test"),200).at("/data/appId").asText();
            String path = app+"/canvas";
            var draft = call("GET",path,a,null,200).get("data");
            assertEquals(0,draft.required("canvasVersion").intValue());
            assertEquals("[]",draft.required("bindings").toString());
            call("GET",path,b,null,403);
            call("PUT",path,b,draft,403);
            call("DELETE",app,b,null,403);
            assertEquals(0,call("PUT",path,a,draft,200).at("/data/canvasVersion").intValue());
            ((com.fasterxml.jackson.databind.node.ObjectNode)draft.at("/canvas/viewport")).put("x",24);
            try (var pool = Executors.newFixedThreadPool(2)) {
                Callable<Integer> save = () -> {
                    var resp = mvc.perform(request(HttpMethod.PUT,"/api/v1"+path).header("Authorization","Bearer "+a)
                            .contentType("application/json").content(json.writeValueAsBytes(draft))).andReturn().getResponse();
                    if (resp.getStatus()==409) assertEquals(40901,json.readTree(resp.getContentAsByteArray()).get("code").intValue());
                    return resp.getStatus();
                };
                var results = pool.invokeAll(List.of(save,save));
                assertEquals(Set.of(200,409), Set.of(results.getFirst().get(),results.getLast().get()));
            }
            assertEquals(1,call("GET",path,a,null,200).at("/data/canvasVersion").intValue());
            call("DELETE",app,a,null,200);
            call("GET",path,a,null,403);
            Long id = db.queryForObject("select id from sys_user where username=?",Long.class,prefix+"a");
            call("POST","/users/"+id+"/disable",admin,null,200);
            call("GET","/apps",a,null,401);
            call("POST","/auth/logout",b,null,200);
            call("GET","/apps",b,null,401);
            call("POST","/auth/logout",admin,null,200);
        } finally {
            db.update("delete from app_canvas where app_id in (select id from app where owner_id in (select id from sys_user where username=?))",prefix+"a");
            db.update("delete from app where owner_id in (select id from sys_user where username=?)",prefix+"a");
            db.update("delete from sys_user where username in (?,?,?)",prefix,prefix+"a",prefix+"b");
        }
    }
}
