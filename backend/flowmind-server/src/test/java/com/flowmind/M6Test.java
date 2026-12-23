package com.flowmind;

import com.fasterxml.jackson.databind.node.*;
import com.flowmind.ai.*;
import com.flowmind.common.Result.Failure;
import com.flowmind.engine.*;
import com.flowmind.knowledge.Knowledge;
import com.flowmind.node.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static com.flowmind.GraphTest.JSON;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class M6Test {
    static final String URL="https://example.org/orders";
    static ObjectNode order() throws Exception {
        try(var stream=M6Test.class.getResourceAsStream("/m6-order.json")) {
            return (ObjectNode)JSON.readTree(stream);
        }
    }
    final ModelRegistry models=mock(ModelRegistry.class);
    final ModelGateway gateway=mock(ModelGateway.class);
    final Knowledge kb=mock(Knowledge.class);
    final HttpRequestNode.Transport transport=mock(HttpRequestNode.Transport.class);
    final Workflow.Listener listener=mock(Workflow.Listener.class);
    final Workflow engine=new Workflow(List.of(new Builtins.Start(),new Builtins.End(),new Builtins.Condition(),
            new Builtins.Aggregate(),new Builtins.Llm(models,gateway),new Builtins.Retrieval(kb,JSON),
            new HttpRequestNode(URL,transport,JSON)));
    String run(ObjectNode canvas,String orderId) {
        var plan=engine.compiler.compile(canvas);
        var input=JSON.createObjectNode();
        if(orderId!=null) input.put("orderId",orderId);
        return engine.run(plan,GraphCompiler.inputs(plan.getFirst(),input),listener);
    }
    static ObjectNode at(ObjectNode canvas,String path) { return (ObjectNode)canvas.at(path); }
    static HttpRequestNode.Reply reply(int status,String body) {
        return new HttpRequestNode.Reply(status,"application/json; charset=utf-8",body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test void rejectInvalidBindingsScopeTypesAndPorts() throws Exception {
        for(var edit:List.of(new String[]{"/nodes/6/config","output","{{answer.text}}"},
                new String[]{"/nodes/5/config/candidates/0","edgeId","e6"},
                new String[]{"/nodes/5/config/candidates/0","value","{{ask.text}}"},
                new String[]{"/nodes/5/config/candidates/1","value","X{{ask.text}}"},
                new String[]{"/nodes/1/config","operator","gt"},new String[]{"/nodes/1/config","operator","eval"},
                new String[]{"/nodes/1/config","left","{{start.orderId.x}}"},
                new String[]{"/edges/2","sourcePort","true"},new String[]{"/edges/4","target","check"},
                new String[]{"/nodes/2/config","method","DELETE"},new String[]{"/nodes/2/config","body","x"},
                new String[]{"/nodes/2/config","url","http://example.org"},
                new String[]{"/nodes/2/config","url","https://example.org/{{start.orderId}}"},
                new String[]{"/nodes/2/config","url","https://user@example.org/"})) {
            var c=order();
            at(c,edit[0]).put(edit[1],edit[2]);
            assertThrows(Failure.class,()->run(c,null),Arrays.toString(edit));
        }
        var c=order();
        ((ArrayNode)c.get("edges")).remove(2);
        assertThrows(Failure.class,()->run(c,null));
        var headers=order();
        at(headers,"/nodes/2/config").putObject("headers").put("Authorization","forbidden");
        assertThrows(Failure.class,()->run(headers,"1"));
        verifyNoInteractions(transport,models,gateway,kb);
    }

    @Test void allComparisonsAndTypedMerge() throws Exception {
        for(String op:List.of("eq","ne","gt","gte","lt","lte")) {
            var c=order();
            at(c,"/nodes/1/config").put("left",2).put("operator",op).put("right",2.0);
            boolean hit=Set.of("eq","gte","lte").contains(op);
            var plan=engine.compiler.compile(c);
            var result=new Builtins.Condition().execute(plan.get(1),at(c,"/nodes/1/config"),s->{});
            assertEquals(Boolean.toString(hit),result.branch());
            assertEquals(hit,result.values().get("conditionResult").booleanValue());
        }
        var c=order();
        at(c,"/nodes/1/config").put("right",0);
        assertThrows(Failure.class,()->run(c,null));
    }

    @Test void keepFalsyNullAndDistinguishMissingFromInvalidPath() throws Exception {
        var c=order();
        at(c,"/nodes/5/config/candidates/0").put("value","{{lookup.body.data[0]}}");
        at(c,"/nodes/6/config").put("output","{{start.orderId}}");
        when(gateway.stream(any(),any(),any(),any(),any(),any())).thenReturn(new ModelGateway.Completion("ok",1));
        var values=new ArrayList<String>();
        doAnswer(call->{
            var step=call.getArgument(0,GraphCompiler.Step.class);
            if(step.id().equals("merge") && call.getArgument(3)!=null)
                values.add(call.getArgument(3,ObjectNode.class).required("merged").toString());
            return null;
        }).when(listener).finished(any(),any(),anyLong(),any(),any());
        for(String value:List.of("false","0","\"\"","null","","bad")) {
            String data=value.equals("bad")?"1":"["+value+"]";
            when(transport.send(any(),any(),any(),any(),anyInt())).thenReturn(reply(200,"{\"status\":\"ok\",\"data\":"+data+"}"));
            if(value.isEmpty()||value.equals("bad")) {
                assertEquals(value.isEmpty()?"NO_AGGREGATE_VALUE":"INVALID_REFERENCE",
                        assertThrows(Workflow.Problem.class,()->run(c,"0012")).code);
            } else assertEquals("0012",run(c,"0012"));
        }
        assertEquals(List.of("false","0","\"\"","null"),values);
        at(c,"/nodes/6/config").put("output","{{merge.merged}}");
        when(transport.send(any(),any(),any(),any(),anyInt())).thenReturn(reply(200,"{\"status\":\"ok\",\"data\":[null]}"));
        assertThrows(Workflow.Problem.class,()->run(c,"0012"));
    }

    @Test void skippedKnowledgeAndDisabledModel() throws Exception {
        var c=order();
        at(c,"/nodes/4").put("type","knowledgeRetrieval").putObject("config").put("kbId","1").put("query","q");
        at(c,"/nodes/5/config/candidates/1").put("value","{{ask.count}}");
        when(transport.send(any(),any(),any(),any(),anyInt())).thenReturn(reply(200,"{\"status\":\"ok\"}"));
        when(gateway.stream(any(),any(),any(),any(),any(),any())).thenReturn(new ModelGateway.Completion("ok",1));
        assertEquals("ok",run(c,"1"));
        verifyNoInteractions(kb);
        c=order();
        at(c,"/nodes/4/config").put("modelId","2");
        when(models.resolve(ModelRegistry.Kind.CHAT,2L)).thenThrow(new Failure(40402,"disabled"));
        assertEquals("ok",run(c,"1"));
        clearInvocations(transport,gateway);
        var disabled=c;
        assertEquals("MODEL_DISABLED",assertThrows(Workflow.Problem.class,()->run(disabled,null)).code);
        verifyNoInteractions(transport,gateway);
    }

    @Test void postQueryEncodingNoReparseAndPlainText() throws Exception {
        var c=order();
        var http=at(c,"/nodes/2/config").put("method","POST");
        http.putObject("headers").put("Accept","text/plain");
        http.putObject("body").putArray("data").add("{{start.orderId}}").add("{{check.conditionResult}}").add(0);
        at(c,"/nodes/3/config").put("prompt","{{lookup.body}}");
        when(transport.send(any(),eq("POST"),any(),any(),anyInt())).thenAnswer(call->{
            assertEquals("id=a%26b+%7B%7Bx%7D%7D",call.getArgument(0,java.net.URI.class).getRawQuery());
            assertEquals("text/plain",call.getArgument(2,ObjectNode.class).get("Accept").asText());
            assertEquals(JSON.readTree("{\"data\":[\"a&b {{x}}\",true,0]}"),JSON.readTree(call.getArgument(3,byte[].class)));
            assertTrue(call.getArgument(4,Integer.class)<=30000);
            return new HttpRequestNode.Reply(201,"text/plain","done".getBytes());
        });
        when(gateway.stream(any(),eq("done"),any(),any(),any(),any())).thenReturn(new ModelGateway.Completion("done",1));
        assertEquals("done",run(c,"a&b {{x}}"));
    }

    @Test void nestedSplitSkipsEntireInnerJoinAndPreservesEdgeIdentity() throws Exception {
        var c=order();
        var nodes=(ArrayNode)c.get("nodes");
        nodes.add(at(c,"/nodes/1").deepCopy().put("id","outer"));
        var endMerge=at(c,"/nodes/5").deepCopy().put("id","finalMerge");
        var list=endMerge.putObject("config").putArray("candidates");
        list.addObject().put("edgeId","e7").put("value","{{merge.merged}}");
        list.addObject().put("edgeId","fallback").put("value","{{start.orderId}}");
        nodes.add(endMerge);
        at(c,"/nodes/6/config").put("output","{{finalMerge.merged}}");
        at(c,"/edges/0").put("target","outer");
        at(c,"/edges/6").put("target","finalMerge");
        var edges=(ArrayNode)c.get("edges");
        for(String row:List.of("inner outer true check","fallback outer false finalMerge","last finalMerge output end")) {
            var p=row.split(" ");
            edges.addObject().put("id",p[0]).put("source",p[1]).put("sourcePort",p[2]).put("target",p[3]).put("targetPort","input");
        }
        assertEquals("",run(c,null));
        verify(listener).finished(argThat(s->s.id().equals("merge")),eq("SKIPPED"),eq(0L),isNull(),isNull());
        verifyNoInteractions(transport,gateway,models,kb);
        when(transport.send(any(),any(),any(),any(),anyInt())).thenReturn(reply(200,"{\"status\":\"ok\"}"));
        when(gateway.stream(any(),any(),any(),any(),any(),any())).thenReturn(new ModelGateway.Completion("inner",1));
        assertEquals("inner",run(c,"0012"));
    }

    @Test void deniedRedirectBadResponseAndBudget() throws Exception {
        var c=order();
        at(c,"/nodes/2/config").put("url",URL+"/other");
        assertEquals("HTTP_TARGET_DENIED",assertThrows(Workflow.Problem.class,()->run(c,"1")).code);
        verifyNoInteractions(transport);
        when(transport.send(any(),any(),any(),any(),anyInt())).thenReturn(reply(302,""),reply(500,""),reply(200,"{} {}"))
                .thenAnswer(call->{Thread.sleep(5000);return reply(200,"{}");});
        for(String code:List.of("HTTP_STATUS","HTTP_STATUS","HTTP_INVALID_JSON"))
            assertEquals(code,assertThrows(Workflow.Problem.class,()->run(order(),"1")).code);
        var plan=engine.compiler.compile(order());
        assertEquals("HTTP_TIMEOUT",assertThrows(Workflow.Problem.class,()->engine.run(plan,
                JSON.createObjectNode().put("orderId","1"),listener,System.nanoTime()+300_000_000)).code);
        verify(transport,times(4)).send(any(),any(),any(),any(),anyInt());
        verifyNoInteractions(models,gateway);
    }
}
