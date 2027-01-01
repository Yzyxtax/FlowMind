package com.flowmind.server;

import com.flowmind.ai.*;
import com.flowmind.common.Result.Failure;
import com.flowmind.knowledge.*;
import com.flowmind.system.Accounts;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class M5IT {
    @Test void documentLifecycle(@TempDir Path root) throws Exception {
        String url=System.getenv("SPRING_DATASOURCE_URL");
        assertTrue(url!=null && url.matches("jdbc:postgresql://127[.]0[.]0[.]1:5432/flowmind_test_[0-9a-f]{32}"),
                "请通过 scripts/check-integration.ps1 使用隔离测试库");
        try(var ds=new SingleConnectionDataSource(url,
                "postgres",System.getenv("DB_ADMIN_PASSWORD"),true)) {
            var db=new JdbcTemplate(ds);
            String schema="m5_"+java.util.UUID.randomUUID().toString().replace("-","");
            db.execute("create schema "+schema);
            try {
                db.execute("set search_path to "+schema+",public");
                var resolver=new org.springframework.core.io.support.PathMatchingResourcePatternResolver();
                var migrations=resolver.getResources("classpath:db/migration/V*.sql");
                java.util.Arrays.sort(migrations,java.util.Comparator.comparingInt(resource -> {
                    String file=resource.getFilename();
                    return Integer.parseInt(file.substring(1,file.indexOf("__")));
                }));
                for(var migration:migrations) db.execute(migration.getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
                db.execute("create table flyway_schema_history(id integer)");
                db.execute(new org.springframework.core.io.ClassPathResource("db/migration/afterMigrate.sql")
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
                db.execute("grant usage on schema "+schema+" to flowmind");
                db.execute("set role flowmind");
                db.update("insert into sys_user(id,username,password_hash,role) values(7,'owner','mock','DEVELOPER')");
                exercise(db,new TransactionTemplate(new DataSourceTransactionManager(ds)),root);
            } finally {
                db.execute("reset role");
                db.execute("drop schema "+schema+" cascade");
            }
        }
    }

    private void exercise(JdbcTemplate db,TransactionTemplate tx,Path root) throws Exception {
            db.update("""
                    insert into model_config(id,name,model_type,model_name,base_url,api_key_ciphertext,key_version,
                    timeout_ms,dimension,created_by,is_default) values(1,'mock','EMBEDDING','mock','mock','mock','v1',5000,1024,7,true)
                    """);
            var accounts=mock(Accounts.class);
            when(accounts.current()).thenReturn(7L);
            var models=mock(ModelRegistry.class);
            var gateway=mock(ModelGateway.class);
            var endpoint=new ModelGateway.Endpoint("https://mock.invalid","mock","",1000);
            when(models.resolve(ModelRegistry.Kind.EMBEDDING,1L)).thenReturn(endpoint);
            var knowledge=new Knowledge(db,models,gateway);
            var api=new KnowledgeController(accounts,knowledge,db,root);
            var worker=new Indexer(db,tx,models,gateway,root);
            var created=(KnowledgeController.BaseId)api.create(new KnowledgeController.BaseInput("测试",null,null)).data();
            long kb=Long.parseLong(created.kbId());
            assertThrows(Failure.class,()->knowledge.search(8,kb,"test",5));
            assertThrows(Failure.class,()->api.upload(kb,new MockMultipartFile("file","a.exe","",new byte[]{1})));
            var large=mock(org.springframework.web.multipart.MultipartFile.class);
            when(large.getSize()).thenReturn(52428801L);
            assertEquals(41301,assertThrows(Failure.class,()->api.upload(kb,large)).code);
            var file=new MockMultipartFile("file","../手册.md","",("甲".repeat(400)+"乙".repeat(501)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            long id=Long.parseLong(((KnowledgeController.DocId)api.upload(kb,file).data()).docId());
            float[] x=new float[1024],y=new float[1024];
            x[0]=1;
            y[1]=1;
            when(gateway.embed(eq(endpoint),anyString())).thenReturn(y).thenThrow(new Failure(50201,"模拟中断"));
            worker.poll();
            assertEquals("FAILED",db.queryForObject("select status from knowledge_document",String.class));
            doReturn(x).when(gateway).embed(eq(endpoint),anyString());
            assertTrue(knowledge.search(7,kb,"问题",5).isEmpty());
            api.retry(kb,id);
            assertThrows(Failure.class,()->api.retry(kb,id));
            doAnswer(call->{
                worker.recover();
                api.retry(kb,id);
                return x;
            }).when(gateway).embed(eq(endpoint),anyString());
            worker.poll();
            assertEquals("UPLOADED",db.queryForObject("select status from knowledge_document",String.class));
            doAnswer(call->call.getArgument(1,String.class).startsWith("甲")?y:x).when(gateway).embed(eq(endpoint),anyString());
            worker.poll();
            assertEquals(3,db.queryForObject("select attempt from knowledge_document",Integer.class));
            var hits=knowledge.search(7,kb,"问题",5);
            assertEquals(3,hits.size());
            assertEquals("手册.md",hits.getFirst().metadata().filename());
            assertEquals(1,hits.getFirst().score(),0.00001);
            assertEquals(0,hits.getLast().score(),0.00001);
            assertEquals(1,knowledge.search(7,kb,"问题",1).size());
            api.remove(kb,id);
            assertTrue(knowledge.search(7,kb,"问题",5).isEmpty());
            api.upload(kb,file);
            doAnswer(call->{api.delete(kb);return x;}).when(gateway).embed(eq(endpoint),anyString());
            worker.poll();
            assertEquals(0,db.queryForObject("select count(*) from knowledge_chunk",Integer.class));
            worker.poll();
            try(var files=Files.list(root)){assertEquals(0,files.count());}
            reset(gateway);
            db.update("""
                    insert into model_config(id,name,model_type,model_name,base_url,api_key_ciphertext,key_version,
                    timeout_ms,dimension,created_by) values
                    (2,'B','EMBEDDING','mock','mock','mock','v1',5000,1024,7),
                    (3,'Chat','CHAT','mock','mock','mock','v1',5000,null,7)
                    """);
            long a=Long.parseLong(((KnowledgeController.BaseId)api.create(new KnowledgeController.BaseInput("甲",null,"1")).data()).kbId());
            db.update("update model_config set is_default=false where id=1");
            db.update("update model_config set is_default=true where id=2");
            long b=Long.parseLong(((KnowledgeController.BaseId)api.create(new KnowledgeController.BaseInput("乙",null,null)).data()).kbId());
            assertEquals(1,knowledge.binding(7,a));
            assertEquals(2,knowledge.binding(7,b));
            var target=new ModelGateway.Endpoint("https://mock.invalid","B","",1000);
            when(models.resolve(ModelRegistry.Kind.EMBEDDING,2L)).thenReturn(target);
            when(gateway.embed(eq(endpoint),anyString())).thenReturn(x);
            when(gateway.embed(eq(target),anyString())).thenReturn(y);
            api.upload(a,file);
            api.upload(b,file);
            worker.poll();
            worker.poll();
            db.update("update model_config set disable_at=now()+interval '1 day',plan_version=1 where id=1");
            assertEquals(3,knowledge.search(7,a,"q",5).size());
            assertThrows(Failure.class,()->api.create(new KnowledgeController.BaseInput("坏",null,"1")));
            db.update("update model_config set disable_at=null,plan_version=2 where id=1");
            db.update("update model_config set disable_at=now(),plan_version=3 where id=1");
            for(int i=0;i<2;i++) db.update("update model_config set enabled=false where enabled and disable_at<=now()");
            assertEquals(4,db.queryForObject("select count(*) from user_notice",Integer.class));
            assertEquals(40904,assertThrows(Failure.class,()->knowledge.search(7,a,"q",5)).code);
            assertEquals(3,knowledge.search(7,b,"q",5).size());
            assertThrows(Failure.class,()->api.upload(a,file));
            var migration=new MigrationWorker(knowledge,tx);
            var request=new KnowledgeController.MigrationInput("2",true,null);
            when(accounts.current()).thenReturn(8L);
            assertThrows(Failure.class,()->api.migrate(a,request));
            assertTrue(((java.util.List<?>)api.notices().data()).isEmpty());
            when(accounts.current()).thenReturn(7L);
            assertThrows(Failure.class,()->api.migrate(a,new KnowledgeController.MigrationInput("2",false,null)));
            when(models.resolve(ModelRegistry.Kind.EMBEDDING,1L)).thenThrow(new AssertionError("不应再访问旧供应商"));
            java.util.function.Supplier<KnowledgeController.Preview> preview=()->
                    (KnowledgeController.Preview)api.preview(a,new KnowledgeController.PreviewInput("2")).data();
            java.util.function.Supplier<KnowledgeController.MigrationInput> confirmed=()->
                    new KnowledgeController.MigrationInput("2",true,preview.get().previewId());
            int before=mockingDetails(gateway).getInvocations().size();
            assertThrows(Failure.class,()->api.migrate(a,request));
            assertEquals("费用未知",preview.get().fee());
            db.update("update model_config set unit_price=0,currency='CNY',token_unit=1000 where id=2");
            var free=preview.get();
            assertEquals("CNY 0",free.fee());
            db.update("update model_config set unit_price=1 where id=2");
            assertThrows(Failure.class,()->api.migrate(a,new KnowledgeController.MigrationInput("2",true,free.previewId())));
            var paid=preview.get();
            assertEquals(0,new java.math.BigDecimal(paid.fee().substring(4)).compareTo(java.math.BigDecimal.valueOf(paid.tokens(),3)));
            assertNull(paid.seconds());
            db.update("update knowledge_chunk set content=content||'x' where kb_id=?",a);
            assertThrows(Failure.class,()->api.migrate(a,new KnowledgeController.MigrationInput("2",true,paid.previewId())));
            db.update("update knowledge_chunk set content=left(content,-1) where kb_id=?",a);
            var expired=confirmed.get();
            db.update("update migration_preview set expires_at=now() where kb_id=?",a);
            assertThrows(Failure.class,()->api.migrate(a,expired));
            assertEquals(before,mockingDetails(gateway).getInvocations().size());
            api.migrate(a,confirmed.get());
            assertEquals(40905,assertThrows(Failure.class,()->knowledge.search(7,a,"q",5)).code);
            assertEquals(40905,assertThrows(Failure.class,()->api.upload(a,file)).code);
            assertThrows(Failure.class,()->api.delete(a));
            assertThrows(Failure.class,()->api.migrate(a,request));
            db.update("update knowledge_chunk set pending_embedding=embedding where kb_id=?",a);
            assertTrue(((java.util.List<?>)api.list().data()).stream().anyMatch(o->((KnowledgeController.BaseView)o).progress()==100));
            migration.recover();
            assertEquals(0,db.queryForObject("select count(*) from knowledge_chunk where pending_embedding is not null",Integer.class));
            api.migrate(a,confirmed.get());
            doThrow(new Failure(50201,"模拟故障")).when(gateway).embed(eq(target),anyString());
            migration.poll();
            assertEquals(1,knowledge.binding(7,a));
            api.migrate(a,confirmed.get());
            doAnswer(call->{
                db.update("update model_config set is_default=false,enabled=false where id=2");
                return y;
            }).when(gateway).embed(eq(target),anyString());
            migration.poll();
            assertEquals(1,knowledge.binding(7,a));
            db.update("update model_config set enabled=true,is_default=true where id=2");
            api.migrate(a,confirmed.get());
            var once=new java.util.concurrent.atomic.AtomicBoolean();
            doAnswer(call->{
                if(once.compareAndSet(false,true)){
                    migration.recover();
                    api.migrate(a,confirmed.get());
                }
                return y;
            }).when(gateway).embed(eq(target),anyString());
            migration.poll();
            assertEquals(1,knowledge.binding(7,a));
            assertEquals(0,db.queryForObject("select count(*) from knowledge_chunk where pending_embedding is not null",Integer.class));
            migration.poll();
            migration.poll();
            assertEquals(2,knowledge.binding(7,a));
            assertEquals(1,knowledge.search(7,a,"q",5).getFirst().score(),0.00001);
            assertEquals(5,db.queryForObject("select count(*) from user_notice where event_key like 'migration/%'",Integer.class));
            db.update("insert into app(id,owner_id,name) values(9,7,'问答')");
            db.update("""
                    insert into app_canvas(id,app_id,canvas_json) values(9,9,
                    '{"nodes":[{"id":"m","type":"llm","config":{"modelId":"3"}}]}')
                    """);
            db.update("insert into app_release(id,app_id,release_version,source_canvas_version,canvas_json,published_by) select 9,9,1,0,canvas_json,7 from app_canvas");
            db.update("update app set active_release_version=1 where id=9");
            db.update("update model_config set enabled=false,plan_version=1 where id=3");
            assertEquals(1,db.queryForObject("select count(*) from user_notice where body like '%草稿%' and body like '%线上%'",Integer.class));
            api.read("3/1/已停用/app/9");
            // Measure the full search with a local mock provider, including binding checks.
            db.update("""
                    insert into knowledge_chunk(id,kb_id,document_id,chunk_index,content,embedding)
                    select -i,?,d.id,i+10,'test-'||i,
                        array(select (random()+i*0)::real from generate_series(1,1024))::vector
                    from knowledge_document d cross join generate_series(1,9997) i where d.kb_id=?
                    """,b,b);
            assertEquals(10000,db.queryForObject("select count(*) from knowledge_chunk where kb_id=?",Integer.class,b));
            var durations=new long[100];
            for(int i=-10;i<100;i++) {
                long start=System.nanoTime();
                var rows=knowledge.search(7,b,"q",5);
                long duration=System.nanoTime()-start;
                assertEquals(5,rows.size());
                if(i>=0) durations[i]=duration;
            }
            java.util.Arrays.sort(durations);
            System.out.println("M5 pgvector 10000 x 1024, warmup 10, samples 100, P95 ms = "+durations[94]/1e6);
            assertTrue(durations[94]<=500_000_000L);
            assertEquals(1,db.queryForObject("select count(read_at) from user_notice",Integer.class));
            db.update("insert into sys_user(id,username,password_hash,role) values(987,'other987','mock','DEVELOPER')");
            db.update("insert into user_notice(recipient_id,event_key,body) values(987,'other','other')");
            var firstRead=db.queryForObject("select read_at from user_notice where read_at is not null",java.sql.Timestamp.class);
            api.readAll();
            api.readAll();
            assertEquals(0,db.queryForObject("select count(*) from user_notice where recipient_id=7 and read_at is null",Integer.class));
            assertEquals(1,db.queryForObject("select count(*) from user_notice where recipient_id=987 and read_at is null",Integer.class));
            assertEquals(firstRead,db.queryForObject("select read_at from user_notice where event_key='3/1/已停用/app/9'",java.sql.Timestamp.class));
    }
}
