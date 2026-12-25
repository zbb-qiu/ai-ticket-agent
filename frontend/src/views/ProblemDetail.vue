<template>
  <div class="page">
    <div class="page-header">
      <div>
        <a-space>
          <a-button size="small" @click="router.back()"><ArrowLeftOutlined /> 返回</a-button>
          <h2 class="page-title" style="margin: 0">{{ p?.code }} · {{ p?.title }}</h2>
          <a-tag v-if="p" :color="statusMeta(p.status).color">{{ statusMeta(p.status).label }}</a-tag>
          <a-tag v-if="p?.isKnownError === 1" color="volcano">已知错误</a-tag>
        </a-space>
      </div>
      <a-space v-if="p">
        <a-button v-if="canHandle && p.status === 0" type="primary" :loading="acting" @click="onClaim">
          <UserAddOutlined /> 认领分析
        </a-button>
        <a-button v-if="canHandle && p.status === 1" type="primary" :loading="acting" @click="openResolve">
          <CheckCircleOutlined /> 解决
        </a-button>
        <a-button v-if="canHandle && p.status === 2" :loading="acting" @click="onClose">关闭</a-button>
        <a-button v-if="canHandle && p.status === 2" :loading="acting" @click="onReopen">重开</a-button>
        <a-button v-if="userStore.hasPerm('problem:manage') && (p.status === 0 || p.status === 1)" danger @click="onCancel">
          取消
        </a-button>
        <a-button v-if="canHandle" @click="openEdit"><EditOutlined /> 编辑</a-button>
        <a-button v-if="canHandle && p.status >= 2" :loading="acting" @click="onToKb">
          <BookOutlined /> 沉淀为知识
        </a-button>
      </a-space>
    </div>

    <a-row :gutter="16">
      <a-col :xs="24" :lg="15">
        <a-card title="问题描述" :bordered="false" style="margin-bottom: 16px">
          <div class="text-pre">{{ p?.description || '-' }}</div>
        </a-card>

        <a-card title="根因分析与临时规避" :bordered="false" style="margin-bottom: 16px">
          <a-descriptions :column="1" size="small">
            <a-descriptions-item label="根因分析">
              <div class="text-pre">{{ p?.rootCause || '（尚未填写，认领并解决时填写）' }}</div>
            </a-descriptions-item>
            <a-descriptions-item label="临时规避方案">
              <div class="text-pre">{{ p?.workaround || '（无）' }}</div>
            </a-descriptions-item>
          </a-descriptions>
        </a-card>

        <a-card :bordered="false">
          <template #title>
            关联事件工单（{{ tickets.length }}）
            <a-button v-if="canHandle" type="link" size="small" @click="openLink">+ 关联工单</a-button>
          </template>
          <a-table :columns="ticketColumns" :data-source="tickets" row-key="id" size="small" :pagination="false">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'title'">
                <a @click="router.push(`/tickets/${record.id}`)">#{{ record.id }} {{ record.title }}</a>
              </template>
              <template v-else-if="column.key === 'priority'">
                <a-tag :color="priorityMeta(record.priority).color">{{ priorityMeta(record.priority).label }}</a-tag>
              </template>
              <template v-else-if="column.key === 'action'">
                <a-popconfirm v-if="canHandle" title="取消该工单与问题的关联？" @confirm="onUnlink(record.id)">
                  <a-button type="link" size="small" danger>移除</a-button>
                </a-popconfirm>
              </template>
            </template>
          </a-table>
        </a-card>
      </a-col>

      <a-col :xs="24" :lg="9">
        <a-card title="问题属性" :bordered="false">
          <a-descriptions :column="1" size="small">
            <a-descriptions-item label="编号">{{ p?.code }}</a-descriptions-item>
            <a-descriptions-item label="优先级">
              <a-tag :color="priorityMeta(p?.priority ?? 1).color">{{ priorityMeta(p?.priority ?? 1).label }}</a-tag>
            </a-descriptions-item>
            <a-descriptions-item label="分类">{{ p?.category || '-' }}</a-descriptions-item>
            <a-descriptions-item label="创建人">{{ creatorName || '-' }}</a-descriptions-item>
            <a-descriptions-item label="处理人">{{ assigneeName || '未认领' }}</a-descriptions-item>
            <a-descriptions-item label="创建时间">{{ formatTime(p?.createTime) }}</a-descriptions-item>
            <a-descriptions-item label="解决时间">{{ formatTime(p?.resolvedTime) }}</a-descriptions-item>
            <a-descriptions-item label="已知错误">{{ p?.isKnownError === 1 ? '是' : '否' }}</a-descriptions-item>
          </a-descriptions>
        </a-card>
      </a-col>
    </a-row>

    <a-modal v-model:open="resolveOpen" title="解决问题单" :confirm-loading="acting" @ok="onResolve">
      <a-form layout="vertical">
        <a-form-item label="根因分析" required>
          <a-textarea v-model:value="resolveForm.rootCause" :rows="3" placeholder="描述问题产生的根本原因" />
        </a-form-item>
        <a-form-item label="临时规避方案">
          <a-textarea v-model:value="resolveForm.workaround" :rows="3" placeholder="在根治前可用的临时方案" />
        </a-form-item>
        <a-form-item>
          <a-checkbox v-model:checked="resolveForm.knownError">标记为已知错误（Known Error）</a-checkbox>
        </a-form-item>
      </a-form>
    </a-modal>

    <a-modal v-model:open="editOpen" title="编辑问题单" :confirm-loading="acting" @ok="onEdit">
      <a-form layout="vertical">
        <a-form-item label="标题"><a-input v-model:value="editForm.title" :maxlength="200" /></a-form-item>
        <a-form-item label="问题描述"><a-textarea v-model:value="editForm.description" :rows="4" /></a-form-item>
        <a-form-item label="优先级">
          <a-select v-model:value="editForm.priority">
            <a-select-option v-for="o in PRIORITY_OPTIONS" :key="o.value" :value="o.value">{{ o.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="分类">
          <a-select v-model:value="editForm.category" allow-clear>
            <a-select-option v-for="c in CATEGORY_OPTIONS" :key="c" :value="c">{{ c }}</a-select-option>
          </a-select>
        </a-form-item>
      </a-form>
    </a-modal>

    <a-modal v-model:open="linkOpen" title="关联事件工单" :confirm-loading="acting" @ok="onLink">
      <a-select
        v-model:value="linkIds"
        mode="multiple"
        style="width: 100%"
        placeholder="选择要关联的工单（可按标题搜索）"
        :options="ticketOptions"
        option-filter-prop="label"
        show-search
      />
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import {
  ArrowLeftOutlined,
  BookOutlined,
  CheckCircleOutlined,
  EditOutlined,
  UserAddOutlined,
} from '@ant-design/icons-vue'
import { useUserStore } from '@/stores/user'
import { problemApi, ticketApi } from '@/api'
import { CATEGORY_OPTIONS, PRIORITY_OPTIONS, formatTime, priorityMeta } from '@/utils/format'

const PROBLEM_STATUS_OPTIONS = [
  { value: 0, label: '新建', color: 'orange' },
  { value: 1, label: '分析中', color: 'blue' },
  { value: 2, label: '已解决', color: 'green' },
  { value: 3, label: '已关闭', color: 'default' },
]
function statusMeta(code: number) {
  return PROBLEM_STATUS_OPTIONS.find((x) => x.value === code) || { value: code, label: '未知', color: 'default' }
}

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const problemId = computed(() => Number(route.params.id))

const p = ref<any>(null)
const tickets = ref<any[]>([])
const creatorName = ref('')
const assigneeName = ref('')
const acting = ref(false)

const canHandle = computed(
  () => userStore.hasPerm('problem:handle') || userStore.hasPerm('problem:manage'),
)

const ticketColumns = [
  { title: '工单', key: 'title', ellipsis: true },
  { title: '优先级', key: 'priority', width: 80 },
  { title: '分类', dataIndex: 'category', width: 110 },
  { title: '创建时间', dataIndex: 'createTime', width: 150, customRender: ({ text }: any) => formatTime(text) },
  { title: '操作', key: 'action', width: 80 },
]

const resolveOpen = ref(false)
const resolveForm = reactive<{ rootCause: string; workaround: string; knownError: boolean }>({
  rootCause: '',
  workaround: '',
  knownError: false,
})

const editOpen = ref(false)
const editForm = reactive<{ title: string; description: string; priority: number; category?: string }>({
  title: '',
  description: '',
  priority: 1,
})

const linkOpen = ref(false)
const linkIds = ref<number[]>([])
const ticketOptions = ref<{ value: number; label: string }[]>([])

async function load() {
  const data: any = await problemApi.detail(problemId.value)
  p.value = data.problem
  tickets.value = data.tickets || []
  creatorName.value = data.creatorName || ''
  assigneeName.value = data.assigneeName || ''
}

async function onClaim() {
  acting.value = true
  try {
    await problemApi.claim(problemId.value)
    message.success('已认领，开始分析')
    await load()
  } catch (e) {
    // 并发被他人认领/状态已变：刷新展示最新状态
    await load()
  } finally {
    acting.value = false
  }
}

function openResolve() {
  resolveForm.rootCause = p.value?.rootCause || ''
  resolveForm.workaround = p.value?.workaround || ''
  resolveForm.knownError = p.value?.isKnownError === 1
  resolveOpen.value = true
}

async function onResolve() {
  if (!resolveForm.rootCause.trim()) {
    message.warning('请填写根因分析')
    return
  }
  acting.value = true
  try {
    await problemApi.resolve(problemId.value, { ...resolveForm })
    message.success('问题已解决')
    resolveOpen.value = false
    await load()
  } catch (e) {
    resolveOpen.value = false
    await load()
  } finally {
    acting.value = false
  }
}

async function onClose() {
  acting.value = true
  try {
    await problemApi.close(problemId.value)
    message.success('问题已关闭')
    await load()
  } catch (e) {
    await load()
  } finally {
    acting.value = false
  }
}

async function onReopen() {
  acting.value = true
  try {
    await problemApi.reopen(problemId.value)
    message.success('问题已重开')
    await load()
  } catch (e) {
    await load()
  } finally {
    acting.value = false
  }
}

async function onCancel() {
  acting.value = true
  try {
    await problemApi.cancel(problemId.value)
    message.success('问题已取消')
    await load()
  } catch (e) {
    await load()
  } finally {
    acting.value = false
  }
}

function openEdit() {
  editForm.title = p.value?.title || ''
  editForm.description = p.value?.description || ''
  editForm.priority = p.value?.priority ?? 1
  editForm.category = p.value?.category || undefined
  editOpen.value = true
}

async function onEdit() {
  acting.value = true
  try {
    await problemApi.update(problemId.value, { ...editForm })
    message.success('已保存')
    editOpen.value = false
    await load()
  } finally {
    acting.value = false
  }
}

async function openLink() {
  linkIds.value = []
  linkOpen.value = true
  try {
    const data: any = await ticketApi.page({ page: 1, size: 100 })
    const linked = new Set(tickets.value.map((t) => t.id))
    ticketOptions.value = (data.records || [])
      .filter((t: any) => !linked.has(t.id))
      .map((t: any) => ({ value: t.id, label: `#${t.id} ${t.title}` }))
  } catch (e) {
    ticketOptions.value = []
  }
}

async function onLink() {
  if (!linkIds.value.length) {
    message.warning('请选择要关联的工单')
    return
  }
  acting.value = true
  try {
    const r: any = await problemApi.linkTickets(problemId.value, linkIds.value)
    message.success(`已关联 ${r.added ?? linkIds.value.length} 张工单`)
    linkOpen.value = false
    await load()
  } finally {
    acting.value = false
  }
}

async function onUnlink(ticketId: number) {
  await problemApi.unlinkTicket(problemId.value, ticketId)
  message.success('已移除关联')
  await load()
}

async function onToKb() {
  acting.value = true
  try {
    const doc: any = await problemApi.toKb(problemId.value)
    message.success(`已生成知识草稿：${doc.docName}，等待审核发布`)
    await load()
  } finally {
    acting.value = false
  }
}

watch(() => route.params.id, () => {
  if (route.params.id) load()
})
onMounted(load)
</script>

<style scoped>
.text-pre {
  white-space: pre-wrap;
  line-height: 1.7;
}
</style>
