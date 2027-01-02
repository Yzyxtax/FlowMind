package com.flowmind;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowmind.ai.*;
import com.flowmind.common.Result.Failure;
import com.flowmind.engine.*;
import com.flowmind.node.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QuestionClassifierTest {
    final ModelRegistry models=mock(ModelRegistry.class);
    final ModelGateway gateway=mock(ModelGateway.class);
    final QuestionClassifier classifier=new QuestionClassifier(models,gateway);
    final ModelGateway.Endpoint endpoint=new ModelGateway.Endpoint("https://mock.invalid","mock","unused",5000);

    static ObjectNode canvas(long model) throws Exception {
        var c=GraphTest.draft();
        var categories=((ObjectNode)c.at("/nodes/1")).put("type","questionClassifier").putObject("config")
                .put("modelId",Long.toString(model)).put("question","{{s.q}}").putArray("categories");
        var nodes=(com.fasterxml.jackson.databind.node.ArrayNode)c.get("nodes");
        var edges=(com.fasterxml.jackson.databind.node.ArrayNode)c.get("edges");
        ((ObjectNode)c.at("/edges/1")).put("source","join");
        ((ObjectNode)c.at("/nodes/2/config")).put("output","{{join.merged}}");
        var join=nodes.addObject().put("id","join").put("name","合流").put("type","variableAggregator");
        join.set("position",c.at("/nodes/1/position"));
        var candidates=join.putObject("config").putArray("candidates");
        for(String id:List.of("c_rule","c_apply","other")) {
            if(!id.equals("other")) categories.addObject().put("id",id).put("name",id).put("description","分类 "+id);
            var node=nodes.addObject().put("id",id).put("name",id).put("type","templateTransform");
            node.set("position",c.at("/nodes/1/position"));
            node.putObject("config").put("template","命中 "+id+" {{m.categoryId}}");
            edges.addObject().put("id","to"+id).put("source","m").put("sourcePort",id).put("target",id).put("targetPort","input");
            edges.addObject().put("id","from"+id).put("source",id).put("sourcePort","output").put("target","join").put("targetPort","input");
            candidates.addObject().put("edgeId","from"+id).put("value","{{"+id+".text}}");
        }
        return c;
    }

    @Test void validatesPortsAndScopes() throws Exception {
        var compiler=new GraphCompiler();
        assertEquals(7,compiler.compile(canvas(1)).size());
        for(String[] edit:List.of(new String[]{"/nodes/1/config/categories/1","id","c_rule"},
                new String[]{"/nodes/1/config/categories/1","name"," c_rule "},
                new String[]{"/nodes/1/config/categories/1","name","其他"},
                new String[]{"/nodes/1/config","question","{{m.categoryId}}"},
                new String[]{"/nodes/5/config","template","{{c_rule.text}}"},
                new String[]{"/nodes/2/config","output","{{c_apply.text}}"},
                new String[]{"/edges/2","sourcePort","true"},new String[]{"/edges/2","sourcePort","other"})) {
            var c=canvas(1);
            ((ObjectNode)c.at(edit[0])).put(edit[1],edit[2]);
            assertThrows(Failure.class,()->compiler.compile(c));
        }
    }

    @Test void skipsUnselectedResourcesAndMergesOnce() throws Exception {
        var c=canvas(1);
        M6Test.at(c,"/nodes/4").put("type","httpRequest").putObject("config").put("method","GET").put("url",M6Test.URL);
        M6Test.at(c,"/nodes/5").put("type","knowledgeRetrieval").putObject("config").put("kbId","1").put("query","问题");
        M6Test.at(c,"/nodes/3/config/candidates/0").put("value","{{c_rule.body}}");
        M6Test.at(c,"/nodes/3/config/candidates/1").put("value","{{c_apply.chunks}}");
        var kb=mock(com.flowmind.knowledge.Knowledge.class);
        var http=mock(HttpRequestNode.Transport.class);
        var events=mock(Workflow.Listener.class);
        var engine=new Workflow(List.of(new Builtins.Start(),new Builtins.End(),new Builtins.Llm(models,gateway),
                classifier,new Builtins.TemplateTransform(),new Builtins.Aggregate(),new Builtins.Retrieval(kb,GraphTest.JSON),
                new HttpRequestNode(M6Test.URL,http,GraphTest.JSON)));
        when(models.resolve(ModelRegistry.Kind.CHAT,1L)).thenReturn(endpoint);
        when(gateway.stream(any(),eq("天气"),contains("c_rule"),isNull(),isNull(),any()))
                .thenReturn(new ModelGateway.Completion("{\"categoryId\":\"other\"}",7));
        assertEquals("命中 other other",engine.run(engine.compiler.compile(c),GraphTest.JSON.createObjectNode().put("q","天气"),events));
        verifyNoInteractions(http,kb);
        verify(events,times(2)).finished(any(),eq("SKIPPED"),eq(0L),isNull(),isNull());
        verify(events).started(argThat(step->step.id().equals("join")));
    }

    @Test void timeoutIsNotOther() throws Exception {
        var step=new GraphCompiler().compile(canvas(1)).get(1);
        var args=GraphTest.JSON.createObjectNode().put("question","问题");
        when(models.resolve(ModelRegistry.Kind.CHAT,1L)).thenReturn(endpoint);
        var timeout=new Failure(50401,"超时");
        when(gateway.stream(argThat(e->e.timeoutMs()==250),any(),any(),any(),any(),any())).thenThrow(timeout);
        assertSame(timeout,assertThrows(Failure.class,()->classifier.execute(step,args,s->fail(),250)));
        verify(gateway).stream(any(),any(),any(),any(),any(),any());
    }

    @Test void noFallbackOrRetry() throws Exception {
        var step=new GraphCompiler().compile(canvas(1)).get(1);
        when(models.resolve(ModelRegistry.Kind.CHAT,1L)).thenReturn(endpoint);
        for(String raw:List.of("[]","{}","invalid","{\"categoryId\":0}","{\"categoryId\":\"private\"}",
                "{\"categoryId\":\"other\",\"extra\":1}","{\"categoryId\":\"other\",\"categoryId\":\"other\"}")) {
            doReturn(new ModelGateway.Completion(raw,7)).when(gateway).stream(any(),any(),any(),any(),any(),any());
            var failure=assertThrows(Workflow.Problem.class,()->classifier.execute(step,canvas(1).put("question","问题"),s->fail()));
            assertFalse(failure.getMessage().contains("private"));
            verify(gateway).stream(eq(endpoint),eq("问题"),contains("c_rule"),isNull(),isNull(),any());
            clearInvocations(gateway);
        }
    }
}
