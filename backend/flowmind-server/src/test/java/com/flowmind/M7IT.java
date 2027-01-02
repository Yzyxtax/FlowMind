package com.flowmind;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.flowmind.ai.*;
import com.flowmind.app.RunMaintenance;
import com.flowmind.system.Accounts;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties="server.address=127.0.0.1")
@AutoConfigureMockMvc
class M7IT {
    @MockitoSpyBean JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired RunMaintenance maintenance;
    @MockitoSpyBean Accounts accounts;
    @MockitoBean ModelGateway gateway;
    @MockitoBean ModelRegistry registry;
    final long id=IdWorker.getId();
    final String path="/api/v1/apps/"+id;
    final String chat="/openapi/v1/chat-messages";
    final ModelGateway.Endpoint endpoint=new ModelGateway.Endpoint("https://mock.invalid","test","unused",5000);
    ObjectNode draft;

    @BeforeEach void setup() throws Exception {
        assertTrue(db.queryForObject("select current_database()",String.class).startsWith("flowmind_test_"));
        db.update("insert into sys_user(id,username,password_hash,role) values(?,?,?,'DEVELOPER')",id,"m7"+id,"disabled");
        db.update("insert into app(id,owner_id,name) values(?,?,'m7')",id,id);
        db.update("""
                insert into model_config(id,name,model_type,model_name,base_url,api_key_ciphertext,key_version,timeout_ms,created_by)
                values(?,?,'CHAT','test','https://mock.invalid','unused','test',5000,?)
                """,id,"test"+id,id);
        draft=GraphTest.draft();
        ((ObjectNode)draft.at("/nodes/1/config")).put("modelId",""+id);
        db.update("insert into app_canvas(id,app_id,canvas_json) values(?,?,?::jsonb)",id,id,draft.toString());
        doReturn(id).when(accounts).current();
        when(registry.resolve(ModelRegistry.Kind.CHAT,id)).thenReturn(endpoint);
        when(gateway.stream(eq(endpoint),anyString(),isNull(),isNull(),isNull(),any())).thenAnswer(call->{
            Consumer<String> sink=call.getArgument(5);
            String prompt=call.getArgument(1);
            sink.accept(prompt);
            return new ModelGateway.Completion(prompt,3);
        });
    }

    JsonNode request(MockHttpServletRequestBuilder req,int status) throws Exception {
        return mapper.readTree(mvc.perform(req).andExpect(status().is(status)).andReturn().getResponse().getContentAsByteArray());
    }

    MockHttpServletRequestBuilder body(String url,Object data) throws Exception {
        return post(url).contentType("application/json").content(mapper.writeValueAsBytes(data));
    }

    JsonNode publish(int version,int status) throws Exception {
        return request(body(path+"/publish",Map.of("canvasVersion",version)),status).path("data");
    }

    MockHttpServletRequestBuilder ask(String key,String mode,String q) throws Exception {
        return body(chat,Map.of("responseMode",mode,"inputs",Map.of("q",q))).header("Authorization","Bearer "+key);
    }

    String stream(String key) throws Exception {
        return stream(key,"hi");
    }

    String stream(String key,String input) throws Exception {
        return publicStream(ask(key,"streaming",input));
    }

    String publicStream(MockHttpServletRequestBuilder request) throws Exception {
        String frames=events(request);
        assertTrue(frames.startsWith("event:workflowStarted"));
        assertFalse(frames.contains("nodeId") || frames.contains("nodeStarted") || frames.contains("nodeFinished"));
        return frames;
    }

