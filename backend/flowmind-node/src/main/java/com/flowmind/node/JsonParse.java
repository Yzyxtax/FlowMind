package com.flowmind.node;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.core.exc.StreamConstraintsException;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowmind.engine.GraphCompiler;
import com.flowmind.engine.Workflow.*;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

@Component
@NodeType("jsonParse")
public final class JsonParse implements Executor {
    private static final int LIMIT=1<<20, DEPTH=32;
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(DEPTH).build())
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    public Output execute(GraphCompiler.Step step,ObjectNode args,Consumer<String> delta) {
        var root=document(args.get("input"));
        var result=args.objectNode();
        for (var field:step.config().get("fields")) {
            String name=field.get("name").asText();
            var value=root;
            for (String key:field.get("path").asText().replace("[",".").replace("]","").split("\\.")) {
                if (key.isEmpty()) continue; // root array
                boolean index=Character.isDigit(key.charAt(0));
                if (index?!value.isArray():!value.isObject())
                    throw new Problem("JSON_PATH_TYPE","字段 "+name+" 的路径与容器类型不符");
                value=index?value.path(Integer.parseInt(key)):value.path(key);
                if (value.isMissingNode()) break;
            }
            addField(result,field,value);
        }
        return new Output(result);
    }

    static void addField(ObjectNode result,JsonNode field,JsonNode value) {
        String name=field.get("name").asText(),type=field.get("type").asText();
        if (value.isMissingNode()) {
            if (!field.get("required").booleanValue()) return;
            throw new Problem("JSON_REQUIRED","缺少必填字段 "+name);
        }
        if (value.isNull()) throw new Problem("JSON_NULL","字段 "+name+" 为 null");
        if (!GraphCompiler.matches(value,type)) throw new Problem("JSON_TYPE","字段 "+name+" 应为 "+type);
        result.set(name,value);
    }

    static JsonNode document(JsonNode input) {
        try {
            if (input.isTextual()) {
                String text=input.textValue();
                if (text.length()>LIMIT || text.getBytes(StandardCharsets.UTF_8).length>LIMIT) throw tooLarge();
                input=JSON.readTree(text);
            } else if (input.isContainerNode()) {
                checkDepth(input,1);
                if (JSON.writeValueAsString(input).getBytes(StandardCharsets.UTF_8).length>LIMIT) throw tooLarge();
            }
        } catch (StreamConstraintsException e) {
            throw new Problem("JSON_LIMIT","JSON 超出读取限制，请检查嵌套深度（最多 32 层）或数字长度");
        } catch (JsonProcessingException e) {
            throw new Problem("JSON_INVALID","JSON 格式错误，请检查语法、重复键或尾随内容");
        }
        if (!input.isContainerNode()) throw new Problem("JSON_ROOT","JSON 根必须为对象或数组");
        return input;
    }

    private static Problem tooLarge() {
        return new Problem("JSON_SIZE","JSON 输入超过 1 MiB");
    }

    private static void checkDepth(JsonNode node,int depth) {
        if (depth>DEPTH) throw new Problem("JSON_LIMIT","JSON 嵌套超过 32 层");
        for (var child:node) if (child.isContainerNode()) checkDepth(child,depth+1);
    }
}
