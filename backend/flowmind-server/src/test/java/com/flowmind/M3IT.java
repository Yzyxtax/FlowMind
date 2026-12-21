package com.flowmind;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowmind.ai.*;
import com.flowmind.system.Accounts;
import com.flowmind.common.Result.Failure;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest
@AutoConfigureMockMvc
class M3IT {
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean Accounts accounts;
    @MockitoBean ModelGateway gateway;
    @MockitoBean ModelRegistry registry;

    @Test void debug() throws Exception {
        long id=IdWorker.getId();
        String url="/api/v1/apps/"+id+"/debug/run";
        String body="""
                {"canvasVersion":0,"inputs":{"q":"{{s.q}}"}}
                """;
        db.update("insert into sys_user(id,username,password_hash,role) values(?,?,?,'DEVELOPER')",id,"debug"+id,"disabled");
        try {
            db.update("insert into app(id,owner_id,name) values(?,?,'debug')",id,id);
            db.update("insert into app_canvas(id,app_id,canvas_json) values(?,?,?::jsonb)",id,id,GraphTest.draft().toString());
            doReturn(id+1).when(accounts).current();
            mvc.perform(post(url).contentType("application/json").content(body)).andExpect(status().isForbidden());
            when(accounts.current()).thenReturn(id);
            var changed=GraphTest.draft();
            ((com.fasterxml.jackson.databind.node.ObjectNode)changed.at("/nodes/1/config")).put("modelId","-1");
            mvc.perform(put("/api/v1/apps/"+id+"/canvas").contentType("application/json")
                    .content(mapper.writeValueAsBytes(java.util.Map.of("canvasVersion",0,"canvas",changed))))
                    .andExpect(status().isBadRequest());
            mvc.perform(post(url).contentType("application/json").content(body.replace(":0",":1"))).andExpect(status().isConflict());
            mvc.perform(post(url).contentType("application/json").content(body.replace("\"{{s.q}}\"","false"))).andExpect(status().isBadRequest());
            verifyNoInteractions(gateway);
            var endpoint=new ModelGateway.Endpoint("https://mock.invalid","test","unused",5000);
            when(registry.resolve(ModelRegistry.Kind.CHAT,1L)).thenReturn(endpoint,endpoint).thenThrow(new Failure(40402,"disabled"));
            var calls=new java.util.concurrent.atomic.AtomicInteger();
            when(gateway.stream(eq(endpoint),eq("{{s.q}}"),isNull(),isNull(),isNull(),any())).thenAnswer(invocation->{
                Consumer<String> sink=invocation.getArgument(5);
                sink.accept("你好");
                if (calls.incrementAndGet()==2) throw new Failure(50202,"模型流未正常结束");
                return new ModelGateway.Completion("你好",8);
            });
            for (String outcome:new String[]{"SUCCEEDED","NODE_50202","MODEL_DISABLED"}) {
                boolean ok=outcome.equals("SUCCEEDED");
                var result=mvc.perform(post(url).contentType("application/json").content(body))
                        .andExpect(request().asyncStarted()).andReturn();
                result.getAsyncResult(10000);
                var response=mvc.perform(asyncDispatch(result)).andExpect(status().isOk()).andReturn().getResponse();
                String events=response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
                assertTrue(events.startsWith("event:workflowStarted"),events);
                assertEquals(1,events.lines().filter(l->l.equals("event:workflowFinished") || l.equals("event:workflowFailed")).count());
                assertTrue(events.contains(ok?"\"answer\":\"你好\"":outcome),events);
                String trace=mapper.readTree(events.lines().skip(1).findFirst().orElseThrow().substring(5)).get("traceId").asText();
                String path="/api/v1/logs/traces/"+trace;
                if (ok) mvc.perform(get(path)).andExpect(jsonPath("$.data.totalTokens").value(8));
                mvc.perform(get(path)).andExpect(jsonPath("$.data.nodes.length()").value(3))
                        .andExpect(jsonPath("$.data.nodes[2].status").value(ok?"SUCCEEDED":"CANCELLED"));
                when(accounts.current()).thenReturn(id+1);
                mvc.perform(get(path)).andExpect(status().isForbidden());
                when(accounts.current()).thenReturn(id);
            }
            assertEquals(2,calls.get());
        } finally {
            db.update("delete from workflow_run where app_id=?",id);
            db.update("delete from app_canvas where app_id=?",id);
            db.update("delete from app where id=?",id);
            db.update("delete from sys_user where id=?",id);
        }
    }
}
