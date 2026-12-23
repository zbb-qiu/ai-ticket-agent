<template>
  <div class="page">
    <div class="page-header">
      <div style="display: flex; align-items: center; gap: 12px; flex-wrap: wrap">
        <a-button @click="goBack"><ArrowLeftOutlined /> 返回</a-button>
        <div>
          <h2 class="page-title">
            #{{ ticket?.id }} {{ ticket?.title || '工单详情' }}
          </h2>
          <div style="margin-top: 6px">
            <a-space wrap v-if="ticket">
              <a-tag :color="statusMeta(ticket.status).color">{{ statusMeta(ticket.status).label }}</a-tag>
              <a-tag :color="priorityMeta(ticket.priority).color">{{ priorityMeta(ticket.priority).label }}优先级</a-tag>
              <a-tag v-if="ticket.category" color="geekblue">{{ ticket.category }}</a-tag>
              <a-tag :color="slaMeta(ticket.slaStatus).color">SLA {{ slaMeta(ticket.slaStatus).label }}</a-tag>
              <a-tag v-if="ticket.source === 'AI'" color="purple">AI 来源</a-tag>
              <a-tag v-if="ticket.catalogName" color="cyan">服务目录：{{ ticket.catalogName }}</a-tag>
            </a-space>
          </div>
        </div>
      </div>
      <a-space wrap v-if="ticket">
        <a-button v-if="canGrab" type="primary" :loading="acting" @click="onGrab">
          <ThunderboltOutlined /> 抢单
        </a-button>
        <a-button v-if="canAssign" @click="openAction('assign')"><UserAddOutlined /> 指派</a-button>
        <a-button v-if="canTransfer" @click="openAction('transfer')"><SwapOutlined /> 转派</a-button>
        <a-button v-if="canResolve" type="primary" @click="openAction('resolve')"><CheckOutlined /> 提交解决</a-button>
        <a-button v-if="canAccept" type="primary" @click="openAction('accept')"><CheckCircleOutlined /> 验收通过</a-button>
        <a-button v-if="canReject" danger @click="openAction('reject')"><CloseCircleOutlined /> 驳回</a-button>
        <a-button v-if="canClose" @click="openAction('close')">{{ ticket.status === 0 ? '取消工单' : '关闭工单' }}</a-button>
        <a-button v-if="canReopen" @click="openAction('reopen')"><RollbackOutlined /> 重开</a-button>
        <a-button v-if="canRate" type="primary" ghost @click="openAction('rate')"><StarOutlined /> 评价</a-button>
        <a-button v-if="canClassify" :loading="classifying" @click="onClassify"><RobotOutlined /> AI 重新分类</a-button>
      </a-space>
    </div>

    <a-spin :spinning="loading">
      <a-row :gutter="16" v-if="ticket">
        <a-col :xs="24" :lg="15">
          <a-card :bordered="false" title="问题描述" style="margin-bottom: 16px">
            <div class="text-pre">{{ ticket.description }}</div>
            <a-divider style="margin: 16px 0 12px" />
            <div class="section-title" style="margin-bottom: 8px">
              <span>附件（{{ (ticket.attachments || []).length }}）</span>
              <a-upload v-if="canUpload" :show-upload-list="false" :before-upload="onUpload">
                <a-button size="small" :loading="uploading"><PaperClipOutlined /> 上传附件</a-button>
              </a-upload>
            </div>
            <a-empty
              v-if="!(ticket.attachments || []).length"
              description="暂无附件"
              :image-style="{ height: '40px' }"
            />
            <div v-for="a in ticket.attachments || []" :key="a.id" class="attachment-item">
              <FileOutlined style="color: #1677ff" />
              <a class="clickable" @click="downloadAttachment(a)">{{ a.fileName }}</a>
              <span class="text-muted" style="font-size: 12px">{{ formatTime(a.createTime, 'MM-DD HH:mm') }}</span>
            </div>
          </a-card>

          <a-card :bordered="false" title="沟通记录" style="margin-bottom: 16px">
            <a-empty v-if="!comments.length" description="暂无回复，写下第一条沟通记录吧" />
            <div v-for="c in comments" :key="c.id" class="comment-item">
              <div class="comment-head">
                <a-avatar :size="26" :style="{ background: c.internal ? '#fa8c16' : '#1677ff' }">
                  {{ (c.nickname || c.username || 'U').slice(0, 1) }}
                </a-avatar>
                <span class="comment-author">{{ c.nickname || c.username }}</span>
                <a-tag :color="roleMeta(c.role).color" style="margin: 0">{{ c.roleName || roleMeta(c.role).label }}</a-tag>
                <a-tag v-if="c.internal" color="orange">内部备注</a-tag>
                <span class="text-muted comment-time">{{ formatTime(c.createTime) }}</span>
              </div>
              <div class="text-pre comment-content" :class="{ internal: c.internal }">{{ c.content }}</div>
            </div>

            <div v-if="userStore.hasPerm('ticket:comment')" class="comment-editor">
              <a-textarea
                v-model:value="commentText"
                :rows="3"
                :maxlength="2000"
                show-count
                placeholder="输入回复内容，@用户名 可提醒相关人员；支持从 AI 回复草稿一键填入"
              />
              <div class="comment-editor-foot">
                <a-checkbox v-if="userStore.hasPerm('ticket:comment:internal')" v-model:checked="commentInternal">
                  内部备注（仅内部人员可见，不通知报单人）
                </a-checkbox>
                <a-button type="primary" :loading="commentSubmitting" @click="submitComment">
                  <SendOutlined /> 发送
                </a-button>
              </div>
            </div>
          </a-card>

          <a-card :bordered="false" title="处理时间线">
            <a-empty v-if="!(ticket.logs || []).length" description="暂无处理记录" :image-style="{ height: '40px' }" />
            <div class="timeline-wrap">
              <a-timeline v-if="(ticket.logs || []).length">
                <a-timeline-item v-for="log in ticket.logs" :key="log.id" :color="logColor(log.operation)">
                  <div class="log-title">
                    <span style="font-weight: 500">{{ log.operationName || log.operation }}</span>
                    <span class="text-muted" style="margin-left: 8px; font-size: 12px">
                      {{ log.operatorName || '系统' }} · {{ formatTime(log.createTime) }}
                    </span>
                  </div>
                  <div v-if="log.remark" class="text-muted" style="font-size: 12px; margin-top: 2px">{{ log.remark }}</div>
                </a-timeline-item>
              </a-timeline>
            </div>
          </a-card>
        </a-col>

        <a-col :xs="24" :lg="9">
          <!-- SLA 卡片 -->
          <a-card :bordered="false" class="sla-card" style="margin-bottom: 16px">
            <div class="sla-row">
              <div>
                <div class="text-muted" style="font-size: 12px">SLA 状态</div>
                <a-tag :color="slaMeta(ticket.slaStatus).color" style="margin-top: 4px; font-size: 14px; padding: 2px 10px">
                  {{ slaMeta(ticket.slaStatus).label }}
                </a-tag>
              </div>
              <div style="text-align: right">
                <div class="text-muted" style="font-size: 12px">截止时间</div>
                <div style="font-weight: 600; margin-top: 4px">{{ formatTime(ticket.dueTime) }}</div>
              </div>
            </div>
            <div v-if="ticket.dueTime && ticket.status < 3" class="sla-countdown" :class="{ danger: ticket.slaStatus === 2 }">
              <FieldTimeOutlined /> {{ slaCountdown(ticket.dueTime) }}
            </div>
            <div v-if="ticket.satisfaction" class="sla-rate">
              <span class="text-muted" style="font-size: 12px; margin-right: 8px">满意度</span>
              <a-rate :value="ticket.satisfaction" disabled />
              <a-tag v-if="ticket.satisfactionTags" style="margin-left: 8px">{{ ticket.satisfactionTags }}</a-tag>
            </div>
          </a-card>

          <!-- 工单属性 -->
          <a-card :bordered="false" title="工单属性" size="small" style="margin-bottom: 16px">
            <a-descriptions :column="1" size="small">
              <a-descriptions-item label="报单人">
                {{ ticket.creatorName || '-' }}
                <span class="text-muted" style="font-size: 12px">（{{ formatTime(ticket.createTime) }}）</span>
              </a-descriptions-item>
              <a-descriptions-item label="处理人">{{ ticket.handlerName || '未指派' }}</a-descriptions-item>
              <a-descriptions-item label="处理组">{{ ticket.groupName || '未分组' }}</a-descriptions-item>
              <a-descriptions-item label="AI 分类">
                <span v-if="ticket.category">{{ ticket.category }}</span>
                <span v-else class="text-muted">待分类</span>
                <a-tag v-if="ticket.categoryConfidence != null" color="blue" style="margin-left: 6px">
                  置信度 {{ percent(ticket.categoryConfidence) }}
                </a-tag>
                <a-tag v-if="ticket.aiSuggestedGroup" style="margin-left: 6px">
                  推荐组 #{{ ticket.aiSuggestedGroup }}
                </a-tag>
              </a-descriptions-item>
              <a-descriptions-item label="首次响应">{{ formatTime(ticket.firstResponseTime) }}</a-descriptions-item>
              <a-descriptions-item label="解决时间">{{ formatTime(ticket.resolvedTime) }}</a-descriptions-item>
              <a-descriptions-item label="重开次数">{{ ticket.reopenCount ?? 0 }}</a-descriptions-item>
              <a-descriptions-item label="来源">{{ ticket.source || 'WEB' }}</a-descriptions-item>
              <a-descriptions-item v-if="ticket.catalogName" label="服务目录">{{ ticket.catalogName }}</a-descriptions-item>
            </a-descriptions>
          </a-card>

          <!-- AI 助手面板 -->
          <a-card v-if="userStore.hasPerm('chat:use')" :bordered="false" title="AI 数字员工" size="small" style="margin-bottom: 16px">
            <template #extra>
              <a-tag color="purple">RAG + DeepSeek</a-tag>
            </template>
            <a-space wrap style="margin-bottom: 12px">
              <a-button size="small" :loading="aiLoading.suggestion" @click="loadSuggestion">
                <BulbOutlined /> 处理建议
              </a-button>
              <a-button size="small" :loading="aiLoading.similar" @click="loadSimilar">
                <HistoryOutlined /> 相似工单
              </a-button>
              <a-button size="small" :loading="aiLoading.summary" @click="loadSummary">
                <FileTextOutlined /> 生成摘要
              </a-button>
              <a-button size="small" :loading="aiLoading.draft" @click="loadDraft">
                <EditOutlined /> 回复草稿
              </a-button>
            </a-space>

            <div v-if="ticket.aiSummary" class="ai-block">
              <div class="ai-block-title">AI 摘要</div>
              <div class="text-pre">{{ ticket.aiSummary }}</div>
            </div>

            <div v-if="ai.suggestion" class="ai-block">
              <div class="ai-block-title">处理建议 <a-tag v-if="ai.suggestionMock" style="margin-left: 6px">Mock</a-tag></div>
              <div class="text-pre">{{ ai.suggestion }}</div>
              <template v-if="(ai.steps || []).length">
                <div class="ai-block-title" style="margin-top: 8px">建议步骤</div>
                <ol class="ai-steps">
                  <li v-for="(s, idx) in ai.steps" :key="idx">{{ s }}</li>
                </ol>
              </template>
              <template v-if="(ai.sources || []).length">
                <div class="ai-block-title" style="margin-top: 8px">知识库引用</div>
                <div v-for="(src, idx) in ai.sources" :key="idx" class="ai-source">
                  <FileTextOutlined /> {{ src.doc_name }}
                  <span class="text-muted">· 片段 {{ src.chunk_index }} · 相关度 {{ Number(src.score || 0).toFixed(3) }}</span>
                  <div v-if="src.snippet" class="text-muted" style="font-size: 12px">{{ src.snippet }}</div>
                </div>
              </template>
            </div>

            <div v-if="ai.similar.length" class="ai-block">
              <div class="ai-block-title">相似已解决工单</div>
              <div v-for="(s, idx) in ai.similar" :key="idx" class="ai-source">
                <a v-if="s.ticket_id" class="clickable" @click="router.push(`/tickets/${s.ticket_id}`)">
                  #{{ s.ticket_id }} {{ s.title }}
                </a>
                <span v-else>{{ s.title }}</span>
                <span v-if="s.score != null" class="text-muted"> · 相似度 {{ Number(s.score).toFixed(3) }}</span>
                <div v-if="s.content" class="text-muted" style="font-size: 12px">{{ s.content }}</div>
              </div>
            </div>

            <div v-if="ai.draft" class="ai-block">
              <div class="ai-block-title">
                回复草稿
                <a-tag v-if="ai.draftMock" style="margin-left: 6px">Mock</a-tag>
                <a-button type="link" size="small" style="float: right" @click="applyDraft">填入回复框</a-button>
              </div>
              <div class="text-pre">{{ ai.draft }}</div>
            </div>

            <div v-if="!ticket.aiSummary && !ai.suggestion && !ai.similar.length && !ai.draft" class="text-muted" style="font-size: 12px">
              点击上方按钮，AI 会结合知识库与历史工单给出辅助结论。
            </div>
          </a-card>
        </a-col>
      </a-row>
    </a-spin>

    <!-- 动作弹窗：指派/转派/解决/验收/驳回/关闭/重开/评价 -->
    <a-modal
      v-model:open="actionOpen"
      :title="actionTitle"
      :confirm-loading="acting"
      @ok="submitAction"
    >
      <a-form layout="vertical">
        <template v-if="actionMode === 'assign' || actionMode === 'transfer'">
          <a-form-item label="工程师">
            <a-select
              v-model:value="actionForm.handlerId"
              placeholder="选择工程师（与处理组至少填一项）"
              allow-clear
              show-search
              option-filter-prop="label"
            >
              <a-select-option v-for="u in engineers" :key="u.id" :value="u.id" :label="u.nickname || u.username">
                {{ u.nickname || u.username }}（{{ u.deptName || '未分组' }}）
              </a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item label="处理组">
            <a-select v-model:value="actionForm.groupId" placeholder="选择处理组" allow-clear>
              <a-select-option v-for="d in depts" :key="d.id" :value="d.id">{{ d.name }}</a-select-option>
            </a-select>
          </a-form-item>
        </template>
        <template v-if="actionMode === 'rate'">
          <a-form-item label="满意度评分">
            <a-rate v-model:value="actionForm.satisfaction" />
          </a-form-item>
          <a-form-item label="评价标签（可选）">
            <a-select v-model:value="actionForm.tags" mode="tags" placeholder="例如：响应迅速、解决彻底" :max-tag-count="3" />
          </a-form-item>
        </template>
        <a-form-item v-else :label="actionMode === 'rate' ? '' : '备注'">
          <a-textarea
            v-if="actionMode !== 'rate'"
            v-model:value="actionForm.remark"
            :rows="3"
            :maxlength="500"
            show-count
            :placeholder="remarkPlaceholder"
          />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import {
  ArrowLeftOutlined,
  ThunderboltOutlined,
  UserAddOutlined,
  SwapOutlined,
  CheckOutlined,
  CheckCircleOutlined,
  CloseCircleOutlined,
  RollbackOutlined,
  StarOutlined,
  RobotOutlined,
  PaperClipOutlined,
  FileOutlined,
  SendOutlined,
  FieldTimeOutlined,
  BulbOutlined,
  HistoryOutlined,
  FileTextOutlined,
  EditOutlined,
} from '@ant-design/icons-vue'
import { useUserStore } from '@/stores/user'
import { deptApi, ticketApi, userApi } from '@/api'
import {
  formatTime,
  percent,
  priorityMeta,
  roleMeta,
  slaCountdown,
  slaMeta,
  statusMeta,
} from '@/utils/format'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const ticketId = computed(() => Number(route.params.id))
const ticket = ref<any>(null)
const comments = ref<any[]>([])
const loading = ref(false)
const acting = ref(false)
const classifying = ref(false)
const uploading = ref(false)
const commentText = ref('')
const commentInternal = ref(false)
const commentSubmitting = ref(false)

