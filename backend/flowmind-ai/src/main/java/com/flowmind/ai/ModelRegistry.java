package com.flowmind.ai;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.flowmind.ai.ModelGateway.Endpoint;
import com.flowmind.common.Result.Failure;
import java.util.*;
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
                timeout_ms as "timeoutMs",dimension,enabled,is_default as "isDefault",'********' as "maskedKey"
                """ : "id::text as id,name,model_type as type,is_default as \"isDefault\"";
        return db.queryForList("select " + fields + " from model_config where enabled or ? order by created_at desc",admin);
    }

    private void allow(String url) {
        if (!urls.contains(url) || !url.startsWith("https://"))
            throw new Failure(40002,"服务地址须为 FLOWMIND_MODEL_URLS 中的 HTTPS 地址");
    }

    public Endpoint resolve(Kind type, Long id) {
        var endpoints = db.query("""
                select * from model_config where enabled and model_type=?
                and (case when ?::bigint is null then is_default else id=? end)
                """, (rs,n) -> {
            String url = rs.getString("base_url");
            allow(url);
            if (!"v1".equals(rs.getString("key_version"))) throw new Failure(50301,"未知密钥版本");
            return new Endpoint(url, rs.getString("model_name"),
                    secrets.decrypt(rs.getLong("id"),url,rs.getString("api_key_ciphertext")),rs.getInt("timeout_ms"));
        },type.name(),id,id);
        if (endpoints.isEmpty()) throw new Failure(40402,"模型不可用，请联系管理员配置");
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
                    update model_config set is_default=false,enabled=(model_type='CHAT'),updated_at=now()
                    where model_type=? and (is_default or (model_type='EMBEDDING' and enabled))
                    """,c.type().name());
            db.update("""
                    insert into model_config(id,name,model_type,model_name,base_url,api_key_ciphertext,key_version,
                    timeout_ms,dimension,enabled,is_default,created_by) values(?,?,?,?,?,?,'v1',?,?,true,true,?)
                    """,id,c.name(),c.type().name(),c.modelName(),c.baseUrl(),encrypted,c.timeoutMs(),dimension,user);
        });
        return Long.toString(id);
    }

    public void disable(long id) {
        if (db.update("update model_config set enabled=false,is_default=false,updated_at=now() where id=?",id)==0)
            throw new Failure(40402,"模型不存在");
    }
}
