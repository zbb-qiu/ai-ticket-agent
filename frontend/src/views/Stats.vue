<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h2 class="page-title">统计报表</h2>
        <div class="page-subtitle">工单量、SLA 达成率、AI 来源占比与工程师负载，服务端聚合 + 60 秒缓存</div>
      </div>
      <a-space>
        <a-button :loading="exporting" @click="onExport"><DownloadOutlined /> 导出工单 CSV</a-button>
        <a-button :loading="loading" @click="loadAll"><ReloadOutlined /> 刷新</a-button>
      </a-space>
    </div>

    <!-- 概览指标 -->
    <a-row :gutter="16">
      <a-col v-for="card in overviewCards" :key="card.title" :xs="12" :sm="8" :lg="4">
        <a-card :bordered="false" class="stat-card" :loading="loading" style="margin-bottom: 16px">
          <div style="display: flex; align-items: center; gap: 12px">
            <div class="stat-icon" :style="{ background: card.bg, color: card.color }">
              <component :is="card.icon" />
            </div>
            <a-statistic :title="card.title" :value="card.value" :suffix="card.suffix" />
          </div>
        </a-card>
      </a-col>
    </a-row>

    <a-row :gutter="16">
      <!-- 趋势 -->
      <a-col :xs="24" :lg="16">
        <a-card :bordered="false" title="工单趋势" style="margin-bottom: 16px">
          <template #extra>
            <a-radio-group v-model:value="trendDays" size="small" button-style="solid" @change="loadTrend">
              <a-radio-button :value="7">近 7 天</a-radio-button>
              <a-radio-button :value="14">近 14 天</a-radio-button>
              <a-radio-button :value="30">近 30 天</a-radio-button>
            </a-radio-group>
          </template>
          <div ref="trendRef" class="chart-box" style="height: 300px"></div>
        </a-card>
      </a-col>
      <!-- 分类分布 -->
      <a-col :xs="24" :lg="8">
        <a-card :bordered="false" title="工单分类分布" style="margin-bottom: 16px">
          <div ref="categoryRef" class="chart-box" style="height: 300px"></div>
        </a-card>
      </a-col>
    </a-row>

    <a-row :gutter="16">
      <!-- 优先级分布 -->
      <a-col :xs="24" :lg="8">
        <a-card :bordered="false" title="优先级分布" style="margin-bottom: 16px">
          <div ref="priorityRef" class="chart-box" style="height: 280px"></div>
        </a-card>
      </a-col>
      <!-- 工程师负载 -->
      <a-col :xs="24" :lg="16">
        <a-card :bordered="false" title="工程师负载与处理效率" style="margin-bottom: 16px">
          <template #extra>
            <a-tag color="blue">共 {{ workload.length }} 人</a-tag>
          </template>
          <div ref="workloadRef" class="chart-box" style="height: 280px; margin-bottom: 12px"></div>
          <a-table
            :columns="workloadColumns"
            :data-source="workload"
            :pagination="{ pageSize: 5 }"
            row-key="userId"
            size="small"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'avgMinutes'">
                {{ formatMinutes(record.avgMinutes) }}
              </template>
              <template v-else-if="column.key === 'avgSatisfaction'">
                <span v-if="record.avgSatisfaction">{{ Number(record.avgSatisfaction).toFixed(1) }} 星</span>
                <span v-else class="text-muted">暂无评价</span>
              </template>
              <template v-else-if="column.key === 'resolveRate'">
                {{ percent(record.total ? record.resolved / record.total : 0) }}
              </template>
            </template>
          </a-table>
        </a-card>
      </a-col>
    </a-row>

    <!-- 满意度分析（v3.1） -->
    <a-row :gutter="16">
      <a-col :span="24">
        <a-card :bordered="false" title="满意度分析" :loading="csatLoading" style="margin-bottom: 16px">
          <template #extra>
            <a-space>
              <a-radio-group v-model:value="csatGroupBy" size="small" button-style="solid" @change="loadCsat">
                <a-radio-button value="group">按处理组</a-radio-button>
                <a-radio-button value="user">按处理人</a-radio-button>
              </a-radio-group>
              <a-range-picker v-model:value="csatRange" value-format="YYYY-MM-DD" size="small" style="width: 230px" @change="loadCsat" />
            </a-space>
          </template>
          <a-row :gutter="16" style="margin-bottom: 16px">
            <a-col :xs="8" :sm="6" :lg="4">
              <a-statistic title="评价总数" :value="csat.total || 0" />
            </a-col>
            <a-col :xs="8" :sm="6" :lg="4">
              <a-statistic title="平均分" :value="csat.avgScore || 0" :precision="2" suffix="星" />
            </a-col>
            <a-col :xs="8" :sm="6" :lg="4">
              <a-statistic title="好评率（4~5 星）" :value="(csat.goodRate || 0) * 100" :precision="1" suffix="%" />
            </a-col>
            <a-col :xs="24" :sm="6" :lg="12">
              <div class="dist-wrap">
                <div v-for="(count, idx) in csat.distribution || [0, 0, 0, 0, 0]" :key="idx" class="dist-row">
                  <span class="dist-label">{{ idx + 1 }} 星</span>
                  <a-progress
                    :percent="csat.total ? Math.round((Number(count) * 100) / csat.total) : 0"
                    size="small"
                    :show-info="false"
                    :stroke-color="idx >= 3 ? '#52c41a' : '#fa8c16'"
                  />
                  <span class="dist-count">{{ count }}</span>
                </div>
              </div>
            </a-col>
          </a-row>
          <a-table
            :columns="csatColumns"
            :data-source="csat.rows || []"
            :pagination="{ pageSize: 8 }"
            row-key="name"
            size="small"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'avgScore'">{{ Number(record.avgScore).toFixed(2) }} 星</template>
            </template>
          </a-table>
        </a-card>
      </a-col>
    </a-row>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, reactive, ref } from 'vue'
