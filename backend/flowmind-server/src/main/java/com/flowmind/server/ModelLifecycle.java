package com.flowmind.server;

import com.flowmind.ai.ModelRegistry;
import java.util.*;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
public class ModelLifecycle {
    private final JdbcTemplate db;
    private final ModelRegistry registry;

    public ModelLifecycle(JdbcTemplate db, ModelRegistry registry) {
        this.db = db;
        this.registry = registry;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(initialDelay=60000, fixedDelay=60000)
    public void reconcile() {
        registry.expireDue();
        for (var job : db.query("""
                select model_id,plan_version,due_at from model_reminder
                where status in ('PENDING','FAILED') and due_at<=statement_timestamp() order by due_at
                """,(r,i)->new Job(r.getLong(1),r.getLong(2),r.getObject(3,java.time.OffsetDateTime.class)))) {
            try {
                db.queryForObject("select deliver_model_reminder(?,?,?)",Boolean.class,job.model,job.version,job.time);
            } catch (org.springframework.dao.DataAccessException failure) {
                db.update("""
                        update model_reminder set status='FAILED',failure='投递失败，等待重试'
                        where model_id=? and plan_version=? and due_at=? and status in ('PENDING','FAILED')
                        """,job.model,job.version,job.time);
            }
        }
    }

    private record Job(long model,long version,java.time.OffsetDateTime time) {}

    public void price(long id, Models.Price price) {
        if (db.update("""
                update model_config set unit_price=?,currency=?,token_unit=?,updated_at=now()
                where id=? and model_type='EMBEDDING'
                """,price.unitPrice(),price.currency(),price.tokenUnit(),id)!=1)
            throw new com.flowmind.common.Result.Failure(40402,"向量模型不存在");
    }

    public Models.Impact impact(long id) {
        var end = java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC);
        var start = end.minusDays(7);
        if (!db.queryForObject("select exists(select from model_config where id=?)",Boolean.class,id))
            throw new com.flowmind.common.Result.Failure(40402,"模型不存在");
        var refs = db.query("""
                with calls as (
                    select app_id,count(*) as total from workflow_run
                    where run_type='API' and started_at>=? and started_at<? group by app_id
                )
                select r.source,r.resource_id::text,r.name,u.username,r.version,r.node_id,r.node_name,r.via,
                       case when r.source<>'KB' then coalesce(c.total,0) end
                from model_reference r join sys_user u on u.id=r.owner_id
                left join calls c on c.app_id=r.resource_id where r.model_id=?
                order by r.source,r.name,r.version desc,r.node_id
                """,(r,i)->new Models.Reference(r.getString(1),r.getString(2),r.getString(3),r.getString(4),
                r.getObject(5,Long.class),r.getString(6),r.getString(7),r.getString(8),r.getObject(9,Long.class)),start,end,id);
        return new Models.Impact(start,end,refs);
    }

    // Only the server joins resources across modules. Historical releases do not affect live counts.
    public List<Map<String,Object>> inventory() {
        var models = registry.list(true);
        var byId = new HashMap<String,Map<String,Object>>();
        for (var model : models) {
            model.put("dependencyCount",0);
            model.put("liveApps",0);
            model.put("draftApps",0);
            model.put("nodeCount",0);
            byId.put((String)model.get("id"),model);
        }
        db.query("""
                with documents as (
                    select a.id, false as live,c.canvas_json as canvas from app a
                    join app_canvas c on a.id=c.app_id where not a.deleted
                    union all
                    select a.id,true,r.canvas_json from app a join app_release r
                    on a.id=r.app_id and r.release_version=a.active_release_version where not a.deleted
                ), refs as (
                    select id,live,node #>> '{config,modelId}' as model from documents
                    cross join lateral jsonb_array_elements(case when jsonb_typeof(canvas->'nodes')='array'
                         then canvas->'nodes' else '[]'::jsonb end) node
                    where node->>'type' in ('llm','parameterExtractor','questionClassifier')
                )
                select model,'CHAT',count(distinct id),count(distinct id) filter(where live),count(*),count(distinct id) filter(where not live)
                from refs group by model
                union all
                select embedding_model_id::text,'EMBEDDING',count(*),0,0,0
                from knowledge_base where not deleted group by embedding_model_id
                """,rs -> {
            var model = byId.get(rs.getString(1));
            if (model!=null && rs.getString(2).equals(model.get("type"))) {
                model.put("dependencyCount",rs.getLong(3));
                model.put("liveApps",rs.getLong(4));
                model.put("nodeCount",rs.getLong(5));
                model.put("draftApps",rs.getLong(6));
            }
        });
        Map<String,List<java.time.OffsetDateTime>> pending = new HashMap<>();
        db.query("""
                select r.model_id::text,r.due_at from model_reminder r join model_config m on m.id=r.model_id
                where r.plan_version=m.plan_version and r.status in ('PENDING','FAILED') and m.enabled
                and m.disable_at>statement_timestamp() order by r.due_at
                """,r -> { pending.computeIfAbsent(r.getString(1),k->new ArrayList<>())
                        .add(r.getObject(2,java.time.OffsetDateTime.class)); });
        byId.forEach((id,row)->row.put("reminders",pending.getOrDefault(id,List.of())));
        return models;
    }
}
