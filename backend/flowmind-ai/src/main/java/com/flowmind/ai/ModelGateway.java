package com.flowmind.ai;

import com.flowmind.common.Result.Failure;
import dev.langchain4j.exception.*;
import dev.langchain4j.model.chat.response.*;
import dev.langchain4j.model.openai.*;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

@Component
public class ModelGateway {
    private final ConcurrentMap<Future<?>,Long> active = new ConcurrentHashMap<>();

    public record Endpoint(String url, String model, String key, int timeoutMs, Long configId, Runnable check) {
        public Endpoint(String url, String model, String key, int timeoutMs) {
            this(url,model,key,timeoutMs,null,()->{});
        }
        @Override public String toString() { return "Endpoint[redacted]"; }
    }

    void cancel(long id) {
        active.forEach((future,model)->{
            if (model==id) future.cancel(true);
        });
    }

    public String chat(Endpoint e, String prompt) {
        return invoke(e, new AtomicBoolean(), () -> {
            String text = OpenAiChatModel.builder().baseUrl(e.url()).apiKey(e.key()).modelName(e.model())
                    .timeout(Duration.ofMillis(e.timeoutMs())).maxRetries(0).build().chat(prompt);
            if (text == null || text.isBlank()) throw new Failure(50202, "模型未返回文本");
            return text;
        });
    }

    public float[] embed(Endpoint e, String text) {
        return invoke(e, new AtomicBoolean(), () -> {
            float[] vector = OpenAiEmbeddingModel.builder().baseUrl(e.url()).apiKey(e.key()).modelName(e.model())
                    .timeout(Duration.ofMillis(e.timeoutMs())).maxRetries(0).dimensions(1024)
                    .build().embed(text).content().vector();
            if (vector.length != 1024) throw new Failure(42201, "要求 1024 维，实际返回 " + vector.length + " 维");
            return vector;
        });
    }

    public String stream(Endpoint e, String prompt, Consumer<String> sink) {
        return stream(e,prompt,null,null,null,sink).text();
    }

    public record Completion(String text,Integer totalTokens) {}

    public Completion stream(Endpoint e,String prompt,String system,Double temperature,Integer maxTokens,Consumer<String> sink) {
        var emitted = new AtomicBoolean();
        return invoke(e, emitted, () -> {
            var done = new CompletableFuture<Completion>();
            var model = OpenAiStreamingChatModel.builder().baseUrl(e.url()).apiKey(e.key())
                    .modelName(e.model()).temperature(temperature).maxTokens(maxTokens)
                    .timeout(Duration.ofMillis(e.timeoutMs())).build();
            var messages = new java.util.ArrayList<dev.langchain4j.data.message.ChatMessage>();
            if (system!=null) messages.add(dev.langchain4j.data.message.SystemMessage.from(system));
            messages.add(dev.langchain4j.data.message.UserMessage.from(prompt));
            try {
                model.chat(messages, new StreamingChatResponseHandler() {
                    public void onPartialResponse(String text) {
                        if (done.isDone() || text.isEmpty()) return;
                        emitted.set(true);
                        try { sink.accept(text); }
                        catch (RuntimeException ex) { done.completeExceptionally(ex); }
                    }
                    public void onCompleteResponse(ChatResponse response) {
                        if (!emitted.get() || response == null || response.finishReason() == null)
                            done.completeExceptionally(new Failure(50202, "模型流未正常结束"));
                        else done.complete(new Completion(response.aiMessage().text(),
                                response.tokenUsage()==null?null:response.tokenUsage().totalTokenCount()));
                    }
                    public void onError(Throwable error) { done.completeExceptionally(error); }
                });
                return done.get();
            } finally {
                done.cancel(false);
            }
        });
    }

    // One deadline covers all attempts. Never replay a partially delivered answer.
    private <T> T invoke(Endpoint endpoint, AtomicBoolean emitted, Callable<T> task) {
        var future = new FutureTask<T>(() -> {
            for (int attempt = 0; ; attempt++) {
                endpoint.check().run();
                try { return task.call(); }
                catch (Exception ex) {
                    Failure failure = translate(ex);
                    if (attempt >= 2 || emitted.get() || (failure.code != 42902 && failure.code != 50203))
                        throw failure;
                    Thread.sleep(150L << attempt);
                }
            }
        });
        if (endpoint.configId()!=null) active.put(future,endpoint.configId());
        try {
            Thread.startVirtualThread(future);
            return future.get(endpoint.timeoutMs(), TimeUnit.MILLISECONDS);
        } catch (CancellationException ex) {
            throw new Failure(40402,"模型已紧急停用");
        } catch (ExecutionException ex) {
            throw translate(ex);
        } catch (java.util.concurrent.TimeoutException ex) {
            throw new Failure(50401, "模型请求超时");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new Failure(50202, "模型请求已取消");
        } finally {
            active.remove(future);
            future.cancel(true);
        }
    }

    private Failure translate(Throwable cause) {
        for (Throwable t = cause; t != null; t = t.getCause()) {
            if (t instanceof Failure f) return f;
            int status = t instanceof HttpException http ? http.statusCode() : 0;
            if (t instanceof AuthenticationException || status == 401 || status == 403)
                return new Failure(50201, "供应商拒绝认证，请检查 API Key 和模型权限");
            if (t instanceof RateLimitException || status == 429)
                return new Failure(42902, "供应商限流，请稍后重试");
            if (t instanceof InternalServerException || status >= 500)
                return new Failure(50203, "供应商服务暂时不可用");
            if (t instanceof dev.langchain4j.exception.TimeoutException || t instanceof java.net.http.HttpTimeoutException)
                return new Failure(50401, "模型请求超时");
        }
        return new Failure(50202, "模型调用失败，请检查服务地址、模型 ID 或流式连接");
    }
}
