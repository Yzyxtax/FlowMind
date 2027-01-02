package com.flowmind.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import com.flowmind.common.Result.Failure;
import java.util.*;
import java.util.regex.Pattern;

public final class GraphCompiler {
    public record Edge(String id,String port,String target) {}
    public record Step(String id,String type,JsonNode config,List<Edge> edges,int incoming,
                       Map<String,Template> templates) {}
    private static final String ID="[A-Za-z_][A-Za-z0-9_]*";
    private static final Pattern REF=Pattern.compile("\\{\\{("+ID+"\\."+ID+"(?:\\."+ID+"|\\[[0-9]{1,9}\\])*)}}");
    private static final Map<String,String> TYPES=Map.of("string","STRING","number","NUMBER",
            "object","OBJECT","boolean","BOOLEAN","array","ARRAY");
    private final Map<String,Set<String>> ports;

    public GraphCompiler() {
        this(Map.ofEntries(Map.entry("start",Set.of("output")),Map.entry("knowledgeRetrieval",Set.of("output")),Map.entry("llm",Set.of("output")),Map.entry("end",Set.of()),
                Map.entry("templateTransform",Set.of("output")),Map.entry("jsonParse",Set.of("output")),Map.entry("parameterExtractor",Set.of("output")),
                Map.entry("ifElse",Set.of("true","false")),Map.entry("httpRequest",Set.of("output")),Map.entry("variableAggregator",Set.of("output")),
                Map.entry("questionClassifier",Set.of())));
    }

    public GraphCompiler(Map<String,Set<String>> ports) {
        this.ports=Map.copyOf(ports);
    }

    private static void check(boolean ok,String field) {
        if (!ok) throw new Failure(40001,"画布或输入无效，请检查 "+field);
    }

    private static String required(JsonNode node,String field) {
        String value=node.path(field).textValue();
        check(value!=null && !value.isBlank(),field);
        return value;
    }

    private static boolean point(JsonNode p) {
        return p.path("x").isNumber() && p.path("y").isNumber();
    }

    private static Set<String> classifierPorts(JsonNode config,String id,boolean complete) {
        var categories=config.path("categories");
        String field=id+".config.categories";
        check(categories.isArray() && categories.size()<=8 && (!complete || !categories.isEmpty()),field);
        check(!config.has("modelId") || config.get("modelId").isTextual(),id+".modelId");
        check(!config.has("question") || config.get("question").isTextual(),id+".question");
        var result=new HashSet<String>();
        result.add("other");
        var names=new HashSet<String>();
        int i=0;
        for(var category:categories) {
            String row=field+"["+(i++)+"]";
            String key=category.path("id").textValue();
            check(key!=null && key.matches("c_[A-Za-z0-9_]{1,32}") && result.add(key),row+".id");
            String name=category.path("name").textValue(), description=category.path("description").textValue();
            check(name!=null && description!=null,row);
            if(complete) {
                name=name.strip();
                check(!name.isEmpty() && name.length()<=32 && !name.equals("其他") && names.add(name),row+".name");
                check(!description.isBlank() && description.length()<=256,row+".description");
            }
        }
        return result;
    }

    public static void validateClassifierDraft(JsonNode canvas) {
        var allowed=new HashMap<String,Set<String>>();
        for(var n:canvas.path("nodes")) if("questionClassifier".equals(n.path("type").textValue())) {
            String id=required(n,"id");
            check(allowed.put(id,classifierPorts(n.path("config"),id,false))==null,id);
        }
        for(var edge:canvas.path("edges")) {
            var ids=allowed.get(edge.path("source").asText());
            if(ids!=null) check(ids.remove(edge.path("sourcePort").textValue()),"edge "+edge.path("id").asText());
        }
    }

