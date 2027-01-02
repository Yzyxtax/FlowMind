import type {Graph} from '@antv/x6'
export type Variable={name:string,type:string,required:boolean,defaultValue?:unknown}
export type Candidate={edgeId:string,value:string}
export type Category={id:string,name:string,description:string}
export type Item={
  id:string,type:keyof typeof labels,name:string,position:{x:number,y:number},
  config:{question?:string,categories?:Category[],input?:string,fields?:(Variable&{path?:string,description?:string})[],template?:string,kbId?:string,query?:string|Record<string,unknown>,topK?:number,variables?:Variable[],modelId?:string,prompt?:string,systemPrompt?:string,temperature?:number,maxTokens?:number,output?:string,
    left?:string|number|boolean,right?:string|number|boolean,operator?:string,candidates?:Candidate[],
    method?:string,url?:string,headers?:Record<string,string>,body?:unknown}
}
export type Canvas={schemaVersion:string,viewport:{x:number,y:number,zoom:number},nodes:Item[],
  edges:{id:string,source:string,target:string,sourcePort:string,targetPort:string}[]}
export const labels={questionClassifier:'问题分类器',start:'开始',knowledgeRetrieval:'知识检索',parameterExtractor:'参数提取器',jsonParse:'JSON 解析',templateTransform:'模板转换',llm:'大语言模型',ifElse:'条件分支',httpRequest:'HTTP 请求',variableAggregator:'变量聚合',end:'结束'}
const port=(position:string)=>({position,attrs:{circle:{r:6,magnet:false,stroke:'#5148d9',fill:'white',strokeWidth:2}}})
export function shape(item:Item){
  const items=[...(item.type==='start'?[]:['input']),...outlets(item.type,item.config)]
  const size=item.type==='questionClassifier'?{width:228,height:Math.max(110,items.length*30)}:{}
  return {...size,shape:'workflow-card',id:item.id,...item.position,data:item,
    ports:{groups:{input:port('left'),output:port('right')},items:items.map(id=>({id,group:id==='input'?'input':'output',attrs:{circle:{'data-flow-port':id,'data-source-id':item.id}}}))}}
}
export class CanvasAdapter {
  private graph:Graph
  constructor(graph:Graph){this.graph=graph}
  load(c:Canvas){
    if(c.schemaVersion!=='1.0'||c.nodes.some(n=>!Object.hasOwn(labels,n.type)||!n.config||!n.position))
      throw Error('画布格式或节点类型暂不支持')
    const g=this.graph
    g.resetCells([])
    c.nodes.forEach(n=>g.addNode(shape(n)))
    c.edges.forEach(e=>g.addEdge({id:e.id,source:{cell:e.source,port:e.sourcePort},target:{cell:e.target,port:e.targetPort}}))
    g.zoomTo(c.viewport.zoom)
    g.translate(c.viewport.x,c.viewport.y)
  }
  read():Canvas{
    const g=this.graph,{tx,ty}=g.translate()
    return {schemaVersion:'1.0',viewport:{x:tx,y:ty,zoom:g.zoom()},
      nodes:g.getNodes().map(n=>({...n.getData<Item>(),position:n.position()})),
      edges:g.getEdges().map(e=>({id:e.id,source:e.getSourceCellId(),target:e.getTargetCellId(),
        sourcePort:e.getSourcePortId()!,targetPort:e.getTargetPortId()!}))}
  }
}
export function upstream(c:Canvas,id:string,edgeId?:string,memo=new Map<string,Set<string>>()){
  function scope(target:string):Set<string>{
    const cached=memo.get(target)
    if(cached)return cached
    memo.set(target,new Set())
    const paths=c.edges.filter(e=>e.target===target&&(target!==id||!edgeId||e.id===edgeId)).map(e=>scope(e.source))
    const common=new Set([target,...[...(paths[0]??[])].filter(key=>paths.every(p=>p.has(key)))])
    memo.set(target,common)
    return common
  }
  const seen=scope(id)
  return c.nodes.filter(n=>seen.has(n.id)&&n.id!==id).flatMap(n=>
    outputNames(n).map(key=>'{{'+n.id+'.'+key+'}}'))
}
export function candidates(c:Canvas,node:Item,reset?:string){
  const edges=c.edges.filter(e=>e.target===node.id)
  const result=(node.config.candidates??[]).filter(v=>v.edgeId!==reset&&edges.some(e=>e.id===v.edgeId))
  for(const edge of edges)if(!result.some(v=>v.edgeId===edge.id))result.push({edgeId:edge.id,value:''})
  return result
}
export function validParams({temperature:t,maxTokens:m}:Item['config']){
  return (t===undefined||t>=0&&t<=2)&&(m===undefined||Number.isInteger(m)&&m>0&&m<=2147483647)
}
export const outputs={questionClassifier:['categoryId'],knowledgeRetrieval:['chunks','count'],templateTransform:['text'],llm:['text'],ifElse:['conditionResult'],httpRequest:['status','body'],variableAggregator:['merged'],end:[]}
export const fieldTypes=['string','number','boolean','object','array']
export const newMapping=(extract=false)=>({...(extract?{description:''}:{path:''}),name:'',type:'string',required:true})
export function categoryError(list:Category[],i:number){
  const {id,name,description}=list[i]
  if(!/^c_[A-Za-z0-9_]{1,32}$/.test(id)||list.some((c,j)=>j<i&&c.id===id))return '类别 ID 无效或重复'
  if(!name.trim()||name.trim().length>32||name.trim()==='其他'||list.some((c,j)=>j<i&&c.name.trim()===name.trim()))return '名称须唯一，1～32 字，不能为“其他”'
  if(!description.trim()||description.length>256)return '请填写 1～256 字的描述'
  return ''
}
export function mappingError(fields:NonNullable<Item['config']['fields']>,i:number,root?:string,extract=false){
  const f=fields[i]
  if(extract){
    if(typeof f?.description!=='string'||!f.description.trim()||f.description.length>256)return '请填写 1～256 字的提取描述'
  }else{
    if(typeof f?.path!=='string'||!/^(?:[A-Za-z_]\w*|\[\d{1,9}\])(?:\.[A-Za-z_]\w*|\[\d{1,9}\]){0,31}$/.test(f.path))
      return '请填写合法路径，最多 32 段'
    if(root==='array'&&!f.path.startsWith('[')||root==='object'&&f.path.startsWith('['))return '路径首段与输入类型不符'
  }
  if(typeof f.name!=='string'||!/^[A-Za-z_]\w{0,63}$/.test(f.name)||['usage','__proto__','constructor','prototype'].includes(f.name))
    return '输出名须为非保留标识符，最多 64 位'
  if(fields.some((other,j)=>j<i&&other?.name===f.name))return '输出名重复'
  if(!fieldTypes.includes(f.type)||typeof f.required!=='boolean')return '请检查字段类型和必填开关'
  return ''
}
export function outputNames(n:Item){
  if(n.type==='start')return n.config.variables?.map(v=>v.name)??[]
  if(n.type==='jsonParse'||n.type==='parameterExtractor')return Array.isArray(n.config.fields)?n.config.fields.map(f=>f?.name).filter(Boolean):[]
  return outputs[n.type]
}
export function referenceType(c:Canvas,value:unknown){
  if(typeof value!=='string')return typeof value
  const ref=value.match(/^\{\{(\w+)\.(\w+)}}$/)
  if(!ref)return value.includes('{{')?'any':'string'
  const n=c.nodes.find(n=>n.id===ref[1])
  if(n?.type==='start')return n.config.variables?.find(v=>v.name===ref[2])?.type??'any'
  if(n?.type==='jsonParse'||n?.type==='parameterExtractor')return Array.isArray(n.config.fields)?n.config.fields.find(v=>v?.name===ref[2])?.type??'any':'any'
  const kinds:Record<string,string>={categoryId:'string',text:'string',conditionResult:'boolean',count:'number',status:'number',chunks:'array'}
  return kinds[ref[2]]??'any'
}
export const groups:{title:string,types:Item['type'][]}[]=[
  {title:'输入与输出',types:['start','end']},
  {title:'智能处理',types:['llm','questionClassifier','parameterExtractor','knowledgeRetrieval']},
  {title:'数据处理',types:['templateTransform','jsonParse']},
  {title:'逻辑控制',types:['ifElse','variableAggregator']},
  {title:'外部服务',types:['httpRequest']}
]
export const icons={questionClassifier:'⑃',start:'▷',end:'✓',parameterExtractor:'ƒ',jsonParse:'{}',templateTransform:'T',llm:'✦',knowledgeRetrieval:'▤',httpRequest:'↗',ifElse:'⑂',variableAggregator:'⋈'}
export const outlets=(type:Item['type'],config:Item['config']={})=>
  type==='questionClassifier'?[...(config.categories??[]).map(c=>c.id),'other']:type==='end'?[]:type==='ifElse'?['true','false']:['output']

