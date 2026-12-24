<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h2 class="page-title">变更管理</h2>
        <div class="page-subtitle">ITIL Change：实施计划 + 回滚方案 + 变更窗口 + 影响配置项，提交后走多级审批</div>
      </div>
      <a-space>
        <a-button :loading="loading" @click="load"><ReloadOutlined /> 刷新</a-button>
        <a-button @click="openCalendar"><CalendarOutlined /> 变更日历</a-button>
        <a-button v-if="userStore.hasPerm('change:create')" type="primary" @click="openCreate">
          <PlusOutlined /> 新建变更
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
        <a-form-item label="类型">
          <a-select v-model:value="query.type" placeholder="全部" allow-clear style="width: 110px">
            <a-select-option v-for="t in TYPE_OPTIONS" :key="t.value" :value="t.value">{{ t.label }}</a-select-option>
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
          <template v-if="column.key === 'title'">
            <a @click="goDetail(record.id)">{{ record.title }}</a>
            <div class="sub">{{ record.code }}</div>
          </template>
          <template v-else-if="column.key === 'type'">
            <a-tag :color="typeMeta(record.changeType).color">{{ typeMeta(record.changeType).label }}</a-tag>
          </template>
          <template v-else-if="column.key === 'risk'">
            <a-tag :color="riskMeta(record.riskLevel).color">{{ riskMeta(record.riskLevel).label }}</a-tag>
          </template>
          <template v-else-if="column.key === 'status'">
            <a-tag :color="statusMeta(record.status).color">{{ statusMeta(record.status).label }}</a-tag>
          </template>
          <template v-else-if="column.key === 'window'">
            {{ record.windowStart ? `${formatTime(record.windowStart)} ~ ${formatTime(record.windowEnd, 'MM-DD HH:mm')}` : '-' }}
          </template>
          <template v-else-if="column.key === 'action'">
            <a-button type="link" size="small" @click="goDetail(record.id)">查看</a-button>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-modal v-model:open="createOpen" title="新建变更单" width="640px" :confirm-loading="creating" @ok="submitCreate">
      <a-form layout="vertical">
        <a-form-item label="标题" required>
          <a-input v-model:value="form.title" :maxlength="200" placeholder="例如：核心数据库主从切换演练" />
        </a-form-item>
        <a-form-item label="变更说明" required>
          <a-textarea v-model:value="form.description" :rows="3" placeholder="变更内容与背景" />
        </a-form-item>
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="变更类型">
              <a-select v-model:value="form.changeType">
                <a-select-option v-for="t in TYPE_OPTIONS" :key="t.value" :value="t.value">{{ t.label }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="风险等级">
              <a-select v-model:value="form.riskLevel">
                <a-select-option v-for="r in RISK_OPTIONS" :key="r.value" :value="r.value">{{ r.label }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
        </a-row>
        <a-form-item label="实施计划">
          <a-textarea v-model:value="form.plan" :rows="3" placeholder="步骤、执行人、验证方式" />
        </a-form-item>
        <a-form-item label="回滚方案">
          <a-textarea v-model:value="form.rollbackPlan" :rows="2" placeholder="失败时的回退步骤" />
        </a-form-item>
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="变更窗口开始">
              <a-date-picker v-model:value="form.windowStart" show-time value-format="YYYY-MM-DD HH:mm:ss" style="width: 100%" />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="变更窗口结束">
              <a-date-picker v-model:value="form.windowEnd" show-time value-format="YYYY-MM-DD HH:mm:ss" style="width: 100%" />
            </a-form-item>
          </a-col>
        </a-row>
      </a-form>
    </a-modal>

    <a-modal v-model:open="calendarOpen" title="变更日历（时间窗口视图）" width="860px" :footer="null">
      <a-space style="margin-bottom: 12px">
        <span>时间范围</span>
        <a-date-picker v-model:value="calendarRange.start" value-format="YYYY-MM-DD" style="width: 150px" />
        <span>至</span>
        <a-date-picker v-model:value="calendarRange.end" value-format="YYYY-MM-DD" style="width: 150px" />
        <a-button type="primary" :loading="calendarLoading" @click="loadCalendar">查询</a-button>
      </a-space>
      <a-alert
        type="info"
        show-icon
        style="margin-bottom: 12px"
        message="同一配置项在重叠时间窗口内存在多张在途变更时，后提交审批的变更会被冲突检测拦截"
      />
      <a-table :columns="calendarColumns" :data-source="calendarRows" :loading="calendarLoading" row-key="id" size="small" :pagination="false">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'title'">
            <a @click="goDetail(record.id)">{{ record.title }}</a>
            <div class="sub">{{ record.code }}</div>
          </template>
          <template v-else-if="column.key === 'type'">
            <a-tag :color="typeMeta(record.changeType).color">{{ typeMeta(record.changeType).label }}</a-tag>
          </template>
          <template v-else-if="column.key === 'status'">
            <a-tag :color="statusMeta(record.status).color">{{ statusMeta(record.status).label }}</a-tag>
          </template>
          <template v-else-if="column.key === 'window'">
            {{ formatTime(record.windowStart) }} ~ {{ formatTime(record.windowEnd, 'MM-DD HH:mm') }}
          </template>
          <template v-else-if="column.key === 'cis'">
            <a-tag v-for="n in record.ciNames" :key="n" color="blue">{{ n }}</a-tag>
            <span v-if="!record.ciNames?.length" class="sub">未关联</span>
          </template>
        </template>
      </a-table>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import { CalendarOutlined, PlusOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons-vue'
import dayjs from 'dayjs'
import { useUserStore } from '@/stores/user'
import { changeApi } from '@/api'
import { formatTime } from '@/utils/format'

const STATUS_OPTIONS = [
  { value: 0, label: '草稿', color: 'default' },
  { value: 1, label: '待审批', color: 'orange' },
  { value: 2, label: '已批准', color: 'cyan' },
  { value: 3, label: '实施中', color: 'blue' },
  { value: 4, label: '已完成', color: 'green' },
  { value: 5, label: '已驳回', color: 'red' },
  { value: 6, label: '已取消', color: 'default' },
]
const TYPE_OPTIONS = [
  { value: 0, label: '标准变更', color: 'green' },
  { value: 1, label: '普通变更', color: 'blue' },
  { value: 2, label: '紧急变更', color: 'red' },
]
const RISK_OPTIONS = [
  { value: 0, label: '低风险', color: 'green' },
  { value: 1, label: '中风险', color: 'orange' },
  { value: 2, label: '高风险', color: 'red' },
]
const statusMeta = (code: number) => STATUS_OPTIONS.find((x) => x.value === code) || { value: code, label: '未知', color: 'default' }
const typeMeta = (code: number) => TYPE_OPTIONS.find((x) => x.value === code) || { value: code, label: '未知', color: 'default' }
const riskMeta = (code: number) => RISK_OPTIONS.find((x) => x.value === code) || { value: code, label: '未知', color: 'default' }

const router = useRouter()
const userStore = useUserStore()
const loading = ref(false)
const rows = ref<any[]>([])
const pagination = reactive({ current: 1, pageSize: 10, total: 0, showTotal: (t: number) => `共 ${t} 条` })
const query = reactive<{ keyword: string; status?: number; type?: number }>({ keyword: '' })

const columns = [
  { title: '变更', key: 'title', ellipsis: true },
  { title: '类型', key: 'type', width: 100 },
  { title: '风险', key: 'risk', width: 90 },
  { title: '状态', key: 'status', width: 100 },
  { title: '变更窗口', key: 'window', width: 210 },
  { title: '创建时间', dataIndex: 'createTime', width: 160, customRender: ({ text }: any) => formatTime(text) },
  { title: '操作', key: 'action', width: 80 },
]

const createOpen = ref(false)
const creating = ref(false)
const form = reactive<any>({
  title: '',
  description: '',
  changeType: 1,
  riskLevel: 1,
  plan: '',
  rollbackPlan: '',
  windowStart: null,
  windowEnd: null,
})

const calendarOpen = ref(false)
const calendarLoading = ref(false)
const calendarRows = ref<any[]>([])
const calendarRange = reactive({
  start: dayjs().format('YYYY-MM-DD'),
  end: dayjs().add(14, 'day').format('YYYY-MM-DD'),
})
const calendarColumns = [
  { title: '变更', key: 'title', ellipsis: true },
  { title: '类型', key: 'type', width: 100 },
  { title: '状态', key: 'status', width: 90 },
  { title: '变更窗口', key: 'window', width: 220 },
  { title: '影响配置项', key: 'cis' },
]

function openCalendar() {
  calendarOpen.value = true
  loadCalendar()
}

async function loadCalendar() {
  calendarLoading.value = true
  try {
    const data: any = await changeApi.calendar({
      start: calendarRange.start ? `${calendarRange.start} 00:00:00` : undefined,
      end: calendarRange.end ? `${calendarRange.end} 23:59:59` : undefined,
    })
    calendarRows.value = Array.isArray(data) ? data : []
  } finally {
    calendarLoading.value = false
  }
}

async function load() {
  loading.value = true
  try {
    const data: any = await changeApi.page({
      keyword: query.keyword || undefined,
      status: query.status,
      type: query.type,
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
  query.type = undefined
  onSearch()
}

function onTableChange(pag: any) {
  pagination.current = pag.current
  pagination.pageSize = pag.pageSize
  load()
}

function openCreate() {
  Object.assign(form, {
    title: '',
    description: '',
    changeType: 1,
    riskLevel: 1,
    plan: '',
    rollbackPlan: '',
    windowStart: null,
    windowEnd: null,
  })
  createOpen.value = true
}

async function submitCreate() {
  if (!form.title.trim() || !form.description.trim()) {
    message.warning('请填写标题与变更说明')
    return
  }
  creating.value = true
  try {
    const c: any = await changeApi.create({ ...form })
    message.success(`变更单已创建：${c.code}`)
    createOpen.value = false
    router.push(`/changes/${c.id}`)
  } finally {
    creating.value = false
  }
}

function goDetail(id: number) {
  router.push(`/changes/${id}`)
}

onMounted(load)
</script>

<style scoped>
.sub {
  font-size: 12px;
  color: rgba(0, 0, 0, 0.45);
}
</style>
