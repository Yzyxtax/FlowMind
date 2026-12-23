package com.flowmind;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.flowmind.engine.*;
import com.flowmind.node.Builtins;
import java.util.*;
import java.util.function.Consumer;
import static org.mockito.Mockito.*;
import com.flowmind.common.Result.Failure;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GraphTest {
    static final ObjectMapper JSON = new ObjectMapper();
    static ObjectNode draft() throws Exception {
        return (ObjectNode) JSON.readTree("""
            {"schemaVersion":"1.0","viewport":{"x":0,"y":0,"zoom":1},"nodes":[
            {"id":"s","type":"start","name":"开始","position":{"x":0,"y":0},"config":{"variables":[{"name":"q","type":"string","required":true}]}},
            {"id":"m","type":"llm","name":"回答","position":{"x":1,"y":0},"config":{"modelId":"1","prompt":"{{s.q}}"}},
            {"id":"e","type":"end","name":"结束","position":{"x":2,"y":0},"config":{"output":"{{m.text}}"}}],
            "edges":[{"id":"a","source":"s","sourcePort":"output","target":"m","targetPort":"input"},
            {"id":"b","source":"m","sourcePort":"output","target":"e","targetPort":"input"}]}
            """);
    }

    @Test void compileAndRejectInvalidGraphs() throws Exception {
        var graph = new GraphCompiler();
        var valid = draft();
        assertEquals(3,graph.compile(valid).size());
        for (String[] edit : new String[][]{{"/edges/0","target","s"},{"/edges/1","targetPort","bad"},
                {"/nodes/1/config","prompt","{{e.output}}"}, {"/nodes/1/config","prompt","{{s.missing}}"},
                {"/nodes/2/config","output","{{m.usage}}"}}) {
            var copy = valid.deepCopy();
            ((ObjectNode)copy.at(edit[0])).put(edit[1],edit[2]);
            assertThrows(Failure.class,()->graph.compile(copy));
        }
        ((ArrayNode)valid.get("edges")).remove(1);
        assertThrows(Failure.class,()->graph.compile(valid));
    }

    @Workflow.NodeType("fork")
    static class Fork implements Workflow.Executor {
        public Set<String> ports() { return Set.of("yes","no"); }
        public Workflow.Output execute(GraphCompiler.Step s,ObjectNode args,Consumer<String> sink) {
            return new Workflow.Output(args,"yes");
        }
    }
    @Workflow.NodeType("variableAggregator")
    static class Join implements Workflow.Executor {
        public Workflow.Output execute(GraphCompiler.Step s,ObjectNode args,Consumer<String> sink) {
            return new Workflow.Output(args);
        }
    }

    @Test void skipPropagationAndInputIsolation() throws Exception {
        var engine=new Workflow(List.of(new Builtins.Start(),new Builtins.End(),
                new Builtins.Llm(null,null),new Fork(),new Join()));
        var graph=draft();
        var nodes=(ArrayNode)graph.get("nodes");
        nodes.add(((ObjectNode)nodes.get(1)).deepCopy().put("id","fork").put("type","fork"));
        nodes.add(((ObjectNode)nodes.get(1)).deepCopy().put("id","join").put("type","variableAggregator"));
        ((ObjectNode)nodes.get(4)).putObject("config").putArray("candidates")
                .add(JSON.readTree("{\"edgeId\":\"fork yes join\",\"value\":\"{{s.q}}\"}"))
                .add(JSON.readTree("{\"edgeId\":\"m2 output join\",\"value\":\"{{m2.text}}\"}"));
        nodes.add(((ObjectNode)nodes.get(1)).deepCopy().put("id","m2"));
        ((ObjectNode)graph.at("/nodes/2/config")).put("output","{{s.q}}");
        var edges=(ArrayNode)graph.get("edges");
        edges.removeAll();
        for (var row:List.of("s output fork","fork yes join","fork no m","m output m2","m2 output join","join output e")) {
            var parts=row.split(" ");
            edges.addObject().put("id",row).put("source",parts[0]).put("sourcePort",parts[1])
                    .put("target",parts[2]).put("targetPort","input");
        }
        var plan=engine.compiler.compile(graph);
        assertThrows(Failure.class,()->GraphCompiler.inputs(plan.getFirst(),JSON.createObjectNode().put("q",false)));
        try (var pool=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var tasks=new ArrayList<java.util.concurrent.Future<String>>();
            for (int i=0;i<20;i++) {
                var args=JSON.createObjectNode().put("q","value"+i);
                tasks.add(pool.submit(()->{
                    var listener=mock(Workflow.Listener.class);
                    String answer=engine.run(plan,args,listener);
                    verify(listener,times(2)).finished(any(),eq("SKIPPED"),eq(0L),isNull(),isNull());
                    return answer;
                }));
            }
            for (int i=0;i<20;i++) assertEquals("value"+i,tasks.get(i).get());
        }
    }
}
