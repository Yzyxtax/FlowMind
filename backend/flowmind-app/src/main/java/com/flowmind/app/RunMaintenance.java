package com.flowmind.app;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class RunMaintenance implements InitializingBean {
    private final JdbcTemplate db;

    public RunMaintenance(JdbcTemplate db) { this.db=db; }

    // Single-instance MVP. Recover before the web server starts accepting requests.
    @Override public void afterPropertiesSet() {
        db.update("""
                update workflow_run set status='FAILED',error_code='INTERRUPTED',error_message='服务中断',
                finished_at=clock_timestamp(),duration_ms=greatest(0,extract(epoch from clock_timestamp()-started_at)*1000)::bigint
                where status='RUNNING'
                """);
    }

    @Scheduled(fixedDelay=3600000)
    public void clean() {
        while(db.update("""
                delete from workflow_node_run where id in (select id from workflow_node_run
                where finished_at<now()-interval '7 days' order by finished_at limit 1000)
                """)==1000) { /* release locks between batches */ }
        while(db.update("""
                delete from workflow_run where id in (select id from workflow_run
                where finished_at<now()-interval '30 days' order by finished_at limit 1000)
                """)==1000) { /* release locks between batches */ }
    }
}