    public List<Step> compile(JsonNode canvas) {
        var view=canvas.path("viewport");
        check("1.0".equals(canvas.path("schemaVersion").textValue()) && point(view)
                && view.path("zoom").isNumber() && view.path("zoom").doubleValue()>0
                && canvas.path("nodes").isArray() && canvas.path("edges").isArray(),"schemaVersion / viewport / nodes / edges");
        var nodes=new LinkedHashMap<String,JsonNode>();
        var outlets=new HashMap<String,Set<String>>();
        var outgoing=new HashMap<String,List<Edge>>();
        var parents=new HashMap<String,List<String>>();
        String start=null,end=null;
        for (var n:canvas.get("nodes")) {
            String id=required(n,"id"), type=required(n,"type");
            check(id.length()<=128 && id.matches(ID) && nodes.put(id,n)==null,"node.id");
            required(n,"name");
            check(ports.containsKey(type) && point(n.path("position")) && n.path("config").isObject(),id);
            outlets.put(id,type.equals("questionClassifier")?classifierPorts(n.get("config"),id,true):ports.get(type));
            outgoing.put(id,new ArrayList<>());
            parents.put(id,new ArrayList<>());
            if (type.equals("start")) { check(start==null,"start"); start=id; }
            if (type.equals("end")) { check(end==null,"end"); end=id; }
        }
        check(start!=null && end!=null,"start / end");
        var sources=new HashMap<String,String>();
        for (var edge:canvas.get("edges")) {
            String key=required(edge,"id"),src=required(edge,"source"),dst=required(edge,"target");
            String port=required(edge,"sourcePort");
            check(sources.put(key,src)==null && !src.equals(dst) && nodes.containsKey(src) && nodes.containsKey(dst)
                    && "input".equals(required(edge,"targetPort")) && !dst.equals(start)
                    && outlets.get(src).contains(port)
                    && outgoing.get(src).stream().noneMatch(e->e.port.equals(port)),"edge "+key);
            outgoing.get(src).add(new Edge(key,port,dst));
            parents.get(dst).add(src);
        }
        var remaining=new HashMap<String,Integer>();
        for (var id:nodes.keySet()) {
            String type=nodes.get(id).get("type").asText();
            int count=parents.get(id).size();
            check(outgoing.get(id).size()==outlets.get(id).size()
                    && (id.equals(start)?count==0:type.equals("variableAggregator")?count>=2:count==1),id+" 连线");
            remaining.put(id,count);
        }
        var queue=new ArrayDeque<String>();
        queue.add(start);
        var plan=new ArrayList<Step>();
        var available=new HashMap<String,Map<String,String>>();
        while (!queue.isEmpty()) {
            String id=queue.remove();
            var n=nodes.get(id);
            String type=n.get("type").asText();
            JsonNode config=n.get("config").deepCopy();
            var fields=new HashMap<String,String>();
            var templates=new HashMap<String,Template>();
            var upstream=parents.get(id);
            if (!upstream.isEmpty()) {
                fields.putAll(available.get(upstream.getFirst()));
                for (String parent:upstream) fields.keySet().retainAll(available.get(parent).keySet());
            }
            if (type.equals("start")) {
                check(config.path("variables").isArray(),id+".variables");
                for (var v:config.get("variables")) {
                    String name=required(v,"name"),kind=required(v,"type");
                    check(name.matches(ID) && TYPES.containsKey(kind) && v.path("required").isBoolean()
                            && fields.put(id+"."+name,kind)==null && (!v.has("defaultValue")
                            || matches(v.get("defaultValue"),kind)),id+".variables."+name);
                }
            }
            if (type.equals("knowledgeRetrieval")) {
                String kb=required(config,"kbId");
                check(kb.matches("[1-9][0-9]{0,18}") && (kb.length()<19 || kb.compareTo("9223372036854775807")<=0),id+".kbId");
                var k=config.path("topK");
                check(!config.has("topK") || k.isIntegralNumber() && k.canConvertToInt() && k.intValue()>0,id+".topK");
                templates.put("query",parse(required(config,"query"),fields,id+".query"));
                fields.put(id+".chunks","array");
                fields.put(id+".count","number");
            }
            if (type.equals("questionClassifier")) {
                templates.put("question",parse(required(config,"question"),fields,id+".config.question"));
                fields.put(id+".categoryId","string");
            }
            if (type.equals("llm") || type.equals("parameterExtractor") || type.equals("questionClassifier")) {
                String model=required(config,"modelId");
                check(model.matches("[1-9][0-9]{0,18}") && (model.length()<19 || model.compareTo("9223372036854775807")<=0),id+".modelId");
            }
            if (type.equals("llm")) {
                var temp=config.path("temperature");
                var limit=config.path("maxTokens");
                check(!config.has("temperature") || temp.isNumber() && temp.doubleValue()>=0 && temp.doubleValue()<=2,id+".temperature");
                check(!config.has("maxTokens") || limit.isIntegralNumber() && limit.canConvertToInt() && limit.intValue()>0,id+".maxTokens");
                for (String key:List.of("prompt","systemPrompt")) {
                    if (key.equals("prompt") || config.has(key))
                        templates.put(key,parse(required(config,key),fields,id+"."+key));
                }
                fields.put(id+".text","string");
                fields.put(id+".usage","object");
            }
            if (type.equals("ifElse")) {
                String op=required(config,"operator");
                check(Set.of("eq","ne","gt","gte","lt","lte").contains(op),id+".config.operator");
                String expected=Set.of("eq","ne").contains(op)?"any":"number";
                for (String key:List.of("left","right")) {
                    String field=id+".config."+key;
                    JsonNode value=config.path(key);
                    check(value.isNumber() || value.isTextual() || value.isBoolean(),field);
                    String kind=value.isNumber()?"number":value.isBoolean()?"boolean":"string";
                    if (value.isTextual()) {
                        Template t=parse(value.textValue(),fields,field,true);
                        templates.put(key,t);
                        kind=t.kind(fields);
                    }
                    check(!Set.of("object","array").contains(kind) &&
                            (expected.equals("any") || kind.equals("any") || expected.equals(kind)),field);
                    if (!kind.equals("any")) expected=kind;
                }
                fields.put(id+".conditionResult","boolean");
            }
            if (type.equals("variableAggregator")) {
                var candidates=config.path("candidates");
                String field=id+".config.candidates";
                check(candidates.isArray() && candidates.size()==upstream.size(),field);
                var kinds=new HashSet<String>();
                for (var candidate:candidates) {
                    String key=required(candidate,"edgeId"), source=sources.get(key);
                    check(source!=null && outgoing.get(source).stream().anyMatch(e->e.id.equals(key)&&e.target.equals(id))
                            && !templates.containsKey(key),field);
                    var scope=available.get(source);
                    var t=parse(required(candidate,"value"),scope,field+"["+key+"]",true);
                    check(t.reference(),field);
                    templates.put(key,t);
                    kinds.add(t.kind(scope));
                }
                fields.put(id+".merged",kinds.size()==1?kinds.iterator().next():"any");
            }
            if (type.equals("httpRequest")) {
                required(config,"method");
                required(config,"url");
                validateHttpDraft(config,id);
                for(String key:List.of("query","body")) if(config.has(key))
                    compileJson(config.get(key),"/"+key,fields,templates,id);
                fields.put(id+".status","number");
                fields.put(id+".body","any");
            }
            if (type.equals("jsonParse")) {
                String key=id+".config.input";
                check(config.path("input").isTextual(),key);
                var input=parse(config.get("input").textValue(),fields,key,true);
                String root=input.kind(fields);
                check(input.reference() && Set.of("string","object","array","any").contains(root),key);
                templates.put("input",input);
            }
            if (type.equals("parameterExtractor")) {
                templates.put("input",parse(required(config,"input"),fields,id+".config.input"));
            }
            if (type.equals("jsonParse") || type.equals("parameterExtractor")) {
                String root=templates.get("input").kind(fields);
                var mappings=config.path("fields");
                check(mappings.isArray() && mappings.size()>=1 && mappings.size()<=32,id+".config.fields");
                int row=0;
                for (var mapping:mappings) {
                    String at=id+".config.fields["+(row++)+"]";
                    String name=mapping.path("name").textValue(),kind=mapping.path("type").textValue();
                    check(name!=null && name.length()<=64 && name.matches(ID)
                            && !Set.of("usage","__proto__","constructor","prototype").contains(name)
                            && !fields.containsKey(id+"."+name),at+".name");
                    check(kind!=null && TYPES.containsKey(kind),at+".type");
                    check(mapping.path("required").isBoolean(),at+".required");
                    if (type.equals("parameterExtractor")) {
                        String description=mapping.path("description").textValue();
                        check(description!=null && !description.isBlank() && description.length()<=256,at+".description");
                    } else {
                        String path=mapping.path("path").textValue();
                        check(path!=null && JSON_PATH.matcher(path).matches(),at+".path");
                        check(!root.equals("array") || path.startsWith("["),at+".path");
                        check(!root.equals("object") || !path.startsWith("["),at+".path");
                    }
                    fields.put(id+"."+name,kind);
                }
            }
            if (type.equals("templateTransform")) {
                String field=id+".config.template";
                var template=config.path("template");
                check(template.isTextual() && !template.textValue().isBlank(),field);
                templates.put("template",parse(template.textValue(),fields,field,true));
                fields.put(id+".text","string");
            }
            if (type.equals("end")) templates.put("output",parse(required(config,"output"),fields,id+".config.output"));
            available.put(id,fields);
            plan.add(new Step(id,type,config,List.copyOf(outgoing.get(id)),upstream.size(),Map.copyOf(templates)));
            for (var e:outgoing.get(id)) if (remaining.merge(e.target,-1,Integer::sum)==0) queue.add(e.target);
        }
        check(plan.size()==nodes.size(),"环路或孤立节点");
        return List.copyOf(plan);
    }

