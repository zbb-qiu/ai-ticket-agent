<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h2 class="page-title">自动化规则</h2>
        <div class="page-subtitle">条件 → 动作：工单创建 / SLA 预警 / 解决 / 关闭时自动派组、改优先级、通知或追加备注</div>
      </div>
      <a-space>
        <a-button :loading="loading" @click="load"><ReloadOutlined /> 刷新</a-button>
        <a-button v-if="userStore.hasPerm('automation:manage')" type="primary" @click="openEdit(null)">
          <PlusOutlined /> 新建规则
        </a-button>
      </a-space>
    </div>

    <a-card :bordered="false">
      <a-tabs v-model:activeKey="activeTab">
        <a-tab-pane key="rules" tab="规则列表">
          <a-form layout="inline" style="margin-bottom: 12px" @finish="onSearch">
            <a-form-item label="关键词">
              <a-input v-model:value="query.keyword" placeholder="规则名称" allow-clear style="width: 180px" />
            </a-form-item>
            <a-form-item label="状态">
              <a-select v-model:value="query.enabled" placeholder="全部" allow-clear style="width: 110px">
                <a-select-option :value="1">启用</a-select-option>
                <a-select-option :value="0">停用</a-select-option>
              </a-select>
            </a-form-item>
            <a-form-item>
              <a-space>
                <a-button type="primary" html-type="submit"><SearchOutlined /> 查询</a-button>
                <a-button @click="onReset">重置</a-button>
              </a-space>
            </a-form-item>
          </a-form>

          <a-table :columns="columns" :data-source="rows" :loading="loading" row-key="id" :pagination="pagination" @change="onTableChange">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'name'">
                <div style="font-weight: 500">{{ record.name }}</div>
                <div class="sub">{{ record.description || '-' }}</div>
              </template>
              <template v-else-if="column.key === 'triggerEvent'">
                <a-tag color="blue">{{ triggerLabel(record.triggerEvent) }}</a-tag>
              </template>
              <template v-else-if="column.key === 'conditions'">
                <span class="sub">{{ conditionsText(record.conditions) }}</span>
              </template>
              <template v-else-if="column.key === 'actions'">
                <span class="sub">{{ actionsText(record.actions) }}</span>
              </template>
              <template v-else-if="column.key === 'enabled'">
                <a-switch
                  :checked="record.enabled === 1"
                  :disabled="!userStore.hasPerm('automation:manage')"
                  @change="(v: any) => toggleStatus(record, !!v)"
                />
              </template>
              <template v-else-if="column.key === 'action'">
                <a-space>
                  <a-button type="link" size="small" @click="openTest(record)">试运行</a-button>
                  <a-button v-if="userStore.hasPerm('automation:manage')" type="link" size="small" @click="openEdit(record)">编辑</a-button>
                  <a-popconfirm v-if="userStore.hasPerm('automation:manage')" title="确认删除该规则？" @confirm="removeRule(record)">
                    <a-button type="link" size="small" danger>删除</a-button>
                  </a-popconfirm>
                </a-space>
              </template>
            </template>
          </a-table>
        </a-tab-pane>

        <a-tab-pane key="logs" tab="执行日志">
          <a-form layout="inline" style="margin-bottom: 12px" @finish="loadLogs">
            <a-form-item label="工单 ID">
              <a-input-number v-model:value="logQuery.ticketId" :min="1" style="width: 120px" />
            </a-form-item>
            <a-form-item label="规则 ID">
              <a-input-number v-model:value="logQuery.ruleId" :min="1" style="width: 120px" />
            </a-form-item>
            <a-form-item>
              <a-button type="primary" html-type="submit"><SearchOutlined /> 查询</a-button>
            </a-form-item>
          </a-form>
          <a-table :columns="logColumns" :data-source="logs" :loading="logLoading" row-key="id" :pagination="logPagination" @change="onLogTableChange">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'triggerEvent'">
                <a-tag color="blue">{{ triggerLabel(record.triggerEvent) }}</a-tag>
              </template>
              <template v-else-if="column.key === 'success'">
                <a-tag :color="record.success === 1 ? 'green' : 'red'">{{ record.success === 1 ? '成功' : '失败' }}</a-tag>
              </template>
            </template>
          </a-table>
        </a-tab-pane>
      </a-tabs>
    </a-card>

    <!-- 规则编辑 -->
    <a-modal
      v-model:open="editOpen"
      :title="editForm.id ? '编辑自动化规则' : '新建自动化规则'"
      width="820px"
      :confirm-loading="saving"
      @ok="saveEdit"
    >
      <a-form layout="vertical">
        <a-row :gutter="16">
          <a-col :span="12">
            <a-form-item label="规则名称" required>
              <a-input v-model:value="editForm.name" :maxlength="100" placeholder="例如：紧急网络工单自动派组" />
            </a-form-item>
          </a-col>
          <a-col :span="6">
            <a-form-item label="触发事件" required>
              <a-select v-model:value="editForm.triggerEvent">
                <a-select-option v-for="t in TRIGGER_OPTIONS" :key="t.value" :value="t.value">{{ t.label }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="6">
            <a-form-item label="优先级（小者先执行）">
              <a-input-number v-model:value="editForm.priority" :min="0" style="width: 100%" />
            </a-form-item>
          </a-col>
        </a-row>
        <a-form-item label="说明">
          <a-input v-model:value="editForm.description" :maxlength="255" placeholder="规则用途说明（可选）" />
        </a-form-item>

        <a-divider orientation="left" style="margin: 8px 0 12px">条件（全部满足才执行）</a-divider>
        <div v-for="(c, idx) in editForm.conditions" :key="idx" class="builder-row">
          <a-select v-model:value="c.field" style="width: 160px" placeholder="字段">
            <a-select-option v-for="f in FIELD_OPTIONS" :key="f.value" :value="f.value">{{ f.label }}</a-select-option>
          </a-select>
          <a-select v-model:value="c.op" style="width: 120px" placeholder="操作符">
            <a-select-option v-for="o in OP_OPTIONS" :key="o.value" :value="o.value">{{ o.label }}</a-select-option>
          </a-select>
          <a-input v-model:value="c.valueText" placeholder="值（in 用逗号分隔，例如 2,3）" style="flex: 1" />
          <a-button type="link" danger size="small" @click="editForm.conditions.splice(idx, 1)">删除</a-button>
        </div>
        <a-button type="dashed" block @click="editForm.conditions.push({ field: 'priority', op: 'gte', valueText: '' })">
          <PlusOutlined /> 添加条件
        </a-button>

        <a-divider orientation="left" style="margin: 16px 0 12px">动作（按顺序执行）</a-divider>
        <div v-for="(a, idx) in editForm.actions" :key="idx" class="builder-row">
          <a-select v-model:value="a.type" style="width: 170px" placeholder="动作类型" @change="onActionTypeChange(a)">
            <a-select-option v-for="t in ACTION_OPTIONS" :key="t.value" :value="t.value">{{ t.label }}</a-select-option>
          </a-select>
          <template v-if="a.type === 'ASSIGN_GROUP'">
            <a-select v-model:value="a.params.groupId" placeholder="处理组" style="width: 180px">
              <a-select-option v-for="d in depts" :key="d.id" :value="d.id">{{ d.name }}</a-select-option>
            </a-select>
          </template>
          <template v-else-if="a.type === 'ASSIGN_USER'">
            <a-select v-model:value="a.params.userId" placeholder="工程师" style="width: 180px">
              <a-select-option v-for="u in engineers" :key="u.id" :value="u.id">{{ u.nickname || u.username }}</a-select-option>
            </a-select>
          </template>
          <template v-else-if="a.type === 'SET_PRIORITY'">
            <a-select v-model:value="a.params.priority" placeholder="优先级" style="width: 140px">
              <a-select-option v-for="p in PRIORITY_OPTIONS" :key="p.value" :value="p.value">{{ p.label }}</a-select-option>
            </a-select>
          </template>
          <template v-else-if="a.type === 'SET_CATEGORY'">
            <a-select v-model:value="a.params.category" placeholder="分类" style="width: 160px">
              <a-select-option v-for="c in CATEGORY_OPTIONS" :key="c" :value="c">{{ c }}</a-select-option>
            </a-select>
          </template>
          <template v-else-if="a.type === 'NOTIFY'">
            <a-select v-model:value="a.params.role" placeholder="通知角色" style="width: 140px">
              <a-select-option value="ADMIN">管理员</a-select-option>
              <a-select-option value="SUPERVISOR">服务台主管</a-select-option>
              <a-select-option value="ENGINEER">工程师</a-select-option>
            </a-select>
            <a-input v-model:value="a.params.title" placeholder="通知标题" style="width: 170px" />
            <a-input v-model:value="a.params.content" placeholder="通知内容" style="flex: 1" />
          </template>
          <template v-else-if="a.type === 'ADD_COMMENT'">
            <a-input v-model:value="a.params.content" placeholder="内部备注内容" style="flex: 1" />
          </template>
          <template v-else>
            <span class="sub" style="flex: 1">按技能 + 负载 + 值班智能选人并指派</span>
          </template>
          <a-button type="link" danger size="small" @click="editForm.actions.splice(idx, 1)">删除</a-button>
        </div>
        <a-button type="dashed" block @click="addAction"><PlusOutlined /> 添加动作</a-button>
      </a-form>
    </a-modal>

    <!-- 试运行 -->
    <a-modal v-model:open="testOpen" title="试运行（只判断条件，不执行动作）" :confirm-loading="testing" @ok="submitTest">
      <a-form layout="vertical">
        <a-form-item label="规则">
          <a-input :value="testRule?.name" disabled />
        </a-form-item>
        <a-form-item label="工单 ID" required>
          <a-input-number v-model:value="testTicketId" :min="1" style="width: 100%" placeholder="输入要测试的工单 ID" />
        </a-form-item>
        <a-alert v-if="testResult !== null" :type="testResult ? 'success' : 'warning'" show-icon
          :message="testResult ? '条件匹配，命中后规则动作会被执行' : '条件不匹配，不会触发任何动作'" />
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { message } from 'ant-design-vue'
import { PlusOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons-vue'
import { useUserStore } from '@/stores/user'
import { automationApi, deptApi, userApi } from '@/api'
import { CATEGORY_OPTIONS, PRIORITY_OPTIONS } from '@/utils/format'

const TRIGGER_OPTIONS = [
  { value: 'TICKET_CREATED', label: '工单创建' },
  { value: 'TICKET_SLA_WARNING', label: 'SLA 预警/超时' },
  { value: 'TICKET_RESOLVED', label: '工单解决' },
  { value: 'TICKET_CLOSED', label: '工单关闭' },
]
const FIELD_OPTIONS = [
  { value: 'category', label: '分类 category' },
  { value: 'priority', label: '优先级 priority' },
  { value: 'source', label: '来源 source' },
  { value: 'status', label: '状态 status' },
  { value: 'groupId', label: '处理组 groupId' },
  { value: 'creatorDeptId', label: '报单人部门 creatorDeptId' },
  { value: 'title', label: '标题 title' },
  { value: 'description', label: '描述 description' },
  { value: 'slaStatus', label: 'SLA 状态 slaStatus' },
]
const OP_OPTIONS = [
  { value: 'eq', label: '等于 eq' },
  { value: 'ne', label: '不等于 ne' },
  { value: 'in', label: '包含于 in' },
  { value: 'contains', label: '包含 contains' },
  { value: 'gte', label: '大于等于 gte' },
  { value: 'lte', label: '小于等于 lte' },
]
const ACTION_OPTIONS = [
  { value: 'ASSIGN_GROUP', label: '指派到处理组' },
  { value: 'ASSIGN_USER', label: '指派给工程师' },
  { value: 'SET_PRIORITY', label: '修改优先级' },
  { value: 'SET_CATEGORY', label: '修改分类' },
  { value: 'NOTIFY', label: '发送通知' },
  { value: 'ADD_COMMENT', label: '追加内部备注' },
  { value: 'AUTO_ASSIGN', label: '智能派单' },
]

const userStore = useUserStore()
const activeTab = ref('rules')
const loading = ref(false)
const rows = ref<any[]>([])
const pagination = reactive({ current: 1, pageSize: 10, total: 0, showTotal: (t: number) => `共 ${t} 条` })
const query = reactive<{ keyword?: string; enabled?: number }>({})
const columns = [
  { title: '规则', key: 'name' },
  { title: '触发事件', key: 'triggerEvent', width: 120 },
  { title: '条件', key: 'conditions' },
  { title: '动作', key: 'actions' },
  { title: '优先级', dataIndex: 'priority', key: 'priority', width: 80 },
  { title: '启用', key: 'enabled', width: 80 },
  { title: '操作', key: 'action', width: 170 },
]

function triggerLabel(value: string) {
  return TRIGGER_OPTIONS.find((t) => t.value === value)?.label || value
}

function conditionsText(conditions: any[]) {
  if (!conditions?.length) return '无条件（总是执行）'
  return conditions
    .map((c) => `${c.field} ${c.op} ${Array.isArray(c.value) ? c.value.join('/') : c.value}`)
    .join(' 且 ')
}

function actionsText(actions: any[]) {
  if (!actions?.length) return '-'
  return actions
    .map((a) => ACTION_OPTIONS.find((t) => t.value === a.type)?.label || a.type)
    .join(' → ')
}

async function load() {
  loading.value = true
  try {
    const res: any = await automationApi.page({
      keyword: query.keyword || undefined,
      enabled: query.enabled,
      page: pagination.current,
      size: pagination.pageSize,
    })
    rows.value = res.records || []
    pagination.total = res.total || 0
  } finally {
    loading.value = false
  }
}

function onSearch() {
  pagination.current = 1
  load()
}

function onReset() {
  query.keyword = undefined
  query.enabled = undefined
  onSearch()
}

function onTableChange(p: any) {
  pagination.current = p.current
  pagination.pageSize = p.pageSize
  load()
}

async function toggleStatus(record: any, enabled: boolean) {
  await automationApi.setStatus(record.id, enabled)
  message.success(enabled ? '规则已启用' : '规则已停用')
  await load()
}

async function removeRule(record: any) {
  await automationApi.remove(record.id)
  message.success('规则已删除')
  await load()
}

// ---------- 编辑 ----------
const editOpen = ref(false)
const saving = ref(false)
const depts = ref<any[]>([])
const engineers = ref<any[]>([])
const editForm = reactive<{
  id?: number
  name: string
  description: string
  triggerEvent: string
  priority: number
  enabled: boolean
  conditions: any[]
  actions: any[]
}>({ name: '', description: '', triggerEvent: 'TICKET_CREATED', priority: 100, enabled: true, conditions: [], actions: [] })

async function loadOptions() {
  try {
    const [d, u]: any = await Promise.all([deptApi.list(), userApi.options({ role: 2 })])
    depts.value = (d || []).filter((x: any) => x.enabled === 1)
    engineers.value = u || []
  } catch (e) {
    depts.value = []
    engineers.value = []
  }
}

function openEdit(record: any) {
  loadOptions()
  if (record) {
    editForm.id = record.id
    editForm.name = record.name
    editForm.description = record.description || ''
    editForm.triggerEvent = record.triggerEvent
    editForm.priority = record.priority ?? 100
    editForm.enabled = record.enabled === 1
    editForm.conditions = (record.conditions || []).map((c: any) => ({
      field: c.field,
      op: c.op,
      valueText: Array.isArray(c.value) ? c.value.join(',') : String(c.value ?? ''),
    }))
    editForm.actions = (record.actions || []).map((a: any) => ({
      type: a.type,
      params: { ...(a.params || {}) },
    }))
  } else {
    editForm.id = undefined
    editForm.name = ''
    editForm.description = ''
    editForm.triggerEvent = 'TICKET_CREATED'
    editForm.priority = 100
    editForm.enabled = true
    editForm.conditions = []
    editForm.actions = [{ type: 'ASSIGN_GROUP', params: {} }]
  }
  editOpen.value = true
}

function addAction() {
  editForm.actions.push({ type: 'AUTO_ASSIGN', params: {} })
}

function onActionTypeChange(action: any) {
  // 切换动作类型时重置参数，避免残留不相关字段导致后端校验失败
  action.params = {}
}

function parseValue(text: string, op: string) {
  const raw = (text || '').trim()
  if (op === 'in') {
    return raw.split(/[,，]/).map((s) => s.trim()).filter((s) => s).map((s) => (/^-?\d+(\.\d+)?$/.test(s) ? Number(s) : s))
  }
  if (/^-?\d+(\.\d+)?$/.test(raw)) return Number(raw)
  return raw
}

async function saveEdit() {
  if (!editForm.name.trim()) {
    message.warning('请输入规则名称')
    return
  }
  const conditions = editForm.conditions.map((c: any) => ({
    field: c.field,
    op: c.op,
    value: parseValue(c.valueText, c.op),
  }))
  for (const c of conditions) {
    if (c.value === '' || (Array.isArray(c.value) && c.value.length === 0)) {
      message.warning('请填写条件值')
      return
    }
  }
  const actions = editForm.actions.map((a: any) => {
    const params: any = {}
    Object.entries(a.params || {}).forEach(([k, v]) => {
      if (v !== undefined && v !== null && v !== '') params[k] = v
    })
    return { type: a.type, params }
  })
  if (!actions.length) {
    message.warning('请至少添加一个动作')
    return
  }
  saving.value = true
  try {
    const payload = {
      name: editForm.name.trim(),
      description: editForm.description,
      triggerEvent: editForm.triggerEvent,
      priority: editForm.priority,
      enabled: editForm.enabled,
      conditions,
      actions,
    }
    if (editForm.id) {
      await automationApi.update(editForm.id, payload)
    } else {
      await automationApi.create(payload)
    }
    message.success('规则已保存')
    editOpen.value = false
    await load()
  } finally {
    saving.value = false
  }
}

// ---------- 试运行 ----------
const testOpen = ref(false)
const testing = ref(false)
const testRule = ref<any>(null)
const testTicketId = ref<number | undefined>(undefined)
const testResult = ref<boolean | null>(null)

function openTest(record: any) {
  testRule.value = record
  testTicketId.value = undefined
  testResult.value = null
  testOpen.value = true
}

async function submitTest() {
  if (!testTicketId.value) {
    message.warning('请输入工单 ID')
    return
  }
  testing.value = true
  try {
    const res: any = await automationApi.test({ conditions: testRule.value.conditions || [], ticketId: testTicketId.value })
    testResult.value = !!res.matched
  } finally {
    testing.value = false
  }
}

// ---------- 执行日志 ----------
const logs = ref<any[]>([])
const logLoading = ref(false)
const logPagination = reactive({ current: 1, pageSize: 10, total: 0, showTotal: (t: number) => `共 ${t} 条` })
const logQuery = reactive<{ ticketId?: number; ruleId?: number }>({})
const logColumns = [
  { title: '时间', dataIndex: 'createTime', key: 'createTime', width: 170 },
  { title: '规则', dataIndex: 'ruleName', key: 'ruleName' },
  { title: '工单', dataIndex: 'ticketId', key: 'ticketId', width: 80 },
  { title: '事件', key: 'triggerEvent', width: 120 },
  { title: '执行结果', dataIndex: 'actionResult', key: 'actionResult' },
  { title: '状态', key: 'success', width: 80 },
]

async function loadLogs() {
  logLoading.value = true
  try {
    const res: any = await automationApi.logs({
      ticketId: logQuery.ticketId || undefined,
      ruleId: logQuery.ruleId || undefined,
      page: logPagination.current,
      size: logPagination.pageSize,
    })
    logs.value = res.records || []
    logPagination.total = res.total || 0
  } finally {
    logLoading.value = false
  }
}

function onLogTableChange(p: any) {
  logPagination.current = p.current
  logPagination.pageSize = p.pageSize
  loadLogs()
}

onMounted(async () => {
  await load()
  await loadLogs()
})
</script>

<style scoped>
.sub {
  color: rgba(0, 0, 0, 0.45);
  font-size: 12px;
}
.builder-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}
</style>
