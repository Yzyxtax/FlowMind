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

class ParameterExtractorTest {
    final ModelRegistry models=mock(ModelRegistry.class);
    final ModelGateway gateway=mock(ModelGateway.class);
    final ParameterExtractor extractor=new ParameterExtractor(models,gateway);
    final ModelGateway.Endpoint endpoint=new ModelGateway.Endpoint("https://mock.invalid","mock","unused",5000);

    static ObjectNode canvas(long model) throws Exception {
        var c=GraphTest.draft();
        var fields=((ObjectNode)c.at("/nodes/1")).put("type","parameterExtractor").putObject("config")
                .put("modelId",Long.toString(model)).put("input","{{s.q}}").putArray("fields");
        fields.addObject().put("name","device").put("description","设备名称").put("type","string").put("required",true);
        fields.addObject().put("name","quantity").put("description","台数").put("type","number").put("required",true);
        fields.addObject().put("name","durationDays").put("description","天数").put("type","number").put("required",false);
        ((ObjectNode)c.at("/nodes/2/config")).put("output","{{m.device}} × {{m.quantity}}");
        return c;
    }

    @Test void checksConfigurationBeforeCalling() throws Exception {
        var compiler=new GraphCompiler();
        for (String[] bad:List.of(new String[]{"/nodes/1/config","modelId","9223372036854775808"},
                new String[]{"/nodes/1/config","input","{{m.device}}"},new String[]{"/nodes/1/config","input"," "},
                new String[]{"/nodes/2/config","output","{{m.usage}}"},new String[]{"/nodes/2/config","output","{{m.quantity}}"},
                new String[]{"/nodes/1/config/fields/0","name","quantity"},new String[]{"/nodes/1/config/fields/0","name","usage"},
                new String[]{"/nodes/1/config/fields/0","description"," "},new String[]{"/nodes/1/config/fields/0","description","a".repeat(257)})) {
            var c=canvas(1);
            ((ObjectNode)c.at(bad[0])).put(bad[1],bad[2]);
            assertThrows(Failure.class,()->compiler.compile(c));
        }
    }

    @Test void strictObjectAndNoRepair() throws Exception {
        var step=new GraphCompiler().compile(canvas(1)).get(1);
        when(models.resolve(ModelRegistry.Kind.CHAT,1L)).thenReturn(endpoint);
        String valid="{\"device\":\"投影仪\",\"quantity\":2";
        for (String raw:List.of("[]","{}","非法","~~~","null",valid+"}{}",valid+",\"quantity\":3}",
                valid+",\"durationDays\":null}",valid.replace(":2",":\"2\"")+"}",
                valid+",\"x\":"+"[".repeat(32)+"]".repeat(32)+"}",valid+"}"+" ".repeat(1<<20))) {
            doReturn(new ModelGateway.Completion(raw,7)).when(gateway).stream(any(),any(),any(),any(),any(),any());
            var problem=assertThrows(Workflow.Problem.class,()->extractor.execute(step,canvas(1).put("input","借两台"),s->fail()));
            assertFalse(problem.getMessage().contains("投影仪"));
            verify(gateway).stream(eq(endpoint),eq("借两台"),contains("台数"),isNull(),isNull(),any());
            clearInvocations(gateway);
        }
    }

    @Test void disabledTimeoutAndCancellation() throws Exception {
        var step=new GraphCompiler().compile(canvas(1)).get(1);
        var args=GraphTest.JSON.createObjectNode().put("input","借两台");
        when(models.resolve(ModelRegistry.Kind.CHAT,1L)).thenThrow(new Failure(40402,"private")).thenReturn(endpoint);
        var disabled=assertThrows(Workflow.Problem.class,()->extractor.execute(step,args,s->fail()));
        assertEquals("MODEL_DISABLED",disabled.code);
        assertFalse(disabled.getMessage().contains("private"));
        verifyNoInteractions(gateway);
        var timeout=new Failure(50401,"超时");
        when(gateway.stream(any(),any(),any(),any(),any(),any())).thenThrow(timeout)
                .thenThrow(new java.util.concurrent.CancellationException());
        assertSame(timeout,assertThrows(Failure.class,()->extractor.execute(step,args,s->fail())));
        assertThrows(java.util.concurrent.CancellationException.class,()->extractor.execute(step,args,s->fail()));
        verify(gateway,times(2)).stream(any(),any(),any(),any(),any(),any());
    }

    @Test void boundedRequestAndTypedProjection() throws Exception {
        var c=canvas(1);
        ((ObjectNode)c.at("/nodes/1/config/fields/0")).put("unused","private");
        var fields=(com.fasterxml.jackson.databind.node.ArrayNode)c.at("/nodes/1/config/fields");
        for (String type:List.of("boolean","object","array"))
            fields.addObject().put("name",type).put("description",type).put("type",type).put("required",true);
        when(models.resolve(ModelRegistry.Kind.CHAT,1L)).thenReturn(endpoint);
        when(gateway.stream(argThat(e->e.timeoutMs()==250),eq("借两台"),argThat(s->s.contains("不得猜测")&&!s.contains("private")),
                isNull(),isNull(),any())).thenReturn(new ModelGateway.Completion("""
                {"device":"","quantity":0,"boolean":false,"object":{},"array":[],"extra":1}
                """,null));
        var result=extractor.execute(new GraphCompiler().compile(c).get(1),c.put("input","借两台"),s->fail(),250);
        assertEquals(GraphTest.JSON.readTree("""
                {"device":"","quantity":0,"boolean":false,"object":{},"array":[],"usage":null}
                """),result.values());
    }
}
