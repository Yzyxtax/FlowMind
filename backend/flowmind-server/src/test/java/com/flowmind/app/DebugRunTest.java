package com.flowmind.app;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.flowmind.engine.Workflow;
import java.util.List;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DebugRunTest {
    @Test void externalDisconnectDoesNotCancelOrReplay() throws Exception {
        var db=mock(JdbcTemplate.class);
        var engine=mock(Workflow.class);
        var entered=new CountDownLatch(1);
        var resume=new CountDownLatch(1);
        when(engine.run(anyList(),any(),any(),anyLong())).thenAnswer(call->{
            entered.countDown();
            if(!resume.await(3,TimeUnit.SECONDS)) throw new CancellationException();
            return "done";
        });
        var run=new DebugRun(db,List.of(),1,1,"test",1,2L,true);
        run.start(engine,JsonNodeFactory.instance.objectNode(),5000);
        assertTrue(entered.await(2,TimeUnit.SECONDS));
        run.cancel();
        resume.countDown();
        assertEquals(0,run.awaitResult().code());
        verify(engine,times(1)).run(anyList(),any(),any(),anyLong());
        verify(db,times(1)).update(startsWith("update workflow_run"),eq("SUCCEEDED"),
                anyLong(),isNull(),isNull(),isNull(),anyLong());
    }

    @Test void interruptBlockedWorkerAndCommitOnce() throws Exception {
        for (boolean disconnect : new boolean[]{true,false}) {
            var db=mock(JdbcTemplate.class);
            var engine=mock(Workflow.class);
            var entered=new CountDownLatch(1);
            var interrupted=new CountDownLatch(1);
            when(engine.run(anyList(),any(),any(),anyLong())).thenAnswer(call->{
                entered.countDown();
                try { Thread.sleep(10000); }
                catch (InterruptedException e) { interrupted.countDown(); }
                return "late";
            });
            var run=new DebugRun(db,List.of(),1,1,"test",1);
            run.start(engine,JsonNodeFactory.instance.objectNode(),disconnect?5000:500);
            assertTrue(entered.await(2,TimeUnit.SECONDS));
            if (disconnect) run.cancel();
            assertTrue(interrupted.await(2,TimeUnit.SECONDS));
            run.cancel();
            verify(db,times(1)).update(startsWith("update workflow_run"),eq(disconnect?"CANCELLED":"FAILED"),
                    anyLong(),eq(disconnect?"CANCELLED":"TIMEOUT"),anyString(),isNull(),anyLong());
        }
    }
}
