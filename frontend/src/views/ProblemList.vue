<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h2 class="page-title">问题管理</h2>
        <div class="page-subtitle">ITIL Problem：把反复出现的事件工单归并为一个问题单，记录根因与临时规避方案</div>
      </div>
      <a-space>
        <a-button :loading="loading" @click="load"><ReloadOutlined /> 刷新</a-button>
        <a-button v-if="userStore.hasPerm('problem:create')" type="primary" @click="openCreate">
          <PlusOutlined /> 新建问题
        </a-button>
      </a-space>
    </div>

    <a-card :bordered="false" class="filter-card">
      <a-form layout="inline" @finish="onSearch">
        <a-form-item label="关键词">
          <a-input v-model:value="query.keyword" placeholder="标题 / 编号" allow-clear style="width: 200px" />
        </a-form-item>
        <a-form-item label="状态">
          <a-select v-model:value="query.status" placeholder="全部" allow-clear style="width: 120px">
            <a-select-option v-for="s in STATUS_OPTIONS" :key="s.value" :value="s.value">{{ s.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="优先级">
          <a-select v-model:value="query.priority" placeholder="全部" allow-clear style="width: 100px">
            <a-select-option v-for="p in PRIORITY_OPTIONS" :key="p.value" :value="p.value">{{ p.label }}</a-select-option>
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
        row-key="id"
        :pagination="pagination"
        @change="onTableChange"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'title'">
            <a @click="goDetail(record.id)">{{ record.title }}</a>
            <div class="sub">{{ record.code }}</div>
          </template>
          <template v-else-if="column.key === 'priority'">
            <a-tag :color="priorityMeta(record.priority).color">{{ priorityMeta(record.priority).label }}</a-tag>
          </template>
          <template v-else-if="column.key === 'status'">
            <a-tag :color="statusMeta(record.status).color">{{ statusMeta(record.status).label }}</a-tag>
          </template>
          <template v-else-if="column.key === 'knownError'">
            <a-tag v-if="record.isKnownError === 1" color="volcano">已知错误</a-tag>
            <span v-else>-</span>
          </template>
          <template v-else-if="column.key === 'action'">
            <a-button type="link" size="small" @click="goDetail(record.id)">查看</a-button>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-modal v-model:open="createOpen" title="新建问题单" :confirm-loading="creating" @ok="submitCreate">
      <a-form layout="vertical">
        <a-form-item label="标题" required>
          <a-input v-model:value="form.title" placeholder="一句话描述问题，例如：VPN 网关偶发连接超时" :maxlength="200" />
        </a-form-item>
        <a-form-item label="问题描述" required>
          <a-textarea v-model:value="form.description" :rows="4" placeholder="描述现象、影响范围与发生频率" />
        </a-form-item>
        <a-form-item label="优先级">
          <a-select v-model:value="form.priority">
            <a-select-option v-for="p in PRIORITY_OPTIONS" :key="p.value" :value="p.value">{{ p.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="分类">
          <a-select v-model:value="form.category" allow-clear placeholder="可选">
            <a-select-option v-for="c in CATEGORY_OPTIONS" :key="c" :value="c">{{ c }}</a-select-option>
          </a-select>
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import { PlusOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons-vue'
import { useUserStore } from '@/stores/user'
import { problemApi } from '@/api'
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
const STATUS_OPTIONS = PROBLEM_STATUS_OPTIONS

const router = useRouter()
const userStore = useUserStore()
const loading = ref(false)
const rows = ref<any[]>([])
const pagination = reactive({ current: 1, pageSize: 10, total: 0, showTotal: (t: number) => `共 ${t} 条` })
const query = reactive<{ keyword: string; status?: number; priority?: number }>({ keyword: '' })

const columns = [
  { title: '问题', key: 'title', ellipsis: true },
  { title: '优先级', key: 'priority', width: 90 },
  { title: '分类', dataIndex: 'category', width: 120 },
  { title: '状态', key: 'status', width: 100 },
  { title: '已知错误', key: 'knownError', width: 110 },
  { title: '创建时间', dataIndex: 'createTime', width: 160, customRender: ({ text }: any) => formatTime(text) },
  { title: '操作', key: 'action', width: 90 },
]

const createOpen = ref(false)
const creating = ref(false)
const form = reactive<{ title: string; description: string; priority: number; category?: string }>({
  title: '',
  description: '',
  priority: 1,
})

async function load() {
  loading.value = true
  try {
    const data: any = await problemApi.page({
      keyword: query.keyword || undefined,
      status: query.status,
      priority: query.priority,
      page: pagination.current,
      size: pagination.pageSize,
    })
    rows.value = data.records || []
    pagination.total = data.total || 0
  } finally {
    loading.value = false
  }
}

function onSearch() {
  pagination.current = 1
  load()
}

function onReset() {
  query.keyword = ''
  query.status = undefined
  query.priority = undefined
  onSearch()
}

function onTableChange(pag: any) {
  pagination.current = pag.current
  pagination.pageSize = pag.pageSize
  load()
}

function openCreate() {
  form.title = ''
  form.description = ''
  form.priority = 1
  form.category = undefined
  createOpen.value = true
}

async function submitCreate() {
  if (!form.title.trim() || !form.description.trim()) {
    message.warning('请填写标题与问题描述')
    return
  }
  creating.value = true
  try {
    const p: any = await problemApi.create({ ...form })
    message.success(`问题单已创建：${p.code}`)
    createOpen.value = false
    router.push(`/problems/${p.id}`)
  } finally {
    creating.value = false
  }
}

function goDetail(id: number) {
  router.push(`/problems/${id}`)
}

onMounted(load)
</script>

<style scoped>
.sub {
  font-size: 12px;
  color: rgba(0, 0, 0, 0.45);
}
</style>
