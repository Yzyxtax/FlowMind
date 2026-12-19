package com.flowmind.system;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** Mirrors Result for Springdoc, which cannot infer the payload from Object. */
public final class ApiModels {
    private ApiModels() {}

    public static class Envelope<T> {
        @Schema(description = "业务码，成功为 0，失败见 HTTP 状态说明", example = "0")
        public int code;
        @Schema(description = "处理结果或错误原因", example = "成功")
        public String message;
        @Schema(description = "响应数据，失败或无返回值时为空", nullable = true)
        public T data;
        @Schema(description = "本次请求的追踪标识", format = "uuid")
        public String traceId;
    }

    public static class EmptyResult extends Envelope<Object> {}
    public record ErrorResult(
            @Schema(description = "非零业务错误码") int code,
            @Schema(description = "错误原因") String message,
            @Schema(description = "失败时固定为 null", nullable = true) Object data,
            @Schema(description = "请求追踪标识", format = "uuid") String traceId) {}

    public record Login(
            @Schema(description = "登录凭证，请在 Authorization 请求头中添加 Bearer 前缀") String token,
            @Schema(description = "账号角色", allowableValues = {"ADMIN","DEVELOPER"}) String role,
            @Schema(description = "账号名称", example = "dev01") String username) {}
    public record Developer(
            @Schema(description = "开发者 ID", example = "1987654321000000001") String id,
            @Schema(description = "开发者账号", example = "dev01") String username,
            @Schema(description = "是否启用", example = "true") boolean enabled) {}
    public record DeveloperId(@Schema(description = "新开发者 ID", example = "1987654321000000001") String id) {}
    public static class LoginResult extends Envelope<Login> {}
    public static class DevelopersResult extends Envelope<List<Developer>> {}
    public static class DeveloperResult extends Envelope<DeveloperId> {}
}
