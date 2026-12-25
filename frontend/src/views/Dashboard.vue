<template>
  <div class="page">
    <a-card :bordered="false" class="welcome-card">
      <div class="welcome-row">
        <div>
          <div class="welcome-title">你好，{{ userStore.displayName }}</div>
          <div class="welcome-sub">
            {{ userStore.user?.roleName }} · {{ userStore.user?.deptName || '未分组' }} · 今天是 {{ today }}
          </div>
        </div>
        <a-space wrap>
          <a-button v-if="userStore.hasPerm('ticket:create')" type="primary" @click="createOpen = true">
            <PlusOutlined /> 新建工单
          </a-button>
          <a-button v-if="userStore.hasPerm('ticket:grab')" @click="router.push('/pool')">
            <ThunderboltOutlined /> 去抢单池
          </a-button>
          <a-button v-if="userStore.hasPerm('chat:use')" @click="router.push('/ai')">
            <RobotOutlined /> AI 助手
          </a-button>
          <a-button v-if="userStore.hasPerm('stats:view')" @click="router.push('/stats')">
            <BarChartOutlined /> 统计报表
          </a-button>
        </a-space>
      </div>
    </a-card>

    <a-row :gutter="16" style="margin-top: 16px">
      <a-col v-for="card in statCards" :key="card.title" :xs="12" :sm="8" :lg="4">
        <a-card :bordered="false" class="stat-card" :loading="loading">
          <div style="display: flex; align-items: center; gap: 12px">
            <div class="stat-icon" :style="{ background: card.bg, color: card.color }">
              <component :is="card.icon" />
            </div>
            <a-statistic :title="card.title" :value="card.value" :suffix="card.suffix" />
          </div>
        </a-card>
      </a-col>
    </a-row>

    <a-row :gutter="16" style="margin-top: 16px">
      <a-col :xs="24" :lg="12">
        <a-card :bordered="false" :title="primaryList.title" :extra="primaryList.extra">
          <template #extra>
            <a-button type="link" size="small" @click="router.push(primaryList.link)">查看全部</a-button>
          </template>
          <a-table
            :columns="miniColumns"
            :data-source="primaryList.rows"
            :pagination="false"
            :loading="loading"
            row-key="id"
            size="small"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'title'">
                <a class="clickable" @click="router.push(`/tickets/${record.id}`)">{{ record.title }}</a>
              </template>
              <template v-else-if="column.key === 'status'">
                <a-tag :color="statusMeta(record.status).color">{{ statusMeta(record.status).label }}</a-tag>
              </template>
              <template v-else-if="column.key === 'priority'">
                <a-tag :color="priorityMeta(record.priority).color">{{ priorityMeta(record.priority).label }}</a-tag>
              </template>
              <template v-else-if="column.key === 'sla'">
                <a-tag :color="slaMeta(record.slaStatus).color">{{ slaMeta(record.slaStatus).label }}</a-tag>
              </template>
              <template v-else-if="column.key === 'createTime'">
                {{ formatTime(record.createTime, 'MM-DD HH:mm') }}
              </template>
            </template>
            <template #emptyText>
              <a-empty description="暂无数据" :image-style="{ height: '48px' }" />
            </template>
          </a-table>
        </a-card>
      </a-col>
      <a-col :xs="24" :lg="12">
        <a-card :bordered="false" :title="secondaryList.title">
          <template #extra>
            <a-button type="link" size="small" @click="router.push(secondaryList.link)">查看全部</a-button>
          </template>
          <a-table
            :columns="miniColumns"
            :data-source="secondaryList.rows"
            :pagination="false"
            :loading="loading"
            row-key="id"
            size="small"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'title'">
                <a class="clickable" @click="router.push(`/tickets/${record.id}`)">{{ record.title }}</a>
              </template>
              <template v-else-if="column.key === 'status'">
                <a-tag :color="statusMeta(record.status).color">{{ statusMeta(record.status).label }}</a-tag>
              </template>
              <template v-else-if="column.key === 'priority'">
                <a-tag :color="priorityMeta(record.priority).color">{{ priorityMeta(record.priority).label }}</a-tag>
              </template>
              <template v-else-if="column.key === 'sla'">
                <a-tag :color="slaMeta(record.slaStatus).color">{{ slaMeta(record.slaStatus).label }}</a-tag>
              </template>
              <template v-else-if="column.key === 'createTime'">
                {{ formatTime(record.createTime, 'MM-DD HH:mm') }}
              </template>
            </template>
            <template #emptyText>
              <a-empty description="暂无数据" :image-style="{ height: '48px' }" />
            </template>
          </a-table>
        </a-card>
      </a-col>
    </a-row>

    <TicketCreateModal v-model:open="createOpen" @created="onCreated" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import dayjs from 'dayjs'
