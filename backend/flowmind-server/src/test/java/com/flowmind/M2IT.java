package com.flowmind;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.flowmind.ai.*;
import com.flowmind.common.Result.Failure;
import java.util.*;
import java.util.concurrent.*;
import org.flywaydb.core.Flyway;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import java.time.OffsetDateTime;
import com.flowmind.server.ModelLifecycle;
import static com.flowmind.ai.ModelRegistry.Action.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest
@Transactional
class M2IT {
    @MockitoBean ModelGateway gateway;
    @Autowired ModelRegistry registry;
    @Autowired JdbcTemplate db;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry props) {
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        props.add("FLOWMIND_MODEL_MASTER_KEY", () -> Base64.getEncoder().encodeToString(key));
        props.add("FLOWMIND_MODEL_URLS", () -> "https://mock.invalid");
    }

    @Autowired ModelLifecycle lifecycle;

    @Test void lifecycleForBothKinds() {
        long user = IdWorker.getId();
        db.update("insert into sys_user(id,username,password_hash,role) values(?,?,?,'ADMIN')",user,"test"+user,"disabled");
        when(gateway.chat(any(),any())).thenReturn("OK");
        when(gateway.embed(any(),any())).thenReturn(new float[1024]);
        for (var kind : ModelRegistry.Kind.values()) {
            long a = add(user,kind,"a");
            long b = add(user,kind,"b");
            assertNotNull(registry.resolve(kind,a));
            registry.change(a,DEFAULT,0,null,null,null);
            assertEquals("a",registry.resolve(kind,null).model());
            var future = OffsetDateTime.now().plusHours(1);
            assertThrows(Failure.class,()->registry.change(a,SCHEDULE,0,future,"test",null));
            assertThrows(Failure.class,()->registry.change(a,SCHEDULE,0,future.minusDays(1),"test",b));
            assertEquals("a",registry.resolve(kind,null).model());
            registry.change(a,SCHEDULE,0,future,"test",b);
            assertEquals("b",registry.resolve(kind,null).model());
            assertTrue(registry.list(false).stream().noneMatch(row->row.get("id").equals(""+a)));
            assertNotNull(registry.resolve(kind,a));
            assertThrows(Failure.class,()->registry.change(a,CANCEL,0,null,null,null));
            registry.change(a,CANCEL,1,null,null,null);
            assertEquals("b",registry.resolve(kind,null).model());
            registry.change(a,SCHEDULE,2,future,"test",null);
            db.update("update model_config set disable_at=now() where id=?",a);
            assertThrows(Failure.class,()->registry.resolve(kind,a));
            assertThrows(Failure.class,()->registry.change(a,CANCEL,3,null,null,null));
            lifecycle.reconcile();
            assertFalse(db.queryForObject("select enabled from model_config where id=?",Boolean.class,a));
            registry.change(a,ENABLE,3,null,null,null);
            lifecycle.reconcile();
            assertNotNull(registry.resolve(kind,a));
            assertEquals("b",registry.resolve(kind,null).model());
            registry.change(b,DISABLE,0,null,"test",a);
            assertEquals("a",registry.resolve(kind,null).model());
            assertThrows(Failure.class,()->registry.resolve(kind,b));
        }
    }

    private long add(long user, ModelRegistry.Kind kind, String name) {
        return Long.parseLong(registry.activate(new ModelRegistry.Config(name+kind+user,kind,name,
                "https://mock.invalid",UUID.randomUUID().toString(),1000),user));
    }

    @Test void dependenciesExcludeHistoryAndCountEachAppOnce() {
        long user = IdWorker.getId();
        db.update("insert into sys_user(id,username,password_hash,role) values(?,?,?,'ADMIN')",user,"test"+user,"disabled");
        when(gateway.chat(any(),any())).thenReturn("OK");
        long id = add(user,ModelRegistry.Kind.CHAT,"a");
        String canvas = """
                {"nodes":[{"type":"llm","config":{"modelId":"%d"}}]}
                """.formatted(id);
        db.update("insert into app(id,owner_id,name) values(?,?,'test')",user,user);
        db.update("insert into app_canvas(id,app_id,canvas_json) values(?,?,?::jsonb)",user,user,canvas);
        for (int version=1; version<=2; version++) {
            db.update("""
                    insert into app_release(id,app_id,release_version,source_canvas_version,canvas_json,published_by)
                    values(?,?,?,1,?::jsonb,?)
                    """,IdWorker.getId(),user,version,canvas,user);
        }
        db.update("update app set active_release_version=2 where id=?",user);
        var model = lifecycle.inventory().stream().filter(m->m.get("id").equals(""+id)).findFirst().orElseThrow();
        assertEquals(1L,model.get("dependencyCount"));
        assertEquals(1L,model.get("liveApps"));
        assertEquals(2L,model.get("nodeCount"));
    }

    // Separate schema so concurrent commits cannot change any developer's defaults.
    @Test void upgradeAndSwitchConcurrently(@Autowired Flyway flyway) throws Exception {
        var source = flyway.getConfiguration().getDataSource();
        var isolated = new JdbcTemplate(source);
        var manager = new DataSourceTransactionManager(source);
        var tx = new TransactionTemplate(manager);
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("manager",manager);
        var service = new ModelRegistry(isolated,gateway,null,
                beans.getBeanProvider(org.springframework.transaction.PlatformTransactionManager.class),List.of());
        String schema = "m2_" + UUID.randomUUID().toString().replace("-","");
        isolated.execute("create schema "+schema);
        try {
            tx.executeWithoutResult(status -> {
                isolated.execute("set local search_path to "+schema);
                new ResourceDatabasePopulator(new ClassPathResource("db/migration/V1__init_system.sql")).execute(source);
                isolated.update("insert into sys_user(id,username,password_hash,role) values(1,'test','disabled','ADMIN')");
                isolated.update("""
                        insert into model_config(id,name,model_type,model_name,base_url,api_key_ciphertext,key_version,
                        timeout_ms,enabled,is_default,created_by)
                        select i,i::text,'CHAT','model','https://mock.invalid','unused','v1',1000,i<>3,false,1
                        from generate_series(1,3) i
                        """);
                new ResourceDatabasePopulator(new ClassPathResource("db/migration/V5__model_lifecycle.sql")).execute(source);
                assertEquals(1L,isolated.queryForObject("select id from model_config where is_default",Long.class));
                assertFalse(isolated.queryForObject("select enabled from model_config where id=3",Boolean.class));
            });
            try (var pool = Executors.newFixedThreadPool(2)) {
                var start = new CountDownLatch(1);
                var tasks = new ArrayList<Future<?>>();
                for (long id : List.of(1L,2L)) {
                    tasks.add(pool.submit(()->{
                        start.await();
                        tx.executeWithoutResult(status -> {
                            isolated.execute("set local search_path to "+schema);
                            service.change(id,DEFAULT,0,null,null,null);
                        });
                        return null;
                    }));
                }
                start.countDown();
                for (var task : tasks) task.get(10,TimeUnit.SECONDS);
            }
            assertEquals(1,isolated.queryForObject("select count(*) from "+schema+".model_config where is_default",Integer.class));
        } finally {
            isolated.execute("drop schema "+schema+" cascade");
        }
    }

    @Test void switchAndMask() {
        long user = IdWorker.getId();
        String secret = UUID.randomUUID().toString();
        db.update("insert into sys_user(id,username,password_hash,role) values(?,?,?,'ADMIN')",user,"test"+user,"disabled");
        var chat = ModelRegistry.Kind.CHAT;
        var vector = ModelRegistry.Kind.EMBEDDING;
        var first = new ModelRegistry.Config("a"+user,chat,"chat","https://mock.invalid",secret,1000);
        var second = new ModelRegistry.Config("b"+user,vector,"vector","https://mock.invalid",secret,1000);
        when(gateway.chat(any(),any())).thenReturn("OK");
        when(gateway.embed(any(),any())).thenReturn(new float[1024]).thenThrow(new Failure(42201,"invalid"));
        registry.activate(first,user);
        String id = registry.activate(second,user);
        assertThrows(Failure.class,()->registry.activate(second,user));
        assertEquals(secret,registry.resolve(vector,null).key());
        assertEquals(secret,registry.resolve(chat,null).key());
        assertFalse(registry.list(true).toString().contains(secret));
        assertFalse(registry.list(false).toString().contains("maskedKey"));
        assertNotEquals(secret,db.queryForObject("select api_key_ciphertext from model_config where id=?",String.class,Long.parseLong(id)));
        db.update("update model_config set enabled=false,is_default=false where model_type='EMBEDDING' and id<>?",Long.parseLong(id));
        registry.disable(Long.parseLong(id));
        assertThrows(Failure.class,()->registry.resolve(vector,null));
    }
}
