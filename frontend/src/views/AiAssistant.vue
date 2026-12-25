<template>
  <div class="ai-page">
    <!-- 会话侧栏 -->
    <div class="ai-side">
      <a-button type="primary" block @click="newSession">
        <PlusOutlined /> 新建会话
      </a-button>
      <a-input
        v-model:value="keyword"
        placeholder="搜索历史会话"
        allow-clear
        style="margin: 12px 0"
        @change="onKeywordChange"
      />
      <div class="session-list chat-scroll">
        <a-empty v-if="!sessions.length" description="暂无历史会话" :image-style="{ height: '48px' }" />
        <div
          v-for="s in sessions"
          :key="s.id"
          class="session-item"
          :class="{ active: s.id === activeId }"
          @click="selectSession(s.id)"
        >
          <div class="session-title">{{ s.title || '新会话' }}</div>
          <div class="session-time">{{ formatTime(s.updateTime, 'MM-DD HH:mm') }}</div>
          <a-dropdown :trigger="['click']">
            <MoreOutlined class="session-more" @click.stop />
            <template #overlay>
              <a-menu @click="({ key }) => onSessionMenu(key as string, s)">
                <a-menu-item key="rename"><EditOutlined /> 重命名</a-menu-item>
                <a-menu-item key="delete" danger><DeleteOutlined /> 删除会话</a-menu-item>
              </a-menu>
            </template>
          </a-dropdown>
        </div>
      </div>
    </div>

    <!-- 对话主区域 -->
    <div class="ai-main">
      <div class="ai-header">
        <div>
          <div style="font-weight: 600; font-size: 15px">{{ activeSession?.title || 'AI 数字员工' }}</div>
          <div class="text-muted" style="font-size: 12px">RAG 知识库检索 + DeepSeek 流式回答，历史会话自动持久化</div>
        </div>
        <a-space>
          <a-tag color="blue">{{ messages.length }} 条消息</a-tag>
          <a-tooltip title="清空当前会话显示（不删除历史记录）">
            <a-button size="small" @click="startNewChat">新对话</a-button>
          </a-tooltip>
        </a-space>
      </div>

      <div ref="scrollRef" class="chat-scroll ai-messages">
        <!-- 欢迎区 -->
        <div v-if="!displayMessages.length" class="ai-welcome">
          <a-avatar :size="60" style="background: #1677ff"><RobotOutlined style="font-size: 28px" /></a-avatar>
          <h2 style="margin: 16px 0 6px">我是 IT 运维数字员工</h2>
          <p class="text-muted" style="margin-bottom: 24px">可回答账号权限、VPN、邮箱、硬件、数据库等常见 IT 问题，回答会标注知识库引用来源</p>
          <div class="prompt-grid">
            <div v-for="p in PROMPTS" :key="p" class="prompt-card" @click="send(p)">
              <BulbOutlined style="color: #1677ff" />
              <span>{{ p }}</span>
            </div>
          </div>
        </div>

        <!-- 消息列表 -->
        <div v-for="m in displayMessages" :key="m.key" class="msg-row" :class="m.role">
          <Bubble
            :content="m.content"
            :placement="m.role === 'user' ? 'end' : 'start'"
            :variant="m.role === 'user' ? 'filled' : 'outlined'"
            :avatar="renderAvatar(m.role)"
            :content-render="renderContent"
            :typing="false"
            :streaming="!!m.loading"
          />
          <div class="msg-extra" :class="m.role">
            <!-- 多智能体调度轨迹（仅流式过程中的当前消息展示） -->
            <div v-if="m.trace && m.trace.length" class="msg-trace">
              <a-tag v-for="(t, i) in m.trace" :key="i" color="geekblue">{{ t }}</a-tag>
            </div>
            <!-- 引用来源 -->
            <div v-if="m.sources && m.sources.length" class="msg-sources">
              <div class="sources-title"><FileTextOutlined /> 引用来源（{{ m.sources.length }}）</div>
              <div v-for="(src, i) in m.sources" :key="i" class="source-item">
                <a-tag color="blue" style="margin: 0">{{ src.doc_name || '未知文档' }}</a-tag>
                <span class="text-muted">
                  片段 {{ src.chunk_index ?? '-' }} · 相关度 {{ Number(src.score || 0).toFixed(3) }}
                </span>
                <div v-if="src.snippet || src.content" class="source-snippet text-muted">
                  {{ src.snippet || src.content }}
                </div>
              </div>
            </div>

            <!-- 消息操作（仅已落库的 assistant 消息可赞踩） -->
            <div v-if="m.role === 'assistant' && !m.loading" class="msg-actions">
              <template v-if="m.id">
                <a-tooltip title="回答有帮助">
                  <LikeOutlined :class="['action-icon', { active: m.feedback === 1 }]" @click="onFeedback(m, 1)" />
                </a-tooltip>
                <a-tooltip title="回答没帮助">
                  <DislikeOutlined :class="['action-icon', { active: m.feedback === 2 }]" @click="onFeedback(m, 2)" />
                </a-tooltip>
              </template>
              <a-tooltip title="复制回答">
                <CopyOutlined class="action-icon" @click="copyText(m.content)" />
              </a-tooltip>
              <span v-if="m.latencyMs" class="text-muted" style="font-size: 12px">{{ m.latencyMs }} ms</span>
            </div>
          </div>
        </div>
      </div>

      <!-- 输入区 -->
      <div class="ai-input">
        <!-- 转人工建单成功后给出直达入口 -->
        <div v-if="createdTicketId" class="need-human-tip">
          <span>工单 #{{ createdTicketId }} 已提交，可在工单详情查看 AI 分类与处理进展。</span>
          <a-space :size="8">
            <a-button size="small" type="primary" @click="router.push(`/tickets/${createdTicketId}`)">查看工单</a-button>
            <a-button size="small" @click="createdTicketId = null">知道了</a-button>
          </a-space>
        </div>
        <!-- 未命中兜底：不硬答，给出转人工建单入口（问题已记录到知识缺口，便于后台补文档） -->
        <div v-if="humanQuestion" class="need-human-tip">
          <span>{{ humanTip }}</span>
          <a-space :size="8">
            <a-button size="small" type="primary" @click="createOpen = true">转人工建单</a-button>
            <a-button size="small" @click="humanQuestion = ''">忽略</a-button>
          </a-space>
        </div>
        <Sender
          v-model:value="input"
          :loading="sending"
          placeholder="输入问题，Enter 发送，Shift + Enter 换行"
          @submit="onSenderSubmit"
          @cancel="onCancel"
        />
        <div class="ai-input-tip text-muted">
          回答由 AI 生成，请结合知识库引用判断；工单处理建议可在工单详情页使用
        </div>
      </div>
    </div>

    <!-- 转人工建单：预填用户问题 -->
    <TicketCreateModal
      v-model:open="createOpen"
      :preset="humanPreset"
      @created="onTicketCreated"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, h, nextTick, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Avatar, message, Modal } from 'ant-design-vue'
