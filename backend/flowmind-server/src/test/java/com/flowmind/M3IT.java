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

    @Test void localCanvasAndOptimisticSave() throws Exception {
        long id=IdWorker.getId();
        String base="/api/v1/apps/"+id, url=base+"/debug/run";
        var canvas=GraphTest.draft();
        var node=(com.fasterxml.jackson.databind.node.ObjectNode)canvas.at("/nodes/1");
        node.put("type","templateTransform").putObject("config").put("template","原稿 {{s.q}}");
        String saved=canvas.toString();
        var body=mapper.createObjectNode().put("canvasVersion",0);
        body.putObject("inputs").put("q","A");
        body.set("canvas",canvas);
        db.update("insert into sys_user(id,username,password_hash,role) values(?,?,?,'DEVELOPER')",id,"local"+id,"disabled");
        try {
            db.update("insert into app(id,owner_id,name) values(?,?,'debug')",id,id);
            db.update("insert into app_canvas(id,app_id,canvas_json) values(?,?,?::jsonb)",id,id,saved);
            String state="select a.updated_at,c.updated_at as draft_time,c.canvas_version,c.canvas_json::text from app a join app_canvas c on a.id=c.app_id where a.id=?";
            var before=db.queryForMap(state,id);
            doReturn(id+1).when(accounts).current();
            mvc.perform(post(url).contentType("application/json").content(body.toString())).andExpect(status().isForbidden());
            doReturn(id).when(accounts).current();
            for(String invalid:java.util.List.of("null","[]","false","{}","42")) {
                var bad=body.deepCopy();
                bad.set("canvas",mapper.readTree(invalid));
                mvc.perform(post(url).contentType("application/json").content(bad.toString())).andExpect(status().isBadRequest());
            }
            mvc.perform(post(url).contentType("application/json").content(body.deepCopy().put("canvasVersion",1).toString()))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(40901));
            mvc.perform(post(url).contentType("application/json").content(body.deepCopy().put("canvasVersion",-1).toString()))
                    .andExpect(status().isBadRequest());
            mvc.perform(put(base+"/canvas").contentType("application/json").content(body.toString()))
                    .andExpect(jsonPath("$.data.canvasVersion").value(0));
            String first=runCanvas(url,body.toString(),"原稿 A",false);
            node.putObject("config").put("template","临时 {{s.q}}");
            String temporary=runCanvas(url,body.toString(),"临时 A",true);
            assertNotEquals(first,temporary);
            assertEquals(before,db.queryForMap(state,id));
            mvc.perform(put(base+"/canvas").contentType("application/json").content(body.toString()))
                    .andExpect(jsonPath("$.data.canvasVersion").value(1));
            var after=db.queryForMap(state,id);
            runCanvas(url,body.toString(),"临时 A",true);
            mvc.perform(put(base+"/canvas").contentType("application/json").content(body.toString()))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(40901));
            body.set("canvas",mapper.readTree(saved));
            runCanvas(url,body.toString(),"原稿 A",true);
            mvc.perform(get("/api/v1/logs").param("appId",Long.toString(id)))
                    .andExpect(jsonPath("$.data[0].debugLocal").value(true))
                    .andExpect(jsonPath("$.data[0].version").value(0))
                    .andExpect(jsonPath("$.data[3].debugLocal").value(false));
            mvc.perform(get("/api/v1/logs/traces/"+temporary)).andExpect(jsonPath("$.data.debugLocal").value(true));
            assertEquals(after,db.queryForMap(state,id));
            verifyNoInteractions(gateway);
        } finally {
            db.update("delete from workflow_run where app_id=?",id);
            db.update("delete from app_canvas where app_id=?",id);
            db.update("delete from app where id=?",id);
            db.update("delete from sys_user where id=?",id);
        }
    }

    private String runCanvas(String url,String body,String answer,boolean local) throws Exception {
        var run=mvc.perform(post(url).contentType("application/json").content(body))
                .andExpect(request().asyncStarted()).andReturn();
        run.getAsyncResult(10000);
        String events=mvc.perform(asyncDispatch(run)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(events.contains("event:workflowFinished") && events.contains("\"answer\":\""+answer+"\""),events);
        String trace=mapper.readTree(events.lines().skip(1).findFirst().orElseThrow().substring(5)).get("traceId").asText();
        mvc.perform(get("/api/v1/logs/traces/"+trace)).andExpect(jsonPath("$.data.debugLocal").value(local))
                .andExpect(jsonPath("$.data.canvasVersion").value(0));
        return trace;
    }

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
            var badBinding=mapper.createObjectNode().put("canvasVersion",0);
            badBinding.set("canvas",changed);
            badBinding.putObject("inputs").put("q","test");
            mvc.perform(post(url).contentType("application/json").content(badBinding.toString())).andExpect(status().isBadRequest());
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