const depts = ref<any[]>([])
const engineers = ref<any[]>([])

const currentUserId = computed(() => userStore.user?.id)
const isCreator = computed(() => ticket.value && ticket.value.creatorId === currentUserId.value)
const isHandler = computed(() => ticket.value && ticket.value.handlerId === currentUserId.value)
const isManager = computed(() => userStore.isManager)

// ---------- 按钮可见性（权限点 + 状态 + 归属，最终以后端校验为准） ----------
const canGrab = computed(
  () => ticket.value?.status === 0 && !ticket.value?.handlerId && userStore.hasPerm('ticket:grab')
)
const canAssign = computed(() => ticket.value?.status === 0 && userStore.hasPerm('ticket:assign'))
const canTransfer = computed(
  () => [0, 1].includes(ticket.value?.status) && userStore.hasPerm('ticket:transfer')
)
const canResolve = computed(
  () =>
    ticket.value?.status === 1 &&
    userStore.hasPerm('ticket:resolve') &&
    (isManager.value || isHandler.value)
)
const canAccept = computed(
  () =>
    ticket.value?.status === 2 &&
    userStore.hasPerm('ticket:accept') &&
    (isManager.value || isCreator.value)
)
const canReject = computed(() => canAccept.value)
const canClose = computed(
  () =>
    [0, 3].includes(ticket.value?.status) &&
    userStore.hasPerm('ticket:close') &&
    (isManager.value || isCreator.value)
)
const canReopen = computed(
  () =>
    [3, 4].includes(ticket.value?.status) &&
    userStore.hasPerm('ticket:reopen') &&
    (isManager.value || isCreator.value)
)
const canRate = computed(
  () =>
    [3, 4].includes(ticket.value?.status) &&
    !ticket.value?.satisfaction &&
    (isManager.value || isCreator.value)
)
const canClassify = computed(
  () => userStore.hasPerm('ticket:update') || userStore.hasPerm('ticket:resolve')
)
const canUpload = computed(
  () => isManager.value || isCreator.value || isHandler.value
)