import { Bubble, Sender } from 'ant-design-x-vue'
import {
  PlusOutlined,
  MoreOutlined,
  EditOutlined,
  DeleteOutlined,
  RobotOutlined,
  BulbOutlined,
  FileTextOutlined,
  LikeOutlined,
  DislikeOutlined,
  CopyOutlined,
} from '@ant-design/icons-vue'
import { chatApi, getToken } from '@/api'
import { formatTime } from '@/utils/format'
import TicketCreateModal from '@/components/TicketCreateModal.vue'

const PROMPTS = [
  'VPN 连接成功但无法访问内网系统，怎么排查？',
  '企业邮箱收不到外部邮件应该如何排查？',
  '新员工入职需要开通哪些账号和权限？',
  '电脑蓝屏重启后如何导出日志给运维？',
]

const router = useRouter()
const sessions = ref<any[]>([])
const activeId = ref<number | null>(null)
const keyword = ref('')
const messages = ref<any[]>([])
const input = ref('')
const sending = ref(false)
const scrollRef = ref<HTMLElement | null>(null)
let abortCtrl: AbortController | null = null

// 流式输出中的临时 assistant 消息（落库后由接口数据替换）
const live = ref<{ content: string; sources: any[]; loading: boolean; trace: string[]; needHuman: boolean } | null>(null)
// 转人工建单：未命中或服务异常时记录问题，弹窗预填标题与描述
const humanQuestion = ref('')
const DEFAULT_HUMAN_TIP = '知识库中未找到可靠依据，该问题已记录，建议转人工处理。'
const humanTip = ref(DEFAULT_HUMAN_TIP)
const createOpen = ref(false)
const createdTicketId = ref<number | null>(null)
const humanPreset = computed(() => ({
  title: humanQuestion.value ? humanQuestion.value.slice(0, 40) : '',
  description: humanQuestion.value,
}))

