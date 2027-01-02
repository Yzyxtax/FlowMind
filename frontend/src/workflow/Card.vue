<script setup lang="ts">
defineOptions({name:'WorkflowCard'})
import {inject,onUnmounted,shallowRef,computed} from 'vue'
import type {Node} from '@antv/x6'
import {icons,labels,type Item} from './canvas'
const node=inject<()=>Node>('getNode')!()
const item=shallowRef(node.getData<Item>())
const hit=shallowRef('')
const state=shallowRef(node.prop('runState'))
const selected=shallowRef(false),preview=shallowRef('')
function refresh(){
  item.value=node.getData<Item>()
  hit.value=String(node.prop('hit')||'')
  state.value=node.prop('runState')
  selected.value=!!node.prop('chosen')
  preview.value=String(node.prop('preview')||'')
}
refresh()
node.on('change:*',refresh)
onUnmounted(()=>node.off('change:*',refresh))
const summary=computed(()=>{
  const {type,config:k}=item.value
  switch(type){
    case 'questionClassifier':return hit.value?'已命中类别':k.modelId?'按语义分流':'请选择聊天模型'
    case 'start':return k.variables?.map(v=>v.name).join('、')||'未设置输入'
    case 'parameterExtractor':return k.modelId?(k.fields?.length??0)+' 个提取字段':'请选择聊天模型'
    case 'jsonParse':return k.input?(k.fields?.length??0)+' 个输出字段':'请选择 JSON 输入'
    case 'templateTransform':return k.template?.trim()?'文本输出 · text':'请填写转换模板'
    case 'end':return '最终回答'
    case 'knowledgeRetrieval':return k.kbId?'知识检索 · Top '+(k.topK??5):'请选择知识库'
    case 'llm':return k.modelId?'大语言模型 · '+(k.maxTokens??'默认')+' Token':'请选择模型'
    case 'variableAggregator':return (k.candidates?.length??0)+' 条入边'
    case 'httpRequest':return k.method+' · HTTPS'
    default:return labels[type]
  }
})
</script>
<template>
  <div class="card" :class="[item.type,preview,{selected}]" :data-flow-id="item.id">
    <span v-if="state" class="badge" :class="String(state)">{{ state }}</span>
    <div><i>{{ icons[item.type] }}</i><b>{{ item.name || labels[item.type] }}</b></div>
    <small>{{ summary }}</small>
    <template v-if="item.type==='questionClassifier'">
      <span v-for="(c,i) in [...(item.config.categories??[]),{id:'other',name:'其他'}]" :key="c.id"
        class="outlet" :class="{hit:c.id===hit}" :title="c.name+' · '+c.id"
        :style="{top:(i+1)*100/((item.config.categories?.length??0)+2)+'%'}">{{ c.id===hit?'✓ ':'' }}{{ c.name||'未命名' }}</span>
    </template>
    <span v-if="item.type==='ifElse'" class="branch">真<br>假</span>
  </div>
</template>
<style scoped>
.card{position:relative;background:white;border:1px solid #ced6e5;border-radius:13px;box-shadow:0 3px 9px #19243a0c;padding:12px;height:100%;box-sizing:border-box;cursor:move;user-select:none}
.card div{display:flex;align-items:center;gap:9px}
i{display:grid;place-items:center;width:31px;height:31px;flex:none;border-radius:9px;background:#5148d9;color:white;font:600 16px Segoe UI}
.jsonParse i,.templateTransform i{background:#0c827c}.start i{background:#16977f}.knowledgeRetrieval i{background:#3676dc}.ifElse i{background:#bc731a}.httpRequest i{background:#167caa}.variableAggregator i{background:#9560cd}.end i{background:#344966}
b,small{display:block;overflow:hidden;white-space:nowrap;text-overflow:ellipsis}
.questionClassifier{padding-right:94px;display:flex;flex-direction:column;justify-content:center}
.outlet{position:absolute;right:12px;transform:translateY(-50%);max-width:80px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;font-size:12px;color:#52627c}
.hit{color:#08785e;font-weight:700}
.ifElse{padding-right:30px}.branch{position:absolute;right:10px;top:14px;line-height:31px;font-size:11px;color:#647187}
.selected{outline:2px solid #5148d9;box-shadow:0 0 0 6px #5148d916}
.good{outline:3px solid #009b7e}.bad{outline:3px solid #da4851}
.badge{position:absolute;top:3px;right:6px;background:#eeedff;color:#5148d9;font-size:10px;border-radius:5px;padding:0 4px}
.SUCCEEDED{background:#ddf7ed;color:#12644b}.FAILED,.CANCELLED{background:#fff0ef;color:#a22c34}.SKIPPED{color:#647187;background:#f0f3f9}
.card:has(.badge) div{margin-top:7px}
</style>
