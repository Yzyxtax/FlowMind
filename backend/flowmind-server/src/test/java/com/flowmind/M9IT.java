package com.flowmind;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.flowmind.ai.ModelRegistry;
import com.flowmind.server.ModelLifecycle;
import com.flowmind.server.Models;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties="server.address=127.0.0.1")
@Transactional
class M9IT {
    @Autowired JdbcTemplate db;
    @Autowired ModelLifecycle lifecycle;
    @Autowired ModelRegistry registry;

    @Test void reminderRechecksCurrentOwnersAndCancelsPending() {
        assertTrue(db.queryForObject("select current_database()",String.class).startsWith("flowmind_test_"));
        long first=IdWorker.getId(), second=IdWorker.getId(), model=IdWorker.getId();
        for(long id:List.of(first,second))
            db.update("insert into sys_user(id,username,password_hash,role) values(?,?,'unused','DEVELOPER')",id,"m9"+id);
        db.update("""
                insert into model_config(id,name,model_type,model_name,base_url,api_key_ciphertext,key_version,
                timeout_ms,dimension,created_by) values(?,?,'EMBEDDING','mock','mock','mock','v1',5000,1024,?)
                """,model,"m9"+model,first);
        lifecycle.price(model,new Models.Price(java.math.BigDecimal.ZERO,"CNY",1000));
        assertEquals("0",db.queryForObject("select unit_price::text from model_config where id=?",String.class,model));
        lifecycle.price(model,new Models.Price(null,null,null));
        assertNull(db.queryForObject("select unit_price from model_config where id=?",String.class,model));
        for(long id:List.of(first,second))
            db.update("insert into knowledge_base(id,owner_id,name,embedding_model_id) values(?,?,'手册',?)",id,id,model);
        db.update("insert into app(id,owner_id,name) values(?,?,'客服')",first,first);
        db.update("""
                insert into app_canvas(id,app_id,canvas_json) values(?,?,?::jsonb)
                """,first,first,"{\"nodes\":[{\"id\":\"n\",\"type\":\"knowledgeRetrieval\",\"config\":{\"kbId\":\""+first+"\"}}]}");
        for(int v=1;v<=2;v++)
            db.update("""
                    insert into app_release(id,app_id,release_version,source_canvas_version,canvas_json,published_by)
                    select ?,app_id,?,0,canvas_json,? from app_canvas where app_id=?
                    """,IdWorker.getId(),v,first,first);
        db.update("update app set active_release_version=2 where id=?",first);
        var refs=lifecycle.impact(model).references();
        assertEquals(5,refs.size());
        assertEquals(3,refs.stream().filter(r->"手册".equals(r.via())).count());
        var now=OffsetDateTime.now();
        registry.change(model,ModelRegistry.Action.SCHEDULE,0,now.plusDays(4),"下线",null,
                List.of(now.plusDays(1),now.plusDays(2),now.plusDays(3)));
        for(int round=1;round<=2;round++){
            db.update("""
                    update model_reminder set due_at=now()-?*interval '1 minute'
                    where model_id=? and due_at=(select min(due_at) from model_reminder where model_id=? and status='PENDING')
                    """,round,model,model);
            lifecycle.reconcile();
            lifecycle.reconcile();
            assertEquals(round+1,db.queryForObject("select count(*) from user_notice where event_key like ?",
                    Integer.class,model+"/1/提醒/%"));
            db.update("update knowledge_base set deleted=true where id=?",second);
        }
        registry.change(model,ModelRegistry.Action.CANCEL,1,null,null,null);
        assertEquals(1,db.queryForObject("select count(*) from model_reminder where model_id=? and status='CANCELLED'",
                Integer.class,model));
    }
}