    public static void validateHttpDraft(JsonNode config,String id) {
        String field=id+".config.";
        check(config.isObject(),id+".config");
        check(!config.has("method") || Set.of("GET","POST").contains(required(config,"method")),field+"method");
        check(!config.has("body") || config.path("method").asText().equals("POST"),field+"body");
        if(config.has("url") && !config.path("url").asText().isBlank()) try {
            var uri=java.net.URI.create(required(config,"url"));
            check("https".equals(uri.getScheme()) && uri.getHost()!=null && uri.getUserInfo()==null
                    && uri.getPort()!=0 && uri.getPort()<=65535 && !uri.getHost().contains("%")
                    && uri.getRawQuery()==null && uri.getFragment()==null && uri.normalize().equals(uri)
                    && !uri.getRawPath().contains("%"),field+"url");
        } catch(IllegalArgumentException e) { throw new Failure(40001,field+"url 无效"); }
        for(String key:List.of("query","body")) if(config.has(key)) checkKeys(config.get(key),field+key,0);
        for(String key:List.of("headers","query")) if(config.has(key)) {
            var map=config.get(key);
            check(map.isObject(),field+key);
            map.fields().forEachRemaining(entry->{
                String name=entry.getKey();
                var v=entry.getValue();
                if(key.equals("headers")) check(Set.of("Accept","Accept-Language","Content-Type").contains(name)
                        && v.isTextual() && v.asText().matches("[a-zA-Z0-9.,;=*/ +_-]{1,128}")
                        && (!name.equals("Content-Type") || v.asText().equals("application/json")),field+key);
                else check(name.matches("[a-zA-Z0-9_.-]{1,128}") && (v.isTextual()||v.isNumber()||v.isBoolean()),field+key);
            });
        }
    }

