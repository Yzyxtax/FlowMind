import {expect,it} from 'vitest'
import {checkDraft,connectionCheck,matchesType,shape,type Canvas} from './canvas'
import {consume} from './stream'
import sample from './sample.json'
import order from '../../../backend/flowmind-server/src/test/resources/m6-order.json'

it('M9-4 旧问答和分支草稿通过检查且不被改写',()=>{
  for(const canvas of [sample,order]){
    const copy=structuredClone(canvas) as Canvas
    expect(checkDraft(copy)).toEqual([])
    expect(copy).toEqual(canvas)
  }
})
it('M9-4 改接时只排除原边，端口区分真和假，禁止环、自连和占用',()=>{
  const c=structuredClone(order) as Canvas
  expect(shape(c.nodes[1]).ports.items.map(p=>p.attrs.circle['data-flow-port'])).toEqual(['input','true','false'])
  expect(connectionCheck(c,'check','false','e3')('ask')).toBe('')
  expect(connectionCheck(c,'check','true','e3')('ask')).toContain('出口')
  expect(connectionCheck(c,'answer','output','e5')('merge')).toBe('')
  expect(connectionCheck(c,'answer','output','e5')('ask')).toContain('多条')
  for(const id of ['answer','lookup','check'])expect(connectionCheck(c,'answer','output','e5')(id)).toContain('环路')
  expect(connectionCheck(c,'end','output')('merge')).toContain('端口')
  expect(connectionCheck(c,'check','false','e3')('start')).toContain('开始')
  expect(c).toEqual(order)
})
it('M9-4 聚合变量按入边检查，缺失出口和孤立节点可定位',()=>{
  const c=structuredClone(order) as Canvas
  c.nodes[5].config.candidates![0].value='{{ask.text}}'
  expect(checkDraft(c).map(p=>p.id)).toEqual(['merge'])
  c.edges.pop()
  expect(checkDraft(c).some(p=>p.id==='end')).toBe(true)
  c.edges.push({id:'loop',source:'merge',target:'check',sourcePort:'output',targetPort:'input'})
  expect(checkDraft(c).some(p=>p.message.includes('环路'))).toBe(true)
})
it('M9-4 默认值保留假值，条件比较检查类型',()=>{
  expect(matchesType(false,'boolean')).toBe(true)
  expect(matchesType(0,'number')).toBe(true)
  expect(matchesType('','string')).toBe(true)
  expect(matchesType([],'object')).toBe(false)
  expect(matchesType(null,'object')).toBe(false)
  const c=structuredClone(order) as Canvas
  c.nodes[1].config.operator='gt'
  expect(checkDraft(c).some(p=>p.id==='check'&&p.message.includes('数字'))).toBe(true)
})
it('M9-4 第一条终态后不消费迟到事件',async()=>{
  const names:string[]=[]
  const stream=new Response('event: workflowFinished\ndata: {"result":{"answer":"完成"}}\n\nevent: workflowFailed\ndata: {"message":"迟到"}\n\n')
  expect(await consume(stream.body!,new AbortController().signal,name=>names.push(name))).toBe('完成')
  expect(names).toEqual(['workflowFinished'])
})
