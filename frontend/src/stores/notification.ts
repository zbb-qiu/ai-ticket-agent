import { defineStore } from 'pinia'
import { ref } from 'vue'
import { notificationApi, getToken } from '@/api'

/**
 * 通知中心状态：未读数、最近通知、SSE 实时推送。
 * EventSource 不能带 Authorization 头，这里用 fetch 流式读取 SSE 并手动解析。
 */
export const useNotificationStore = defineStore('notification', () => {
  const unread = ref(0)
  const list = ref<any[]>([])
  const total = ref(0)
  let controller: AbortController | null = null
  let reconnectTimer: any = null
  let stopped = false

  async function refreshUnread() {
    try {
      unread.value = await notificationApi.unreadCount()
    } catch (e) {
      // 忽略轮询失败
    }
  }

  async function fetchList(params: any = { page: 1, size: 20 }) {
    const data: any = await notificationApi.page(params)
    list.value = data.records || []
    total.value = data.total || 0
    return data
  }

  async function markRead(ids: number[]) {
    if (!ids.length) return
    await notificationApi.read(ids)
    await refreshUnread()
  }

  async function markAllRead() {
    await notificationApi.readAll()
    unread.value = 0
    list.value = list.value.map((n) => ({ ...n, readFlag: 1 }))
  }

  function handleEventBlock(block: string) {
    const lines = block.split('\n')
    let event = 'message'
    const dataLines: string[] = []
    for (const line of lines) {
      if (line.startsWith('event:')) event = line.slice(6).trim()
      else if (line.startsWith('data:')) dataLines.push(line.slice(5).trim())
    }
    if (event !== 'notification' || !dataLines.length) return
    try {
      const payload = JSON.parse(dataLines.join('\n'))
      list.value = [payload, ...list.value].slice(0, 50)
      unread.value += 1
    } catch (e) {
      // 忽略解析失败
    }
  }

  async function connect() {
    if (controller) return
    // 退出后重新登录时允许重新建连，否则通知 SSE 永远不再连接
    stopped = false
    const token = getToken()
    if (!token) return
    controller = new AbortController()
    try {
      const resp = await fetch('/api/notifications/stream', {
        headers: { Authorization: `Bearer ${token}` },
        signal: controller.signal,
      })
      if (!resp.ok || !resp.body) throw new Error('SSE connect failed')
      const reader = resp.body.getReader()
      const decoder = new TextDecoder('utf-8')
      let buffer = ''
      // eslint-disable-next-line no-constant-condition
      while (true) {
        const { done, value } = await reader.read()
        if (done) break
        buffer += decoder.decode(value, { stream: true })
        let idx = buffer.indexOf('\n\n')
        while (idx >= 0) {
          handleEventBlock(buffer.slice(0, idx))
          buffer = buffer.slice(idx + 2)
          idx = buffer.indexOf('\n\n')
        }
      }
    } catch (e) {
      // 断线后延迟重连
    } finally {
      controller = null
      if (!stopped) {
        reconnectTimer = setTimeout(() => connect(), 5000)
      }
    }
  }

  function disconnect() {
    stopped = true
    if (reconnectTimer) clearTimeout(reconnectTimer)
    if (controller) controller.abort()
    controller = null
  }

  function reset() {
    unread.value = 0
    list.value = []
    total.value = 0
  }

  return { unread, list, total, refreshUnread, fetchList, markRead, markAllRead, connect, disconnect, reset }
})