    private static void checkKeys(JsonNode value,String field,int depth) {
        check(depth<=64,field);
        value.fieldNames().forEachRemaining(k->check(!k.matches("(?i).*(password|secret|api[_-]?key|token|authorization|cookie).*"),
                field+" 不允许配置凭据字段"));
        value.forEach(child->checkKeys(child,field,depth+1));
    }

    private static void compileJson(JsonNode v,String path,Map<String,String> fields,Map<String,Template> templates,String id) {
        check(path.length()<2048 && path.chars().filter(ch->ch=='/').count()<=64,id+".config.body");
        if(v.isObject()) v.fields().forEachRemaining(e->{
            check(!e.getKey().contains("{{")&&!e.getKey().contains("}}"),id+".config.body");
            compileJson(e.getValue(),path+"/"+e.getKey().replace("~","~0").replace("/","~1"),fields,templates,id);
        });
        if(v.isArray()) for(int i=0;i<v.size();i++) compileJson(v.get(i),path+"/"+i,fields,templates,id);
        if(v.isTextual()) {
            var t=parse(v.asText(),fields,id+".config"+path,true);
            if(path.startsWith("/query/")) check(!Set.of("object","array").contains(t.kind(fields)),id+".config.query");
            templates.put(path,t);
        }
    }

    private static final String INDEX="\\[[0-9]{1,9}\\]";
    private static final Pattern JSON_PATH=Pattern.compile("(?:"+ID+"|"+INDEX+")(?:\\."+ID+"|"+INDEX+"){0,31}");

    public static boolean matches(JsonNode value,String type) {
        return value.getNodeType().name().equals(TYPES.get(type));
    }

