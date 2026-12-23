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
    @Component @NodeType("start")
    public static class Start implements Executor {
        public Output execute(Step step,ObjectNode args,Consumer<String> delta) { return new Output(args); }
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
            try {
                var endpoint=models.resolve(ModelRegistry.Kind.CHAT,Long.valueOf(c.get("modelId").textValue()));
                var completion=gateway.stream(endpoint,args.get("prompt").textValue(),args.path("systemPrompt").textValue(),
                        c.has("temperature")?c.get("temperature").doubleValue():null,
                        c.has("maxTokens")?c.get("maxTokens").intValue():null,delta);
                var values=args.objectNode().put("text",completion.text()).putNull("usage");
                if (completion.totalTokens()!=null) values.putObject("usage").put("totalTokens",completion.totalTokens());
                return new Output(values);
            } catch (Failure ex) {
                if (ex.code==40403) throw new Problem("MODEL_NOT_FOUND","找不到聊天模型");
                if (ex.code==40002 || ex.code==50301) throw new Problem("MODEL_CONFIG_INVALID","请管理员检查模型配置");
                if (ex.code==40402) throw new Problem("MODEL_DISABLED","聊天模型不可用，请更换模型");
                throw ex;
            }
        }
    }
}
