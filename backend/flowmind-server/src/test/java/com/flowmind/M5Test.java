package com.flowmind;

import com.fasterxml.jackson.databind.node.*;
import com.flowmind.common.Result.Failure;
import com.flowmind.engine.GraphCompiler;
import com.flowmind.knowledge.*;
import com.flowmind.node.Builtins;
import java.nio.file.*;
import java.util.List;
import java.util.zip.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class M5Test {
    @Test void unicodeOverlapAndFormats(@TempDir Path root) throws Exception {
        var text="😀".repeat(400)+"交".repeat(100)+"末";
        assertEquals(List.of(text.substring(0,900),text.substring(800)),Documents.split(text));
        assertEquals(1,Documents.split("字".repeat(500)).size());
        var path=root.resolve("text");
        Files.writeString(path,text);
        assertEquals(text,Documents.read(path,"txt"));
        Files.writeString(path,"  ");
        assertThrows(java.io.IOException.class,()->Documents.read(path,"md"));
        try(var zip=new ZipOutputStream(Files.newOutputStream(path))) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write("<document><p><t>申请表</t></p></document>".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        assertEquals("申请表",Documents.read(path,"docx"));
        try(var pdf=new org.apache.pdfbox.pdmodel.PDDocument()) {
            var page=new org.apache.pdfbox.pdmodel.PDPage();
            pdf.addPage(page);
            try(var stream=new org.apache.pdfbox.pdmodel.PDPageContentStream(pdf,page)) {
                stream.beginText();
                stream.setFont(new org.apache.pdfbox.pdmodel.font.PDType1Font(
                        org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA),12);
                stream.showText("FlowMind");
                stream.endText();
            }
            pdf.save(root.resolve("sample").toFile());
        }
        assertEquals("FlowMind",Documents.read(root.resolve("sample"),"pdf"));
    }

    @Test void retrievalTemplate() throws Exception {
        var canvas=GraphTest.draft();
        var n=((ObjectNode)canvas.at("/nodes/1")).deepCopy().put("id","r").put("type","knowledgeRetrieval");
        var config=n.putObject("config").put("kbId","2").put("query","{{s.q}}");
        ((ArrayNode)canvas.get("nodes")).add(n);
        ((ObjectNode)canvas.at("/edges/0")).put("target","r");
        ((ArrayNode)canvas.get("edges")).add(((ObjectNode)canvas.at("/edges/0")).deepCopy()
                .put("id","c").put("source","r").put("target","m"));
        ((ObjectNode)canvas.at("/nodes/1/config")).put("prompt","{{r.chunks}}");
        var compiler=new GraphCompiler();
        var plan=compiler.compile(canvas);
        var kb=mock(Knowledge.class);
        when(kb.search(7,2,"问题",5)).thenReturn(List.of(new Knowledge.Hit("正文",1,new Knowledge.Source("3","手册"))));
        var context=GraphTest.JSON.createObjectNode();
        context.putObject("s").put("q","问题");
        var step=plan.get(1);
        ((ObjectNode)step.config()).put("ownerId",7);
        var args=context.objectNode().put("query",step.templates().get("query").render(context));
        var result=new Builtins.Retrieval(kb,GraphTest.JSON).execute(step,args,s->{});
        context.set("r",result.values());
        assertEquals(1,context.at("/r/count").asInt());
        assertEquals("来源：手册\n正文\n",plan.get(2).templates().get("prompt").render(context));
        var models=mock(com.flowmind.ai.ModelRegistry.class);
        var gateway=mock(com.flowmind.ai.ModelGateway.class);
        var engine=new com.flowmind.engine.Workflow(List.of(new Builtins.Start(),new Builtins.End(),
                new Builtins.Retrieval(kb,GraphTest.JSON),new Builtins.Llm(models,gateway)));
        var listener=mock(com.flowmind.engine.Workflow.Listener.class);
        var input=context.objectNode().put("q","问题");
        when(kb.search(7,2,"问题",5)).thenThrow(new Failure(40904,"锁定")).thenThrow(new Failure(40905,"迁移中"))
                .thenReturn(List.of(new Knowledge.Hit("正文",1,new Knowledge.Source("3","手册"))));
        for(String code:List.of("KNOWLEDGE_BASE_LOCKED","KNOWLEDGE_BASE_MIGRATING")) {
            assertEquals(code,assertThrows(com.flowmind.engine.Workflow.Problem.class,()->engine.run(plan,input,listener)).code);
            verifyNoInteractions(models,gateway);
        }
        var endpoint=new com.flowmind.ai.ModelGateway.Endpoint("https://mock.invalid","chat","",5000);
        when(models.resolve(com.flowmind.ai.ModelRegistry.Kind.CHAT,1L)).thenReturn(endpoint);
        when(gateway.stream(eq(endpoint),eq("来源：手册\n正文\n"),isNull(),isNull(),isNull(),any()))
                .thenReturn(new com.flowmind.ai.ModelGateway.Completion("已恢复",5));
        assertEquals("已恢复",engine.run(plan,input,listener));
        config.put("topK",0);
        assertThrows(Failure.class,()->compiler.compile(canvas));
    }
}