function onTicketCreated(ticket: any) {
  message.success('工单已提交，可在工单中心查看处理进展')
  humanQuestion.value = ''
  // 留在对话页不打断提问，但给出新工单号与直达入口
  createdTicketId.value = ticket?.id ?? null
}

const activeSession = computed(() => sessions.value.find((s) => s.id === activeId.value) || null)

const displayMessages = computed(() => {
  const list = messages.value.map((m, idx) => ({
    key: m.id ? `m-${m.id}` : `local-${idx}`,
    id: m.id,
    role: m.role,
    content: m.content,
    sources: m.sources || [],
    feedback: m.feedback,
    latencyMs: m.latencyMs,
    loading: false,
    trace: [] as string[],
  }))
  if (live.value) {
    list.push({
      key: 'live',
      id: undefined as any,
      role: 'assistant',
      content: live.value.content || (live.value.loading ? '正在思考…' : ''),
      sources: live.value.sources,
      feedback: 0,
      latencyMs: null as any,
      loading: live.value.loading,
      trace: live.value.trace,
    })
  }
  return list
})

// Bubble 内容用 pre-wrap 渲染，保留模型输出的换行与列表结构
function renderContent(content: string) {
  return h('div', { class: 'text-pre' }, content)
}

function renderAvatar(role: string) {
  return h(
    Avatar,
    { size: 34, style: { background: role === 'user' ? '#52c41a' : '#1677ff', flexShrink: 0 } },
    () => (role === 'user' ? '我' : 'AI')
  )
}

function scrollToBottom() {
  nextTick(() => {
    const el = scrollRef.value
    if (el) el.scrollTop = el.scrollHeight
  })
}

async function loadSessions() {
  const list: any = await chatApi.sessions(keyword.value?.trim() || undefined)
  sessions.value = list || []
  if (activeId.value && !sessions.value.some((s) => s.id === activeId.value)) {
    activeId.value = null
    messages.value = []
  }
  if (!activeId.value && sessions.value.length && !live.value) {
    // 默认进入最近一条会话，符合“历史会话可回溯”的直觉
    await selectSession(sessions.value[0].id)
  }
}

let keywordTimer: any = null
function onKeywordChange() {
  if (keywordTimer) clearTimeout(keywordTimer)
  keywordTimer = setTimeout(loadSessions, 300)
}

async function selectSession(id: number) {
  if (sending.value) {
    message.warning('请等待当前回答结束')
    return
  }
  activeId.value = id
  live.value = null
  humanQuestion.value = ''
  createdTicketId.value = null
  const list: any = await chatApi.messages(id)
  messages.value = list || []
  scrollToBottom()
}

async function newSession() {
  if (sending.value) {
    message.warning('请等待当前回答结束')
    return
  }
  const s: any = await chatApi.createSession()
  sessions.value.unshift(s)
  activeId.value = s.id
  messages.value = []
  live.value = null
  humanQuestion.value = ''
  createdTicketId.value = null
}