// Freeze the topology once per gesture. The original edge remains intact until a valid drop.
export function connectionCheck(c:Canvas,source:string,port:string,replace?:string){
  const edges=c.edges.filter(e=>e.id!==replace)
  const types=new Map(c.nodes.map(n=>[n.id,n.type]))
  const type=types.get(source)
  const parents=new Map<string,string[]>()
  for(const e of edges){
    const list=parents.get(e.target)??[]
    list.push(e.source)
    parents.set(e.target,list)
  }
  const blocked=new Set([source])
  for(const id of blocked)for(const parent of parents.get(id)??[])blocked.add(parent)
  const occupied=edges.some(e=>e.source===source&&e.sourcePort===port)
  return (target:string)=>{
    if(!type||!outlets(type,c.nodes.find(n=>n.id===source)?.config).includes(port))return '请从输出端口开始连线'
    if(!types.has(target))return '请拖到目标节点正文或输入端口'
    if(types.get(target)==='start')return '开始节点不能接收入边'
    if(blocked.has(target))return '连线会形成环路'
    if(occupied)return '该出口已有连线，选中原连线后可改接'
    if(parents.has(target)&&types.get(target)!=='variableAggregator')return '仅变量聚合节点允许多条入边'
    return ''
  }
}
export function matchesType(value:unknown,type:string){
  if(type==='array')return Array.isArray(value)
  if(type==='object')return !!value&&typeof value==='object'&&!Array.isArray(value)
  return typeof value===type&&(type!=='number'||Number.isFinite(value))
}
export type Issue={id:string,message:string}
export function checkDraft(c:Canvas){
  const issues:Issue[]=[]
  const report=(id:string,message:string)=>issues.push({id,message})
  for(const type of ['start','end'] as const){
    const list=c.nodes.filter(n=>n.type===type)
    if(list.length!==1)report(list[1]?.id??'', '需要且只能有一个'+labels[type]+'节点')
  }
  const reachable=new Set(c.nodes.filter(n=>n.type==='start').map(n=>n.id))
  const ending=new Set(c.nodes.filter(n=>n.type==='end').map(n=>n.id))
  for(const id of reachable)for(const e of c.edges)if(e.source===id)reachable.add(e.target)
  for(const id of ending)for(const e of c.edges)if(e.target===id)ending.add(e.source)
  // Scope depends on the whole graph. Keep this cache local to one validation pass.
  // Per-edge aggregate lookups intentionally use a separate scope.
  const scopes=new Map<string,Set<string>>()
  const ids=new Set(c.nodes.map(n=>n.id))
  for(const e of c.edges){
    if(!ids.has(e.source)||!ids.has(e.target)||e.targetPort!=='input')report(e.id,'无效的端点或输入端口')
  }
  for(const {id,type,config:k} of c.nodes){
    const fail=(s:string)=>report(id,s)
    const ins=c.edges.filter(e=>e.target===id),outs=c.edges.filter(e=>e.source===id)
    if(!reachable.has(id)||!ending.has(id))fail('节点不在开始到结束的路径上')
    if(type==='variableAggregator'?ins.length<2:ins.length!==(type==='start'?0:1))fail(type==='variableAggregator'?'聚合至少需要两条入边':'请检查输入连线数量')
    const expected=outlets(type,k)
    if(outs.length!==expected.length||expected.some(p=>outs.filter(e=>e.sourcePort===p).length!==1))fail(type==='ifElse'?'真、假出口须分别连接一次':'请检查输出端口与连线')
    const refs=upstream(c,id,undefined,scopes)
    function validate(value:unknown,field:string,allowed=refs,whole=false){
      if(typeof value!=='string'){
        if(value&&typeof value==='object')Object.values(value).forEach(v=>validate(v,field,allowed))
        return
      }
      const pattern=/\{\{([A-Za-z_]\w*\.[A-Za-z_]\w*)(?:\.[A-Za-z_]\w*|\[\d{1,9}\])*}}/g
      const matches=[...value.matchAll(pattern)]
      if(whole&&(matches.length!==1||matches[0][0]!==value)||/\{\{|}}/.test(value.replace(pattern,'')))fail(field+'的引用格式不正确')
      for(const m of matches){
        const base='{{'+m[1]+'}}'
        if(!allowed.includes(base)){fail(field+'引用不可用 '+m[0]);continue}
        const source=c.nodes.find(n=>n.id===m[1].split('.')[0])
        if(source?.type!=='jsonParse'&&source?.type!=='parameterExtractor'&&type!=='jsonParse'&&type!=='parameterExtractor'&&type!=='questionClassifier'&&source?.type!=='questionClassifier')continue
        const kind=referenceType(c,base)
        if(kind==='any')continue
        if(m[0]!==base){
          const expected=m[0].charAt(m[1].length+2)==='['?'array':'object'
          if(kind!==expected)fail(field+'引用路径与类型不符 '+m[0])
        }else if(value===base&&['end','llm','parameterExtractor','questionClassifier','knowledgeRetrieval'].includes(type)&&kind!=='string'
          &&!(type==='llm'&&kind==='array'&&m[1].endsWith('.chunks'))){
          fail(field+'单独引用时需要文本，可先用模板转换')
        }
      }
    }
    switch(type){
      case 'start':{
        const names=new Set<string>()
        for(const v of k.variables??[]){
          if(!/^[A-Za-z_]\w*$/.test(v.name)||names.has(v.name))fail('变量名无效或重复 '+v.name)
          if(v.defaultValue!==undefined&&!matchesType(v.defaultValue,v.type))fail('默认值类型错误 '+v.name)
          names.add(v.name)
        }
        break
      }
      case 'questionClassifier':{
        if(typeof k.modelId!=='string'||!/^[1-9]\d{0,18}$/.test(k.modelId)||k.modelId.length===19&&k.modelId>'9223372036854775807')fail('请选择聊天模型')
        if(!k.question?.trim())fail('请填写分类问题')
        else validate(k.question,'分类问题')
        const list=k.categories??[]
        if(!list.length||list.length>8)fail('请配置 1～8 个类别')
        list.forEach((_,i)=>{const error=categoryError(list,i);if(error)fail('类别 '+(i+1)+' '+error)})
        break
      }
      case 'llm':
        if(!k.modelId||!k.prompt?.trim()||!validParams(k))fail('请检查模型、提示词及生成参数')
        validate(k.prompt,'提示词');validate(k.systemPrompt,'系统提示词')
        break
      case 'knowledgeRetrieval':
        if(!k.kbId||!String(k.query??'').trim()||!Number.isInteger(k.topK??5)||(k.topK??5)<1)fail('请检查知识库、问题和召回数量')
        validate(k.query,'问题');break
      case 'parameterExtractor':
      case 'jsonParse':{
        const extract=type==='parameterExtractor'
        const root=referenceType(c,k.input)
        if(extract){
          if(typeof k.modelId!=='string'||!/^[1-9]\d{0,18}$/.test(k.modelId)||k.modelId.length===19&&k.modelId>'9223372036854775807')fail('请选择聊天模型')
          if(typeof k.input!=='string'||!k.input.trim())fail('请填写提取文本')
          else validate(k.input,'提取文本')
        }else{
          if(typeof k.input!=='string'||!k.input)fail('请选择 JSON 输入变量')
          else validate(k.input,'JSON 输入',refs,true)
          if(['number','boolean'].includes(root))fail('JSON 输入须为文本、对象或数组')
        }
        const fields=k.fields
        if(!Array.isArray(fields)||!fields.length||fields.length>32)fail('请配置 1～32 个字段')
        else fields.forEach((_,i)=>{
          const error=mappingError(fields,i,root,extract)
          if(error)fail('第 '+(i+1)+' 行：'+error)
        })
        break
      }
      case 'templateTransform':
        if(typeof k.template!=='string'||!k.template.trim())fail('请填写转换模板')
        else validate(k.template,'转换模板')
        break
      case 'end':
        if(!k.output?.trim())fail('请填写输出模板')
        validate(k.output,'输出模板');break
      case 'ifElse':{
        const types=[referenceType(c,k.left),referenceType(c,k.right)].filter(t=>t!=='any')
        if(types.includes('array')||types.includes('object')||new Set(types).size>1||
          (!['eq','ne'].includes(k.operator??'')&&types.some(t=>t!=='number')))fail('条件两侧类型须一致，大小比较仅支持数字')
        if(!['eq','ne','gt','gte','lt','lte'].includes(k.operator??'')||k.left==null||k.right==null)fail('请检查条件与运算符')
        validate(k.left,'左值');validate(k.right,'右值');break
      }
      case 'variableAggregator':
        for(const edge of ins){
          const binding=k.candidates?.find(v=>v.edgeId===edge.id)
          validate(binding?.value??'','来自 '+edge.source,upstream(c,id,edge.id),true)
        }
        break
      case 'httpRequest':
        try{
          const url=new URL(k.url??'')
          if(url.protocol!=='https:'||url.username||url.password||url.search||url.hash)fail('请使用不带凭据、查询串或片段的 HTTPS 地址')
        }catch{fail('请填写有效 HTTPS 地址')}
        validate(k.query,'查询参数');validate(k.body,'请求体');break
    }
  }
  const degree=new Map(c.nodes.map(n=>[n.id,0]))
  for(const e of c.edges)degree.set(e.target,(degree.get(e.target)??0)+1)
  const queue=[...degree.keys()].filter(id=>!degree.get(id))
  for(const id of queue)for(const e of c.edges)if(e.source===id){
    const left=degree.get(e.target)!-1
    degree.set(e.target,left)
    if(!left)queue.push(e.target)
  }
  for(const [id,count] of degree)if(count>0)report(id,'存在环路或依赖环路')
  return issues
}