import * as echarts from 'echarts'
import {
  ReloadOutlined,
  ClockCircleOutlined,
  SyncOutlined,
  CheckCircleOutlined,
  ExclamationCircleOutlined,
  FieldTimeOutlined,
  StarOutlined,
  ThunderboltOutlined,
  FileDoneOutlined,
  DownloadOutlined,
} from '@ant-design/icons-vue'
import { message } from 'ant-design-vue'
import { statsApi } from '@/api'
import { formatMinutes, percent } from '@/utils/format'

const loading = ref(false)
const overview = ref<any>({})
const trendDays = ref(7)
const trend = ref<any[]>([])
const categoryDist = ref<any[]>([])
const priorityDist = ref<any[]>([])
const workload = ref<any[]>([])

// ECharts 实例统一管理，组件卸载时销毁避免内存泄漏
const charts = reactive<Record<string, echarts.ECharts | null>>({
  trend: null,
  category: null,
  priority: null,
  workload: null,
})
const trendRef = ref<HTMLElement | null>(null)
const categoryRef = ref<HTMLElement | null>(null)
const priorityRef = ref<HTMLElement | null>(null)
const workloadRef = ref<HTMLElement | null>(null)

const PALETTE = ['#1677ff', '#13c2c2', '#722ed1', '#fa8c16', '#eb2f96', '#52c41a', '#8c8c8c']