function startNewChat() {
  if (sending.value) return
  activeId.value = null
  messages.value = []
  live.value = null
  humanQuestion.value = ''
  createdTicketId.value = null
}

async function onSessionMenu(key: string, s: any) {
  if (key === 'rename') {
    let value = s.title || ''
    Modal.confirm({
      title: '重命名会话',
      content: () =>
        h('input', {
          value,
          style: 'width:100%;padding:6px 10px;border:1px solid #d9d9d9;border-radius:6px;outline:none',
          onInput: (e: any) => (value = e.target.value),
        }),
      okText: '保存',
      cancelText: '取消',
      onOk: async () => {
        const title = value.trim()
        if (!title) {
          message.warning('标题不能为空')
          // 返回 rejected Promise 让弹窗保持打开，避免输入丢失
          return Promise.reject(new Error('empty title'))
        }
        await chatApi.renameSession(s.id, title)
        s.title = title
        message.success('已重命名')
      },
    })
  }
  if (key === 'delete') {
    Modal.confirm({
      title: '删除会话',
      content: `确定删除会话「${s.title || '新会话'}」及其全部消息吗？`,
      okType: 'danger',
      okText: '删除',
      cancelText: '取消',
      onOk: async () => {
        await chatApi.deleteSession(s.id)
        message.success('会话已删除')
        if (activeId.value === s.id) {
          activeId.value = null
          messages.value = []
          live.value = null
        }
        await loadSessions()
      },
    })
  }
}

function onSenderSubmit(msg: string) {
  send(msg)
}

function onCancel() {
  if (abortCtrl) {
    abortCtrl.abort()
    abortCtrl = null
  }
}

async function send(text?: string) {
  const question = (text ?? input.value).trim()
  if (!question) {
    message.warning('请输入问题')
    return
  }
  if (sending.value) return
  sending.value = true
  input.value = ''

  try {
    // 没有活跃会话时先创建，保证每条消息都有归属会话
    if (!activeId.value) {
      const s: any = await chatApi.createSession()
      sessions.value.unshift(s)
      activeId.value = s.id
    }
    // 乐观展示用户消息，等服务端返回后以数据库记录为准
    messages.value.push({
      id: `tmp-${Date.now()}`,
      role: 'user',
      content: question,
      sources: [],
      feedback: 0,
    })
    live.value = { content: '', sources: [], loading: true, trace: [], needHuman: false }
    humanQuestion.value = ''
    createdTicketId.value = null
    scrollToBottom()

    await streamAsk(activeId.value as number, question, (event, data) => {
      if (!live.value) return
      if (event === 'token') {
        try {
          const j = JSON.parse(data)
          live.value.content += j.text || ''
        } catch (e) {
          // 忽略无法解析的片段
        }
        scrollToBottom()
      } else if (event === 'agent') {
        // 多智能体调度轨迹：显示「任务调度 / 知识库检索 / 诊断排查 / 答案校验」等过程
        try {
          const j = JSON.parse(data)
          const text = j.detail ? `${j.label || j.agent}：${j.detail}` : j.label || j.agent
          if (text) live.value.trace.push(text)
        } catch (e) {
          // 忽略
        }
      } else if (event === 'sources') {
        try {
          const j = JSON.parse(data)
          live.value.sources = j.sources || []
        } catch (e) {
          // 忽略
        }
      } else if (event === 'done') {
        try {
          const j = JSON.parse(data)
          if (!live.value.content && j.answer) live.value.content = j.answer
          if (j.sources && j.sources.length) live.value.sources = j.sources
          if (j.need_human) {
            live.value.needHuman = true
            humanQuestion.value = question
            humanTip.value = DEFAULT_HUMAN_TIP
          }
        } catch (e) {
          // 忽略
        }
      } else if (event === 'error') {
        try {
          const j = JSON.parse(data)
          message.error(j.message || 'AI 服务异常')
        } catch (e) {
          message.error('AI 服务异常')
        }
      }
    })

    // 流结束后重新拉取消息，获得落库后的 assistant 消息 ID（用于赞踩）
    const list: any = await chatApi.messages(activeId.value as number)
    messages.value = list || []
    live.value = null
    await loadSessions()
    scrollToBottom()
  } catch (e: any) {
    if (e?.name === 'AbortError') {
      message.info('已停止生成')
    } else {
      message.error(e?.message || 'AI 服务暂不可用')
    }
    // 失败时回滚临时状态并重载真实消息
    live.value = null
    if (activeId.value) {
      try {
        messages.value = (await chatApi.messages(activeId.value)) || []
      } catch (err) {
        messages.value = []
      }
    }
    if (e?.name !== 'AbortError') {
      // 体验兜底：服务异常时也要保留「问题 + 可读回复 + 转人工入口」，不能只剩一条报错提示
      const list = messages.value
      const last = list[list.length - 1]
      if (!last || last.role !== 'user') {
        list.push({ id: null, role: 'user', content: question, sources: [], feedback: 0 })
      }
      list.push({
        id: null,
        role: 'assistant',
        content: 'AI 服务暂时不可用，请稍后重试；如急需处理，可点击下方「转人工建单」提交工单。',
        sources: [],
        feedback: 0,
      })
      messages.value = list
      humanQuestion.value = question
      humanTip.value = 'AI 服务暂时不可用，问题暂未记录为知识缺口，建议稍后重试或转人工提交工单。'
      scrollToBottom()
    }
  } finally {
    sending.value = false
    abortCtrl = null
  }
}