// ---------- 数据加载 ----------
async function load() {
  if (!ticketId.value) return
  loading.value = true
  try {
    const [detail, cmts] = await Promise.all([ticketApi.detail(ticketId.value), ticketApi.comments(ticketId.value)])
    ticket.value = detail
    comments.value = cmts || []
  } finally {
    loading.value = false
  }
}

async function loadOptions() {
  try {
    const [d, u] = await Promise.all([deptApi.list(), userApi.options({ role: 2 })])
    depts.value = (d || []).filter((x: any) => x.enabled === 1)
    engineers.value = (u as any[]) || []
  } catch (e) {
    // 忽略下拉失败
  }
}

function goBack() {
  router.back()
}

// ---------- 抢单 ----------
async function onGrab() {
  acting.value = true
  try {
    await ticketApi.grab(ticketId.value)
    message.success('抢单成功')
    await load()
  } finally {
    acting.value = false
  }
}

// ---------- 动作弹窗 ----------
type ActionMode = 'assign' | 'transfer' | 'resolve' | 'accept' | 'reject' | 'close' | 'reopen' | 'rate'
const actionOpen = ref(false)
const actionMode = ref<ActionMode>('assign')
const actionForm = reactive<{
  handlerId?: number
  groupId?: number
  remark: string
  satisfaction: number
  tags: string[]
}>({ handlerId: undefined, groupId: undefined, remark: '', satisfaction: 5, tags: [] })

