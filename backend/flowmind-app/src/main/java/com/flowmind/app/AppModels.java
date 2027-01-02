package com.flowmind.app;

import com.flowmind.system.ApiModels.Envelope;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;

public final class AppModels {
    private AppModels() {}

    public record ApplicationInfo(
            @Schema(description = "应用 ID", example = "1987654321000000002") String id,
            @Schema(description = "应用名称", example = "知识问答") String name,
            @Schema(description = "应用描述", example = "回答常见问题", nullable = true) String description) {}
    public record CreatedApp(
            @Schema(description = "新应用 ID", example = "1987654321000000002") String appId,
            @Schema(description = "初始草稿版本", example = "0") long canvasVersion) {}
    public record SavedVersion(@Schema(description = "保存后的版本，下次保存时提交", example = "1") long canvasVersion) {}

    @Schema(example = """
            {"schemaVersion":"1.0","nodes":[],"edges":[],"viewport":{"x":0,"y":0,"zoom":1}}
            """)
    public record Canvas(
            @Schema(description = "画布协议版本", allowableValues = "1.0") String schemaVersion,
            @Schema(description = "节点含 id、type、name、position、config。questionClassifier 使用字符串 modelId、非空问题模板 question 和 categories（1～8 项，稳定唯一 id 匹配 c_[A-Za-z0-9_]{1,32}，name 去首尾空白后唯一且 1～32 字、不能为其他，description 非空 1～256 字），输出字符串 categoryId。parameterExtractor 使用字符串 config.modelId（正整数聊天模型 ID）、非空白文本模板 config.input 和 config.fields。与 jsonParse 共用字段数量、名称、类型和必填规则，以非空白 description（最多 256 字符）代替 path。只返回声明字段，模型须返回单个 JSON 对象（最多 1 MiB、32 层），不发送中间增量。jsonParse 的 config.input 为单个完整上游引用，接收 JSON 文本、对象或数组（最多 1 MiB、32 层）。config.fields 含 1～32 项，必填 path（标识符和数组下标，最多 32 段）、name（唯一输出标识符，最多 64 位，保留 usage、__proto__、constructor、prototype）、type（string/number/boolean/object/array）、required（布尔）。可选缺失省略，null 或类型不符失败。templateTransform 要求 config.template 为非空白字符串，变量仅渲染一次，输出 text 为字符串，最多 1048576 个 UTF-16 代码单元。ifElse 使用 left、operator（eq/ne/gt/gte/lt/lte）、right。httpRequest 使用 method（GET/POST）、精确允许的 HTTPS url、可选 query 对象、静态 headers（Accept、Accept-Language、Content-Type 仅 application/json）、POST JSON body。variableAggregator 的 candidates 按顺序逐入边配置 edgeId 和完整引用 value。业务 ID 为字符串。") List<Map<String,Object>> nodes,
            @Schema(description = "连线含 id、source、sourcePort（questionClassifier 为类别 id 或固定 other，每口一条，ifElse 分别为 true、false，parameterExtractor 及其余有出口的节点为 output）、target、targetPort（input）。仅聚合允许多入边。") List<Map<String,Object>> edges,
            @Schema(description = "视口位置 x、y 和缩放比例 zoom") Map<String,Object> viewport) {}

    public static class AppsResult extends Envelope<List<ApplicationInfo>> {}
    public static class AppResult extends Envelope<ApplicationInfo> {}
    public static class CreatedResult extends Envelope<CreatedApp> {}
    public static class SavedResult extends Envelope<SavedVersion> {}
    public record Binding(@Schema(description="配置 ID",example="123") String id,
                          @Schema(description="配置名称") String name,
                          @Schema(description="生命周期",allowableValues={"ACTIVE","DEPRECATING","DISABLED"}) String status,
                          @Schema(description="计划停用时间",nullable=true) java.time.OffsetDateTime disableAt) {}
    public record DraftView(@Schema(description="草稿版本") long canvasVersion,
                            @Schema(description="业务画布") Canvas canvas,
                            @Schema(description="草稿引用的聊天模型") java.util.List<Binding> bindings) {}
    public static class DraftResult extends Envelope<DraftView> {}
}