const overviewCards = computed(() => {
  const s = overview.value || {}
  return [
    { title: '工单总数', value: s.total ?? 0, icon: FileDoneOutlined, color: '#1677ff', bg: '#e6f4ff' },
    { title: '今日新增', value: s.todayNew ?? 0, icon: ThunderboltOutlined, color: '#13c2c2', bg: '#e6fffb' },
    { title: '待处理', value: s.pending ?? 0, icon: ClockCircleOutlined, color: '#fa8c16', bg: '#fff7e6' },
    { title: '处理中', value: s.processing ?? 0, icon: SyncOutlined, color: '#1677ff', bg: '#e6f4ff' },
    { title: '待验收', value: s.waitingAccept ?? 0, icon: CheckCircleOutlined, color: '#722ed1', bg: '#f9f0ff' },
    { title: 'SLA 超时', value: s.slaBreach ?? 0, icon: ExclamationCircleOutlined, color: '#ff4d4f', bg: '#fff1f0' },
    {
      title: '平均解决时长',
      value: s.avgResolveMinutes != null ? formatMinutes(s.avgResolveMinutes) : '-',
      icon: FieldTimeOutlined,
      color: '#2f54eb',
      bg: '#f0f5ff',
    },
    {
      title: 'SLA 达成率',
      value: s.slaAchieveRate != null ? percent(s.slaAchieveRate) : '-',
      icon: CheckCircleOutlined,
      color: '#52c41a',
      bg: '#f6ffed',
    },
    {
      title: s.ratedCount ? `平均满意度（${s.ratedCount} 评价）` : '平均满意度',
      value: s.avgSatisfaction ? Number(s.avgSatisfaction).toFixed(1) : '-',
      icon: StarOutlined,
      color: '#eb2f96',
      bg: '#fff0f6',
    },
    {
      title: 'AI 来源占比',
      value: s.aiRate != null ? percent(s.aiRate) : '-',
      icon: ThunderboltOutlined,
      color: '#722ed1',
      bg: '#f9f0ff',
    },
  ]
})

const workloadColumns = [
  { title: '工程师', dataIndex: 'username', key: 'username' },
  { title: '处理总数', dataIndex: 'total', key: 'total', width: 88 },
  { title: '已解决', dataIndex: 'resolved', key: 'resolved', width: 78 },
  { title: '解决率', key: 'resolveRate', width: 88 },
  { title: '平均解决时长', key: 'avgMinutes', width: 120 },
  { title: '平均满意度', key: 'avgSatisfaction', width: 100 },
]

function renderTrend() {
  if (!trendRef.value) return
  if (!charts.trend) charts.trend = echarts.init(trendRef.value)
  const days = trend.value.map((t) => (t.day || '').slice(5))
  charts.trend.setOption({
    color: ['#1677ff', '#52c41a'],
    tooltip: { trigger: 'axis' },
    legend: { data: ['新增', '解决'], right: 0 },
    grid: { left: 40, right: 16, top: 40, bottom: 28 },
    xAxis: { type: 'category', boundaryGap: false, data: days },
    yAxis: { type: 'value', minInterval: 1 },
    series: [
      {
        name: '新增',
        type: 'line',
        smooth: true,
        data: trend.value.map((t) => t.created ?? 0),
        areaStyle: { opacity: 0.12 },
        symbolSize: 6,
      },
      {
        name: '解决',
        type: 'line',
        smooth: true,
        data: trend.value.map((t) => t.resolved ?? 0),
        areaStyle: { opacity: 0.12 },
        symbolSize: 6,
      },
    ],
  })
}

function renderCategory() {
  if (!categoryRef.value) return
  if (!charts.category) charts.category = echarts.init(categoryRef.value)
  charts.category.setOption({
    color: PALETTE,
    tooltip: { trigger: 'item', formatter: '{b}: {c} 单 ({d}%)' },
    legend: { bottom: 0, type: 'scroll' },
    series: [
      {
        name: '工单分类',
        type: 'pie',
        radius: ['42%', '68%'],
        center: ['50%', '44%'],
        avoidLabelOverlap: true,
        itemStyle: { borderRadius: 6, borderColor: '#fff', borderWidth: 2 },
        label: { show: false },
        data: categoryDist.value.map((c) => ({ name: c.name || '未分类', value: c.value ?? 0 })),
      },
    ],
  })
}

function renderPriority() {
  if (!priorityRef.value) return
  if (!charts.priority) charts.priority = echarts.init(priorityRef.value)
  charts.priority.setOption({
    color: ['#8c8c8c', '#1677ff', '#fa8c16', '#ff4d4f'],
    tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
    grid: { left: 40, right: 20, top: 24, bottom: 28 },
    xAxis: { type: 'category', data: priorityDist.value.map((p) => p.name) },
    yAxis: { type: 'value', minInterval: 1 },
    series: [
      {
        name: '工单数',
        type: 'bar',
        barWidth: '42%',
        itemStyle: { borderRadius: [6, 6, 0, 0] },
        data: priorityDist.value.map((p) => p.value ?? 0),
        label: { show: true, position: 'top' },
      },
    ],
  })
}