const ACTION_TITLES: Record<ActionMode, string> = {
  assign: '指派工单',
  transfer: '转派工单',
  resolve: '提交解决',
  accept: '验收通过',
  reject: '驳回验收',
  close: '关闭工单',
  reopen: '重开工单',
  rate: '满意度评价',
}

const actionTitle = computed(() => {
  if (actionMode.value === 'close' && ticket.value?.status === 0) return '取消工单'
  return ACTION_TITLES[actionMode.value]
})

const remarkPlaceholder = computed(() => {
  switch (actionMode.value) {
    case 'resolve':
      return '请填写解决方案与验证方式，便于报单人验收'
    case 'reject':
      return '请说明驳回原因（必填建议）'
    case 'reopen':
      return '请说明重开原因'
    case 'close':
      return '关闭/取消说明（可选）'
    default:
      return '备注（可选）'
  }
})

function openAction(mode: ActionMode) {
  actionMode.value = mode
  actionForm.handlerId = undefined
  actionForm.groupId = undefined
  actionForm.remark = ''
  actionForm.satisfaction = 5
  actionForm.tags = []
  actionOpen.value = true
}

async function submitAction() {
  const mode = actionMode.value
  const id = ticketId.value
  if ((mode === 'assign' || mode === 'transfer') && !actionForm.handlerId && !actionForm.groupId) {
    message.warning('请选择工程师或处理组')
    return
  }
  if (mode === 'rate' && !actionForm.satisfaction) {
    message.warning('请选择评分')
    return
  }
  acting.value = true
  try {
    switch (mode) {
      case 'assign':
        await ticketApi.assign(id, {
          handlerId: actionForm.handlerId,
          groupId: actionForm.groupId,
          remark: actionForm.remark || undefined,
        })
        message.success('指派成功')
        break
      case 'transfer':
        await ticketApi.transfer(id, {
          handlerId: actionForm.handlerId,
          groupId: actionForm.groupId,
          remark: actionForm.remark || undefined,
        })
        message.success('转派成功')
        break
      case 'resolve':
        await ticketApi.resolve(id, actionForm.remark || undefined)
        message.success('已提交解决，等待报单人验收')
        break
      case 'accept':
        await ticketApi.accept(id, actionForm.remark || undefined)
        message.success('验收通过')
        break
      case 'reject':
        await ticketApi.reject(id, actionForm.remark || undefined)
        message.success('已驳回，工单回到处理中')
        break
      case 'close':
        await ticketApi.close(id, actionForm.remark || undefined)
        message.success(ticket.value?.status === 0 ? '工单已取消' : '工单已关闭')
        break
      case 'reopen':
        await ticketApi.reopen(id, actionForm.remark || undefined)
        message.success('工单已重新打开')
        break
      case 'rate':
        await ticketApi.rate(id, {
          satisfaction: actionForm.satisfaction,
          tags: actionForm.tags.join(','),
        })
        message.success('感谢您的评价')
        break
    }
    actionOpen.value = false
    await load()
  } finally {
    acting.value = false
  }
}

