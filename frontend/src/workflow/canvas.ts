import type {Graph} from '@antv/x6'
export type Variable={name:string,type:string,required:boolean,defaultValue?:unknown}
export type Candidate={edgeId:string,value:string}
export type Item={
  id:string,type:keyof typeof labels,name:string,position:{x:number,y:number},
  config:{kbId?:string,query?:string|Record<string,unknown>,topK?:number,variables?:Variable[],modelId?:string,prompt?:string,systemPrompt?:string,temperature?:number,maxTokens?:number,output?:string,
    left?:string|number|boolean,right?:string|number|boolean,operator?:string,candidates?:Candidate[],
    method?:string,url?:string,headers?:Record<string,string>,body?:unknown}
}
export type Canvas={schemaVersion:string,viewport:{x:number,y:number,zoom:number},nodes:Item[],
  edges:{id:string,source:string,target:string,sourcePort:string,targetPort:string}[]}
export const labels={start:'开始',knowledgeRetrieval:'知识检索',llm:'大语言模型',ifElse:'条件分支',httpRequest:'HTTP 请求',variableAggregator:'变量聚合',end:'结束'}
const port=(position:string)=>({position,attrs:{circle:{r:6,magnet:true,stroke:'#087c77',fill:'white',strokeWidth:2}}})
export function shape(item:Item){
  const items=item.type==='ifElse'?['input','true','false']:['input','output'].filter(p=>p==='input'?item.type!=='start':item.type!=='end')
  return {shape:'workflow-card',id:item.id,...item.position,data:item,
    ports:{groups:{input:port('left'),output:port('right')},items:items.map(id=>({id,group:id==='input'?'input':'output'}))}}
}
export class CanvasAdapter {
  constructor(private graph:Graph){}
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
export function upstream(c:Canvas,id:string,edgeId?:string){
  const memo=new Map<string,Set<string>>()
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
  const fields={knowledgeRetrieval:['chunks','count'],llm:['text'],ifElse:['conditionResult'],httpRequest:['status','body'],variableAggregator:['merged'],end:[]}
  return c.nodes.filter(n=>seen.has(n.id)&&n.id!==id).flatMap(n=>
    (n.type==='start'?n.config.variables?.map(v=>v.name)??[]:fields[n.type]).map(key=>'{{'+n.id+'.'+key+'}}'))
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
