import { inject, onUnmounted, provide, type InjectionKey } from 'vue'
import { useRouter } from 'vue-router'

type Check = () => boolean
const changes: InjectionKey<Set<Check>> = Symbol('pending changes')

export function usePendingChanges(check:Check) {
  const checks = inject(changes, null)
  checks?.add(check)
  onUnmounted(() => checks?.delete(check))
}

export function useLeaveGuard(active:Check, localChanges:Check) {
  const checks = new Set([localChanges])
  provide(changes, checks)
  const pending = () => active() && [...checks].some(check => check())
  const router = useRouter()
  const allow = () => !pending() || window.confirm(router.currentRoute.value.params.id
    ? '离开将丢失未保存的画布修改和试运行输入。发布只使用已保存草稿，如需保留请先保存。确定离开吗？'
    : '有未保存的输入，离开将丢失这些内容。确定离开吗？')
  const unregister = router.beforeEach((to,from) => to.path === from.path || allow())
  function unload(event:BeforeUnloadEvent) {
    if (!pending()) return
    event.preventDefault()
    event.returnValue = true
  }
  window.addEventListener('beforeunload', unload)
  onUnmounted(() => {
    unregister()
    window.removeEventListener('beforeunload', unload)
  })
  return allow
}
