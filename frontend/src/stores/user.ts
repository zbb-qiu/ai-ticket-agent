import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { authApi, getToken, setToken } from '@/api'

export const useUserStore = defineStore('user', () => {
  const token = ref(getToken())
  const user = ref<any>(null)

  const perms = computed<string[]>(() => user.value?.perms || [])
  const isAdmin = computed(() => user.value?.role === 0)
  const isSupervisor = computed(() => user.value?.role === 1)
  const isManager = computed(() => user.value?.role === 0 || user.value?.role === 1)
  const isEngineer = computed(() => user.value?.role === 2)
  const isEmployee = computed(() => user.value?.role === 3)
  const displayName = computed(() => user.value?.nickname || user.value?.username || '')

  function hasPerm(perm: string) {
    return perms.value.includes(perm)
  }

  function hasAnyPerm(list: string[] = []) {
    if (!list || list.length === 0) return true
    return list.some((p) => perms.value.includes(p))
  }

  async function login(username: string, password: string) {
    const data: any = await authApi.login({ username, password })
    token.value = data.token
    setToken(data.token)
    user.value = data.user
    return data
  }

  async function fetchMe() {
    if (!token.value) return null
    user.value = await authApi.me()
    return user.value
  }

  function logout() {
    token.value = ''
    user.value = null
    setToken('')
  }

  return {
    token,
    user,
    perms,
    isAdmin,
    isSupervisor,
    isManager,
    isEngineer,
    isEmployee,
    displayName,
    hasPerm,
    hasAnyPerm,
    login,
    fetchMe,
    logout,
  }
})
