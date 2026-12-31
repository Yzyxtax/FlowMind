package com.flowmind.ai;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.flowmind.ai.ModelGateway.Endpoint;
import com.flowmind.common.Result.Failure;
import java.util.*;
import java.time.OffsetDateTime;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.beans.factory.ObjectProvider;

@Service
public class ModelRegistry {
    public enum Kind { CHAT, EMBEDDING }
    public record Config(String name, Kind type, String modelName, String baseUrl, String apiKey, int timeoutMs) {
        @Override public String toString() { return "Config[redacted]"; }
    }
    private final JdbcTemplate db;
    private final ModelGateway gateway;
    private final ModelSecrets secrets;
    private final ObjectProvider<PlatformTransactionManager> transactions;
    private final List<String> urls;

    public ModelRegistry(JdbcTemplate db, ModelGateway gateway, ModelSecrets secrets,
                         ObjectProvider<PlatformTransactionManager> transactions,
                         @Value("${FLOWMIND_MODEL_URLS:https://api.deepseek.com,https://dashscope.aliyuncs.com/compatible-mode/v1}") List<String> urls) {
        this.db = db;
        this.gateway = gateway;
        this.secrets = secrets;
        this.transactions = transactions;
        this.urls = urls;
    }

    public List<Map<String,Object>> list(boolean admin) {
        String fields = admin ? """
                id::text as id,name,model_type as type,model_name as "modelName",base_url as "baseUrl",
                timeout_ms as "timeoutMs",dimension,(enabled and (disable_at is null or disable_at>statement_timestamp())) as enabled,
                case when not enabled or disable_at<=statement_timestamp() then 'DISABLED'
                     when disable_at is null then 'ACTIVE' else 'DEPRECATING' end as status,
                disable_at as "disableAt",disable_reason as "disableReason",plan_version as "planVersion",
                unit_price::text as "unitPrice",currency,token_unit as "tokenUnit",
                is_default as "isDefault",'********' as "maskedKey"
                """ : "id::text as id,name,model_type as type,is_default as \"isDefault\"";
        return db.queryForList("select " + fields + " from model_config where (enabled and disable_at is null) or ? order by created_at desc",admin);
    }

    private void allow(String url) {
        if (!urls.contains(url) || !url.startsWith("https://"))
            throw new Failure(40002,"服务地址须为 FLOWMIND_MODEL_URLS 中的 HTTPS 地址");
    }

    public Endpoint resolve(Kind type, Long id) {
        return endpoint(type,id,false);
    }

    private Endpoint endpoint(Kind type, Long id, boolean verifyDisabled) {
        var endpoints = db.query("""
                select * from model_config where model_type=?
                and (? or (enabled and (disable_at is null or disable_at>statement_timestamp())))
                and (case when ?::bigint is null then is_default else id=? end)
                """, (rs,n) -> {
            String url = rs.getString("base_url");
            allow(url);
            if (!"v1".equals(rs.getString("key_version"))) throw new Failure(50301,"未知密钥版本");
            long configId = rs.getLong("id");
            String model = rs.getString("model_name");
            String key = secrets.decrypt(configId,url,rs.getString("api_key_ciphertext"));
            int timeout = rs.getInt("timeout_ms");
            if (verifyDisabled) return new Endpoint(url,model,key,timeout);
            return new Endpoint(url,model,key,timeout,configId,()->{
                State current = state(configId);
                if (!current.active && !current.retiring) throw new Failure(40402,"模型已停用");
            });
        },type.name(),verifyDisabled,id,id);
        if (endpoints.isEmpty()) {
            if (id!=null && !db.queryForObject("select exists(select from model_config where id=? and model_type=?)",
                    Boolean.class,id,type.name())) throw new Failure(40403,"指定用途的模型不存在");
            throw new Failure(40402,"模型不可用，请联系管理员配置");
        }
        return endpoints.getFirst();
    }

    public Integer probe(Config c) {
        allow(c.baseUrl());
        var endpoint = new Endpoint(c.baseUrl(),c.modelName(),c.apiKey(),c.timeoutMs());
        if (c.type()==Kind.EMBEDDING) return gateway.embed(endpoint,"连接测试").length;
        gateway.chat(endpoint,"请仅回复 OK");
        return null;
    }

    public String activate(Config c, long user) {
        long id = IdWorker.getId();
        String encrypted = secrets.encrypt(id,c.baseUrl(),c.apiKey());
        Integer dimension = probe(c);
        new TransactionTemplate(transactions.getObject()).executeWithoutResult(tx -> {
            db.execute("lock table model_config in share row exclusive mode");
            db.update("""
                    update model_config set is_default=false,updated_at=now()
                    where model_type=? and is_default
                    """,c.type().name());
            db.update("""
                    insert into model_config(id,name,model_type,model_name,base_url,api_key_ciphertext,key_version,
                    timeout_ms,dimension,enabled,is_default,created_by) values(?,?,?,?,?,?,'v1',?,?,true,true,?)
                    """,id,c.name(),c.type().name(),c.modelName(),c.baseUrl(),encrypted,c.timeoutMs(),dimension,user);
        });
        return Long.toString(id);
    }

    public enum Action { DEFAULT, SCHEDULE, CANCEL, ENABLE, DISABLE }