async function onClassify() {
  classifying.value = true
  try {
    await ticketApi.classify(ticketId.value)
    message.success('AI 分类已更新')
    await load()
  } finally {
    classifying.value = false
  }
}

// ---------- 附件 ----------
async function onUpload(file: File) {
  uploading.value = true
  try {
    await ticketApi.uploadAttachment(ticketId.value, file)
    message.success('附件上传成功')
    await load()
  } finally {
    uploading.value = false
  }
  // 返回 false 阻止组件内置上传行为，由业务层自行调用接口
  return false
}

async function downloadAttachment(a: any) {
  const blob: any = await ticketApi.downloadAttachment(a.id)
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = a.fileName || `attachment-${a.id}`
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  URL.revokeObjectURL(url)
}

// ---------- 评论 ----------
async function submitComment() {
  const content = commentText.value.trim()
  if (!content) {
    message.warning('请输入回复内容')
    return
  }
  commentSubmitting.value = true
  try {
    await ticketApi.addComment(ticketId.value, { content, internal: commentInternal.value })
    message.success(commentInternal.value ? '内部备注已保存' : '回复已发送')
    commentText.value = ''
    commentInternal.value = false
    comments.value = await ticketApi.comments(ticketId.value)
  } finally {
    commentSubmitting.value = false
  }
}

