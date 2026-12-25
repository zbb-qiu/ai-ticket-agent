import { defineStore } from 'pinia'
import { ref } from 'vue'
import { getToken } from '@/api'

/**
 * 抢单最终结果 SSE：后端 GrabConsumer 落库成功后按用户推送 grab-result，
 * 失败（冲突/死信）也会推送，前端据此刷新列表/详情并给出准确提示。
 * 与通知中心一致，用 fetch 流式读取以携带 Authorization 头。
 */
export const useGrabStore = defineStore('grab', () => {
  const lastResult = ref<{
    ticketId: number
    success: boolean
    message: string
    traceId?: string
    at: number
  } | null>(null)
  let controller: AbortController | null = null
  let reconnectTimer: any = null
  let stopped = false

  function handleEventBlock(block: string) {
    const lines = block.split('\n')
    let event = 'message'
    const dataLines: string[] = []
    for (const line of lines) {
      if (line.startsWith('event:')) event = line.slice(6).trim()
      else if (line.startsWith('data:')) dataLines.push(line.slice(5).trim())
    }
    if (event !== 'grab-result' || !dataLines.length) return
    try {
      const payload = JSON.parse(dataLines.join('\n'))
      lastResult.value = { ...payload, at: Date.now() }
    } catch (e) {
      // 忽略解析失败
    }
  }

  async function connect() {
    if (controller) return
    // 退出后重新登录时允许重新建连（stopped 只在 disconnect 后生效，这里显式重置）
    stopped = false
    const token = getToken()
    if (!token) return
    controller = new AbortController()
    try {
      const resp = await fetch('/api/tickets/grab/stream', {
        headers: { Authorization: `Bearer ${token}` },
        signal: controller.signal,
      })
      if (!resp.ok || !resp.body) throw new Error('grab SSE connect failed')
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
    lastResult.value = null
  }

  return { lastResult, connect, disconnect, reset }
})
