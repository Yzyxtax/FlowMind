package com.flowmind.node;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowmind.ai.*;
import com.flowmind.common.Result.Failure;
import com.flowmind.engine.GraphCompiler.Step;
import com.flowmind.engine.Workflow.*;
import java.util.Set;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

public final class Builtins {
    @Component @NodeType("ifElse")
    public static class Condition implements Executor {
        public Set<String> ports() { return Set.of("true","false"); }
        public Output execute(Step step,ObjectNode args,Consumer<String> delta) {
            var a=args.get("left");
            var b=args.get("right");
            String op=step.config().get("operator").asText();
            int comparison;
            if(a.isNumber() && b.isNumber()) comparison=a.decimalValue().compareTo(b.decimalValue());
            else if ((op.equals("eq") || op.equals("ne")) &&
                    (a.isTextual() && b.isTextual() || a.isBoolean() && b.isBoolean()))
                comparison=a.equals(b)?0:1;
            else throw new Problem("INVALID_CONDITION","条件两侧必须是同类型标量，大小比较仅支持数字");
            boolean hit=switch(op) {
                case "eq" -> comparison==0;
                case "ne" -> comparison!=0;
                case "gt" -> comparison>0;
                case "gte" -> comparison>=0;
                case "lt" -> comparison<0;
                case "lte" -> comparison<=0;
                default -> throw new Problem("INVALID_CONDITION","条件运算符无效");
            };
            return new Output(args.objectNode().put("conditionResult",hit),Boolean.toString(hit));
        }
    }

    @Component @NodeType("variableAggregator")
    public static class Aggregate implements Executor {
        public Output execute(Step step,ObjectNode args,Consumer<String> delta) {
            if (!args.has("merged")) throw new Problem("NO_AGGREGATE_VALUE","当前路径没有可用的聚合值");
            return new Output(args);
        }
    }

    @Component @NodeType("start")
    public static class Start implements Executor {
        public Output execute(Step step,ObjectNode args,Consumer<String> delta) { return new Output(args); }
    }

    @Component @NodeType("templateTransform")
    public static class TemplateTransform implements Executor {
        public Output execute(Step step,ObjectNode args,Consumer<String> delta) {
            return new Output(args.objectNode().put("text",args.get("template").textValue()));
        }
    }

    @Component @NodeType("end")
    public static class End implements Executor {
        public Set<String> ports() { return Set.of(); }
        public Output execute(Step step,ObjectNode args,Consumer<String> delta) { return new Output(args); }
    }

    @Component @NodeType("knowledgeRetrieval")
    public record Retrieval(com.flowmind.knowledge.Knowledge knowledge,
                            com.fasterxml.jackson.databind.ObjectMapper json) implements Executor {
        public Output execute(Step step,ObjectNode args,Consumer<String> delta) {
            var config=step.config();
            java.util.List<com.flowmind.knowledge.Knowledge.Hit> hits;
            try {
                hits=knowledge.search(config.required("ownerId").longValue(),Long.parseLong(config.get("kbId").asText()),
                    args.get("query").asText(),config.path("topK").asInt(5));
            } catch(Failure ex) {
                if(ex.code==40904 || ex.code==40402) throw new Problem("KNOWLEDGE_BASE_LOCKED","知识库已锁定，请迁移向量模型");
                if(ex.code==40905) throw new Problem("KNOWLEDGE_BASE_MIGRATING","知识库迁移中，请稍后重试");
                throw ex;
            }
            var result=args.objectNode().put("count",hits.size());
            result.set("chunks",json.valueToTree(hits));
            return new Output(result);
        }
    }

    @Component @NodeType("llm")
    public record Llm(ModelRegistry models,ModelGateway gateway) implements Executor {
        public Output execute(Step step,ObjectNode args,Consumer<String> delta) {
            var c=step.config();
            var completion=chat(models,gateway,c,args.get("prompt").textValue(),args.path("systemPrompt").textValue(),
                    c.has("temperature")?c.get("temperature").doubleValue():null,
                    c.has("maxTokens")?c.get("maxTokens").intValue():null,delta,Long.MAX_VALUE);
            return withUsage(args.objectNode().put("text",completion.text()),completion);
        }
    }

    static Output withUsage(ObjectNode values,ModelGateway.Completion completion) {
        values.putNull("usage");
        if (completion.totalTokens()!=null) values.putObject("usage").put("totalTokens",completion.totalTokens());
        return new Output(values);
    }

    static ModelGateway.Completion chat(ModelRegistry models,ModelGateway gateway,com.fasterxml.jackson.databind.JsonNode c,
            String prompt,String system,Double temperature,Integer limit,Consumer<String> delta,long remaining) {
        try {
            var e=models.resolve(ModelRegistry.Kind.CHAT,Long.valueOf(c.get("modelId").textValue()));
            if (remaining<Long.MAX_VALUE && remaining<e.timeoutMs())
                e=new ModelGateway.Endpoint(e.url(),e.model(),e.key(),(int)remaining,e.configId(),e.check());
            return gateway.stream(e,prompt,system,temperature,limit,delta);
        } catch (Failure ex) {
            if (ex.code==40403) throw new Problem("MODEL_NOT_FOUND","找不到聊天模型");
            if (ex.code==40002 || ex.code==50301) throw new Problem("MODEL_CONFIG_INVALID","请管理员检查模型配置");
            if (ex.code==40402) throw new Problem("MODEL_DISABLED","聊天模型不可用，请更换模型");
            throw ex;
        }
    }
}
