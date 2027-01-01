package com.flowmind;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.*;
import com.flowmind.ai.*;
import com.flowmind.node.HttpRequestNode;
import com.flowmind.system.Accounts;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties="FLOWMIND_HTTP_URLS=https://example.org/orders")
@AutoConfigureMockMvc
class M6IT {
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @MockitoSpyBean Accounts accounts;
    @MockitoBean ModelGateway gateway;
    @MockitoBean ModelRegistry registry;
    @MockitoBean HttpRequestNode.Transport transport;

    @Test void savedOrderBothBranchesAndTimeout() throws Exception {
        long id=IdWorker.getId();
        String path="/api/v1/apps/"+id;
        var canvas=M6Test.order();
        db.update("insert into sys_user(id,username,password_hash,role) values(?,?,?,'DEVELOPER')",id,"m6"+id,"disabled");
        try {
            db.update("insert into app(id,owner_id,name) values(?,?,'m6')",id,id);
            var initial=canvas.deepCopy();
            M6Test.at(initial,"/viewport").put("x",16);
            db.update("insert into app_canvas(id,app_id,canvas_json) values(?,?,?::jsonb)",id,id,initial.toString());
            doReturn(id).when(accounts).current();
            var forbidden=canvas.deepCopy();
            M6Test.at(forbidden,"/nodes/2/config").putObject("headers").put("Authorization","forbidden");
            mvc.perform(put(path+"/canvas").contentType("application/json")
                    .content(mapper.writeValueAsBytes(Map.of("canvasVersion",0,"canvas",forbidden))))
                    .andExpect(status().isBadRequest());
            mvc.perform(put(path+"/canvas").contentType("application/json")
                    .content(mapper.writeValueAsBytes(Map.of("canvasVersion",0,"canvas",canvas))))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.canvasVersion").value(1));
            var saved=mvc.perform(get(path+"/canvas")).andExpect(status().isOk()).andReturn().getResponse();
            assertEquals(canvas,mapper.readTree(saved.getContentAsByteArray()).at("/data/canvas"));
            var endpoint=new ModelGateway.Endpoint("https://mock.invalid","test","unused",5000);
            when(registry.resolve(ModelRegistry.Kind.CHAT,1L)).thenReturn(endpoint);
            when(gateway.stream(eq(endpoint),anyString(),isNull(),isNull(),isNull(),any())).thenAnswer(call->
                    new ModelGateway.Completion(call.getArgument(1,String.class),3));
            when(transport.send(eq(java.net.URI.create(M6Test.URL+"?id=0012")),eq("GET"),any(),isNull(),anyInt()))
                    .thenReturn(M6Test.reply(200,"{\"status\":\"已发货\",\"nested\":{\"token\":\"private-marker\"}}"))
                    .thenThrow(new java.net.SocketTimeoutException());
            for(int i=0;i<3;i++) {
                clearInvocations(transport,gateway);
                var req=post(path+"/debug/run").contentType("application/json").content(mapper.writeValueAsBytes(
                        Map.of("canvasVersion",1,"inputs",i==0?Map.of():Map.of("orderId","0012"))));
                var result=mvc.perform(req).andExpect(request().asyncStarted()).andReturn();
                result.getAsyncResult(10000);
                var events=mvc.perform(asyncDispatch(result)).andExpect(status().isOk()).andReturn().getResponse()
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
                assertFalse(events.contains("private-marker"));
                var finished=new ArrayList<String>();
                var started=new ArrayList<String>();
                String trace=null;
                int terminal=0;
                for(String frame:events.split("\\R\\R")) {
                    var lines=frame.split("\\R");
                    var data=mapper.readTree(lines[1].substring(5));
                    String node=data.path("nodeId").asText();
                    switch(lines[0]) {
                        case "event:workflowStarted" -> trace=data.required("traceId").asText();
                        case "event:nodeStarted" -> started.add(node);
                        case "event:nodeFinished" -> {
                            finished.add(node);
                            if(data.required("status").asText().equals("SKIPPED")) {
                                assertFalse(started.contains(node));
                                assertEquals(0,data.required("durationMs").longValue());
                                assertFalse(data.has("outputs"));
                            }
                        }
                        case "event:workflowFinished" -> {
                            terminal++;
                            assertTrue(i<2);
                            assertEquals(i==0?"请用户提供订单号。":"说明订单状态：已发货",data.at("/result/answer").asText());
                        }
                        case "event:workflowFailed" -> {
                            terminal++;
                            assertEquals(2,i);
                            assertEquals("HTTP_TIMEOUT",data.required("code").asText());
                        }
                        default -> fail(lines[0]);
                    }
                }
                assertEquals(1,terminal);
                assertEquals(i==2?List.of("start","check","lookup"):List.of("start","check","lookup","ask","answer","merge","end"),finished);
                assertEquals(i==0?List.of("start","check","ask","merge","end"):i==1?
                        List.of("start","check","lookup","answer","merge","end"):List.of("start","check","lookup"),started);
                verify(transport,times(i==0?0:1)).send(any(),any(),any(),any(),anyInt());
                verify(gateway,times(i==2?0:1)).stream(any(),any(),any(),any(),any(),any());
                var history=mvc.perform(get("/api/v1/logs/traces/"+trace)).andExpect(status().isOk()).andReturn().getResponse();
                JsonNode nodes=mapper.readTree(history.getContentAsByteArray()).at("/data/nodes");
                assertEquals(7,nodes.size());
                for(var row:nodes) {
                    String key=row.required("nodeId").asText();
                    String expected=started.contains(key)?(i==2&&key.equals("lookup")?"FAILED":"SUCCEEDED"):i==2?"CANCELLED":"SKIPPED";
                    assertEquals(expected,row.required("status").asText());
                }
            }
        } finally {
            db.update("delete from workflow_run where app_id=?",id);
            db.update("delete from app_canvas where app_id=?",id);
            db.update("delete from app where id=?",id);
            db.update("delete from sys_user where id=?",id);
        }
    }
}
