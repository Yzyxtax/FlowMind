package com.flowmind;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@OpenAPIDefinition(info = @Info(title = "FlowMind 管理台接口", version = "v1",
        description = "登录后使用 Bearer 凭证。业务 ID 按字符串传递，草稿版本为整数。"))
@SecurityScheme(name = "appKey", type = SecuritySchemeType.HTTP, scheme = "bearer", description = "业务服务端应用密钥")
@SecurityScheme(name = "loginToken", type = SecuritySchemeType.HTTP, scheme = "bearer")
@SpringBootApplication
@RestController
public class FlowMindApplication {
    public static void main(String[] args) {
        SpringApplication.run(FlowMindApplication.class, args);
    }

    public record Health(String status) {}

    @Operation(tags = "系统服务", operationId = "health", summary = "检查 HTTP 服务状态",
            description = "无需登录，仅检查服务能否响应，正常时 status 为 UP。")
    @GetMapping("/api/health")
    public Health health() {
        return new Health("UP");
    }
}