    String events(MockHttpServletRequestBuilder request) throws Exception {
        var req=mvc.perform(request).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncStarted()).andReturn();
        req.getAsyncResult(10000);
        return mvc.perform(asyncDispatch(req)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "想借两台投影仪,c_apply,2,yes,投影仪库存充足，可借2台。",
        "想借三台投影仪,c_apply,3,no,投影仪库存不足，仅剩2台。",
        "借用要带什么证件,c_rules,0,rules,请在校园设备借用规定中查看证件要求。",
        "今天天气如何,other,0,help,请输入设备名称和借用数量。"
    })
    void m106Borrow(String query,String category,int quantity,String selected,String answer) throws Exception {
        var sample=java.nio.file.Path.of(System.getProperty("basedir","."),"../../docs/development/m10-borrow.json");
        var canvas=mapper.readTree(sample.toAbsolutePath().normalize().toFile());
        for(var node:canvas.required("nodes")) {
            var config=(ObjectNode)node.required("config");
            if(config.has("modelId")) config.put("modelId",Long.toString(id));
        }
        when(gateway.stream(eq(endpoint),eq(query),anyString(),isNull(),isNull(),any())).thenAnswer(call->{
            String system=call.getArgument(2);
            boolean route=system.contains("c_apply");
            assertTrue(route || system.contains("设备名称"));
            String raw=route ? "{\"categoryId\":\""+category+"\"}" : "{\"device\":\"投影仪\",\"quantity\":"+quantity+"}";
            Consumer<String> sink=call.getArgument(5);
            sink.accept(raw);
            return new ModelGateway.Completion(raw,route?7:11);
        });
        request(put(path+"/canvas").contentType("application/json").content(mapper.writeValueAsBytes(
                Map.of("canvasVersion",0,"canvas",canvas))),200);
        assertEquals(canvas,request(get(path+"/canvas"),200).at("/data/canvas"));
        var inputs=Map.of("query",query);
        String debug=events(body(path+"/debug/run",Map.of("canvasVersion",1,"inputs",inputs)));
        var active=new HashSet<>(Set.of("start","route",selected,"merge","end"));
        if(quantity>0) active.addAll(Set.of("extract","parse","check"));
        var outputs=checkPath(debug,canvas,active);
        assertEquals(category,outputs.get("route").required("categoryId").asText());
        if(quantity>0) {
            assertEquals(quantity,outputs.get("extract").required("quantity").numberValue().intValue());
            assertEquals(2,outputs.get("parse").required("stock").numberValue().intValue());
        }
        assertEquals(answer,outputs.get("merge").required("merged").asText());
        String key=publish(1,200).required("apiKey").asText();
        var blocking=request(campusRequest(key,"blocking",query),200);
        assertEquals(answer,blocking.at("/data/answer").asText());
        String frames=publicStream(campusRequest(key,"streaming",query));
        assertEquals(List.of("event:workflowStarted","event:workflowFinished"),
                frames.lines().filter(line->line.startsWith("event:")).toList());
        assertFalse(frames.contains("categoryId") || frames.contains("quantity") || frames.contains("inventory"));
        var terminal=mapper.readTree(frames.substring(frames.lastIndexOf("data:")+5));
        assertEquals(answer,terminal.at("/result/answer").asText());
        assertTrue(terminal.required("durationMs").isNumber());
        assertFalse(terminal.required("traceId").asText().isBlank());
        verify(gateway,times(quantity>0?6:3)).stream(any(),any(),any(),any(),any(),any());
        assertEquals(3,db.queryForObject("select count(*) from workflow_run where app_id=? and total_tokens=?",
                Integer.class,id,quantity>0?18:7));
    }

    MockHttpServletRequestBuilder campusRequest(String key,String mode,String query) throws Exception {
        return body(chat,Map.of("responseMode",mode,"inputs",Map.of("query",query))).header("Authorization","Bearer "+key);
    }

    Map<String,JsonNode> checkPath(String debug,JsonNode canvas,Set<String> active) throws Exception {
        assertTrue(debug.contains("event:workflowFinished"),debug);
        var outputs=new HashMap<String,JsonNode>();
        for(String frame:debug.split("\\R\\R")) {
            if(!frame.startsWith("event:nodeFinished")) continue;
            var data=mapper.readTree(frame.substring(frame.indexOf("data:")+5));
            String node=data.required("nodeId").asText();
            assertEquals(active.contains(node)?"SUCCEEDED":"SKIPPED",data.required("status").asText(),node);
            assertNull(outputs.put(node,data.path("outputs")),node);
        }
        for(var node:canvas.required("nodes")) assertTrue(outputs.containsKey(node.required("id").asText()),debug);
        return outputs;
    }

    @org.springframework.boot.test.web.server.LocalServerPort int port;

    @Test void m104UsageProjectionAndStreaming() throws Exception {
        var c=ParameterExtractorTest.canvas(id);
        var config=(ObjectNode)c.at("/nodes/1/config");
        ((ArrayNode)config.get("fields")).addObject().put("name","secret").put("type","string")
                .put("description","测试脱敏").put("required",false);
        String raw="{\"device\":\"投影仪\",\"quantity\":2,\"durationDays\":3,\"secret\":\"private-marker\",\"extra\":\"hidden\"}";
        when(gateway.stream(eq(endpoint),anyString(),contains("设备名称"),isNull(),isNull(),any())).thenAnswer(call->{
            Consumer<String> sink=call.getArgument(5);
            sink.accept(raw);
            return new ModelGateway.Completion(raw,"unknown".equals(call.getArgument(1))?null:7);
        });
        String q="借两台投影仪，用三天";
        var debug=mvc.perform(body(path+"/debug/run",Map.of("canvasVersion",0,"canvas",c,"inputs",Map.of("q",q))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncStarted()).andReturn();
        debug.getAsyncResult(10000);
        var events=mvc.perform(asyncDispatch(debug)).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(events.contains("\"durationDays\":3") && events.contains("\"secret\":\"******\""),events);
        assertFalse(events.contains("private-marker") || events.contains("hidden") || events.contains("textChunk"));
        assertEquals(draft,request(get(path+"/canvas"),200).at("/data/canvas"));
        request(put(path+"/canvas").contentType("application/json").content(mapper.writeValueAsBytes(
                Map.of("canvasVersion",0,"canvas",c))),200);
        String key=publish(1,200).required("apiKey").asText();
        var answer=request(ask(key,"blocking",q),200);
        assertEquals("投影仪 × 2",answer.at("/data/answer").asText());
        var detail=request(get("/api/v1/logs/traces/"+answer.required("traceId").asText()),200).path("data");
        assertEquals(7,detail.at("/nodes/1/totalTokens").asInt());
        String frames=stream(key,q);
        assertTrue(frames.contains("投影仪 × 2") && frames.contains("durationMs") && frames.contains("traceId"));
        assertFalse(frames.contains("textChunk") || frames.contains("private-marker") || frames.contains("extra"));
        assertEquals(3,db.queryForObject("select count(*) from workflow_run where app_id=? and total_tokens=7",Integer.class,id));

        // Only a directly referenced ordinary LLM can emit public chunks.
        var llm=draft.at("/nodes/1").deepCopy();
        ((ObjectNode)llm).put("id","reply");
        ((ObjectNode)llm.get("config")).put("prompt","{{m.device}}");
        ((ArrayNode)c.get("nodes")).add(llm);
        ((ObjectNode)c.at("/nodes/2/config")).put("output","{{reply.text}}");
        ((ObjectNode)c.at("/edges/1")).put("target","reply");
        ((ArrayNode)c.get("edges")).addObject().put("id","c").put("source","reply").put("target","e")
                .put("sourcePort","output").put("targetPort","input");
        request(put(path+"/canvas").contentType("application/json").content(mapper.writeValueAsBytes(
                Map.of("canvasVersion",1,"canvas",c))),200);
        publish(2,200);
        frames=stream(key,q);
        assertTrue(frames.contains("event:textChunk") && frames.contains("投影仪") && !frames.contains("private-marker"));
        stream(key,"unknown");
        assertEquals(1,db.queryForObject("select count(*) from workflow_run where app_id=? and total_tokens=10",Integer.class,id));
        assertEquals(1,db.queryForObject("select count(*) from workflow_run where app_id=? and total_tokens is null",Integer.class,id));
    }

    @Test void m105RoutesAndIsolatesChunks() throws Exception {
        var c=QuestionClassifierTest.canvas(id);
        var branch=(ObjectNode)c.at("/nodes/4");
        branch.put("type","llm").putObject("config").put("modelId",""+id).put("prompt","规则");
        when(gateway.stream(eq(endpoint),anyString(),contains("c_rule"),isNull(),isNull(),any())).thenAnswer(call->{
            String category=switch((String)call.getArgument(1)) {
                case "借用要带什么证件" -> "c_rule";
                case "想借两台投影仪" -> "c_apply";
                default -> "other";
            };
            String raw="{\"categoryId\":\""+category+"\"}";
            Consumer<String> sink=call.getArgument(5);
            sink.accept(raw);
            return new ModelGateway.Completion(raw,7);
        });
        request(put(path+"/canvas").contentType("application/json").content(mapper.writeValueAsBytes(
                Map.of("canvasVersion",0,"canvas",c))),200);
        String key=publish(1,200).required("apiKey").asText();
        assertEquals("命中 c_apply c_apply",request(ask(key,"blocking","想借两台投影仪"),200).at("/data/answer").asText());
        String frames=stream(key,"天气");
        assertTrue(frames.contains("命中 other other") && !frames.contains("textChunk") && !frames.contains("categoryId"),frames);
        verify(gateway,times(2)).stream(any(),any(),any(),any(),any(),any());
        assertEquals(2,db.queryForObject("select count(*) from workflow_run where app_id=? and total_tokens=7",Integer.class,id));
        assertEquals("规则",request(ask(key,"blocking","借用要带什么证件"),200).at("/data/answer").asText());
        verify(gateway,times(4)).stream(any(),any(),any(),any(),any(),any());
    }

    @Test void m104BindingIdentityRemindersAndReplacement() throws Exception {
        bindingIdentity(ParameterExtractorTest.canvas(id),"input");
    }

    @Test void m106LegacyHelp() throws Exception {
        insertKnowledgeBase(IdWorker.getId());
        var canvas=mapper.readTree(getClass().getResource("/m9-campus.json"));
        ((ObjectNode)canvas.at("/nodes/2/config")).put("kbId",Long.toString(id));
        ((ObjectNode)canvas.at("/nodes/4/config")).put("modelId",Long.toString(id));
        db.update("update app_canvas set canvas_json=?::jsonb where app_id=?",canvas.toString(),id);
        assertEquals(canvas,request(get(path+"/canvas"),200).at("/data/canvas"));
        String debug=events(body(path+"/debug/run",Map.of("canvasVersion",0,"inputs",Map.of("query","帮助"))));
        var outputs=checkPath(debug,canvas,Set.of("start","check","merge","llm","end"));
        assertEquals("帮助",outputs.get("merge").required("merged").asText());
        String key=publish(0,200).required("apiKey").asText();
        String frames=publicStream(campusRequest(key,"streaming","帮助"));
        assertTrue(frames.contains("event:textChunk") && frames.contains("event:workflowFinished"));
        assertTrue(frames.contains("问题帮助，资料帮助"));
        verify(gateway,times(2)).stream(eq(endpoint),contains("问题帮助，资料帮助"),isNull(),isNull(),isNull(),any());
    }

    @Test void m105BindingIdentityRemindersAndReplacement() throws Exception {
        bindingIdentity(QuestionClassifierTest.canvas(id),"question");
    }

    private void bindingIdentity(ObjectNode c,String field) throws Exception {
        String url=path+"/canvas";
        db.update("update model_config set disable_at=now()+interval '2 days' where id=?",id);
        request(put(url).contentType("application/json").content(mapper.writeValueAsBytes(Map.of("canvasVersion",0,"canvas",c))),400);
        db.update("update model_config set disable_at=null where id=?",id);
        request(put(url).contentType("application/json").content(mapper.writeValueAsBytes(Map.of("canvasVersion",0,"canvas",c))),200);
        publish(1,200);
        assertEquals(2,db.queryForObject("select count(*) from model_reference where model_id=? and source in ('DRAFT','LIVE')",Integer.class,id));
        db.update("update model_config set plan_version=plan_version+1,disable_at=now()+interval '2 days' where id=?",id);
        assertEquals(1,db.queryForObject("select count(*) from user_notice where recipient_id=? and body like '%线上%' and body like '%草稿%'",Integer.class,id));
        db.update("insert into model_reminder(model_id,plan_version,due_at) select id,plan_version,now()-interval '1 minute' from model_config where id=?",id);
        String deliver="select deliver_model_reminder(model_id,plan_version,due_at) from model_reminder where model_id=?";
        assertTrue(db.queryForObject(deliver,Boolean.class,id));
        assertFalse(db.queryForObject(deliver,Boolean.class,id));
        ((ObjectNode)c.at("/nodes/1/config")).put(field,"需求 {{s.q}}");
        request(put(url).contentType("application/json").content(mapper.writeValueAsBytes(Map.of("canvasVersion",1,"canvas",c))),200);
        assertEquals(1,publish(2,200).path("warnings").size());
        long target=IdWorker.getId();
        db.update("""
            insert into model_config(id,name,model_type,model_name,base_url,api_key_ciphertext,key_version,timeout_ms,created_by)
            values(?,?,'CHAT','test','https://mock.invalid','unused','test',5000,?)
            """,target,"target"+target,id);
        String base="/api/v1/apps/model-replacements/";
        assertEquals("m",request(body(base+"preview",Map.of("appIds",List.of())),200).at("/data/0/nodes/0/nodeId").asText());
        var batch=Map.of("sourceId",""+id,"targetId",""+target,"applications",
                List.of(Map.of("appId",""+id,"canvasVersion",2,"nodeIds",List.of("m"))));
        assertTrue(request(body(base+"apply",batch),200).at("/data/0/success").asBoolean());
        ((ObjectNode)c.at("/nodes/1/config")).put("modelId",""+target);
        assertEquals(c,request(get(url),200).at("/data/canvas"));
        publish(3,200);
        assertEquals(2,db.queryForObject("select count(*) from model_reference where model_id=? and source='HISTORY'",Integer.class,id));
        db.update("update model_config set disable_at=now()-interval '1 minute' where id=?",id);
        request(body(path+"/rollback",Map.of("releaseVersion",1)),409);
        verifyNoInteractions(gateway);
    }

    @Test void m103ParseTemporaryDraftAndPublishedSnapshot() throws Exception {
        ObjectNode canvas=M6Test.order();
        // Reuse the two branches and merge, placing the parser before the condition.
        ((ObjectNode)canvas.at("/nodes/0/config/variables/0")).put("name","q");
        ((ObjectNode)canvas.at("/nodes/1/config")).put("left","{{lookup.stock}}").put("operator","gt").put("right",0);
        ((ObjectNode)canvas.at("/nodes/2")).put("type","jsonParse").putObject("config").put("input","{{start.q}}")
                .putArray("fields").addObject().put("path","[0].stock").put("name","stock").put("type","number").put("required",true);
        ((com.fasterxml.jackson.databind.node.ArrayNode)canvas.at("/nodes/2/config/fields")).addObject()
                .put("path","[0].stock").put("name","secret").put("type","number").put("required",false);
        ((ObjectNode)canvas.at("/nodes/3")).put("type","templateTransform").putObject("config").put("template","库存 {{lookup.stock}}");
        ((ObjectNode)canvas.at("/nodes/4")).put("type","templateTransform").putObject("config").put("template","缺货");
        ((ObjectNode)canvas.at("/edges/0")).put("target","lookup");
        ((ObjectNode)canvas.at("/edges/1")).put("target","answer");
        ((ObjectNode)canvas.at("/edges/3")).put("target","check");
        String input="[{\"stock\":2}]";
        var debug=mvc.perform(body(path+"/debug/run",Map.of("canvasVersion",0,"canvas",canvas,"inputs",Map.of("q",input))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncStarted()).andReturn();
        debug.getAsyncResult(10000);
        String events=mvc.perform(asyncDispatch(debug)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(events.contains("库存 2") && events.contains("event:workflowFinished"),events);
        assertTrue(events.contains("\"secret\":\"******\""),events);
        assertEquals(draft,request(get(path+"/canvas"),200).at("/data/canvas"));
        assertTrue(request(get("/api/v1/logs").param("appId",Long.toString(id)),200).at("/data/0/debugLocal").asBoolean());
        request(put(path+"/canvas").contentType("application/json").content(mapper.writeValueAsBytes(
                Map.of("canvasVersion",0,"canvas",canvas))),200);
        assertEquals(canvas,request(get(path+"/canvas"),200).at("/data/canvas"));
        String key=publish(1,200).required("apiKey").asText();
        assertEquals("缺货",request(ask(key,"blocking","[{\"stock\":0}]"),200).at("/data/answer").asText());
        String frames=stream(key,input);
        assertTrue(frames.contains("库存 2") && frames.contains("event:workflowFinished"));
        assertFalse(frames.contains("event:textChunk"));
        verifyNoInteractions(gateway);
    }

    @Test void m102TemplateDraftAndPublishedCallsRenderWithoutModel() throws Exception {
        ((ObjectNode)draft.at("/nodes/1")).put("type","templateTransform")
                .putObject("config").put("template","收到 {{s.q}}");
        request(put(path+"/canvas").contentType("application/json").content(mapper.writeValueAsBytes(
                Map.of("canvasVersion",0,"canvas",draft))),200);
        assertEquals(draft,request(get(path+"/canvas"),200).at("/data/canvas"));
        var debug=mvc.perform(body(path+"/debug/run",Map.of("canvasVersion",1,"inputs",Map.of("q","调试"))))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncStarted()).andReturn();
        debug.getAsyncResult(10000);
        String events=mvc.perform(asyncDispatch(debug)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(events.contains("收到 调试") && events.contains("event:workflowFinished"));
        assertFalse(events.contains("event:textChunk"));
        String key=publish(1,200).required("apiKey").asText();
        assertEquals("收到 {{s.q}}",request(ask(key,"blocking","{{s.q}}"),200).at("/data/answer").asText());
        var frames=stream(key);
        assertTrue(frames.contains("event:workflowFinished") && frames.contains("收到 hi"));
        assertFalse(frames.contains("event:textChunk"));
        verifyNoInteractions(gateway);
    }

    @Test void responseDeclaresUtf8ForLegacyClients() throws Exception {
        String key=publish(0,200).required("apiKey").asText();
        String text="工作流中文测试";
        try(var client=java.net.http.HttpClient.newHttpClient()) {
            var checks=new ArrayList<org.junit.jupiter.api.function.Executable>();
            for(String mode:List.of("blocking","streaming","invalid")) {
                String body=mapper.writeValueAsString(Map.of("inputs",Map.of("q",text),"responseMode",mode));
                var req=java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:"+port+chat))
                        .timeout(java.time.Duration.ofSeconds(10))
                        .header("Authorization","Bearer "+key)
                        .header("Content-Type","application/json; charset=utf-8")
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body)).build();
                var response=client.send(req,java.net.http.HttpResponse.BodyHandlers.ofByteArray());
                assertEquals(mode.equals("invalid")?400:200,response.statusCode());
                String header=response.headers().firstValue("Content-Type").orElseThrow();
                var type=org.springframework.http.MediaType.parseMediaType(header);
                assertEquals(mode.equals("streaming")?"event-stream":"json",type.getSubtype());
                var decoded=new String(response.body(),java.nio.charset.StandardCharsets.UTF_8);
                if(mode.equals("blocking")) assertEquals(text,mapper.readTree(decoded).at("/data/answer").asText());
                if(mode.equals("streaming")) {
                    assertTrue(decoded.contains("\"text\":\""+text+"\""));
                    assertTrue(decoded.contains("\"answer\":\""+text+"\""));
                }
                checks.add(()->assertEquals(java.nio.charset.StandardCharsets.UTF_8,type.getCharset(),mode+" "+header));
            }
            assertAll(checks);
        }
    }

    @Test void keyFailureRollsBackSnapshotAndPointer() throws Exception {
        doThrow(new IllegalStateException("simulated key failure")).when(db)
                .update(startsWith("insert into app_api_key"),any(Object[].class));
        publish(0,500);
        assertNull(db.queryForObject("select active_release_version from app where id=?",Integer.class,id));
        assertEquals(0,db.queryForObject("select count(*) from app_release where app_id=?",Integer.class,id));
        assertEquals(0,db.queryForObject("select count(*) from app_api_key where app_id=?",Integer.class,id));
    }

    @Test void expiredChatAndInvalidRequests() throws Exception {
        String key=publish(0,200).required("apiKey").asText();
        request(ask("invalid","blocking","hi"),401);
        request(ask(key,"unknown","hi"),400);
        request(body(chat,Map.of("responseMode","blocking","inputs",Map.of("other","hidden")))
                .header("Authorization","Bearer "+key),400);
        db.update("update model_config set disable_at=now()-interval '1 minute' where id=?",id);
        when(registry.resolve(ModelRegistry.Kind.CHAT,id)).thenThrow(new com.flowmind.common.Result.Failure(40402,"private-marker"));
        publish(0,409);
        var failure=request(ask(key,"blocking","hi"),503);
        assertFalse(failure.toString().contains("private-marker"));
        var detail=request(get("/api/v1/logs/traces/"+failure.path("traceId").asText()),200);
        assertEquals("MODEL_DISABLED",detail.at("/data/code").asText());
        assertEquals("FAILED",detail.at("/data/nodes/1/status").asText());
        verifyNoInteractions(gateway);
    }

    @Test void releaseRotationAndRetention() throws Exception {
        publish(1,409);
        db.update("update model_config set disable_at=now()+interval '1 day' where id=?",id);
        var first=publish(0,200);
        assertEquals(1,first.path("warnings").size());
        String key=first.required("apiKey").asText();
        var overview=request(get(path+"/releases"),200).path("data");
        assertFalse(overview.toString().contains(key));
        String keyId=overview.at("/keys/0/id").textValue();
        assertNotNull(keyId);
        assertTrue(stream(key).contains("event:textChunk"));
        ((ObjectNode)draft.at("/nodes/2/config")).put("output","新版 {{m.text}}");
        request(put(path+"/canvas").contentType("application/json").content(mapper.writeValueAsBytes(
                Map.of("canvasVersion",0,"canvas",draft))),200);
        assertEquals("hi",request(ask(key,"blocking","hi"),200).at("/data/answer").asText());
        assertTrue(publish(1,200).path("apiKey").isNull());
        var frames=stream(key);
        assertFalse(frames.contains("textChunk"));
        assertTrue(frames.contains("新版 hi"));
        request(body(path+"/rollback",Map.of("releaseVersion",1)),200);
        var answer=request(ask(key,"blocking","hi"),200);
        assertEquals("hi",answer.at("/data/answer").asText());
        String trace=answer.required("traceId").asText();
        String url="/api/v1/logs/traces/"+trace;
        var detail=request(get(url),200).path("data");
        assertEquals(1,detail.path("releaseVersion").asInt());
        assertEquals(keyId,detail.path("apiKeyId").textValue());
        assertEquals(3,detail.path("nodes").size());
        assertEquals(3,detail.at("/nodes/1/totalTokens").asInt());
        assertEquals(trace,request(get("/api/v1/logs?appId="+id),200).at("/data/0/traceId").asText());
        assertEquals(3,publish(1,200).path("releaseVersion").asInt());
        assertEquals(0,db.queryForObject("""
                select count(*) from workflow_node_run n join workflow_run r on r.id=n.run_id
                where r.app_id=? and (n.inputs is not null or n.outputs is not null)
                """,Integer.class,id));
        doReturn(id+1).when(accounts).current();
        request(get(url),403);
        request(body(path+"/rollback",Map.of("releaseVersion",1)),403);
        request(get(path+"/releases"),403);
        doReturn(id).when(accounts).current();
        var other=request(body(path+"/keys",Map.of("name","rotation")),200).at("/data/apiKey").asText();
        request(delete(path+"/keys/"+keyId),200);
        request(ask(key,"blocking","hi"),401);
        db.update("update app_api_key set qpm_limit=1 where app_id=?",id);
        request(ask(other,"blocking","hi"),200);
        request(ask(other,"blocking","hi"),429);
        db.update("update model_config set enabled=false where id=?",id);
        publish(1,409);
        request(body(path+"/rollback",Map.of("releaseVersion",1)),409);
        assertTrue(db.queryForObject("select bool_or(body like '%线上%' and body like '%草稿%') from user_notice where recipient_id=?",Boolean.class,id));
        db.update("update workflow_node_run set finished_at=now()-interval '8 days' where run_id=(select id from workflow_run where trace_id=?)",trace);
        maintenance.clean();
        assertEquals(0,request(get(url),200).at("/data/nodes").size());
        db.update("update workflow_run set status='RUNNING',finished_at=null where trace_id=?",trace);
        maintenance.afterPropertiesSet();
        assertEquals("INTERRUPTED",request(get(url),200).at("/data/code").asText());
        db.update("update workflow_run set finished_at=now()-interval '31 days' where trace_id=?",trace);
        maintenance.clean();
        request(get(url),403);
        db.update("update app set deleted=true where id=?",id);
        request(ask(other,"blocking","hi"),401);
    }

    @Test void inFlightSnapshotAndConcurrentPublish() throws Exception {
        String key=publish(0,200).required("apiKey").asText();
        var entered=new CountDownLatch(20);
        var resume=new CountDownLatch(1);
        doAnswer(call->{
            entered.countDown();
            assertTrue(resume.await(15,TimeUnit.SECONDS));
            return new ModelGateway.Completion(call.getArgument(1),3);
        }).when(gateway).stream(eq(endpoint),anyString(),isNull(),isNull(),isNull(),any());
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var calls=new ArrayList<Future<JsonNode>>();
            for(int i=0;i<20;i++) {
                String q="q"+i;
                calls.add(pool.submit(()->request(ask(key,"blocking",q),200)));
            }
            try {
                assertTrue(entered.await(10,TimeUnit.SECONDS));
                ((ObjectNode)draft.at("/nodes/2/config")).put("output","new:{{m.text}}");
                request(put(path+"/canvas").contentType("application/json").content(mapper.writeValueAsBytes(
                        Map.of("canvasVersion",0,"canvas",draft))),200);
                var concurrent=pool.submit(()->publish(1,200));
                assertEquals(Set.of(2,3),Set.of(publish(1,200).path("releaseVersion").asInt(),
                        concurrent.get().path("releaseVersion").asInt()));
            } finally { resume.countDown(); }
            var traces=new HashSet<String>();
            for(int i=0;i<20;i++) {
                var r=calls.get(i).get();
                assertEquals("q"+i,r.at("/data/answer").asText());
                assertTrue(traces.add(r.path("traceId").asText()));
            }
            assertEquals(20,db.queryForObject("select count(*) from workflow_run where app_id=? and release_version=1 and status='SUCCEEDED'",Integer.class,id));
            var latest=request(ask(key,"blocking","next"),200);
            assertEquals("new:next",latest.at("/data/answer").asText());
            assertEquals(3,request(get("/api/v1/logs/traces/"+latest.path("traceId").asText()),200).at("/data/releaseVersion").asInt());
            var summary=request(get(path+"/releases?summary=true"),200).path("data");
            assertEquals(1,summary.path("history").size());
            assertEquals(3,summary.at("/history/0/releaseVersion").asInt());
            assertEquals(0,summary.path("keys").size());
            assertEquals(1,request(get(path+"/releases"),200).at("/data/keys").size());
        }
    }

    private void insertKnowledgeBase(long... models) {
        for(long model:models) db.update("""
                insert into model_config(id,name,model_type,model_name,base_url,api_key_ciphertext,key_version,timeout_ms,dimension,created_by)
                values(?,?,'EMBEDDING','test','https://mock.invalid','unused','test',5000,1024,?)
                """,model,"embedding"+model,id);
        db.update("insert into knowledge_base(id,owner_id,name,embedding_model_id) values(?,?,'kb',?)",id,id,models[0]);
    }

    @Test void migratedKnowledgeRecoversWithoutPublishing() throws Exception {
        long replacement=IdWorker.getId();
        insertKnowledgeBase(id+1,replacement);
        var kb=(ObjectNode)draft.at("/nodes/1").deepCopy();
        kb.put("type","knowledgeRetrieval").put("id","kb").putObject("config").put("kbId",""+id).put("query","{{s.q}}");
        ((ArrayNode)draft.path("nodes")).insert(1,kb);
        ((ObjectNode)draft.at("/edges/0")).put("target","kb");
        ((ArrayNode)draft.path("edges")).addObject().put("id","c").put("source","kb").put("target","m")
                .put("sourcePort","output").put("targetPort","input");
        db.update("update app_canvas set canvas_json=?::jsonb where app_id=?",draft.toString(),id);
        String key=publish(0,200).required("apiKey").asText();
        db.update("update model_config set disable_at=now()-interval '1 minute' where id=?",id+1);
        var failure=request(ask(key,"blocking","hi"),503);
        assertFalse(failure.toString().contains("LOCKED"));
        assertEquals("KNOWLEDGE_BASE_LOCKED",request(get("/api/v1/logs/traces/"+failure.path("traceId").asText()),200).at("/data/code").asText());
        String failed=stream(key);
        assertTrue(failed.contains("workflowFailed") && !failed.contains("LOCKED") && !failed.contains("workflowFinished"));
        verifyNoInteractions(gateway);
        publish(0,409);
        db.update("update knowledge_base set migration_target_id=? where id=?",replacement,id);
        request(body(path+"/rollback",Map.of("releaseVersion",1)),409);
        db.update("update knowledge_base set migration_target_id=null,embedding_model_id=? where id=?",replacement,id);
        when(registry.resolve(ModelRegistry.Kind.EMBEDDING,replacement)).thenReturn(endpoint);
        float[] vector=new float[1024];
        vector[0]=1;
        when(gateway.embed(endpoint,"hi")).thenReturn(vector);
        assertEquals("hi",request(ask(key,"blocking","hi"),200).at("/data/answer").asText());
        assertEquals(1,request(get(path+"/releases"),200).at("/data/active").asInt());
    }
    @Test void m95ConsoleQuotaIsStableAcrossPermits(@Autowired org.springframework.data.redis.core.StringRedisTemplate redis) throws Exception {
        publish(0,200);
        String counter="flowmind:console:"+id+":"+id;
        redis.opsForValue().set(counter,"60",java.time.Duration.ofMinutes(1));
        try {
            for(String mode:List.of("blocking","streaming"))
                request(body(path+"/call-test",Map.of("expectedReleaseVersion",1,"inputs",Map.of("q","hello"),"responseMode",mode)),429);
            assertEquals("62",redis.opsForValue().get(counter));
            verifyNoInteractions(gateway);
            assertEquals(0,db.queryForObject("select count(*) from workflow_run where app_id=?",Integer.class,id));
        } finally { redis.delete(counter); }
    }

    @Test void m95ConsoleUsesOnlyLiveSnapshotAndPublicEvents() throws Exception {
        String url=path+"/call-test";
        var payload=Map.of("expectedReleaseVersion",1,"inputs",Map.of("q","hello"),"responseMode","blocking");
        request(get(url),409);
        request(body(url,payload),409);
        publish(0,200);
        assertEquals("q",request(get(url),200).at("/data/variables/0/name").asText());
        request(body(url,Map.of("expectedReleaseVersion",2,"inputs",Map.of("q","hello"),"responseMode","blocking")),409);
        request(body(url,Map.of("expectedReleaseVersion",1,"inputs",Map.of(),"responseMode","blocking")),400);
        doReturn(id+1).when(accounts).current();
        request(get(url),403);
        request(body(url,payload),403);
        doReturn(id).when(accounts).current();
        verifyNoInteractions(gateway);
        db.update("update app_canvas set canvas_json=jsonb_set(canvas_json,'{nodes,1,config,prompt}',to_jsonb('draft'::text)),canvas_version=1 where app_id=?",id);
        var response=request(body(url,payload),200);
        assertEquals("hello",response.at("/data/answer").asText());
        assertFalse(response.toString().contains("apiKey"));
        assertEquals(1,db.queryForObject("""
            select count(*) from workflow_run where trace_id=? and run_type='CONSOLE'
            and release_version=1 and operator_id=? and api_key_id is null and canvas_version is null
            """,Integer.class,response.get("traceId").asText(),id));
        var async=mvc.perform(body(url,Map.of("expectedReleaseVersion",1,"inputs",Map.of("q","hello"),"responseMode","streaming"))).andReturn();
        async.getAsyncResult(10000);
        String events=mvc.perform(asyncDispatch(async)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(events.contains("nodeId")||events.contains("nodeFinished"));
        assertEquals(1,events.split("event:workflowFinished",-1).length-1);
        assertTrue(events.contains("hello"));
        publish(1,200);
        request(body(url,payload),409);
        verify(gateway,times(2)).stream(eq(endpoint),anyString(),isNull(),isNull(),isNull(),any());
    }

    @Test void m95ReplacementIsAtomicPerAppAndDoesNotPublish() throws Exception {
        publish(0,200);
        long target=IdWorker.getId(),other=IdWorker.getId();
        db.update("insert into app(id,owner_id,name) values(?,?,'second')",other,id);
        db.update("insert into app_canvas(id,app_id,canvas_json) values(?,?,?::jsonb)",other,other,draft.toString());
        db.update("""
            insert into model_config(id,name,model_type,model_name,base_url,api_key_ciphertext,key_version,timeout_ms,created_by)
            values(?,?,'CHAT','test','https://mock.invalid','unused','test',5000,?)
            """,target,"target"+target,id);
        db.update("update model_config set disable_at=now()+interval '1 day' where id=?",id);
        String base="/api/v1/apps/model-replacements/";
        var preview=request(body(base+"preview",Map.of("appIds",List.of())),200).path("data");
        assertEquals(2,preview.size());
        assertEquals("m",preview.at("/0/nodes/0/nodeId").asText());
        var batch=new HashMap<String,Object>();
        batch.put("sourceId",""+id);
        batch.put("targetId",""+target);
        batch.put("applications",List.of(Map.of("appId",""+id,"canvasVersion",0,"nodeIds",List.of("m","missing"))));
        assertFalse(request(body(base+"apply",batch),200).at("/data/0/success").asBoolean());
        db.update("update app_canvas set canvas_version=1 where app_id=?",other);
        batch.put("applications",List.of(Map.of("appId",""+id,"canvasVersion",0,"nodeIds",List.of("m")),
            Map.of("appId",""+other,"canvasVersion",0,"nodeIds",List.of("m"))));
        var result=request(body(base+"apply",batch),200);
        assertTrue(result.at("/data/0/success").asBoolean(),result.toString());
        assertFalse(result.at("/data/1/success").asBoolean());
        assertEquals(draft,mapper.readTree(db.queryForObject("select canvas_json::text from app_release where app_id=?",String.class,id)));
        assertEquals(draft,mapper.readTree(db.queryForObject("select canvas_json::text from app_canvas where app_id=?",String.class,other)));
        ((ObjectNode)draft.at("/nodes/1/config")).put("modelId",""+target);
        assertEquals(draft,mapper.readTree(db.queryForObject("select canvas_json::text from app_canvas where app_id=?",String.class,id)));
        verifyNoInteractions(gateway);
    }
}
