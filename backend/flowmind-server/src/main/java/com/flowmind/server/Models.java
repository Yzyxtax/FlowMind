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
    private final ModelLifecycle lifecycle;
    private final ModelRegistry registry;

    public Models(Accounts accounts, ModelRegistry registry, ModelLifecycle lifecycle) {
        this.lifecycle = lifecycle;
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
                            @Schema(description="生命周期",allowableValues={"ACTIVE","DEPRECATING","DISABLED"}) String status,
                            @Schema(description="计划截止时间",nullable=true) java.time.OffsetDateTime disableAt,
                            @Schema(description="停用原因",nullable=true) String disableReason,
                            @Schema(description="计划版本") long planVersion,
                            @Schema(description="待发送的站内提醒时点") List<java.time.OffsetDateTime> reminders,
                            @Schema(description="向量单价，空表示费用未知",nullable=true,example="0.25") String unitPrice,
                            @Schema(description="三位币种代码",nullable=true) String currency,
                            @Schema(description="每个计价单位对应 Token 数",nullable=true) Integer tokenUnit,
                            @Schema(description="去重应用数或知识库数") long dependencyCount,
                            @Schema(description="受影响草稿应用数") long draftApps,
                            @Schema(description="受影响线上应用数") long liveApps,
                            @Schema(description="草稿及生效版本引用节点数") long nodeCount,
                            @Schema(description="已有绑定是否可调用") boolean enabled, @Schema(description="是否默认") boolean isDefault,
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
        return Result.ok(lifecycle.inventory());
    }

    @GetMapping("/available")
    @Operation(operationId="availableModels", summary="查询可用模型", description="登录后仅返回可新绑定的 ACTIVE 模型的选择信息。")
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
    @Operation(operationId="activateModel", summary="验证并设为默认模型", description="仅管理员。验证通过后原子切换同类默认配置，保留旧配置及已有绑定。")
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
    @Operation(operationId="disableModel", summary="停用模型", description="仅管理员，立即停用。默认项有替代项时请通过生命周期接口指定替代模型。")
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
    @ApiResponse(responseCode="409", description="40903 状态冲突，请刷新或指定替代模型",content=@Content(schema=@Schema(implementation=ErrorResult.class)))
    public Result disableModel(@Parameter(description="模型配置 ID", example="1900000000000000001") @PathVariable long id) {
        accounts.admin();
        registry.disable(id);
        return Result.ok(null);
    }

    public record Price(
            @Schema(description="非负十进制向量单价，三项均为空时清除价格",example="0.25")
            @PositiveOrZero @Digits(integer=18,fraction=12) java.math.BigDecimal unitPrice,
            @Schema(description="三位大写币种代码",example="CNY") @Pattern(regexp="[A-Z]{3}") String currency,
            @Schema(description="正整数计价 Token 数",example="1000000") @Positive Integer tokenUnit) {}

    @PutMapping("/{id}/price")
    @Operation(operationId="setEmbeddingPrice",summary="维护向量模型单价",
            description="仅管理员。单价、币种与计价单位须同时填写或同时清空，零价有效，不触发迁移。")
    @ApiResponse(responseCode="200",description="保存成功，data 为空",content=@Content(mediaType="application/json",schema=@Schema(implementation=EmptyResult.class)))
    @ApiResponse(responseCode="400",description="40001 参数错误，请检查输入",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401",description="40101 登录失效，请重新登录",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403",description="40301 需要管理员权限",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="404",description="40402 模型不存在，请刷新列表",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 服务异常，请稍后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result price(@Parameter(description="向量配置 ID",example="1900000000000000001") @PathVariable long id,
                        @Valid @RequestBody Price input) {
        accounts.admin();
        if ((input.unitPrice()==null)!=(input.currency()==null) || (input.unitPrice()==null)!=(input.tokenUnit()==null))
            throw new Result.Failure(40001,"请完整填写单价、币种和计价单位");
        lifecycle.price(id,input);
        return Result.ok(null);
    }

    public record Reference(
            @Schema(description="来源",allowableValues={"KB","DRAFT","LIVE","HISTORY"}) String source,
            @Schema(description="应用或知识库 ID") String resourceId,
            @Schema(description="资源名称") String name,@Schema(description="所有者账号") String owner,
            @Schema(description="画布或发布版本，知识库为空") Long version,
            @Schema(description="引用节点 ID") String nodeId,@Schema(description="引用节点名称") String nodeName,
            @Schema(description="间接引用经过的知识库") String via,
            @Schema(description="应用级 API 调用量，知识库为空") Long calls) {}
    public record Impact(@Schema(description="统计起点，含") java.time.OffsetDateTime start,
                         @Schema(description="统计终点，不含") java.time.OffsetDateTime end,
                         @Schema(description="按资源、版本与节点区分的引用") List<Reference> references) {}
    public static class ImpactResult extends Envelope<Impact> {}

    @GetMapping("/{id}/impact")
    @Operation(operationId="getModelImpact",summary="查询模型停用影响",
            description="仅管理员。列出直接和经知识库的间接引用，历史版本不计入当前风险。近七天仅统计应用 API 调用。")
    @ApiResponse(responseCode="200",description="引用明细与统计窗口",content=@Content(mediaType="application/json",schema=@Schema(implementation=ImpactResult.class)))
    @ApiResponse(responseCode="400",description="40001 参数错误，请检查输入",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401",description="40101 登录失效，请重新登录",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403",description="40301 需要管理员权限",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="404",description="40402 模型不存在，请刷新列表",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 服务异常，请稍后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result impact(@Parameter(description="模型配置 ID",example="1900000000000000001") @PathVariable long id) {
        accounts.admin();
        return Result.ok(lifecycle.impact(id));
    }

    public record Change(
        @Schema(description="切换默认、计划停用、撤销、验证启用或紧急停用",example="SCHEDULE")
        @NotNull ModelRegistry.Action action,
        @Schema(description="列表中的计划版本，冲突后刷新",example="0") @NotNull @PositiveOrZero Long planVersion,
        @Schema(description="计划停用必填，带时区的未来时间",example="2030-01-01T00:00:00Z")
        java.time.OffsetDateTime disableAt,
        @Schema(description="计划停用必填，最多 300 字",example="供应商下线") @Size(max=300) String reason,
        @Schema(description="停用默认项时指定同用途 ACTIVE 配置 ID",example="1900000000000000001")
        @Pattern(regexp="[1-9][0-9]{0,18}") String replacementId,
        @Schema(description="可选，仅 SCHEDULE。时点必须互异、在未来且早于截止时间")
        List<java.time.OffsetDateTime> reminders) {}

    @PostMapping("/{id}/lifecycle")
    @Operation(operationId="changeModelLifecycle",summary="管理模型生命周期",
            description="仅管理员。DEFAULT 切换默认，SCHEDULE 计划停用，CANCEL 截止前撤销，DISABLE 紧急停用，ENABLE 重新验证可能计费。版本冲突请刷新。")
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
    @ApiResponse(responseCode="409",description="40903 状态冲突或缺少替代配置，请刷新并重新选择",content=@Content(schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="422", description="42201 返回向量不是 1024 维",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="429", description="42902 供应商限流",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="502", description="50201 密钥或权限错误，50202 调用失败，50203 供应商不可用",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="503", description="50301 主密钥配置错误",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="504", description="50401 超过总时限",
            content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result changeModelLifecycle(@Parameter(description="模型配置 ID",example="1900000000000000001")
                                       @PathVariable long id, @Valid @RequestBody Change input) {
        accounts.admin();
        Long replacement;
        try {
            replacement = input.replacementId()==null ? null : Long.valueOf(input.replacementId());
        } catch (NumberFormatException e) {
            throw new Result.Failure(40001,"替代模型 ID 无效");
        }
        registry.change(id,input.action(),input.planVersion(),input.disableAt(),input.reason(),replacement,
                input.reminders()==null ? List.of() : input.reminders());
        return Result.ok(null);
    }
}
