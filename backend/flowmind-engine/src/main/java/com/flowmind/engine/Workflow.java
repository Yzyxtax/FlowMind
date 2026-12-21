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

    private enum EdgeState { ACTIVE, SKIPPED }
    public String run(List<Step> plan,ObjectNode input,Listener listener) {
        ObjectNode context=JsonNodeFactory.instance.objectNode();
        var incoming=new HashMap<String,List<EdgeState>>();
        // The compiler's Kahn order guarantees all incoming edges are resolved before each step.
        for (Step step:plan) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            var edges=incoming.getOrDefault(step.id(),List.of());
            if (edges.size()!=step.incoming()) throw new IllegalStateException("Unresolved edge");
            Output result=null;
            if (!edges.isEmpty() && !edges.contains(EdgeState.ACTIVE)) {
                listener.finished(step,"SKIPPED",0,null,null);
            } else {
                long begin=System.nanoTime();
                listener.started(step);
                try {
                    var args=step.type().equals("start")?input.deepCopy():context.objectNode();
                    step.templates().forEach((key,t)->args.put(key,t.render(context)));
                    result=executors.get(step.type()).execute(step,args,text->listener.delta(step,text));
                    if (!step.edges().isEmpty() && !executors.get(step.type()).ports().contains(result.branch()))
                        throw new Problem("INVALID_BRANCH","无效分支");
                    context.set(step.id(),result.values());
                } catch (RuntimeException ex) {
                    Problem problem=ex instanceof Problem p?p:ex instanceof Failure f?
                            new Problem("NODE_"+f.code,f.getMessage()):new Problem("NODE_FAILED","节点执行失败");
                    listener.finished(step,"FAILED",(System.nanoTime()-begin)/1000000,null,problem.code);
                    throw problem;
                }
                listener.finished(step,"SUCCEEDED",(System.nanoTime()-begin)/1000000,result.values(),null);
            }
            for (var edge:step.edges()) {
                incoming.computeIfAbsent(edge.target(),k->new ArrayList<>()).add(
                        result!=null && edge.port().equals(result.branch())?EdgeState.ACTIVE:EdgeState.SKIPPED);
            }
        }
        var answer=context.path(plan.getLast().id()).path("output");
        if (!answer.isTextual()) throw new Problem("INVALID_EXECUTION_STATE","结束节点未返回文本");
        return answer.textValue();
    }
}
