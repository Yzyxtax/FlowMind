import {defineStore} from 'pinia'
export const useEditor=defineStore('editor',{
  state:()=>({appId:'',version:0,selected:'',running:false,answer:'',trace:'',
    order:[] as string[],results:{} as Record<string,{status:string,name:string,input:unknown,raw?:unknown,output?:unknown,ms?:number,text:string}>})
})
