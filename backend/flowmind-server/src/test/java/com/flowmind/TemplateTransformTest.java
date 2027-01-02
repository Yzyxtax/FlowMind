package com.flowmind;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowmind.ai.ModelGateway;
import com.flowmind.ai.ModelRegistry;
import com.flowmind.common.Result.Failure;
import com.flowmind.engine.GraphCompiler;
import com.flowmind.engine.Workflow;
import com.flowmind.node.Builtins;
import java.util.List;
import org.junit.jupiter.api.Test;
import static com.flowmind.GraphTest.JSON;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TemplateTransformTest {
    final ModelRegistry models=mock(ModelRegistry.class);
    final ModelGateway gateway=mock(ModelGateway.class);
    final Workflow.Listener listener=mock(Workflow.Listener.class);
    final Workflow engine=new Workflow(List.of(new Builtins.Start(),new Builtins.End(),
            new Builtins.Llm(models,gateway),new Builtins.TemplateTransform()));

    static ObjectNode draft(String template) throws Exception {
        var canvas=GraphTest.draft();
        var node=(ObjectNode)canvas.at("/nodes/1");
        node.put("type","templateTransform").putObject("config").put("template",template);
        ((ObjectNode)canvas.at("/nodes/0/config/variables/0")).put("type","object");
        return canvas;
    }

    String run(ObjectNode canvas) throws Exception {
        var plan=engine.compiler.compile(canvas);
        var input=(ObjectNode)JSON.readTree("""
            {"q":{"n":0,"ok":false,"items":["中文",2],"obj":{"x":1},"text":"{{s.q.n}}","empty":"","nil":null}}
            """);
        return engine.run(plan,GraphCompiler.inputs(plan.getFirst(),input),listener);
    }

    @Test void convertsSingleReferencesAndRendersOnlyOnce() throws Exception {
        assertEquals("0",run(draft("{{s.q.n}}")));
        assertEquals("false",run(draft("{{s.q.ok}}")));
        assertEquals("",run(draft("{{s.q.empty}}")));
        assertEquals("[\"中文\",2]",run(draft("{{s.q.items}}")));
        assertEquals("{\"x\":1}",run(draft("{{s.q.obj}}")));
        assertEquals("{{s.q.n}}",run(draft("{{s.q.text}}")));
        var c=draft("库存 {{s.q.n}}\n{{s.q.items[0]}} {{s.q.text}}");
        ((ObjectNode)c.at("/nodes/2/config")).put("output","{{m.text}}|{{m.text}}");
        assertEquals("库存 0\n中文 {{s.q.n}}|库存 0\n中文 {{s.q.n}}",run(c));
        verifyNoInteractions(gateway,models);
        verify(listener,never()).delta(any(),anyString());
    }

    @Test void capsRepeatedReferencesBeforeAppending() throws Exception {
        var plan=engine.compiler.compile(draft("{{s.q.text}}{{s.q.text}}"));
        var input=JSON.createObjectNode();
        var q=input.putObject("q");
        q.put("text","a".repeat(524288));
        assertEquals(1048576,engine.run(plan,input,listener).length());
        q.put("text","a".repeat(524289));
        assertEquals("TEMPLATE_OUTPUT_LIMIT",assertThrows(Workflow.Problem.class,
                ()->engine.run(plan,input,listener)).code);
    }

    @Test void rejectsInvalidReferencesAndPreservesEndRules() throws Exception {
        for(String bad:List.of("  ","{{s.q","{{s.missing}}","{{m.text}}","{{e.output}}")) {
            var c=draft(bad);
            assertTrue(assertThrows(Failure.class,()->new GraphCompiler().compile(c))
                    .getMessage().contains("m.config.template"));
        }
        for(String bad:List.of("{{s.q.absent}}","{{s.q.items[2]}}","{{s.q.nil}}","{{s.q.n.x}}"))
            assertTrue(assertThrows(Workflow.Problem.class,()->run(draft(bad)))
                    .getMessage().contains("m.config.template"));
        var c=draft("常量");
        assertEquals("常量",run(c));
        ((ObjectNode)c.at("/nodes/2/config")).put("output","{{s.q}}");
        assertThrows(Failure.class,()->engine.compiler.compile(c));
    }
}