    private record State(Kind kind, boolean active, boolean retiring, boolean preferred, long version) {}

    private State state(long id) {
        var rows = db.query("""
                select model_type,enabled and disable_at is null,
                       coalesce(enabled and disable_at>clock_timestamp(),false),is_default,plan_version
                from model_config where id=?
                """,(rs,n)-> new State(Kind.valueOf(rs.getString(1)),rs.getBoolean(2),
                rs.getBoolean(3),rs.getBoolean(4),rs.getLong(5)),id);
        if (rows.isEmpty()) throw new Failure(40402,"模型不存在");
        return rows.getFirst();
    }

    private static void require(boolean valid) {
        if (!valid) throw new Failure(40903,"模型状态已变化或操作不适用，请刷新后重试");
    }

    private void prefer(long id, Kind kind) {
        require(db.update("""
                update model_config set is_default=false,updated_at=now()
                where model_type=? and is_default
                """,kind.name()) <= 1);
        require(db.update("""
                update model_config set is_default=true,updated_at=now()
                where id=? and model_type=? and enabled and disable_at is null
                """,id,kind.name()) == 1);
    }

    public void disable(long id) {
        change(id,Action.DISABLE,state(id).version(),null,null,null);
    }

    public void change(long id, Action action, long version, OffsetDateTime deadline,
                       String reason, Long replacement) {
        change(id,action,version,deadline,reason,replacement,List.of());
    }

    public void change(long id, Action action, long version, OffsetDateTime deadline,
                       String reason, Long replacement, List<OffsetDateTime> reminders) {
        Set<java.time.Instant> unique = new HashSet<>();
        for (var at : reminders) {
            if (action!=Action.SCHEDULE || deadline==null || at==null || !at.isBefore(deadline)
                    || !unique.add(at.toInstant().truncatedTo(java.time.temporal.ChronoUnit.MICROS)))
                throw new Failure(40001,"提醒不可重复且必须早于计划截止时间");
        }
        if (action==Action.ENABLE) {
            // Do not hold the write lock while contacting a supplier.
            State before = state(id);
            require(!before.active && !before.retiring && before.version==version);
            Endpoint e = endpoint(before.kind,id,true);
            if (before.kind==Kind.CHAT) gateway.chat(e,"请仅回复 OK");
            else gateway.embed(e,"连接测试");
        }
        new TransactionTemplate(transactions.getObject()).executeWithoutResult(tx -> {
            db.execute("lock table model_config in share row exclusive mode");
            State model = state(id);
            require(model.version==version);
            switch (action) {
                case DEFAULT -> {
                    require(model.active);
                    prefer(id,model.kind);
                }
                case ENABLE, CANCEL -> {
                    require(action==Action.CANCEL ? model.retiring : !model.active && !model.retiring);
                    require(db.update("""
                            update model_config set enabled=true,disable_at=null,disable_reason=null,
                            plan_version=plan_version+1,updated_at=now()
                            where id=? and (? or disable_at>clock_timestamp())
                            """,id,action==Action.ENABLE)==1);
                    if (!db.queryForObject("select exists(select from model_config where model_type=? and is_default)",
                            Boolean.class,model.kind.name())) prefer(id,model.kind);
                }
                case SCHEDULE, DISABLE -> {
                    boolean planned = action==Action.SCHEDULE;
                    require(model.active || (!planned && model.retiring));
                    if (planned && (deadline==null || reason==null || reason.isBlank()))
                        throw new Failure(40001,"请填写未来的停用时间和原因");
                    if (model.preferred) {
                        boolean others = db.queryForObject("""
                                select exists(select from model_config where model_type=? and id<>?
                                and enabled and disable_at is null)
                                """,Boolean.class,model.kind.name(),id);
                        if (planned || others) {
                            if (replacement==null || replacement==id)
                                throw new Failure(40903,"请指定同用途的其他可用默认模型");
                        } else require(replacement==null);
                    } else require(replacement==null);
                    int changed = db.update("""
                            update model_config set enabled=?,is_default=false,disable_at=?,
                            disable_reason=?,plan_version=plan_version+1,updated_at=now()
                            where id=? and (not ? or ?::timestamptz>clock_timestamp())
                            """,planned,planned?deadline:null,reason,id,planned,deadline);
                    if (changed==0) throw new Failure(40001,"请选择未来时间");
                    for (var at : unique) {
                        var time = at.atOffset(java.time.ZoneOffset.UTC);
                        if (db.update("""
                                insert into model_reminder(model_id,plan_version,due_at)
                                select id,plan_version,?::timestamptz from model_config
                                where id=? and ?::timestamptz>clock_timestamp() and ?::timestamptz<disable_at
                                """,time,id,time,time)!=1) throw new Failure(40001,"提醒须晚于现在且早于截止时间");
                    }
                    if (replacement!=null) prefer(replacement,model.kind);
                    if (!planned) {
                        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                                new org.springframework.transaction.support.TransactionSynchronization() {
                                    @Override public void afterCommit() { gateway.cancel(id); }
                                });
                    }
                }
            }
        });
    }

    public void expireDue() {
        db.update("""
                update model_config set enabled=false,updated_at=now()
                where enabled and disable_at<=statement_timestamp()
                """);
    }
}
