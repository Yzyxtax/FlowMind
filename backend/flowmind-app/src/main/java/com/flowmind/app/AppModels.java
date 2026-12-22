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
            @Schema(description = "节点列表，可为空数组") List<Map<String,Object>> nodes,
            @Schema(description = "连线列表，可为空数组") List<Map<String,Object>> edges,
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
