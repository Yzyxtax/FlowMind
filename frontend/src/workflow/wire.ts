import {ref,type Ref} from 'vue'
import type {Graph} from '@antv/x6'
import {connectionCheck,type Canvas} from './canvas'

// Keep the tentative wire out of X6's persisted model until the drop commits.
export function useWire(surface:Ref<HTMLElement|undefined>,getGraph:()=>Graph,read:()=>Canvas,
  locked:Ref<boolean>,notify:(s:string)=>void,connected:(id:string)=>void){
  const path=ref('')
  let drag:{pointer:number,source:string,port:string,x:number,y:number,target:string,
    check:(id:string)=>string,replace?:string}|undefined
  function begin(e:PointerEvent,selected:string){
    if(locked.value||drag||e.button!==0||!(e.target instanceof Element))return
    const el=e.target.closest('[data-flow-port]')
    const port=el?.getAttribute('data-flow-port')
    if(!el||!port||!['output','true','false'].includes(port))return
    const source=el.getAttribute('data-source-id')||
      el.closest('.x6-node')?.querySelector('[data-flow-id]')?.getAttribute('data-flow-id')
    if(!source)return
    e.preventDefault()
    e.stopPropagation()
    const c=read()
    const replace=c.edges.find(edge=>edge.id===selected&&edge.source===source&&edge.sourcePort===port)?.id
    const box=el.getBoundingClientRect(),origin=surface.value!.getBoundingClientRect()
    drag={source,port,pointer:e.pointerId,replace,target:'',check:connectionCheck(c,source,port,replace),
      x:box.left+box.width/2-origin.left,y:box.top+box.height/2-origin.top}
    surface.value!.setPointerCapture(e.pointerId)
  }
  function move(e:PointerEvent){
    if(!drag||drag.pointer!==e.pointerId)return
    const root=surface.value!,rect=root.getBoundingClientRect(),graph=getGraph()
    const x=e.clientX-rect.left,y=e.clientY-rect.top
    const el=document.elementFromPoint(e.clientX,e.clientY)
    const cell=el?.closest('.x6-node')
    const id=cell&&root.contains(cell)&&!el?.closest('[data-flow-port]:not([data-flow-port="input"])')
      ?cell.getAttribute('data-cell-id')||cell.querySelector('[data-flow-id]')?.getAttribute('data-flow-id')||'':''
    if(id!==drag.target){
      if(drag.target)graph.getCellById(drag.target)?.prop('preview','')
      drag.target=id
      if(id)graph.getCellById(id)?.prop('preview',drag.check(id)?'bad':'good')
    }
    const d=Math.max(32,Math.abs(x-drag.x)/2)
    path.value=`M${drag.x} ${drag.y} C${drag.x+d} ${drag.y} ${x-d} ${y} ${x} ${y}`
  }
  function cancel(){
    if(drag?.target)getGraph().getCellById(drag.target)?.prop('preview','')
    if(drag&&surface.value?.hasPointerCapture(drag.pointer))surface.value.releasePointerCapture(drag.pointer)
    path.value=''
    drag=undefined
  }
  function finish(e:PointerEvent){
    if(!drag||drag.pointer!==e.pointerId)return
    move(e)
    const {source,port,target,replace}=drag
    cancel()
    if(locked.value)return
    const error=connectionCheck(read(),source,port,replace)(target)
    if(error)return notify(error)
    const graph=getGraph(),old=replace&&graph.getCellById(replace)
    if(old&&old.isEdge()){
      if(old.getTargetCellId()===target)return
      old.setTarget({cell:target,port:'input'})
      connected(old.id)
    }else{
      const edge=graph.addEdge({source:{cell:source,port},target:{cell:target,port:'input'}})
      connected(edge.id)
    }
  }
  return {path,begin,move,finish,cancel}
}
