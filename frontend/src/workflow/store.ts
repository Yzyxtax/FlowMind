import {defineStore} from 'pinia'
export const useEditor=defineStore('editor',{
  state:()=>({appId:'',version:0,selected:'',running:false,answer:'',trace:'',
    results:{} as Record<string,{status:string,input:unknown,output?:unknown,ms?:number,text:string}>})
})