/** 使用 fetch 读取 SSE：axios 不支持流式读取，这里直接按行解析事件流 */
async function streamAsk(
  sessionId: number,
  question: string,
  onEvent: (event: string, data: string) => void
) {
  abortCtrl = new AbortController()
  const resp = await fetch(`/api/chat/sessions/${sessionId}/messages`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Accept: 'text/event-stream',
      Authorization: `Bearer ${getToken()}`,
    },
    body: JSON.stringify({ question }),
    signal: abortCtrl.signal,
  })
  const contentType = resp.headers.get('content-type') || ''
  if (!resp.ok || !contentType.includes('text/event-stream') || !resp.body) {
    // 后端同步阶段校验失败时返回统一 JSON 错误体，这里提取可读信息
    let msg = 'AI 服务暂不可用'
    try {
      const j: any = await resp.json()
      msg = j.message || msg
    } catch (e) {
      // 非 JSON 响应
    }
    throw new Error(msg)
  }

  const reader = resp.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''
  let eventName = 'message'
  let dataLines: string[] = []

  const dispatch = () => {
    if (dataLines.length) {
      onEvent(eventName, dataLines.join('\n'))
    }
    dataLines = []
    eventName = 'message'
  }

  while (true) {
    const { value, done } = await reader.read()
    if (done) break
    buffer += decoder.decode(value, { stream: true })
    let idx = buffer.indexOf('\n')
    while (idx >= 0) {
      const line = buffer.slice(0, idx).replace(/\r$/, '')
      buffer = buffer.slice(idx + 1)
      if (line === '') {
        dispatch()
      } else if (line.startsWith('event:')) {
        eventName = line.slice(6).trim()
      } else if (line.startsWith('data:')) {
        dataLines.push(line.slice(5).trim())
      }
      idx = buffer.indexOf('\n')
    }
  }
  dispatch()
}

async function onFeedback(m: any, value: number) {
  if (!m.id) return
  // 再次点击同一评价视为取消（0）
  const next = m.feedback === value ? 0 : value
  await chatApi.feedback(m.id, next)
  const target = messages.value.find((x) => x.id === m.id)
  if (target) target.feedback = next
  message.success(next === 1 ? '感谢反馈' : next === 2 ? '已记录，我们会持续优化' : '已取消评价')
}

async function copyText(text: string) {
  try {
    await navigator.clipboard.writeText(text || '')
    message.success('已复制到剪贴板')
  } catch (e) {
    message.warning('当前浏览器不支持自动复制')
  }
}

