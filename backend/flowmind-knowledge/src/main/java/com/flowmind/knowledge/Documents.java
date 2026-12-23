package com.flowmind.knowledge;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;
import javax.xml.stream.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import com.flowmind.common.Result.Failure;

public final class Documents {
    private Documents() {}
    public static final int LIMIT=52428800;

    public static String read(Path path,String type) throws Exception {
        String text=switch(type) {
            case "txt","md" -> Files.readString(path);
            case "pdf" -> {
                try(var doc=Loader.loadPDF(path.toFile())) {
                    yield new PDFTextStripper().getText(doc);
                }
            }
            case "docx" -> word(path);
            default -> throw new Failure(40001,"仅支持 PDF、DOCX、TXT 和 MD");
        };
        if(text.indexOf(0)>=0 || text.isBlank()) throw new IOException("无有效文本");
        return text.strip();
    }

    private static String word(Path path) throws Exception {
        var factory=XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD,false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES,false);
        try(var zip=new ZipFile(path.toFile())) {
            var entry=zip.getEntry("word/document.xml");
            if(entry==null || entry.getSize()>LIMIT) throw new IOException();
            try(var in=zip.getInputStream(entry)) {
                var xml=factory.createXMLStreamReader(in);
                var out=new StringBuilder();
                while(xml.hasNext()) {
                    int event=xml.next();
                    if(event==XMLStreamConstants.START_ELEMENT && xml.getLocalName().equals("t"))
                        out.append(xml.getElementText());
                    if(event==XMLStreamConstants.END_ELEMENT && xml.getLocalName().equals("p"))
                        out.append('\n');
                }
                xml.close();
                return out.toString();
            }
        }
    }

    public static List<String> split(String text) {
        var result=new ArrayList<String>();
        for(int start=0;start<text.length();) {
            int end=start;
            for(int i=0;i<500 && end<text.length();i++) end+=Character.charCount(text.codePointAt(end));
            var part=text.substring(start,end);
            if(!part.isBlank()) result.add(part);
            if(end==text.length()) break;
            start=text.offsetByCodePoints(end,-100);
        }
        return result;
    }
}