// ---------- AI 面板 ----------
const aiLoading = reactive({ suggestion: false, similar: false, summary: false, draft: false })
const ai = reactive<{
  suggestion: string
  steps: string[]
  sources: any[]
  similar: any[]
  draft: string
  suggestionMock: boolean
  draftMock: boolean
}>({ suggestion: '', steps: [], sources: [], similar: [], draft: '', suggestionMock: false, draftMock: false })

async function loadSuggestion() {
  aiLoading.suggestion = true
  try {
    const res: any = await ticketApi.aiSuggestion(ticketId.value)
    ai.suggestion = res.suggestion || ''
    ai.steps = res.steps || []
    ai.sources = res.sources || []
    ai.suggestionMock = !!res.mock
    if ((res.similar || []).length) {
      ai.similar = res.similar.map((s: any) => ({ ticket_id: s.ticketId, title: s.title }))
    }
  } finally {
    aiLoading.suggestion = false
  }
}

async function loadSimilar() {
  aiLoading.similar = true
  try {
    const res: any = await ticketApi.aiSimilar(ticketId.value)
    ai.similar = res || []
  } finally {
    aiLoading.similar = false
  }
}

async function loadSummary() {
  aiLoading.summary = true
  try {
    const res: any = await ticketApi.aiSummary(ticketId.value)
    if (res?.summary) ticket.value.aiSummary = res.summary
    message.success('摘要已生成并保存')
  } finally {
    aiLoading.summary = false
  }
}

