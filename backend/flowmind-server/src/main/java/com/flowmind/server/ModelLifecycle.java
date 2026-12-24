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
                    where node->>'type'='llm'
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
        return models;
    }
}
