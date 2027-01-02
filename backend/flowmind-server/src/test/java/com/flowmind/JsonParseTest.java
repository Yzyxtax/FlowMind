package com.flowmind;

import com.fasterxml.jackson.databind.node.*;
import com.flowmind.common.Result.Failure;
import com.flowmind.engine.*;
import com.flowmind.node.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static com.flowmind.GraphTest.JSON;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JsonParseTest {
    final Workflow.Listener listener=mock(Workflow.Listener.class);
    final Workflow engine=new Workflow(List.of(new Builtins.Start(),new Builtins.End(),
            new Builtins.Llm(null,null),new JsonParse()));

    static ObjectNode canvas(String type,String path) throws Exception {
        var c=GraphTest.draft();
        ((ObjectNode)c.at("/nodes/0/config/variables/0")).put("type",type);
        ((ObjectNode)c.at("/nodes/1")).put("type","jsonParse").putObject("config").put("input","{{s.q}}")
                .putArray("fields").addObject().put("name","text").put("type","string").put("path",path).put("required",true);
        return c;
    }

    String run(ObjectNode c,Object value) {
        var plan=engine.compiler.compile(c);
        ObjectNode input=JSON.createObjectNode();
        input.set("q",JSON.valueToTree(value));
        return engine.run(plan,GraphCompiler.inputs(plan.getFirst(),input),listener);
    }

    @Test void preservesTypesAndOmitsOnlyMissing() throws Exception {
        String raw="""
                [{"items":[{"n":0,"ok":false,"label":""}]}]
                """;
        for (String type:List.of("array","string")) {
            var c=canvas(type,"[0].items[0].label");
            var fields=(ArrayNode)c.at("/nodes/1/config/fields");
            for (String[] f:List.of(new String[]{"stock","number","[0].items[0].n"},
                    new String[]{"flag","boolean","[0].items[0].ok"},new String[]{"obj","object","[0]"},
                    new String[]{"list","array","[0].items"},new String[]{"absent","string","[1].x"}))
                fields.addObject().put("name",f[0]).put("type",f[1]).put("path",f[2]).put("required",false);
            assertEquals("",run(c,type.equals("array")?JSON.readTree(raw):raw));
            var expected=JSON.createObjectNode().put("text","").put("stock",0).put("flag",false);
            expected.set("obj",JSON.readTree(raw).get(0));
            expected.set("list",JSON.readTree(raw).at("/0/items"));
            verify(listener).finished(argThat(s->s.id().equals("m")),eq("SUCCEEDED"),anyLong(),eq(expected),isNull());
            clearInvocations(listener);
            ((ObjectNode)c.at("/nodes/2/config")).put("output","{{m.absent}}");
            assertThrows(Workflow.Problem.class,()->run(c,type.equals("array")?JSON.readTree(raw):raw));
            clearInvocations(listener);
        }
    }

    @Test void rejectsBadDeclarationsBeforeRunning() throws Exception {
        var compiler=new GraphCompiler();
        var c=canvas("string","a"+".b".repeat(31));
        compiler.compile(c);
        var f=(ObjectNode)c.at("/nodes/1/config/fields/0");
        for (String path:List.of("",".a","a..b","a.[0]","[0]x","a[*]","a[-1]","a[1000000000]","a()","a"+".b".repeat(32))) {
            f.put("path",path);
            assertThrows(Failure.class,()->compiler.compile(c),path);
        }
        f.put("path","x");
        for (String name:List.of("usage","__proto__","prototype","constructor","0x","x".repeat(65))) {
            f.put("name",name);
            ((ObjectNode)c.at("/nodes/2/config")).put("output","ok");
            assertThrows(Failure.class,()->compiler.compile(c));
        }
        f.put("name","text");
        for (String input:List.of("{{m.text}}","x{{s.q}}","{{s.q}}{{s.q}}","{{e.output}}","{}")) {
            ((ObjectNode)c.at("/nodes/1/config")).put("input",input);
            assertThrows(Failure.class,()->compiler.compile(c));
        }
        ((ObjectNode)c.at("/nodes/1/config")).put("input","{{s.q}}");
        var fields=(ArrayNode)c.at("/nodes/1/config/fields");
        fields.add(f.deepCopy());
        assertThrows(Failure.class,()->compiler.compile(c));
        fields.removeAll();
        assertThrows(Failure.class,()->compiler.compile(c));
        for(int i=0;i<32;i++) fields.add(f.deepCopy().put("name","x"+i));
        compiler.compile(c);
        fields.add(f);
        assertThrows(Failure.class,()->compiler.compile(c));
        assertThrows(Failure.class,()->compiler.compile(canvas("number","x")));
        assertThrows(Failure.class,()->compiler.compile(canvas("array","x")));
    }

    @Test void rejectsMalformedDocumentsAndFailsAtomically() throws Exception {
        var c=canvas("string","x");
        for(String value:List.of("1","null","false","{} {}","{\"x\":1,\"x\":2}","{} extra","~~~json","{","")) {
            var error=assertThrows(Workflow.Problem.class,()->run(c,value));
            assertTrue(List.of("JSON_ROOT","JSON_INVALID").contains(error.code),error.code);
        }
        ((ArrayNode)c.at("/nodes/1/config/fields")).addObject().put("path","a.b").put("name","n")
                .put("type","number").put("required",false);
        for(String[] pair:List.of(new String[]{"1","JSON_PATH_TYPE"},new String[]{"{\"b\":null}","JSON_NULL"},
                new String[]{"{\"b\":\"0\"}","JSON_TYPE"})) {
            var error=assertThrows(Workflow.Problem.class,()->run(c,"{\"x\":\"private\",\"a\":"+pair[0]+"}"));
            assertEquals(pair[1],error.code);
            assertFalse(error.getMessage().contains("private"));
            verify(listener).finished(argThat(s->s.id().equals("m")),eq("FAILED"),anyLong(),isNull(),eq(pair[1]));
        }
        assertEquals("JSON_REQUIRED",assertThrows(Workflow.Problem.class,()->run(c,"{}")).code);
        verify(listener,never()).started(argThat(s->s.id().equals("e")));
    }

    @Test void checksUtf8AndDepthForBothSources() throws Exception {
        for(String type:List.of("string","object")) {
            var c=canvas(type,"x");
            boolean text=type.equals("string");
            String limit="{\"x\":\"好\",\"y\":\""+"a".repeat(1048576-18)+"\"}";
            assertEquals(1048576,limit.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            assertEquals("好",run(c,text?limit:JSON.readTree(limit)));
            String large=limit.replace("好","好a");
            assertEquals("JSON_SIZE",assertThrows(Workflow.Problem.class,()->run(c,text?large:JSON.readTree(large))).code);
            String deep="{\"x\":\"ok\",\"y\":"+"[".repeat(31)+"]".repeat(31)+"}";
            assertEquals("ok",run(c,text?deep:JSON.readTree(deep)));
            String overflow=deep.replace("[]","[[]]");
            assertEquals("JSON_LIMIT",assertThrows(Workflow.Problem.class,()->run(c,text?overflow:JSON.readTree(overflow))).code);
        }
    }

    @Test void parsesHttpBodyWithinActiveBranch() throws Exception {
        var c=M6Test.order();
        ((ObjectNode)c.at("/nodes/3")).put("type","jsonParse").putObject("config").put("input","{{lookup.body}}")
                .putArray("fields").addObject().put("name","text").put("type","string").put("path","data[0]").put("required",true);
        var http=mock(HttpRequestNode.Transport.class);
        when(http.send(any(),any(),any(),any(),anyInt())).thenReturn(M6Test.reply(200,"{\"data\":[\"已发货\"]}"));
        var workflow=new Workflow(List.of(new Builtins.Start(),new Builtins.End(),new Builtins.Condition(),
                new Builtins.Aggregate(),new Builtins.Llm(null,null),new JsonParse(),new HttpRequestNode(M6Test.URL,http,JSON)));
        assertEquals("已发货",workflow.run(workflow.compiler.compile(c),JSON.createObjectNode().put("orderId","1"),listener));
        ((ObjectNode)c.at("/nodes/3/config")).put("input","{{ask.text}}");
        assertThrows(Failure.class,()->workflow.compiler.compile(c));
    }
}
