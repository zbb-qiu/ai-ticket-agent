<template>
  <div class="page">
    <div class="page-header">
      <div>
        <a-space>
          <a-button size="small" @click="router.back()"><ArrowLeftOutlined /> 返回</a-button>
          <h2 class="page-title" style="margin: 0">{{ ci?.ciCode }} · {{ ci?.name }}</h2>
          <a-tag v-if="ci">{{ typeLabel(ci.ciType) }}</a-tag>
          <a-tag v-if="ci" :color="envMeta(ci.env).color">{{ envMeta(ci.env).label }}</a-tag>
          <a-tag v-if="ci" :color="statusMeta(ci.status).color">{{ statusMeta(ci.status).label }}</a-tag>
        </a-space>
      </div>
      <a-space v-if="canManage && ci">
        <a-button type="primary" @click="openEdit"><EditOutlined /> 编辑</a-button>
        <a-popconfirm title="确认删除该配置项？存在关系或单据关联时会被拒绝" @confirm="onRemove">
          <a-button danger>删除</a-button>
        </a-popconfirm>
      </a-space>
    </div>

    <a-row :gutter="16">
      <a-col :xs="24" :lg="10">
        <a-card title="配置项属性" :bordered="false" style="margin-bottom: 16px">
          <a-descriptions :column="1" size="small">
            <a-descriptions-item label="编号">{{ ci?.ciCode }}</a-descriptions-item>
            <a-descriptions-item label="名称">{{ ci?.name }}</a-descriptions-item>
            <a-descriptions-item label="类型">{{ typeLabel(ci?.ciType) }}</a-descriptions-item>
            <a-descriptions-item label="环境">{{ envMeta(ci?.env ?? 0).label }}</a-descriptions-item>
            <a-descriptions-item label="状态">{{ statusMeta(ci?.status ?? 0).label }}</a-descriptions-item>
            <a-descriptions-item label="IP">{{ ci?.ip || '-' }}</a-descriptions-item>
            <a-descriptions-item label="位置">{{ ci?.location || '-' }}</a-descriptions-item>
            <a-descriptions-item label="规格/型号">{{ ci?.spec || '-' }}</a-descriptions-item>
            <a-descriptions-item label="说明">{{ ci?.description || '-' }}</a-descriptions-item>
            <a-descriptions-item label="创建时间">{{ formatTime(ci?.createTime) }}</a-descriptions-item>
          </a-descriptions>
        </a-card>

        <a-card :bordered="false" style="margin-bottom: 16px">
          <template #title>
            关联关系（{{ relations.length }}）
            <a-button v-if="canManage" type="link" size="small" @click="openRelation">+ 新增关系</a-button>
          </template>
          <a-table :columns="relationColumns" :data-source="relations" row-key="id" size="small" :pagination="false">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'dir'">
                <a-tag :color="record.direction === 'OUT' ? 'blue' : 'purple'">{{ record.direction === 'OUT' ? '出向' : '入向' }}</a-tag>
              </template>
              <template v-else-if="column.key === 'rel'">{{ REL_TYPES[record.relationType] || '关系' }}</template>
              <template v-else-if="column.key === 'target'">
                <a v-if="record.ciId" @click="router.push(`/cmdb/${record.ciId}`)">{{ record.ciName }}（{{ record.ciCode }}）</a>
                <span v-else>-</span>
              </template>
              <template v-else-if="column.key === 'action'">
                <a-popconfirm v-if="canManage" title="删除该关系？" @confirm="onRemoveRelation(record.id)">
                  <a-button type="link" size="small" danger>删除</a-button>
                </a-popconfirm>
              </template>
            </template>
          </a-table>
        </a-card>

        <a-card :bordered="false">
          <template #title>关联单据（{{ links.length }}）</template>
          <a-list :data-source="links" size="small" :locale="{ emptyText: '暂无关联工单/变更/问题' }">
            <template #renderItem="{ item }">
              <a-list-item>
                <a-tag>{{ item.bizType }}</a-tag>
                <a @click="goBiz(item)">#{{ item.bizId }} {{ item.title || '' }}</a>
              </a-list-item>
            </template>
          </a-list>
        </a-card>
      </a-col>

      <a-col :xs="24" :lg="14">
        <a-card :bordered="false" style="margin-bottom: 16px">
          <template #title>
            影响分析
            <span class="sub" style="margin-left: 8px">依赖本配置项的下游对象（最多 3 层）</span>
          </template>
          <a-row :gutter="12" style="margin-bottom: 12px">
            <a-col :span="8"><a-statistic title="受影响配置项" :value="Math.max(0, (impact.nodes?.length || 1) - 1)" /></a-col>
            <a-col :span="8"><a-statistic title="关联未关闭工单" :value="impact.openTickets || 0" /></a-col>
            <a-col :span="8"><a-statistic title="进行中变更" :value="impact.activeChanges || 0" /></a-col>
          </a-row>
          <div ref="graphRef" style="width: 100%; height: 360px"></div>
          <a-empty v-if="(impact.nodes?.length || 0) <= 1" description="暂无下游依赖关系" :image="false" />
        </a-card>
      </a-col>
    </a-row>

    <a-modal v-model:open="relationOpen" title="新增关系" :confirm-loading="saving" @ok="onAddRelation">
      <a-form layout="vertical">
        <a-form-item label="当前配置项指向的目标" required>
          <a-select v-model:value="relationForm.targetCiId" show-search option-filter-prop="label" placeholder="选择目标配置项" :options="ciOptions" />
        </a-form-item>
        <a-form-item label="关系类型">
          <a-select v-model:value="relationForm.relationType">
            <a-select-option :value="0">依赖（DEPENDS_ON）</a-select-option>
            <a-select-option :value="1">部署于（RUNS_ON）</a-select-option>
            <a-select-option :value="2">连接到（CONNECTS_TO）</a-select-option>
            <a-select-option :value="3">属于（BELONGS_TO）</a-select-option>
          </a-select>
        </a-form-item>
        <div class="sub">例如：OA 应用 → 依赖 → MySQL 主库；影响分析时对 MySQL 可查到依赖它的 OA 应用。</div>
      </a-form>
    </a-modal>

    <a-modal v-model:open="editOpen" title="编辑配置项" width="620px" :confirm-loading="saving" @ok="onSave">
      <a-form layout="vertical">
        <a-row :gutter="12">
          <a-col :span="12"><a-form-item label="名称" required><a-input v-model:value="editForm.name" :maxlength="128" /></a-form-item></a-col>
          <a-col :span="12"><a-form-item label="编号"><a-input v-model:value="editForm.ciCode" /></a-form-item></a-col>
        </a-row>
        <a-row :gutter="12">
          <a-col :span="8">
            <a-form-item label="类型" required>
              <a-select v-model:value="editForm.ciType">
                <a-select-option v-for="t in TYPE_OPTIONS" :key="t.value" :value="t.value">{{ t.label }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="8">
            <a-form-item label="环境">
              <a-select v-model:value="editForm.env">
                <a-select-option v-for="e in ENV_OPTIONS" :key="e.value" :value="e.value">{{ e.label }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="8">
            <a-form-item label="状态">
              <a-select v-model:value="editForm.status">
                <a-select-option v-for="s in STATUS_OPTIONS" :key="s.value" :value="s.value">{{ s.label }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
        </a-row>
        <a-row :gutter="12">
          <a-col :span="12"><a-form-item label="IP"><a-input v-model:value="editForm.ip" /></a-form-item></a-col>
          <a-col :span="12"><a-form-item label="位置"><a-input v-model:value="editForm.location" /></a-form-item></a-col>
        </a-row>
        <a-form-item label="规格/型号"><a-input v-model:value="editForm.spec" /></a-form-item>
        <a-form-item label="说明"><a-textarea v-model:value="editForm.description" :rows="2" /></a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import { ArrowLeftOutlined, EditOutlined } from '@ant-design/icons-vue'
import * as echarts from 'echarts'
import { useUserStore } from '@/stores/user'
import { cmdbApi } from '@/api'
import { formatTime } from '@/utils/format'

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
const REL_TYPES: Record<number, string> = { 0: '依赖', 1: '部署于', 2: '连接到', 3: '属于' }
const typeLabel = (code?: string) => TYPE_OPTIONS.find((t) => t.value === code)?.label || code || '-'
const envMeta = (code: number) => ENV_OPTIONS.find((e) => e.value === code) || { value: code, label: '未知', color: 'default' }
const statusMeta = (code: number) => STATUS_OPTIONS.find((s) => s.value === code) || { value: code, label: '未知', color: 'default' }

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const ciId = computed(() => Number(route.params.id))
const canManage = computed(() => userStore.hasPerm('cmdb:manage'))

const ci = ref<any>(null)
const relations = ref<any[]>([])
const links = ref<any[]>([])
const impact = ref<any>({ nodes: [], edges: [], openTickets: 0, activeChanges: 0 })
const saving = ref(false)
const graphRef = ref<HTMLElement | null>(null)
let chart: echarts.ECharts | null = null

const relationColumns = [
  { title: '方向', key: 'dir', width: 70 },
  { title: '关系', key: 'rel', width: 80 },
  { title: '对象', key: 'target' },
  { title: '操作', key: 'action', width: 70 },
]

async function load() {
  const data: any = await cmdbApi.detail(ciId.value)
  ci.value = data.ci
  relations.value = data.relations || []
  links.value = data.links || []
  const imp: any = await cmdbApi.impact(ciId.value)
  impact.value = imp || { nodes: [], edges: [] }
  await nextTick()
  renderGraph()
}

function renderGraph() {
  if (!graphRef.value) return
  if (!chart) chart = echarts.init(graphRef.value)
  const nodes = impact.value.nodes || []
  const edges = impact.value.edges || []
  if (nodes.length <= 1) {
    chart.clear()
    return
  }
  const depthColors = ['#1677ff', '#52c41a', '#fa8c16', '#eb2f96']
  chart.setOption({
    tooltip: { formatter: (p: any) => (p.dataType === 'edge' ? REL_TYPES[p.data.relationType] || '关系' : p.name) },
    series: [
      {
        type: 'graph',
        layout: 'force',
        roam: true,
        label: { show: true, position: 'bottom', fontSize: 11 },
        force: { repulsion: 260, edgeLength: 140 },
        edgeSymbol: ['none', 'arrow'],
        edgeSymbolSize: 8,
        data: nodes.map((n: any) => ({
          id: String(n.id),
          name: n.name,
          symbolSize: n.depth === 0 ? 54 : 40,
          itemStyle: { color: depthColors[Math.min(n.depth, 3)] },
        })),
        links: edges.map((e: any) => ({ source: String(e.source), target: String(e.target), relationType: e.relationType })),
      },
    ],
  })
}

function resizeGraph() {
  chart?.resize()
}

const relationOpen = ref(false)
const relationForm = reactive<{ targetCiId?: number; relationType: number }>({ relationType: 0 })
const ciOptions = ref<{ value: number; label: string }[]>([])

async function openRelation() {
  relationForm.targetCiId = undefined
  relationForm.relationType = 0
  relationOpen.value = true
  const data: any = await cmdbApi.page({ page: 1, size: 200 })
  ciOptions.value = (data.records || [])
    .filter((x: any) => x.id !== ciId.value)
    .map((x: any) => ({ value: x.id, label: `${x.name}（${x.ciCode}）` }))
}

async function onAddRelation() {
  if (!relationForm.targetCiId) {
    message.warning('请选择目标配置项')
    return
  }
  saving.value = true
  try {
    await cmdbApi.addRelation(ciId.value, { ...relationForm })
    message.success('关系已添加')
    relationOpen.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function onRemoveRelation(relationId: number) {
  await cmdbApi.removeRelation(relationId)
  message.success('关系已删除')
  await load()
}

const editOpen = ref(false)
const editForm = reactive<any>({})
function openEdit() {
  Object.assign(editForm, { ...ci.value })
  editOpen.value = true
}
async function onSave() {
  if (!editForm.name?.trim()) {
    message.warning('请填写名称')
    return
  }
  saving.value = true
  try {
    await cmdbApi.update(ciId.value, { ...editForm })
    message.success('已保存')
    editOpen.value = false
    await load()
  } finally {
    saving.value = false
  }
}
async function onRemove() {
  await cmdbApi.remove(ciId.value)
  message.success('已删除')
  router.push('/cmdb')
}

function goBiz(item: any) {
  if (item.bizType === 'TICKET') router.push(`/tickets/${item.bizId}`)
  else if (item.bizType === 'CHANGE') router.push(`/changes/${item.bizId}`)
  else router.push(`/problems/${item.bizId}`)
}

watch(() => route.params.id, () => {
  if (route.params.id) load()
})
onMounted(() => {
  load()
  window.addEventListener('resize', resizeGraph)
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', resizeGraph)
  chart?.dispose()
  chart = null
})
</script>

<style scoped>
.sub {
  font-size: 12px;
  color: rgba(0, 0, 0, 0.45);
}
</style>
