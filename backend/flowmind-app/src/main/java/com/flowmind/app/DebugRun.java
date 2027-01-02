package com.flowmind.app;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowmind.common.Result;
import com.flowmind.engine.GraphCompiler.Step;
import com.flowmind.engine.Workflow;
import java.util.*;
import java.util.concurrent.*;
import java.io.IOException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

final class DebugRun implements Workflow.Listener {
    private final JdbcTemplate db;
    private final List<Step> steps;
    private final SseEmitter stream=new SseEmitter(65000L);
    private final String trace=UUID.randomUUID().toString();
    private final long id=IdWorker.getId(),begin=System.nanoTime();
    private final Set<String> recorded=new HashSet<>();
    private boolean terminal;
    private final boolean external,streaming;
    private final String publicNode;
    private final CompletableFuture<Result> result=new CompletableFuture<>();

    Result awaitResult() { return result.join(); }
    private Thread worker;
    private Thread watchdog;
    private long nodeStart;
    private String running;
    private long tokens;
    private boolean hasUsage,unknownUsage;

    DebugRun(JdbcTemplate db,List<Step> steps,long app,long owner,String name,long version) {
        this(db,steps,app,owner,name,version,null,true);
    }

    DebugRun(JdbcTemplate db,List<Step> steps,long app,long owner,String name,long version,Long key,boolean streaming) {
        this(db,steps,app,owner,name,version,key,streaming,false);
    }

    DebugRun(JdbcTemplate db,List<Step> steps,long app,long owner,String name,long version,Long key,boolean streaming,boolean console) {
        this(db,steps,app,owner,name,version,key,streaming,console,false);
    }

    DebugRun(JdbcTemplate db,List<Step> steps,long app,long owner,String name,long version,boolean local) {
        this(db,steps,app,owner,name,version,null,true,false,local);
    }

    private DebugRun(JdbcTemplate db,List<Step> steps,long app,long owner,String name,long version,Long key,
                     boolean streaming,boolean console,boolean local) {
        this.db=db;
        this.external=key!=null||console;
        this.streaming=streaming;
        String output=steps.stream().filter(s->s.type().equals("end"))
                .map(s->s.config().path("output").asText()).findFirst().orElse("");
        publicNode=steps.stream().filter(s->s.type().equals("llm") && output.equals("{{"+s.id()+".text}}"))
                .map(Step::id).findFirst().orElse(null);
        this.steps=steps;
        if(console) {
            db.update("""
                    insert into workflow_run(id,trace_id,app_id,owner_id,app_name,run_type,release_version,operator_id,status,started_at)
                    values(?,?,?,?,?,'CONSOLE',?,?,'RUNNING',clock_timestamp())
                    """,id,trace,app,owner,name,version,owner);
            return;
        }
        if(external) {
            db.update("""
                    insert into workflow_run(id,trace_id,app_id,owner_id,app_name,run_type,release_version,api_key_id,status,started_at)
                    values(?,?,?,?,?,'API',?,?,'RUNNING',clock_timestamp())
                    """,id,trace,app,owner,name,version,key);
            return;
        }
        db.update("""
                insert into workflow_run(id,trace_id,app_id,owner_id,app_name,run_type,canvas_version,debug_local,operator_id,status,started_at)
                values(?,?,?,?,?,'DEBUG',?,?,?,'RUNNING',clock_timestamp())
                """,id,trace,app,owner,name,version,local,owner);
    }

    private long elapsed() { return (System.nanoTime()-begin)/1000000; }

    SseEmitter start(Workflow engine,ObjectNode input) {
        return start(engine,input,60000);
    }

    SseEmitter start(Workflow engine,ObjectNode input,long budgetMs) {
        worker=Thread.ofVirtual().unstarted(()->{
            try {
                send("workflowStarted",Map.of("traceId",trace));
                String answer=engine.run(steps,input,this,begin+budgetMs*1_000_000L);
                finish("SUCCEEDED",null,null,answer);
            } catch (Workflow.Problem e) {
                finish("FAILED",e.code,e.getMessage(),null);
            } catch (CancellationException e) {
                cancel();
            } catch (RuntimeException e) {
                finish("FAILED","EXECUTION_FAILED","执行失败",null);
            }
        });
        stream.onCompletion(this::cancel);
        stream.onError(e->cancel());
        stream.onTimeout(this::cancel);
        watchdog=Thread.ofVirtual().unstarted(()->{
            try {
                Thread.sleep(Math.max(0,budgetMs-elapsed()));
                finish("FAILED","TIMEOUT","工作流超时",null);
            } catch (InterruptedException done) {
                Thread.currentThread().interrupt();
            }
        });
        watchdog.start();
        worker.start();
        return stream;
    }

    void cancel() { if(!external) finish("CANCELLED","CANCELLED","连接已关闭",null); }

    private synchronized void send(String event,Object data) {
        if (terminal) throw new CancellationException();
        if(!streaming || external && event.startsWith("node")) return;
        try { stream.send(SseEmitter.event().name(event).data(data)); }
        catch (IOException | IllegalStateException e) { if(!external) { cancel(); throw new CancellationException(); } }
    }