import {
  PlusOutlined,
  ThunderboltOutlined,
  RobotOutlined,
  BarChartOutlined,
  ClockCircleOutlined,
  SyncOutlined,
  CheckCircleOutlined,
  ExclamationCircleOutlined,
  FieldTimeOutlined,
  StarOutlined,
} from '@ant-design/icons-vue'
import { useUserStore } from '@/stores/user'
import { statsApi, ticketApi } from '@/api'
import { formatTime, priorityMeta, slaMeta, statusMeta } from '@/utils/format'
import TicketCreateModal from '@/components/TicketCreateModal.vue'

const router = useRouter()
const userStore = useUserStore()
const loading = ref(false)
const createOpen = ref(false)
const today = dayjs().format('YYYY年MM月DD日')
const overview = ref<any>({})
const counts = reactive({ mine: 0, pending: 0, processing: 0, waitingAccept: 0, pool: 0 })

const miniColumns = [
  { title: '工单', key: 'title', ellipsis: true },
  { title: '状态', key: 'status', width: 84 },
  { title: '优先级', key: 'priority', width: 76 },
  { title: 'SLA', key: 'sla', width: 70 },
  { title: '创建时间', key: 'createTime', width: 100 },
]

const primaryList = reactive<{ title: string; link: string; rows: any[] }>({ title: '列表', link: '/tickets', rows: [] })
const secondaryList = reactive<{ title: string; link: string; rows: any[] }>({ title: '列表', link: '/tickets', rows: [] })

const statCards = computed(() => {
  const s = overview.value || {}
  if (userStore.hasPerm('stats:view')) {
    return [
      { title: '待处理', value: s.pending ?? 0, icon: ClockCircleOutlined, color: '#fa8c16', bg: '#fff7e6' },
      { title: '处理中', value: s.processing ?? 0, icon: SyncOutlined, color: '#1677ff', bg: '#e6f4ff' },
      { title: '待验收', value: s.waitingAccept ?? 0, icon: CheckCircleOutlined, color: '#722ed1', bg: '#f9f0ff' },
      { title: 'SLA 超时', value: s.slaBreach ?? 0, icon: ExclamationCircleOutlined, color: '#ff4d4f', bg: '#fff1f0' },
      { title: '今日新增', value: s.todayNew ?? 0, icon: PlusOutlined, color: '#13c2c2', bg: '#e6fffb' },
      { title: '平均满意度', value: s.avgSatisfaction ? Number(s.avgSatisfaction).toFixed(1) : '-', icon: StarOutlined, color: '#eb2f96', bg: '#fff0f6' },
    ]
  }
  if (userStore.isEngineer) {
    return [
      { title: '抢单池', value: counts.pool, icon: ThunderboltOutlined, color: '#fa8c16', bg: '#fff7e6' },
      { title: '我的处理中', value: counts.processing, icon: SyncOutlined, color: '#1677ff', bg: '#e6f4ff' },
      { title: '待验收', value: counts.waitingAccept, icon: CheckCircleOutlined, color: '#722ed1', bg: '#f9f0ff' },
      { title: '我创建的', value: counts.mine, icon: PlusOutlined, color: '#13c2c2', bg: '#e6fffb' },
    ]
  }
  return [
    { title: '我创建的工单', value: counts.mine, icon: PlusOutlined, color: '#1677ff', bg: '#e6f4ff' },
    { title: '待处理', value: counts.pending, icon: ClockCircleOutlined, color: '#fa8c16', bg: '#fff7e6' },
    { title: '处理中', value: counts.processing, icon: SyncOutlined, color: '#13c2c2', bg: '#e6fffb' },
    { title: '待我验收', value: counts.waitingAccept, icon: CheckCircleOutlined, color: '#722ed1', bg: '#f9f0ff' },
  ]
})

