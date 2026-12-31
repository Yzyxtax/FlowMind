package com.flowmind.system;

import cn.dev33.satoken.stp.StpUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import com.flowmind.system.ApiModels.*;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.flowmind.common.Result;
import com.flowmind.common.Result.Failure;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Duration;
import java.util.Map;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class Accounts {
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private final Pbkdf2PasswordEncoder encoder = new Pbkdf2PasswordEncoder("", 16, 600000,
            Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256);

    public Accounts(JdbcTemplate db, StringRedisTemplate redis) {
        this.db = db;
        this.redis = redis;
    }

    record Credentials(@Schema(description = "账号，仅支持字母、数字、点、下划线和短横线", example = "dev01")
                       @NotBlank @Pattern(regexp="[a-zA-Z0-9_.-]{1,64}") String username,
                       @Schema(description = "密码，8～128 个字符", format = "password", accessMode = Schema.AccessMode.WRITE_ONLY)
                       @NotBlank @Size(min=8,max=128) String password) {}

    @Bean
    @Profile("!test")
    ApplicationRunner bootstrap() {
        return args -> {
            String secret = System.getenv("FLOWMIND_ADMIN_PASSWORD");
            if (secret == null || db.queryForObject("select exists(select 1 from sys_user where role='ADMIN')", Boolean.class)) return;
            if (secret.isBlank() || secret.length() < 12 || secret.length() > 128)
                throw new IllegalArgumentException("管理员密码长度应为 12～128");
            db.update("insert into sys_user(id,username,password_hash,role) values (?,'admin',?,'ADMIN') on conflict(username) do nothing",
                    IdWorker.getId(), encoder.encode(secret));
        };
    }

    public long current() {
        long id = StpUtil.getLoginIdAsLong();
        if (!db.queryForObject("select exists(select 1 from sys_user where id=? and enabled and not deleted)", Boolean.class, id))
            throw new Failure(40101,"登录已失效");
        return id;
    }

    public long admin() {
        long id = current();
        if (!"ADMIN".equals(db.queryForObject("select role from sys_user where id=?", String.class, id)))
            throw new Failure(40301,"需要管理员权限");
        return id;
    }

    @PostMapping("/auth/login")
    @Operation(tags = "认证管理", operationId = "login", summary = "登录",
            description = "无需凭证。15 分钟内连续失败 5 次后限制登录。")
    @ApiResponse(responseCode = "200", description = "成功",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = LoginResult.class)))
    @ApiResponse(responseCode = "400", description = "40001 参数错误",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "401", description = "40101 账号或密码错误，或账号已停用",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "429", description = "42901 登录尝试过多",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "500", description = "50001 服务暂时不可用",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    public Result login(@Valid @RequestBody Credentials input) {
        String key = "flowmind:attempt:" + input.username();
        long attempts = redis.opsForValue().increment(key);
        if (attempts == 1 || redis.getExpire(key) == -1) redis.expire(key, Duration.ofMinutes(15));
        if (attempts > 5) throw new Failure(42901,"登录尝试过多，请稍后重试");
        var rows = db.queryForList("select id,password_hash,role from sys_user where username=? and enabled and not deleted", input.username());
        if (rows.isEmpty() || !encoder.matches(input.password(), (String) rows.getFirst().get("password_hash")))
            throw new Failure(40101,"账号或密码错误，或账号已停用");
        redis.delete(key);
        var user = rows.getFirst();
        StpUtil.login(user.get("id"));
        return Result.ok(Map.of("token", StpUtil.getTokenValue(), "role", user.get("role"), "username", input.username()));
    }

    @PostMapping("/auth/logout")
    @Operation(tags = "认证管理", operationId = "logout", summary = "退出登录",
            description = "注销当前登录凭证。", security = @SecurityRequirement(name = "loginToken"))
    @ApiResponse(responseCode = "200", description = "成功",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = EmptyResult.class)))
    @ApiResponse(responseCode = "401", description = "40101 未登录或会话失效",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "500", description = "50001 服务暂时不可用",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    public Result logout() {
        current();
        StpUtil.logout();
        return Result.ok(null);
    }

    @GetMapping("/users")
    @Operation(tags = "用户管理", operationId = "listDevelopers", summary = "列出开发者",
            description = "仅管理员可查看开发者及启用状态。", security = @SecurityRequirement(name = "loginToken"))
    @ApiResponse(responseCode = "200", description = "成功",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = DevelopersResult.class)))
    @ApiResponse(responseCode = "401", description = "40101 未登录或会话失效",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "403", description = "40301 需要管理员权限",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "500", description = "50001 服务暂时不可用",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    public Result list() {
        admin();
        return Result.ok(db.queryForList("select id::text as id, username, enabled from sys_user where role='DEVELOPER' and not deleted order by created_at desc"));
    }

    @PostMapping("/users")
    @Operation(tags = "用户管理", operationId = "createDeveloper", summary = "创建开发者",
            description = "仅管理员可创建，账号名全局唯一。", security = @SecurityRequirement(name = "loginToken"))
    @ApiResponse(responseCode = "200", description = "成功",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = DeveloperResult.class)))
    @ApiResponse(responseCode = "400", description = "40001 参数错误",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "401", description = "40101 未登录或会话失效",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "403", description = "40301 需要管理员权限",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "409", description = "40902 账号已存在",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "500", description = "50001 服务暂时不可用",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    public Result create(@Valid @RequestBody Credentials input) {
        admin();
        String id = IdWorker.getIdStr();
        db.update("insert into sys_user(id,username,password_hash,role) values (?::bigint,?,?,'DEVELOPER')",
                id, input.username(), encoder.encode(input.password()));
        return Result.ok(Map.of("id", id));
    }

    @PostMapping("/users/{id}/enable")
    @Operation(tags="用户管理",operationId="enableDeveloper",summary="恢复开发者账号",
            description="仅管理员可恢复未删除的开发者。保留原密码，须重新登录。",security=@SecurityRequirement(name="loginToken"))
    @ApiResponse(responseCode="200",description="恢复成功，data 为空",content=@Content(mediaType="application/json",schema=@Schema(implementation=EmptyResult.class)))
    @ApiResponse(responseCode="400",description="40001 参数错误，请检查输入",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="401",description="40101 登录失效，请重新登录",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="403",description="40301 需要管理员权限",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="404",description="40401 开发者不存在，请刷新列表",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    @ApiResponse(responseCode="500",description="50001 服务异常，请稍后重试",content=@Content(mediaType="application/json",schema=@Schema(implementation=ErrorResult.class)))
    public Result enable(@Parameter(description="开发者 ID",example="1900000000000000001") @PathVariable long id) {
        admin();
        if (db.update("update sys_user set enabled=true,updated_at=now() where id=? and role='DEVELOPER' and not deleted",id)==0)
            throw new Failure(40401,"开发者不存在");
        return Result.ok(null);
    }

    @PostMapping("/users/{id}/disable")
    @Operation(tags = "用户管理", operationId = "disableDeveloper", summary = "停用开发者",
            description = "仅管理员可操作，同时注销该开发者的会话。", security = @SecurityRequirement(name = "loginToken"))
    @ApiResponse(responseCode = "200", description = "成功",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = EmptyResult.class)))
    @ApiResponse(responseCode = "400", description = "40001 参数错误",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "401", description = "40101 未登录或会话失效",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "403", description = "40301 需要管理员权限",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "404", description = "40401 开发者不存在",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    @ApiResponse(responseCode = "500", description = "50001 服务暂时不可用",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ErrorResult.class)))
    public Result disable(@Parameter(description = "开发者 ID", example = "1987654321000000001") @PathVariable long id) {
        admin();
        if (db.update("update sys_user set enabled=false, updated_at=now() where id=? and role='DEVELOPER' and not deleted", id)==0)
            throw new Failure(40401,"开发者不存在");
        StpUtil.logout(id);
        return Result.ok(null);
    }
}
