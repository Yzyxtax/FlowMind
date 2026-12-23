package com.flowmind.node;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.flowmind.engine.GraphCompiler.Step;
import com.flowmind.engine.Workflow.*;
import com.flowmind.engine.Workflow.Executor;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
@NodeType("httpRequest")
public final class HttpRequestNode implements Executor {
    public record Reply(int status,String contentType,byte[] bytes) {}
    public interface Transport {
        Reply send(URI uri,String method,JsonNode headers,byte[] body,int timeout) throws Exception;
    }
    private final Set<String> allowed=new HashSet<>();
    private final Transport transport;
    private final ObjectMapper mapper;
    public HttpRequestNode(@Value("${FLOWMIND_HTTP_URLS:}") String urls,Transport transport,ObjectMapper mapper) {
        for(String url:urls.split(",")) if(!url.isBlank()) allowed.add(url.trim());
        this.transport=transport;
        this.mapper=mapper;
    }
    public Output execute(Step step,ObjectNode args,Consumer<String> delta) {
        return execute(step,args,delta,30000);
    }
    public Output execute(Step step,ObjectNode args,Consumer<String> delta,long remainingMs) {
        int limit=(int)Math.min(30000,remainingMs);
        var config=step.config();
        String url=config.get("url").asText();
        if (!allowed.contains(url)) throw new Problem("HTTP_TARGET_DENIED","目标未获管理员允许");
        long deadline=System.nanoTime()+limit*1_000_000L;
        var task=new FutureTask<>(()->{
            var query=new StringJoiner("&");
            args.path("query").fields().forEachRemaining(e->{
                var v=e.getValue();
                if(!v.isTextual()&&!v.isNumber()&&!v.isBoolean())
                    throw new Problem("HTTP_INVALID_QUERY","查询参数仅支持标量");
                query.add(e.getKey()+"="+URLEncoder.encode(v.asText(),StandardCharsets.UTF_8));
            });
            URI uri=URI.create(query.length()==0?url:url+"?"+query);
            byte[] body=args.has("body")?mapper.writeValueAsBytes(args.get("body")):null;
            int timeout=(int)((deadline-System.nanoTime())/1_000_000);
            if(timeout<=0 || Thread.currentThread().isInterrupted()) throw timeoutError();
            Reply reply=transport.send(uri,config.get("method").asText(),config.path("headers"),body,timeout);
            if(reply.status()<200 || reply.status()>=300)
                throw new Problem("HTTP_STATUS","业务接口返回 "+reply.status());
            var values=args.objectNode().put("status",reply.status());
            String type=reply.contentType().split(";",2)[0].trim().toLowerCase(Locale.ROOT);
            if(type.equals("application/json") || type.endsWith("+json")) {
                try {
                    JsonNode parsed=mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(reply.bytes());
                    if(parsed==null || parsed.isMissingNode()) throw invalidJson();
                    values.set("body",parsed);
                } catch(java.io.IOException e) { throw invalidJson(); }
            } else values.put("body",new String(reply.bytes(),StandardCharsets.UTF_8));
            return new Output(values);
        });
        Thread.startVirtualThread(task);
        try {
            return task.get(Math.max(0,deadline-System.nanoTime()),TimeUnit.NANOSECONDS);
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException();
        } catch(TimeoutException e) {
            throw timeoutError();
        } catch(ExecutionException e) {
            if(e.getCause() instanceof Problem p) throw p;
            if(e.getCause() instanceof SocketTimeoutException || e.getCause() instanceof TimeoutException) throw timeoutError();
            throw new Problem("HTTP_FAILED","业务接口请求失败");
        } finally { task.cancel(true); }
    }
    private static Problem timeoutError() { return new Problem("HTTP_TIMEOUT","业务接口超时"); }
    private static Problem invalidJson() { return new Problem("HTTP_INVALID_JSON","业务接口未返回有效 JSON"); }
}
