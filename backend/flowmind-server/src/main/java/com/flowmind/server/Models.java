package com.flowmind.server;

import com.flowmind.ai.ModelRegistry;
import com.flowmind.ai.ModelRegistry.Kind;
import com.flowmind.common.Result;
import com.flowmind.system.Accounts;
import com.flowmind.system.ApiModels.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/models")
@Tag(name="模型管理")
@SecurityRequirement(name="loginToken")
public class Models {
    private final Accounts accounts;
    private final ModelRegistry registry;

    public Models(Accounts accounts, ModelRegistry registry) {
        this.accounts = accounts;
        this.registry = registry;
    }

    public record ModelInput(
            @Schema(description="唯一配置名称",example="默认聊天") @NotBlank @Size(max=100) String name,
            @Schema(description="用途",example="CHAT") @NotNull Kind type,
            @Schema(description="供应商模型 ID",example="deepseek-flash") @NotBlank @Size(max=128) String modelName,
            @Schema(description="白名单服务根地址",example="https://api.deepseek.com") @NotBlank String baseUrl,
            @Schema(description="供应商凭据",format="password",accessMode=Schema.AccessMode.WRITE_ONLY)
            @NotBlank @Pattern(regexp="[!-~]{1,2048}") String apiKey,
            @Schema(description="总超时（毫秒）",example="30000") @Min(500) @Max(60000) int timeoutMs) {
        ModelRegistry.Config config() {
            return new ModelRegistry.Config(name.strip(),type,modelName.strip(),baseUrl,apiKey,timeoutMs);
        }
        @Override public String toString() { return "ModelInput[redacted]"; }
    }

    public record Probe(@Schema(description="已验证的模型 ID") String modelName,
                        @Schema(description="向量维度，聊天为空",nullable=true,example="1024") Integer dimension) {}
    public record Activation(@Schema(description="新配置 ID") String id) {}
    public record Choice(@Schema(description="配置 ID") String id, @Schema(description="配置名称") String name,
                         @Schema(description="用途") Kind type, @Schema(description="是否默认") boolean isDefault) {}
    public record ModelView(@Schema(description="配置 ID") String id, @Schema(description="配置名称") String name,
                            @Schema(description="用途") Kind type, @Schema(description="模型 ID") String modelName,
                            @Schema(description="服务地址") String baseUrl, @Schema(description="总超时毫秒") int timeoutMs,
                            @Schema(description="向量维度",nullable=true) Integer dimension,
                            @Schema(description="启用状态") boolean enabled, @Schema(description="是否默认") boolean isDefault,
                            @Schema(description="脱敏密钥",example="********") String maskedKey) {}
    public static class ModelsResult extends Envelope<List<ModelView>> {}
    public static class ChoicesResult extends Envelope<List<Choice>> {}
    public static class ProbeResult extends Envelope<Probe> {}
    public static class ActivationResult extends Envelope<Activation> {}

    @GetMapping
    @Operation(operationId="listModels", summary="查询模型配置", description="仅管理员，密钥始终脱敏。")
    @ApiResponse(responseCode="200", description="成功",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ModelsResult.class)))
    @ApiResponse(responseCode="401", description="40101 登录失效",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403", description="40301 仅管理员可用",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500", description="50001 服务不可用",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result listModels() {
        accounts.admin();
        return Result.ok(registry.list(true));
    }

    @GetMapping("/available")
    @Operation(operationId="availableModels", summary="查询可用模型", description="登录后仅返回已启用模型的选择信息。")
    @ApiResponse(responseCode="200", description="成功",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ChoicesResult.class)))
    @ApiResponse(responseCode="401", description="40101 登录失效",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500", description="50001 服务不可用",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result availableModels() {
        accounts.current();
        return Result.ok(registry.list(false));
    }

    @PostMapping("/test")
    @Operation(operationId="testModel", summary="测试模型连接", description="仅管理员，调用一次普通聊天或生成向量，不写入数据库。")
    @ApiResponse(responseCode="200", description="成功",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ProbeResult.class)))
    @ApiResponse(responseCode="400", description="40001 参数错误或 40002 服务地址不在白名单",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401", description="40101 登录失效",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403", description="40301 仅管理员可用",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="422", description="42201 返回向量不是 1024 维",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="429", description="42902 供应商限流",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500", description="50001 服务不可用",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="502", description="50201 密钥或权限错误，50202 调用失败，50203 供应商不可用",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="504", description="50401 超过总时限",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result testModel(@Valid @RequestBody ModelInput input) {
        accounts.admin();
        return Result.ok(new Probe(input.modelName(),registry.probe(input.config())));
    }

    @PostMapping
    @Operation(operationId="activateModel", summary="验证并设为默认模型", description="仅管理员。验证通过后原子切换同类默认配置，旧向量模型停用。")
    @ApiResponse(responseCode="200", description="成功",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ActivationResult.class)))
    @ApiResponse(responseCode="400", description="40001 参数错误或 40002 服务地址不在白名单",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401", description="40101 登录失效",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403", description="40301 仅管理员可用",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="409", description="40902 配置名称重复",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="422", description="42201 返回向量不是 1024 维",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="429", description="42902 供应商限流",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500", description="50001 服务不可用",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="502", description="50201 密钥或权限错误，50202 调用失败，50203 供应商不可用",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="503", description="50301 主密钥配置错误",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="504", description="50401 超过总时限",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result activateModel(@Valid @RequestBody ModelInput input) {
        return Result.ok(new Activation(registry.activate(input.config(),accounts.admin())));
    }

    @PostMapping("/{id}/disable")
    @Operation(operationId="disableModel", summary="停用模型", description="仅管理员，保留配置记录并取消默认状态。")
    @ApiResponse(responseCode="200", description="成功",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=EmptyResult.class)))
    @ApiResponse(responseCode="400", description="40001 参数错误或 40002 服务地址不在白名单",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401", description="40101 登录失效",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403", description="40301 仅管理员可用",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="404", description="40402 模型不存在",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500", description="50001 服务不可用",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result disableModel(@Parameter(description="模型配置 ID", example="1900000000000000001") @PathVariable long id) {
        accounts.admin();
        registry.disable(id);
        return Result.ok(null);
    }
}