async function load() {
  loading.value = true
  try {
    if (userStore.hasPerm('stats:view')) {
      overview.value = await statsApi.overview()
      const [pending, sla] = await Promise.all([
        ticketApi.page({ scope: 'all', status: 0, size: 5, page: 1 }),
        ticketApi.page({ scope: 'all', slaStatus: 1, size: 5, page: 1 }),
      ])
      primaryList.title = '待派单工单'
      primaryList.link = '/tickets'
      primaryList.rows = pending.records || []
      secondaryList.title = 'SLA 预警工单'
      secondaryList.link = '/tickets'
      secondaryList.rows = sla.records || []
    } else if (userStore.isEngineer) {
      const [pool, processing, waiting, mine] = await Promise.all([
        ticketApi.pool({ size: 5, page: 1 }),
        ticketApi.page({ scope: 'mine', status: 1, size: 5, page: 1 }),
        ticketApi.page({ scope: 'mine', status: 2, size: 1, page: 1 }),
        ticketApi.page({ scope: 'mine', size: 1, page: 1 }),
      ])
      counts.pool = pool.total || 0
      counts.processing = processing.total || 0
      counts.waitingAccept = waiting.total || 0
      counts.mine = mine.total || 0
      primaryList.title = '抢单池（本组待处理）'
      primaryList.link = '/pool'
      primaryList.rows = pool.records || []
      secondaryList.title = '我的处理中工单'
      secondaryList.link = '/tickets'
      secondaryList.rows = processing.records || []
    } else {
      const [mine, pending, processing, waiting, recent] = await Promise.all([
        ticketApi.page({ scope: 'mine', size: 1, page: 1 }),
        ticketApi.page({ scope: 'mine', status: 0, size: 1, page: 1 }),
        ticketApi.page({ scope: 'mine', status: 1, size: 1, page: 1 }),
        ticketApi.page({ scope: 'mine', status: 2, size: 5, page: 1 }),
        ticketApi.page({ scope: 'mine', size: 5, page: 1 }),
      ])
      counts.mine = mine.total || 0
      counts.pending = pending.total || 0
      counts.processing = processing.total || 0
      counts.waitingAccept = waiting.total || 0
      primaryList.title = '待我验收的工单'
      primaryList.link = '/tickets'
      primaryList.rows = waiting.records || []
      secondaryList.title = '我最近的工单'
      secondaryList.link = '/tickets'
      secondaryList.rows = recent.records || []
    }
  } finally {
    loading.value = false
  }
}

function onCreated(ticket: any) {
  createOpen.value = false
  if (ticket?.id) {
    // 建单后直达详情，避免用户提交完不知道工单去了哪里
    router.push(`/tickets/${ticket.id}`)
    return
  }
  load()
}

onMounted(load)
</script>

<style scoped>
.welcome-card {
  border-radius: 12px;
  background: linear-gradient(120deg, #ffffff 0%, #f0f7ff 100%);
}

.welcome-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.welcome-title {
  font-size: 22px;
  font-weight: 700;
}

.welcome-sub {
  color: rgba(0, 0, 0, 0.55);
  margin-top: 6px;
  font-size: 13px;
}
</style>
