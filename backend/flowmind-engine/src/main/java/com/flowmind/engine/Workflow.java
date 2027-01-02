package com.flowmind.engine;

import com.fasterxml.jackson.databind.node.*;
import com.flowmind.common.Result.Failure;
import com.flowmind.engine.GraphCompiler.Step;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import java.lang.annotation.*;

public final class Workflow {
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    public @interface NodeType { String value(); }

    public interface Executor {
        Output execute(Step step,ObjectNode inputs,Consumer<String> delta);
        default Output execute(Step step,ObjectNode inputs,Consumer<String> delta,long remainingMs) {
            return execute(step,inputs,delta);
        }
        default Set<String> ports() { return Set.of("output"); }
    }
    public record Output(ObjectNode values,String branch) {
        public Output(ObjectNode values) { this(values,"output"); }
    }
    public interface Listener {
        void started(Step step);
        void delta(Step step,String text);
        void finished(Step step,String status,long ms,ObjectNode values,String code);
    }
    public static final class Problem extends RuntimeException {
        public final String code;
        public Problem(String code,String message) { super(message); this.code=code; }
    }
    private final Map<String,Executor> executors=new HashMap<>();
    public final GraphCompiler compiler;

    public Workflow(List<Executor> beans) {
        var ports=new HashMap<String,Set<String>>();
        for (var bean:beans) {
            String type=bean.getClass().getAnnotation(NodeType.class).value();
            if (executors.put(type,bean)!=null) throw new IllegalStateException("Duplicate "+type);
            ports.put(type,bean.ports());
        }
        if (!ports.keySet().containsAll(Set.of("start","llm","end"))) throw new IllegalStateException("Missing executor");
        compiler=new GraphCompiler(ports);
    }

    private static boolean hasBranch(Step step,String branch) {
        return step.edges().stream().anyMatch(edge->edge.port().equals(branch));
    }

    private static ObjectNode resolve(Step step,ObjectNode input,ObjectNode context,Set<String> active) {
        var args=context.objectNode();
        switch (step.type()) {
            case "start" -> { return input.deepCopy(); }
            case "jsonParse" -> args.set("input",step.templates().get("input").resolve(context,false));
            case "templateTransform" -> args.put("template",step.templates().get("template").render(context,true));
            case "ifElse" -> {
                for (String k:List.of("left","right")) {
                    var t=step.templates().get(k);
                    args.set(k,t==null?step.config().get(k):t.resolve(context,false));
                }
            }
            case "variableAggregator" -> {
                for (var c:step.config().path("candidates")) {
                    String key=c.get("edgeId").asText();
                    if (!active.contains(key)) continue;
                    var v=step.templates().get(key).resolve(context,true);
                    if (!v.isMissingNode()) { args.set("merged",v); break; }
                }
            }
            case "httpRequest" -> {
                for(String key:List.of("query","body")) if(step.config().has(key))
                    args.set(key,step.config().get(key).deepCopy());
                step.templates().forEach((path,t)->{
                    var ptr=com.fasterxml.jackson.core.JsonPointer.compile(path);
                    var parent=args.at(ptr.head());
                    var value=t.resolve(context,false);
                    if(parent instanceof ArrayNode array) array.set(ptr.last().getMatchingIndex(),value);
                    else ((ObjectNode)parent).set(ptr.last().getMatchingProperty(),value);
                });
            }
            default -> step.templates().forEach((key,t)->args.put(key,t.render(context)));
        }
        return args;
    }

    public String run(List<Step> plan,ObjectNode input,Listener listener) {
        return run(plan,input,listener,System.nanoTime()+60_000_000_000L);
    }
    public String run(List<Step> plan,ObjectNode input,Listener listener,long deadline) {
        ObjectNode context=JsonNodeFactory.instance.objectNode();
        var incoming=new HashMap<String,Map<String,Boolean>>();
        // The compiler's Kahn order guarantees all incoming edges are resolved before each step.
        for (Step step:plan) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            var edges=incoming.getOrDefault(step.id(),Map.of());
            if (edges.size()!=step.incoming()) throw new IllegalStateException("Unresolved edge");
            Output result=null;
            if(!edges.isEmpty()) edges.values().removeIf(active->!active);
            if (step.incoming()>0 && edges.isEmpty()) {
                listener.finished(step,"SKIPPED",0,null,null);
            } else {
                long begin=System.nanoTime();
                listener.started(step);
                try {
                    var args=resolve(step,input,context,edges.keySet());
                    long remaining=(deadline-System.nanoTime())/1_000_000;
                    if (remaining<=0) throw new Problem("TIMEOUT","工作流超时");
                    result=executors.get(step.type()).execute(step,args,text->listener.delta(step,text),remaining);
                    if(Thread.currentThread().isInterrupted()) throw new CancellationException();
                    if(deadline-System.nanoTime()<=0) throw new Problem("TIMEOUT","工作流超时");
                    if (!step.edges().isEmpty() && !hasBranch(step,result.branch()))
                        throw new Problem("INVALID_BRANCH","无效分支");
                    context.set(step.id(),result.values());
                } catch (CancellationException ex) {
                    throw ex;
                } catch (RuntimeException ex) {
                    Problem problem=ex instanceof Problem p?p:ex instanceof Failure f?
                            new Problem("NODE_"+f.code,f.getMessage()):new Problem("NODE_FAILED","节点执行失败");
                    listener.finished(step,"FAILED",(System.nanoTime()-begin)/1000000,null,problem.code);
                    throw problem;
                }
                listener.finished(step,"SUCCEEDED",(System.nanoTime()-begin)/1000000,result.values(),null);
            }
            for (var edge:step.edges()) {
                incoming.computeIfAbsent(edge.target(),k->new HashMap<>()).put(edge.id(),
                        result!=null && edge.port().equals(result.branch()));
            }
        }
        var answer=context.path(plan.getLast().id()).path("output");
        if (!answer.isTextual()) throw new Problem("INVALID_EXECUTION_STATE","结束节点未返回文本");
        return answer.textValue();
    }
}
