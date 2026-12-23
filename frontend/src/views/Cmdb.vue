<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h2 class="page-title">配置项 CMDB</h2>
        <div class="page-subtitle">服务器 / 网络设备 / 应用 / 数据库 / 办公终端台账与依赖关系，支撑变更影响分析</div>
      </div>
      <a-space>
        <a-button :loading="loading" @click="load"><ReloadOutlined /> 刷新</a-button>
        <a-button v-if="canManage" type="primary" @click="openForm()"><PlusOutlined /> 新增配置项</a-button>
      </a-space>
    </div>

    <a-row :gutter="12" style="margin-bottom: 4px">
      <a-col v-for="t in TYPE_OPTIONS" :key="t.value" :xs="12" :sm="8" :md="4">
        <a-card :bordered="false" size="small" class="stat-card">
          <div class="stat-label">{{ t.label }}</div>
          <div class="stat-value">{{ stats.byType?.[t.value] ?? 0 }}</div>
        </a-card>
      </a-col>
    </a-row>

    <a-card :bordered="false" class="filter-card">
      <a-form layout="inline" @finish="onSearch">
        <a-form-item label="关键词">
          <a-input v-model:value="query.keyword" placeholder="名称 / 编号 / IP" allow-clear style="width: 190px" />
        </a-form-item>
        <a-form-item label="类型">
          <a-select v-model:value="query.ciType" placeholder="全部" allow-clear style="width: 130px">
            <a-select-option v-for="t in TYPE_OPTIONS" :key="t.value" :value="t.value">{{ t.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="环境">
          <a-select v-model:value="query.env" placeholder="全部" allow-clear style="width: 100px">
            <a-select-option v-for="e in ENV_OPTIONS" :key="e.value" :value="e.value">{{ e.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="状态">
          <a-select v-model:value="query.status" placeholder="全部" allow-clear style="width: 110px">
            <a-select-option v-for="s in STATUS_OPTIONS" :key="s.value" :value="s.value">{{ s.label }}</a-select-option>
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
      <a-table :columns="columns" :data-source="rows" :loading="loading" row-key="id" :pagination="pagination" @change="onTableChange">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'name'">
            <a @click="router.push(`/cmdb/${record.id}`)">{{ record.name }}</a>
            <div class="sub">{{ record.ciCode }}</div>
          </template>
          <template v-else-if="column.key === 'ciType'">
            <a-tag>{{ typeLabel(record.ciType) }}</a-tag>
          </template>
          <template v-else-if="column.key === 'env'">
            <a-tag :color="envMeta(record.env).color">{{ envMeta(record.env).label }}</a-tag>
          </template>
          <template v-else-if="column.key === 'status'">
            <a-tag :color="statusMeta(record.status).color">{{ statusMeta(record.status).label }}</a-tag>
          </template>
          <template v-else-if="column.key === 'action'">
            <a-space>
              <a-button type="link" size="small" @click="router.push(`/cmdb/${record.id}`)">详情</a-button>
              <a-button v-if="canManage" type="link" size="small" @click="openForm(record)">编辑</a-button>
              <a-popconfirm v-if="canManage" title="确认删除该配置项？存在关系或单据关联时会被拒绝" @confirm="onRemove(record.id)">
                <a-button type="link" size="small" danger>删除</a-button>
              </a-popconfirm>
            </a-space>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-modal v-model:open="formOpen" :title="form.id ? '编辑配置项' : '新增配置项'" width="620px" :confirm-loading="saving" @ok="onSave">
      <a-form layout="vertical">
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="名称" required><a-input v-model:value="form.name" :maxlength="128" /></a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="编号"><a-input v-model:value="form.ciCode" placeholder="留空自动生成 CI-0001" /></a-form-item>
          </a-col>
        </a-row>
        <a-row :gutter="12">
          <a-col :span="8">
            <a-form-item label="类型" required>
              <a-select v-model:value="form.ciType">
                <a-select-option v-for="t in TYPE_OPTIONS" :key="t.value" :value="t.value">{{ t.label }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="8">
            <a-form-item label="环境">
              <a-select v-model:value="form.env">
                <a-select-option v-for="e in ENV_OPTIONS" :key="e.value" :value="e.value">{{ e.label }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="8">
            <a-form-item label="状态">
              <a-select v-model:value="form.status">
                <a-select-option v-for="s in STATUS_OPTIONS" :key="s.value" :value="s.value">{{ s.label }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
        </a-row>
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="IP"><a-input v-model:value="form.ip" /></a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="位置"><a-input v-model:value="form.location" /></a-form-item>
          </a-col>
        </a-row>
        <a-form-item label="规格/型号"><a-input v-model:value="form.spec" /></a-form-item>
        <a-form-item label="说明"><a-textarea v-model:value="form.description" :rows="2" /></a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import { PlusOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons-vue'
import { useUserStore } from '@/stores/user'
import { cmdbApi } from '@/api'

const TYPE_OPTIONS = [
  { value: 'SERVER', label: '服务器' },
  { value: 'NETWORK', label: '网络设备' },
  { value: 'APP', label: '应用系统' },
  { value: 'DB', label: '数据库' },
  { value: 'ENDPOINT', label: '办公终端' },
  { value: 'OTHER', label: '其他' },
]
const ENV_OPTIONS = [
  { value: 0, label: '生产', color: 'red' },
  { value: 1, label: '测试', color: 'blue' },
  { value: 2, label: '办公', color: 'green' },
]
const STATUS_OPTIONS = [
  { value: 0, label: '在用', color: 'green' },
  { value: 1, label: '维护中', color: 'orange' },
  { value: 2, label: '已下线', color: 'default' },
]
const typeLabel = (code: string) => TYPE_OPTIONS.find((t) => t.value === code)?.label || code
const envMeta = (code: number) => ENV_OPTIONS.find((e) => e.value === code) || { value: code, label: '未知', color: 'default' }
const statusMeta = (code: number) => STATUS_OPTIONS.find((s) => s.value === code) || { value: code, label: '未知', color: 'default' }

const router = useRouter()
const userStore = useUserStore()
const canManage = computed(() => userStore.hasPerm('cmdb:manage'))
const loading = ref(false)
const rows = ref<any[]>([])
const stats = reactive<{ total: number; byType: Record<string, number> }>({ total: 0, byType: {} })
const pagination = reactive({ current: 1, pageSize: 10, total: 0, showTotal: (t: number) => `共 ${t} 条` })
const query = reactive<{ keyword: string; ciType?: string; env?: number; status?: number }>({ keyword: '' })

const columns = [
  { title: '配置项', key: 'name', ellipsis: true },
  { title: '类型', key: 'ciType', width: 110 },
  { title: '环境', key: 'env', width: 90 },
  { title: '状态', key: 'status', width: 100 },
  { title: 'IP', dataIndex: 'ip', width: 140 },
  { title: '位置', dataIndex: 'location', width: 130, ellipsis: true },
  { title: '操作', key: 'action', width: 170 },
]

async function load() {
  loading.value = true
  try {
    const data: any = await cmdbApi.page({
      keyword: query.keyword || undefined,
      ciType: query.ciType,
      env: query.env,
      status: query.status,
      page: pagination.current,
      size: pagination.pageSize,
    })
    rows.value = data.records || []
    pagination.total = data.total || 0
    const s: any = await cmdbApi.stats()
    stats.total = s.total || 0
    stats.byType = s.byType || {}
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
  query.ciType = undefined
  query.env = undefined
  query.status = undefined
  onSearch()
}

function onTableChange(pag: any) {
  pagination.current = pag.current
  pagination.pageSize = pag.pageSize
  load()
}

const formOpen = ref(false)
const saving = ref(false)
const form = reactive<any>({})

function openForm(record?: any) {
  Object.assign(form, {
    id: record?.id,
    name: record?.name || '',
    ciCode: record?.ciCode || '',
    ciType: record?.ciType || 'SERVER',
    env: record?.env ?? 0,
    status: record?.status ?? 0,
    ip: record?.ip || '',
    location: record?.location || '',
    spec: record?.spec || '',
    description: record?.description || '',
  })
  formOpen.value = true
}

async function onSave() {
  if (!form.name.trim()) {
    message.warning('请填写配置项名称')
    return
  }
  saving.value = true
  try {
    if (form.id) await cmdbApi.update(form.id, { ...form })
    else await cmdbApi.create({ ...form })
    message.success('已保存')
    formOpen.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function onRemove(id: number) {
  await cmdbApi.remove(id)
  message.success('已删除')
  await load()
}

onMounted(load)
</script>

<style scoped>
.sub {
  font-size: 12px;
  color: rgba(0, 0, 0, 0.45);
}
.stat-card {
  text-align: center;
}
.stat-label {
  font-size: 12px;
  color: rgba(0, 0, 0, 0.45);
}
.stat-value {
  font-size: 22px;
  font-weight: 600;
}
</style>