function renderWorkload() {
  if (!workloadRef.value) return
  if (!charts.workload) charts.workload = echarts.init(workloadRef.value)
  const top = workload.value.slice(0, 8)
  charts.workload.setOption({
    color: ['#1677ff', '#52c41a'],
    tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
    legend: { data: ['处理总数', '已解决'], right: 0 },
    grid: { left: 90, right: 20, top: 36, bottom: 24 },
    xAxis: { type: 'value', minInterval: 1 },
    yAxis: { type: 'category', data: top.map((w) => w.username || `用户${w.userId}`).reverse() },
    series: [
      {
        name: '处理总数',
        type: 'bar',
        barWidth: 12,
        itemStyle: { borderRadius: [0, 6, 6, 0] },
        data: top.map((w) => w.total ?? 0).reverse(),
      },
      {
        name: '已解决',
        type: 'bar',
        barWidth: 12,
        itemStyle: { borderRadius: [0, 6, 6, 0] },
        data: top.map((w) => w.resolved ?? 0).reverse(),
      },
    ],
  })
}

function resizeCharts() {
  Object.values(charts).forEach((c) => c?.resize())
}

async function loadTrend() {
  const data: any = await statsApi.trend(trendDays.value)
  trend.value = data || []
  await nextTick()
  renderTrend()
}

// ---------- 满意度分析（v3.1） ----------
const csatLoading = ref(false)
const csat = ref<any>({ total: 0, avgScore: 0, goodRate: 0, distribution: [0, 0, 0, 0, 0], rows: [] })
const csatGroupBy = ref<'group' | 'user'>('group')
const csatRange = ref<[string, string] | undefined>(undefined)
const csatColumns = computed(() => [
  { title: csatGroupBy.value === 'user' ? '处理人' : '处理组', dataIndex: 'name', key: 'name' },
  { title: '评价数', dataIndex: 'count', key: 'count', width: 120 },
  { title: '平均分', dataIndex: 'avgScore', key: 'avgScore', width: 140 },
])

async function loadCsat() {
  csatLoading.value = true
  try {
    const res: any = await statsApi.csat({
      from: csatRange.value?.[0] || undefined,
      to: csatRange.value?.[1] || undefined,
      groupBy: csatGroupBy.value,
    })
    csat.value = res || { total: 0, avgScore: 0, goodRate: 0, distribution: [0, 0, 0, 0, 0], rows: [] }
  } finally {
    csatLoading.value = false
  }
}

// ---------- CSV 导出（v3.1） ----------
const exporting = ref(false)

async function onExport() {
  exporting.value = true
  try {
    const blob: any = await statsApi.exportTickets({})
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = 'tickets.csv'
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)
    URL.revokeObjectURL(url)
    message.success('CSV 已开始下载')
  } finally {
    exporting.value = false
  }
}

async function loadAll() {
  loading.value = true
  try {
    const [ov, cat, pri, wl] = await Promise.all([
      statsApi.overview(),
      statsApi.categoryDist(),
      statsApi.priorityDist(),
      statsApi.workload(),
    ])
    overview.value = ov || {}
    categoryDist.value = cat || []
    priorityDist.value = pri || []
    workload.value = wl || []
    await loadTrend()
    await loadCsat()
    await nextTick()
    renderCategory()
    renderPriority()
    renderWorkload()
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  loadAll()
  window.addEventListener('resize', resizeCharts)
})

onUnmounted(() => {
  window.removeEventListener('resize', resizeCharts)
  Object.keys(charts).forEach((k) => {
    charts[k]?.dispose()
    charts[k] = null
  })
})
</script>

<style scoped>
.chart-box {
  width: 100%;
}
.dist-wrap {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.dist-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.dist-label {
  width: 34px;
  font-size: 12px;
  color: rgba(0, 0, 0, 0.65);
}
.dist-count {
  width: 28px;
  text-align: right;
  font-size: 12px;
  color: rgba(0, 0, 0, 0.65);
}
</style>