async function loadDraft() {
  aiLoading.draft = true
  try {
    const res: any = await ticketApi.aiReplyDraft(ticketId.value)
    ai.draft = res.draft || ''
    ai.draftMock = !!res.mock
  } finally {
    aiLoading.draft = false
  }
}

function applyDraft() {
  commentText.value = ai.draft
  message.success('已填入回复框，可修改后发送')
  window.scrollTo({ top: document.body.scrollHeight, behavior: 'smooth' })
}

// 处理记录时间线颜色：关键节点高亮
function logColor(op: string) {
  if (op === 'CREATE') return 'blue'
  if (op === 'RESOLVE' || op === 'ACCEPT' || op === 'RATE') return 'green'
  if (op === 'REJECT' || op === 'REOPEN') return 'orange'
  if (op === 'CLOSE' || op === 'CANCEL') return 'gray'
  return 'blue'
}

watch(
  () => route.params.id,
  (val) => {
    if (val) {
      ai.suggestion = ''
      ai.steps = []
      ai.sources = []
      ai.similar = []
      ai.draft = ''
      load()
    }
  }
)

onMounted(() => {
  load()
  loadOptions()
})
</script>

<style scoped>
.attachment-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 0;
  font-size: 13px;
}

.attachment-item a {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.comment-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
  flex-wrap: wrap;
}

.comment-author {
  font-weight: 500;
  font-size: 13px;
}

.comment-time {
  font-size: 12px;
  margin-left: auto;
}

.comment-content {
  padding-left: 34px;
  font-size: 13px;
}

.comment-content.internal {
  background: #fff7e6;
  border-left: 3px solid #fa8c16;
  padding: 8px 12px;
  border-radius: 4px;
  margin-left: 34px;
}

.comment-editor {
  margin-top: 16px;
  padding-top: 16px;
  border-top: 1px dashed #e8e8e8;
}

.comment-editor-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 10px;
  gap: 12px;
  flex-wrap: wrap;
}

.sla-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.sla-countdown {
  margin-top: 12px;
  font-size: 13px;
  color: #1677ff;
  font-weight: 500;
}

.sla-countdown.danger {
  color: #ff4d4f;
}

.sla-rate {
  margin-top: 12px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
}

.ai-block {
  background: #fafafa;
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 10px;
  font-size: 13px;
}

.ai-block-title {
  font-weight: 600;
  margin-bottom: 6px;
  font-size: 12px;
  color: rgba(0, 0, 0, 0.65);
}

.ai-steps {
  margin: 0;
  padding-left: 18px;
}

.ai-source {
  font-size: 12px;
  padding: 4px 0;
  border-bottom: 1px dashed #eee;
}

.ai-source:last-child {
  border-bottom: none;
}

.log-title {
  font-size: 13px;
}
</style>
