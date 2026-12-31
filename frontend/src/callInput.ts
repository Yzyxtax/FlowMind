export type Field={name:string,type:string,required:boolean,hasDefault:boolean,defaultValue?:unknown}
export type Form={releaseVersion:number,variables:Field[]}

export function inputs(fields:Field[],values:Record<string,string>,empty:string[]){
  const result:Record<string,unknown>=Object.create(null)
  for(const f of fields){
    const text=Object.hasOwn(values,f.name)?values[f.name]:''
    if(f.type==='string'&&empty.includes(f.name)){result[f.name]='';continue}
    if(!text){
      if(f.required&&!f.hasDefault)throw Error('请填写 '+f.name)
      continue
    }
    if(f.type==='string'){result[f.name]=text;continue}
    let value:unknown
    try{value=JSON.parse(text)}catch{throw Error(f.name+' 需要有效的 JSON 值')}
    const valid=f.type==='array'?Array.isArray(value):f.type==='object'?value!==null&&typeof value==='object'&&!Array.isArray(value):
      typeof value===f.type&&(f.type!=='number'||Number.isFinite(value))
    if(!valid)throw Error(f.name+' 应为 '+f.type+' 类型')
    result[f.name]=value
  }
  return result
}

export function example(form:Form,mode:string){
  const sample:Record<string,unknown>={string:'示例文本',number:1,boolean:false,array:[],object:{}}
  const inputs=Object.fromEntries(form.variables.map(f=>[f.name,sample[f.type]]))
  return 'POST /openapi/v1/chat-messages HTTP/1.1\nHost: <FLOWMIND_HOST>\nAuthorization: Bearer <APP_API_KEY>\nContent-Type: application/json\n\n'+JSON.stringify({inputs,responseMode:mode},null,2)
}
