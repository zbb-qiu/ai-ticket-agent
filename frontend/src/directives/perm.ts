import type { App } from 'vue'
import { useUserStore } from '@/stores/user'

/**
 * 按钮级权限指令：v-perm="'ticket:assign'" 或 v-perm="['ticket:assign','role:manage']"（任一满足即可）。
 * 仅做展示控制，接口安全由后端 @PreAuthorize 保证。
 */
export function setupPerm(app: App) {
  app.directive('perm', {
    mounted(el: HTMLElement, binding) {
      const store = useUserStore()
      const value = binding.value
      const ok = Array.isArray(value) ? store.hasAnyPerm(value) : store.hasPerm(value)
      if (!ok) {
        el.parentNode?.removeChild(el)
      }
    },
  })
}
