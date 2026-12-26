package com.flowmind.system;

import cn.dev33.satoken.exception.NotLoginException;
import com.flowmind.common.Result;
import com.flowmind.common.Result.Failure;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

@RestControllerAdvice
public class Errors {
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result> handle(Exception ex) {
        Failure error = switch (ex) {
            case Failure f -> f;
            case NotLoginException ignored -> new Failure(40101,"请重新登录");
            case DuplicateKeyException ignored -> new Failure(40902,"名称已存在");
            case HttpMessageNotReadableException ignored -> new Failure(40001,"请求格式错误");
            case MethodArgumentTypeMismatchException ignored -> new Failure(40001,"参数格式错误");
            case MaxUploadSizeExceededException ignored -> new Failure(41301,"上传超限，请将单个文件拆分至 50 MB 以内");
            case ErrorResponse e -> new Failure(e.getStatusCode().value()*100+1,"请求路径、方法或参数错误");
            default -> new Failure(50001,"服务暂时不可用");
        };
        return ResponseEntity.status(error.code/100)
                .body(new Result(error.code,error.getMessage(),null,UUID.randomUUID().toString()));
    }
}
