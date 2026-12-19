package com.flowmind.common;

import java.util.UUID;

public record Result(int code, String message, Object data, String traceId) {
    public static Result ok(Object data) {
        return new Result(0, "成功", data, UUID.randomUUID().toString());
    }

    public static class Failure extends RuntimeException {
        public final int code;

        public Failure(int code, String message) {
            super(message);
            this.code = code;
        }
    }
}