    public static ObjectNode inputs(Step start,ObjectNode supplied) {
        var result=supplied.deepCopy();
        var names=new HashSet<String>();
        for (var v:start.config.get("variables")) {
            String name=v.get("name").asText();
            names.add(name);
            if (!result.has(name) && v.has("defaultValue")) result.set(name,v.get("defaultValue").deepCopy());
            check(result.has(name)?matches(result.get(name),v.get("type").asText()):!v.get("required").asBoolean(),"inputs."+name);
        }
        result.fieldNames().forEachRemaining(key->check(names.contains(key),"未声明的输入"));
        return result;
    }

    private record Part(String literal,List<String> path) {}
    public record Template(String field,List<Part> parts) {
        boolean reference() { return parts.size()==1 && !parts.getFirst().path.isEmpty(); }
        String kind(Map<String,String> fields) {
            if (!reference()) return "string";
            var path=parts.getFirst().path;
            return path.size()==2?fields.get(path.get(0)+"."+path.get(1)):"any";
        }
        private JsonNode lookup(ObjectNode context,Part part) {
            JsonNode value=context;
            for (var key:part.path) {
                boolean index=Character.isDigit(key.charAt(0));
                if (!(index?value.isArray():value.isObject()))
                    throw new Workflow.Problem("INVALID_REFERENCE","引用路径类型错误 "+field);
                value=index?value.path(Integer.parseInt(key)):value.path(key);
                if(value.isMissingNode()) break;
            }
            return value;
        }
        JsonNode resolve(ObjectNode context,boolean optional) {
            if (!reference()) return TextNode.valueOf(render(context));
            var v=lookup(context,parts.getFirst());
            if(!optional) check(!v.isMissingNode(),field);
            return v;
        }
        public String render(ObjectNode context) {
            return render(context,false);
        }
        String render(ObjectNode context,boolean transform) {
            var out=new StringBuilder();
            for (var part:parts) {
                if (part.path.isEmpty()) {
                    append(out,part.literal,transform);
                    continue;
                }
                JsonNode value=lookup(context,part);
                check(!value.isMissingNode(),field);
                if (part.path.size()==2 && part.path.get(1).equals("chunks") && value.isArray()
                        && (field.endsWith(".prompt") || field.endsWith(".systemPrompt"))) {
                    for(var hit:value) out.append("来源：").append(hit.at("/metadata/filename").asText())
                            .append("\n").append(hit.path("content").asText()).append("\n");
                    continue;
                }
                check(!value.isNull() && (transform || parts.size()!=1 || value.isTextual()),field);
                append(out,value.isTextual()?value.textValue():value.toString(),transform);
            }
            return out.toString();
        }
        private void append(StringBuilder out,String text,boolean transform) {
            // Bound expansion before appending repeated references in chained transforms.
            if (transform && text.length()>1_048_576-out.length())
                throw new Workflow.Problem("TEMPLATE_OUTPUT_LIMIT","模板输出超过长度上限 "+field);
            out.append(text);
        }
    }

    private static Template parse(String text,Map<String,String> fields,String field) {
        return parse(text,fields,field,false);
    }

    private static Template parse(String text,Map<String,String> fields,String field,boolean typed) {
        var matcher=REF.matcher(text);
        var parts=new ArrayList<Part>();
        int from=0;
        while (matcher.find()) {
            literal(text.substring(from,matcher.start()),parts,field);
            var path=List.of(matcher.group(1).replace("[",".").replace("]","").split("\\."));
            var kind=fields.get(path.get(0)+"."+path.get(1));
            check(kind!=null,field+" 引用");
            if (path.size()>2) check(kind.equals("any") || kind.equals(Character.isDigit(path.get(2).charAt(0))?"array":"object"),field);
            else if (!typed && matcher.start()==0 && matcher.end()==text.length()) check(kind.equals("any") || kind.equals("string") || kind.equals("array") && path.get(1).equals("chunks") && (field.endsWith(".prompt") || field.endsWith(".systemPrompt")),field);
            parts.add(new Part("",path));
            from=matcher.end();
        }
        literal(text.substring(from),parts,field);
        return new Template(field,List.copyOf(parts));
    }

    private static void literal(String s,List<Part> parts,String field) {
        check(!s.contains("{{") && !s.contains("}}"),field);
        if (!s.isEmpty()) parts.add(new Part(s,List.of()));
    }
}