onMounted(loadSessions)
</script>

<style scoped>
.msg-trace {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-bottom: 6px;
}

.need-human-tip {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 8px;
  padding: 8px 12px;
  border-radius: 8px;
  background: #fff7e6;
  border: 1px solid #ffd591;
  color: #ad6800;
  font-size: 13px;
}

.ai-page {
  display: flex;
  height: calc(100vh - 56px);
  padding: 16px;
  gap: 16px;
}

.ai-side {
  width: 268px;
  flex-shrink: 0;
  background: #fff;
  border-radius: 10px;
  padding: 14px;
  display: flex;
  flex-direction: column;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.03);
}

.session-list {
  flex: 1;
  overflow-y: auto;
  margin: 0 -6px;
  padding: 0 6px;
}

.session-item {
  position: relative;
  padding: 10px 32px 10px 10px;
  border-radius: 8px;
  cursor: pointer;
  margin-bottom: 4px;
}

.session-item:hover {
  background: #f5f7fa;
}

.session-item.active {
  background: #e6f4ff;
}

.session-title {
  font-size: 13px;
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.session-time {
  font-size: 11px;
  color: rgba(0, 0, 0, 0.4);
  margin-top: 2px;
}

.session-more {
  position: absolute;
  right: 8px;
  top: 12px;
  color: rgba(0, 0, 0, 0.45);
  padding: 2px;
  border-radius: 4px;
}

.session-more:hover {
  background: rgba(0, 0, 0, 0.06);
}

.ai-main {
  flex: 1;
  min-width: 0;
  background: #fff;
  border-radius: 10px;
  display: flex;
  flex-direction: column;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.03);
  overflow: hidden;
}

.ai-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 14px 20px;
  border-bottom: 1px solid #f0f0f0;
  gap: 12px;
}

.ai-messages {
  flex: 1;
  overflow-y: auto;
  padding: 24px 28px;
}

.ai-welcome {
  max-width: 720px;
  margin: 48px auto 0;
  text-align: center;
}

.prompt-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: 12px;
  text-align: left;
}

.prompt-card {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 12px 14px;
  border: 1px solid #e8e8e8;
  border-radius: 10px;
  cursor: pointer;
  font-size: 13px;
  line-height: 1.6;
  transition: all 0.2s;
  background: #fafcff;
}

.prompt-card:hover {
  border-color: #1677ff;
  background: #f0f7ff;
}

.msg-row {
  display: flex;
  flex-direction: column;
  margin-bottom: 18px;
  max-width: 100%;
}

.msg-row.user {
  align-items: flex-end;
}

.msg-row.assistant {
  align-items: flex-start;
}

.msg-extra {
  max-width: 82%;
  margin-top: 6px;
}

.msg-extra.user {
  display: none;
}

.msg-sources {
  background: #f6f9ff;
  border: 1px solid #e6f0ff;
  border-radius: 8px;
  padding: 10px 12px;
  font-size: 12px;
}

.sources-title {
  font-weight: 600;
  margin-bottom: 6px;
  color: rgba(0, 0, 0, 0.65);
}

.source-item {
  padding: 4px 0;
  border-bottom: 1px dashed #e6eefc;
}

.source-item:last-child {
  border-bottom: none;
}

.source-snippet {
  margin-top: 2px;
  font-size: 12px;
  line-height: 1.6;
}

.msg-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 6px;
  padding-left: 2px;
}

.action-icon {
  color: rgba(0, 0, 0, 0.45);
  cursor: pointer;
  font-size: 14px;
  transition: color 0.2s;
}

.action-icon:hover {
  color: #1677ff;
}

.action-icon.active {
  color: #1677ff;
}

.ai-input {
  border-top: 1px solid #f0f0f0;
  padding: 14px 20px 10px;
}

.ai-input-tip {
  font-size: 11px;
  text-align: center;
  margin-top: 6px;
}
</style>
