import {ref,watch} from 'vue'

export function usePageSize(list:string){
  const key='flowmind.pageSize.'+list
  const size=ref(10)
  try{
    const saved=Number(localStorage.getItem(key))
    if(Number.isSafeInteger(saved)&&saved>0)size.value=saved
  }catch{ /* 浏览器限制存储时仅保留当前页面选择 */ }
  watch(size,n=>{
    try{localStorage.setItem(key,String(n))}catch{ /* 存储不可用时仍允许翻页 */ }
  })
  return size
}
