<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h2 class="page-title">{{ isPool ? '抢单池' : '工单中心' }}</h2>
        <div class="page-subtitle">
          {{ isPool ? '本组或未分组的待处理工单，先抢先得；抢单成功后自动进入「处理中」' : '按角色与处理组自动隔离数据范围，支持筛选、批量指派与快速预览' }}
        </div>
      </div>
      <a-space>
        <a-button :loading="loading" @click="load"><ReloadOutlined /> 刷新</a-button>
        <a-button v-if="canAssign && selectedKeys.length" type="primary" ghost @click="batchAssignOpen = true">
          <UserSwitchOutlined /> 批量指派（{{ selectedKeys.length }}）
        </a-button>
        <a-button v-if="!isPool && userStore.hasPerm('ticket:create')" type="primary" @click="createOpen = true">
          <PlusOutlined /> 新建工单
        </a-button>
      </a-space>
    </div>

    <a-card :bordered="false" class="filter-card">
      <a-form layout="inline" :model="query" @finish="onSearch">
        <a-form-item label="关键词">
          <a-input v-model:value="query.keyword" placeholder="标题前缀" allow-clear style="width: 180px" />
        </a-form-item>
        <a-form-item label="状态">
          <a-select v-model:value="query.status" placeholder="全部" allow-clear style="width: 110px">
            <a-select-option v-for="s in STATUS_OPTIONS" :key="s.value" :value="s.value">{{ s.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="优先级">
          <a-select v-model:value="query.priority" placeholder="全部" allow-clear style="width: 100px">
            <a-select-option v-for="p in PRIORITY_OPTIONS" :key="p.value" :value="p.value">{{ p.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="SLA">
          <a-select v-model:value="query.slaStatus" placeholder="全部" allow-clear style="width: 100px">
            <a-select-option v-for="s in SLA_OPTIONS" :key="s.value" :value="s.value">{{ s.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="分类">
          <a-select v-model:value="query.category" placeholder="全部" allow-clear style="width: 130px">
            <a-select-option v-for="c in CATEGORY_OPTIONS" :key="c" :value="c">{{ c }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item v-if="userStore.hasAnyPerm(['ticket:view:all', 'ticket:view:group']) && !isPool" label="数据范围">
          <a-select v-model:value="query.scope" style="width: 120px">
            <a-select-option v-if="userStore.hasPerm('ticket:view:all')" value="all">全部</a-select-option>
            <a-select-option v-if="userStore.hasAnyPerm(['ticket:view:all', 'ticket:view:group'])" value="group">本组</a-select-option>
            <a-select-option value="mine">与我相关</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item v-if="userStore.isManager && !isPool" label="处理组">
          <a-select v-model:value="query.groupId" placeholder="全部" allow-clear style="width: 140px">
            <a-select-option v-for="d in depts" :key="d.id" :value="d.id">{{ d.name }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item>
          <a-space>
            <a-button type="primary" html-type="submit"><SearchOutlined /> 查询</a-button>
            <a-button @click="onReset">重置</a-button>
          </a-space>
        </a-form-item>
      </a-form>
    </a-card>

    <a-card :bordered="false">
      <a-table
        :columns="columns"
        :data-source="rows"
        :loading="loading"
        :pagination="pagination"
        :row-selection="rowSelection"
        :row-key="(r: any) => r.id"
        size="middle"
        @change="onTableChange"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'title'">
            <div class="ticket-title-cell">
              <a class="clickable" @click="router.push(`/tickets/${record.id}`)">{{ record.title }}</a>
              <span class="ticket-id">#{{ record.id }}</span>
              <a-tag v-if="record.parentId" color="blue" style="margin-left: 4px">子任务</a-tag>
              <a-tag v-if="record.mergeIntoId" style="margin-left: 4px">已合并至 #{{ record.mergeIntoId }}</a-tag>
              <a-tag v-if="record.source === 'ALERT'" color="red" style="margin-left: 4px">告警</a-tag>
            </div>
            <div v-if="record.aiSummary" class="ticket-summary">{{ record.aiSummary }}</div>
          </template>
          <template v-else-if="column.key === 'status'">
            <a-tag :color="statusMeta(record.status).color">{{ statusMeta(record.status).label }}</a-tag>
          </template>
          <template v-else-if="column.key === 'priority'">
            <a-tag :color="priorityMeta(record.priority).color">{{ priorityMeta(record.priority).label }}</a-tag>
          </template>
          <template v-else-if="column.key === 'slaStatus'">
            <a-tag :color="slaMeta(record.slaStatus).color">{{ slaMeta(record.slaStatus).label }}</a-tag>
            <div v-if="record.dueTime && record.status < 3" class="sla-tip">{{ slaCountdown(record.dueTime) }}</div>
          </template>
          <template v-else-if="column.key === 'category'">
            <a-tag v-if="record.category" color="geekblue">{{ record.category }}</a-tag>
            <span v-else class="text-muted">待分类</span>
          </template>
          <template v-else-if="column.key === 'handlerName'">
            <span v-if="record.handlerName">{{ record.handlerName }}</span>
            <span v-else class="text-muted">未指派</span>
          </template>
          <template v-else-if="column.key === 'groupName'">
            <span v-if="record.groupName">{{ record.groupName }}</span>
            <span v-else class="text-muted">未分组</span>
          </template>
          <template v-else-if="column.key === 'createTime'">
            {{ formatTime(record.createTime, 'MM-DD HH:mm') }}
          </template>
          <template v-else-if="column.key === 'action'">
            <a-space :size="4">
              <a-button type="link" size="small" @click="openPreview(record.id)">预览</a-button>
              <a-button type="link" size="small" @click="router.push(`/tickets/${record.id}`)">详情</a-button>
              <a-button
                v-if="isPool"
                type="primary"
                size="small"
                :loading="grabbingId === record.id"
                @click="onGrab(record)"
              >
                抢单
              </a-button>
            </a-space>
          </template>
        </template>
        <template #emptyText>
          <a-empty :description="isPool ? '抢单池暂无待处理工单' : '暂无工单'" />
        </template>
      </a-table>
    </a-card>

    <!-- 快速预览抽屉 -->
    <a-drawer v-model:open="previewOpen" title="工单快速预览" width="560px">
      <a-spin :spinning="previewLoading">
        <template v-if="preview">
          <div style="margin-bottom: 12px">
            <a-space wrap>
              <a-tag :color="statusMeta(preview.status).color">{{ statusMeta(preview.status).label }}</a-tag>
              <a-tag :color="priorityMeta(preview.priority).color">{{ priorityMeta(preview.priority).label }}</a-tag>
              <a-tag :color="slaMeta(preview.slaStatus).color">SLA {{ slaMeta(preview.slaStatus).label }}</a-tag>
              <a-tag v-if="preview.category" color="geekblue">{{ preview.category }}</a-tag>
            </a-space>
          </div>
          <h3 style="margin: 8px 0">{{ preview.title }}</h3>
          <div class="text-muted" style="font-size: 12px; margin-bottom: 16px">
            #{{ preview.id }} · 报单人 {{ preview.creatorName || '-' }} · 处理人 {{ preview.handlerName || '未指派' }} ·
            {{ preview.groupName || '未分组' }} · 创建于 {{ formatTime(preview.createTime) }}
          </div>
          <a-card size="small" title="问题描述" style="margin-bottom: 16px">
            <div class="text-pre">{{ preview.description }}</div>
          </a-card>
          <a-card v-if="preview.aiSummary" size="small" title="AI 摘要" style="margin-bottom: 16px">
            <div class="text-pre">{{ preview.aiSummary }}</div>
          </a-card>
          <a-descriptions size="small" :column="2" bordered>
            <a-descriptions-item label="SLA 截止">{{ formatTime(preview.dueTime) }}</a-descriptions-item>
            <a-descriptions-item label="首次响应">{{ formatTime(preview.firstResponseTime) }}</a-descriptions-item>
            <a-descriptions-item label="解决时间">{{ formatTime(preview.resolvedTime) }}</a-descriptions-item>
            <a-descriptions-item label="重开次数">{{ preview.reopenCount ?? 0 }}</a-descriptions-item>
            <a-descriptions-item label="附件数">{{ (preview.attachments || []).length }}</a-descriptions-item>
            <a-descriptions-item label="处理记录">{{ (preview.logs || []).length }} 条</a-descriptions-item>
          </a-descriptions>
          <div style="margin-top: 20px; text-align: right">
            <a-space>
              <a-button v-if="isPool" type="primary" :loading="grabbingId === preview.id" @click="onGrab(preview)">
                抢单
              </a-button>
              <a-button type="primary" @click="goDetail(preview.id)">进入完整详情</a-button>
            </a-space>
          </div>
        </template>
      </a-spin>
    </a-drawer>

    <!-- 批量指派 -->
    <a-modal v-model:open="batchAssignOpen" title="批量指派工单" :confirm-loading="assigning" @ok="doBatchAssign">
      <a-alert
        type="warning"
        show-icon
        style="margin-bottom: 12px"
        :message="`已选择 ${selectedKeys.length} 条工单，仅「待处理」状态会被指派，其余自动跳过`"
      />
      <a-form layout="vertical">
        <a-form-item label="指派给工程师">
          <a-select v-model:value="batchHandlerId" placeholder="请选择工程师" allow-clear show-search option-filter-prop="label">
            <a-select-option v-for="u in engineers" :key="u.id" :value="u.id" :label="u.nickname || u.username">
              {{ u.nickname || u.username }}（{{ u.deptName || '未分组' }}）
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="备注（可选）">
          <a-input v-model:value="batchRemark" placeholder="指派说明" :maxlength="200" />
        </a-form-item>
      </a-form>
    </a-modal>

    <TicketCreateModal v-model:open="createOpen" @created="onCreated" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import {
  PlusOutlined,
  ReloadOutlined,
  SearchOutlined,
  UserSwitchOutlined,
} from '@ant-design/icons-vue'
import { useUserStore } from '@/stores/user'
import { useGrabStore } from '@/stores/grab'
import { deptApi, ticketApi, userApi } from '@/api'
import {
  CATEGORY_OPTIONS,
  PRIORITY_OPTIONS,
  SLA_OPTIONS,
  STATUS_OPTIONS,
  formatTime,
  priorityMeta,
  slaCountdown,
  slaMeta,
  statusMeta,
} from '@/utils/format'
import TicketCreateModal from '@/components/TicketCreateModal.vue'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const grabStore = useGrabStore()

// 工单中心与抢单池复用同一页面，通过路由 meta.pool 区分
const isPool = computed(() => route.name === 'Pool' || !!route.meta.pool)
const canAssign = computed(() => !isPool.value && userStore.hasPerm('ticket:assign'))

const loading = ref(false)
const rows = ref<any[]>([])
const depts = ref<any[]>([])
const engineers = ref<any[]>([])
const createOpen = ref(false)
const selectedKeys = ref<number[]>([])

const query = reactive<{
  keyword: string
  status?: number
  priority?: number
  slaStatus?: number
  category?: string
  scope?: string
  groupId?: number
  page: number
  size: number
}>({ keyword: '', page: 1, size: 10 })

const pagination = reactive({
  current: 1,
  pageSize: 10,
  total: 0,
  showSizeChanger: true,
  showTotal: (total: number) => `共 ${total} 条`,
})

const baseColumns = [
  { title: '工单', key: 'title', ellipsis: true },
  { title: '状态', key: 'status', width: 92 },
  { title: '优先级', key: 'priority', width: 80 },
  { title: '分类', key: 'category', width: 110 },
  { title: '处理人', key: 'handlerName', width: 100 },
  { title: '处理组', key: 'groupName', width: 110 },
  { title: 'SLA', key: 'slaStatus', width: 110 },
  { title: '创建时间', key: 'createTime', width: 110 },
  { title: '操作', key: 'action', width: 160, fixed: 'right' as const },
]

const columns = computed(() => baseColumns)

const rowSelection = computed(() => {
  if (!canAssign.value) return undefined
  return {
    selectedRowKeys: selectedKeys.value,
    onChange: (keys: (number | string)[]) => {
      selectedKeys.value = keys.map((k) => Number(k))
    },
  }
})

async function load(silent = false) {
  // silent 用于抢单池定时静默刷新，避免每 10 秒整表 loading 闪烁
  if (!silent) loading.value = true
  try {
    const params: any = {
      page: query.page,
      size: query.size,
      keyword: query.keyword?.trim() || undefined,
      status: query.status,
      priority: query.priority,
      slaStatus: query.slaStatus,
      category: query.category,
      groupId: query.groupId,
    }
    let data: any
    if (isPool.value) {
      data = await ticketApi.pool(params)
    } else {
      if (query.scope) params.scope = query.scope
      data = await ticketApi.page(params)
    }
    rows.value = data.records || []
    pagination.total = Number(data.total || 0)
    pagination.current = Number(data.page || query.page)
    pagination.pageSize = Number(data.size || query.size)
  } finally {
    if (!silent) loading.value = false
  }
}

function onSearch() {
  query.page = 1
  load()
}

function onReset() {
  query.keyword = ''
  query.status = undefined
  query.priority = undefined
  query.slaStatus = undefined
  query.category = undefined
  query.scope = undefined
  query.groupId = undefined
  query.page = 1
  selectedKeys.value = []
  load()
}

function onTableChange(pag: any) {
  query.page = pag.current
  query.size = pag.pageSize
  load()
}

// ---------- 抢单 ----------
const grabbingId = ref<number | null>(null)
async function onGrab(row: any) {
  grabbingId.value = row.id
  try {
    await ticketApi.grab(row.id)
    // 抢单走 MQ 异步落库，立即刷新可能仍是待处理状态，故稍后再拉一次列表
    message.success('抢单成功，落库处理中…')
    previewOpen.value = false
    await load(true)
    setTimeout(() => load(true), 800)
  } catch (e) {
    // 并发被抢/抢单火爆/状态已变：刷新列表把过期行清掉，避免用户反复点同一张
    await load(true)
  } finally {
    grabbingId.value = null
  }
}

// ---------- 快速预览 ----------
const previewOpen = ref(false)
const previewLoading = ref(false)
const preview = ref<any>(null)
async function openPreview(id: number) {
  previewOpen.value = true
  previewLoading.value = true
  preview.value = null
  try {
    preview.value = await ticketApi.detail(id)
  } finally {
    previewLoading.value = false
  }
}
function goDetail(id: number) {
  previewOpen.value = false
  router.push(`/tickets/${id}`)
}

// ---------- 批量指派 ----------
const batchAssignOpen = ref(false)
const assigning = ref(false)
const batchHandlerId = ref<number | undefined>(undefined)
const batchRemark = ref('')
async function doBatchAssign() {
  if (!batchHandlerId.value) {
    message.warning('请选择工程师')
    return
  }
  assigning.value = true
  try {
    // 后端批量接口逐条独立事务执行，返回成功/失败明细，部分失败不影响已成功的工单
    const res: any = await ticketApi.batchAssign({
      ids: selectedKeys.value,
      handlerId: batchHandlerId.value,
      remark: batchRemark.value || undefined,
    })
    if (res.failed > 0) {
      const firstFail = (res.results || []).find((r: any) => !r.success)
      message.warning(
        `批量指派完成：成功 ${res.success} 条，失败 ${res.failed} 条${firstFail?.message ? `（如 #${firstFail.id}：${firstFail.message}）` : ''}`
      )
    } else {
      message.success(`批量指派完成：成功 ${res.success} 条`)
    }
    batchAssignOpen.value = false
    selectedKeys.value = []
    batchHandlerId.value = undefined
    batchRemark.value = ''
    await load()
  } finally {
    assigning.value = false
  }
}

function onCreated(ticket: any) {
  createOpen.value = false
  if (ticket?.id) {
    // 建单后直达详情，方便立即查看 AI 分类/推荐处理组结果与后续流转
    router.push(`/tickets/${ticket.id}`)
    return
  }
  load()
}

async function initOptions() {
  try {
    const [d, u] = await Promise.all([
      deptApi.list(),
      canAssign.value ? userApi.options({ role: 2 }) : Promise.resolve([]),
    ])
    depts.value = d || []
    engineers.value = (u as any[]) || []
  } catch (e) {
    // 下拉数据失败不影响列表
  }
}

// 同一组件在 /tickets 与 /pool 间切换时需重置筛选并重新加载
watch(
  () => route.name,
  () => {
    selectedKeys.value = []
    query.page = 1
    query.status = undefined
    load()
  }
)

// 抢单最终结果由后端 SSE 推送：成功/失败都给出明确结论并刷新列表
watch(
  () => grabStore.lastResult,
  (res) => {
    if (!res || !isPool.value) return
    if (res.success) {
      message.success(`工单 #${res.ticketId} 抢单成功，已进入你的处理中`)
    } else {
      message.error(res.message || `工单 #${res.ticketId} 抢单失败`)
    }
    load(true)
  }
)

let poolTimer: any = null

function onVisibilityChange() {
  // 切回标签页时补一次刷新，避免看到过期的抢单池
  if (document.visibilityState === 'visible') load(true).catch(() => {})
}

onMounted(() => {
  initOptions()
  load()
  // 抢单池高并发场景：每 10 秒静默刷新，已被别人抢走的工单自动消失
  poolTimer = setInterval(() => {
    if (isPool.value && document.visibilityState === 'visible' && !grabbingId.value) {
      load(true).catch(() => {})
    }
  }, 10000)
  document.addEventListener('visibilitychange', onVisibilityChange)
})

onUnmounted(() => {
  if (poolTimer) clearInterval(poolTimer)
  document.removeEventListener('visibilitychange', onVisibilityChange)
})
</script>

<style scoped>
.ticket-title-cell {
  display: flex;
  align-items: center;
  gap: 8px;
}

.ticket-id {
  color: rgba(0, 0, 0, 0.35);
  font-size: 12px;
}

.ticket-summary {
  font-size: 12px;
  color: rgba(0, 0, 0, 0.45);
  margin-top: 2px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 460px;
}

.sla-tip {
  font-size: 11px;
  color: rgba(0, 0, 0, 0.45);
  margin-top: 2px;
}
</style>