    public synchronized void started(Step s) {
        running=s.id();
        nodeStart=elapsed();
        send("nodeStarted",Map.of("nodeId",s.id(),"status","RUNNING"));
    }

    public synchronized void delta(Step s,String text) {
        if (!s.id().equals(running)) return;
        if (!external) send("textChunk",Map.of("nodeId",s.id(),"text",text));
        else if(s.id().equals(publicNode)) send("textChunk",Map.of("text",text));
    }

    private void record(Step s,String status,long ms,String code) {
        db.update("""
                insert into workflow_node_run(id,run_id,node_id,node_type,sequence_no,status,started_at,
                  finished_at,duration_ms,error_code,error_message)
                values(?,?,?,?,?,?,case when ? then clock_timestamp() - ? * interval '1 millisecond' end,
                       clock_timestamp(),?,?,?)
                """,IdWorker.getId(),id,s.id(),s.type(),recorded.size()+1,status,s.id().equals(running),
                ms,ms,code,code==null?null:"节点未完成");
        recorded.add(s.id());
    }

    private static void redact(com.fasterxml.jackson.databind.JsonNode value) {
        if (value instanceof ObjectNode object) {
            object.fieldNames().forEachRemaining(k->{
                if (k.matches("(?i).*(password|secret|key|token|authorization|cookie).*")) object.put(k,"******");
                else redact(object.get(k));
            });
        } else if (value.isArray()) value.forEach(DebugRun::redact);
    }

    public synchronized void finished(Step s,String status,long ms,ObjectNode values,String code) {
        if (terminal) throw new CancellationException();
        record(s,status,ms,code);
        boolean structured=s.type().equals("parameterExtractor") || s.type().equals("questionClassifier");
        if ((s.type().equals("llm") || structured) && !status.equals("SKIPPED")) {
            if (values!=null && values.path("usage").hasNonNull("totalTokens")) {
                hasUsage=true;
                tokens+=values.path("usage").path("totalTokens").longValue();
                db.update("update workflow_node_run set usage=?::jsonb where run_id=? and node_id=?",
                        values.get("usage").toString(),id,s.id());
            } else unknownUsage=true;
        }
        running=null;
        if(external) return;
        var data=new LinkedHashMap<String,Object>();
        data.put("nodeId",s.id());
        data.put("status",status);
        data.put("durationMs",ms);
        if (values!=null) {
            var safe=values.deepCopy();
            if (structured) safe.remove("usage");
            if (structured || s.type().equals("start") || s.type().equals("jsonParse") || s.type().equals("httpRequest") || s.type().equals("variableAggregator"))
                redact(safe);
            // Retain only structural metadata. Arbitrary prompt and HTTP text can contain credentials.
            var metadata=safe.objectNode();
            safe.fieldNames().forEachRemaining(k->metadata.put(k,"******"));
            if(metadata.toString().length()<=4096)
                db.update("update workflow_node_run set outputs=?::jsonb where run_id=? and node_id=?",metadata.toString(),id,s.id());
            data.put("outputs",safe);
        }
        if (code!=null) data.put("code",code);
        send("nodeFinished",data);
    }

    private synchronized void finish(String status,String code,String message,String answer) {
        if (terminal) return;
        terminal=true;
        if (Thread.currentThread()!=watchdog) watchdog.interrupt();
        if (Thread.currentThread()!=worker) worker.interrupt();
        long ms=elapsed();
        try {
            for (var s:steps) if (!recorded.contains(s.id())) {
                boolean current=s.id().equals(running);
                record(s,current?status:"CANCELLED",current?ms-nodeStart:0,code);
            }
            db.update("""
                    update workflow_run set status=?,finished_at=clock_timestamp(),duration_ms=?,error_code=?,error_message=?,total_tokens=?
                    where id=? and status='RUNNING'
                    """,status,ms,code,code==null?null:"执行未完成，请查看节点错误码",hasUsage && !unknownUsage && answer!=null?tokens:null,id);
            if(external) {
                code="SERVICE_UNAVAILABLE";
                message="服务暂时不可用";
                result.complete(answer==null?new Result(50301,message,null,trace):
                        new Result(0,"success",Map.of("answer",answer),trace));
            }
            if(!streaming) return;
            if (answer!=null) stream.send(SseEmitter.event().name("workflowFinished")
                    .data(Map.of("traceId",trace,"durationMs",ms,"result",Map.of("answer",answer))));
            else if (!status.equals("CANCELLED")) stream.send(SseEmitter.event().name("workflowFailed")
                    .data(Map.of("traceId",trace,"code",code,"message",message)));
        } catch (IOException | IllegalStateException ignored) {
            // The client may have already closed the response.
        } finally {
            if(external && !result.isDone()) result.complete(new Result(50301,"服务暂时不可用",null,trace));
            if(streaming) stream.complete();
        }
    }
}
