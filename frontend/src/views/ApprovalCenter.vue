<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h2 class="page-title">审批中心</h2>
        <div class="page-subtitle">待我审批 / 我发起的审批 / 审批模板（串行多级，任一审批人处理即推进）</div>
      </div>
      <a-button :loading="loading" @click="loadTab(activeTab)"><ReloadOutlined /> 刷新</a-button>
    </div>

    <a-card :bordered="false">
      <a-tabs v-model:activeKey="activeTab" @change="onTabChange">
        <a-tab-pane key="todo" tab="待我审批">
          <a-table :columns="todoColumns" :data-source="todoRows" :loading="loading" row-key="taskId" :pagination="todoPag" @change="onTodoPage">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'title'">
                <a @click="openDetail(record.instanceId)">{{ record.title }}</a>
                <div class="sub">{{ record.bizType }} #{{ record.bizId }}</div>
              </template>
              <template v-else-if="column.key === 'node'">{{ record.nodeName }}</template>
              <template v-else-if="column.key === 'createTime'">{{ formatTime(record.createTime) }}</template>
              <template v-else-if="column.key === 'action'">
                <a-space>
                  <a-button type="primary" size="small" @click="openAction(record, true)">同意</a-button>
                  <a-button danger size="small" @click="openAction(record, false)">驳回</a-button>
                </a-space>
              </template>
            </template>
          </a-table>
        </a-tab-pane>

        <a-tab-pane key="mine" tab="我发起的">
          <a-table :columns="mineColumns" :data-source="mineRows" :loading="loading" row-key="id" :pagination="minePag" @change="onMinePage">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'title'">
                <a @click="openDetail(record.id)">{{ record.title }}</a>
              </template>
              <template v-else-if="column.key === 'status'">
                <a-tag :color="instStatusMeta(record.status).color">{{ instStatusMeta(record.status).label }}</a-tag>
              </template>
              <template v-else-if="column.key === 'createTime'">{{ formatTime(record.createTime) }}</template>
              <template v-else-if="column.key === 'action'">
                <a-space>
                  <a-button type="link" size="small" @click="openDetail(record.id)">查看</a-button>
                  <a-popconfirm v-if="record.status === 0" title="确认撤回该审批？" @confirm="onWithdraw(record.id)">
                    <a-button type="link" size="small" danger>撤回</a-button>
                  </a-popconfirm>
                </a-space>
              </template>
            </template>
          </a-table>
        </a-tab-pane>

        <a-tab-pane v-if="userStore.hasPerm('approval:manage')" key="templates" tab="模板管理">
          <div style="margin-bottom: 12px">
            <a-button type="primary" @click="openTemplate()"><PlusOutlined /> 新建模板</a-button>
          </div>
          <a-table :columns="tplColumns" :data-source="templates" :loading="loading" row-key="id" :pagination="false">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'nodes'">
                <a-tag v-for="n in record.nodes" :key="n.nodeNo">{{ n.nodeNo }}. {{ n.nodeName }}（{{ approverLabel(n) }}{{ timeoutLabel(n) }}）</a-tag>
              </template>
              <template v-else-if="column.key === 'enabled'">
                <a-switch :checked="record.template.enabled === 1" @change="(v: any) => onToggleTemplate(record.template, v)" />
              </template>
              <template v-else-if="column.key === 'action'">
                <a-button type="link" size="small" @click="openTemplate(record)">编辑</a-button>
              </template>
            </template>
          </a-table>
        </a-tab-pane>
      </a-tabs>
    </a-card>

    <a-modal v-model:open="actionOpen" :title="actionApprove ? '同意审批' : '驳回审批'" :confirm-loading="acting" @ok="submitAction">
      <a-form layout="vertical">
        <a-form-item label="审批意见">
          <a-textarea v-model:value="actionComment" :rows="3" :placeholder="actionApprove ? '可填写审批意见（可选）' : '请填写驳回原因'" />
        </a-form-item>
      </a-form>
    </a-modal>

    <a-drawer v-model:open="detailOpen" title="审批详情" width="640">
      <template v-if="detail">
        <a-descriptions :column="1" size="small" :bordered="true">
          <a-descriptions-item label="标题">{{ detail.instance.title }}</a-descriptions-item>
          <a-descriptions-item label="业务">{{ detail.instance.bizType }} #{{ detail.instance.bizId }}</a-descriptions-item>
          <a-descriptions-item label="申请人">{{ detail.applicantName }}</a-descriptions-item>
          <a-descriptions-item label="状态">
            <a-tag :color="instStatusMeta(detail.instance.status).color">{{ instStatusMeta(detail.instance.status).label }}</a-tag>
          </a-descriptions-item>
        </a-descriptions>
        <div class="section-title" style="margin: 16px 0 8px">审批节点</div>
        <a-steps :current="stepIndex" size="small" direction="vertical">
          <a-step v-for="n in detail.nodes" :key="n.nodeNo" :title="n.nodeName" :description="nodeDesc(n)" />
        </a-steps>
        <div class="section-title" style="margin: 16px 0 8px">审批记录</div>
        <a-timeline>
          <a-timeline-item v-for="r in detail.records" :key="r.id">
            {{ actionLabel(r.action) }} · {{ r.approverName || '系统' }} · {{ formatTime(r.createTime) }}
            <div v-if="r.comment" class="sub">意见：{{ r.comment }}</div>
          </a-timeline-item>
        </a-timeline>
      </template>
    </a-drawer>

    <a-modal v-model:open="tplOpen" :title="tplForm.id ? '编辑审批模板' : '新建审批模板'" width="680px" :confirm-loading="acting" @ok="saveTemplate">
      <a-form layout="vertical">
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="模板名称" required><a-input v-model:value="tplForm.name" :maxlength="100" /></a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="业务类型" required>
              <a-select v-model:value="tplForm.bizType">
                <a-select-option value="CHANGE">CHANGE（变更审批）</a-select-option>
                <a-select-option value="SERVICE_REQUEST">SERVICE_REQUEST（服务请求）</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
        </a-row>
        <a-form-item label="说明"><a-input v-model:value="tplForm.description" :maxlength="255" /></a-form-item>
        <a-form-item label="审批节点（串行）" required>
          <div v-for="(n, idx) in tplForm.nodes" :key="idx" class="node-row">
            <a-input v-model:value="n.nodeName" placeholder="节点名称" style="width: 180px" />
            <a-select v-model:value="n.approverType" style="width: 130px" @change="() => (n.approverValue = '')">
              <a-select-option value="LEADER">申请人组长</a-select-option>
              <a-select-option value="ROLE">指定角色</a-select-option>
              <a-select-option value="USER">指定用户</a-select-option>
            </a-select>
            <a-select v-if="n.approverType === 'ROLE'" v-model:value="n.approverValue" placeholder="角色" style="width: 150px">
              <a-select-option value="ADMIN">ADMIN</a-select-option>
              <a-select-option value="SUPERVISOR">SUPERVISOR</a-select-option>
              <a-select-option value="ENGINEER">ENGINEER</a-select-option>
            </a-select>
            <a-input v-else-if="n.approverType === 'USER'" v-model:value="n.approverValue" placeholder="用户 ID" style="width: 150px" />
            <span v-else class="sub">自动解析申请人所在组组长（未配置则回退主管）</span>
            <a-input-number v-model:value="n.timeoutMinutes" :min="1" :max="10080" placeholder="时限(分)" style="width: 110px" />
            <a-select v-if="n.timeoutMinutes" v-model:value="n.timeoutAction" style="width: 130px">
              <a-select-option value="REMIND">超时催办</a-select-option>
              <a-select-option value="AUTO_APPROVE">超时自动通过</a-select-option>
            </a-select>
            <a-button type="link" danger size="small" @click="tplForm.nodes.splice(idx, 1)">删除</a-button>
          </div>
          <a-button type="dashed" size="small" @click="addNode"><PlusOutlined /> 添加节点</a-button>
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { message } from 'ant-design-vue'
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons-vue'
import { useUserStore } from '@/stores/user'
import { approvalApi } from '@/api'
import { formatTime } from '@/utils/format'

const INST_STATUS = [
  { value: 0, label: '审批中', color: 'orange' },
  { value: 1, label: '已通过', color: 'green' },
  { value: 2, label: '已驳回', color: 'red' },
  { value: 3, label: '已撤回', color: 'default' },
]
const instStatusMeta = (code: number) => INST_STATUS.find((x) => x.value === code) || { value: code, label: '未知', color: 'default' }
const actionLabel = (a: string) => ({ SUBMIT: '提交', APPROVE: '同意', REJECT: '驳回', WITHDRAW: '撤回', REMIND: '超时催办', AUTO_APPROVE: '超时自动通过' } as any)[a] || a
const timeoutLabel = (n: any) => {
  if (!n.timeoutMinutes) return ''
  return `，${n.timeoutMinutes} 分钟${n.timeoutAction === 'AUTO_APPROVE' ? '后自动通过' : '后催办'}`
}
const approverLabel = (n: any) => {
  if (n.approverType === 'LEADER') return '申请人组长'
  if (n.approverType === 'ROLE') return `角色:${n.approverValue}`
  return `用户:${n.approverValue}`
}

const userStore = useUserStore()
const activeTab = ref('todo')
const loading = ref(false)
const acting = ref(false)

const todoRows = ref<any[]>([])
const todoPag = reactive({ current: 1, pageSize: 10, total: 0 })
const mineRows = ref<any[]>([])
const minePag = reactive({ current: 1, pageSize: 10, total: 0 })
const templates = ref<any[]>([])

const todoColumns = [
  { title: '审批事项', key: 'title', ellipsis: true },
  { title: '当前节点', key: 'node', width: 140 },
  { title: '申请人', dataIndex: 'applicantName', width: 110 },
  { title: '发起时间', key: 'createTime', width: 160 },
  { title: '操作', key: 'action', width: 160 },
]
const mineColumns = [
  { title: '审批事项', key: 'title', ellipsis: true },
  { title: '状态', key: 'status', width: 100 },
  { title: '发起时间', key: 'createTime', width: 160 },
  { title: '操作', key: 'action', width: 140 },
]
const tplColumns = [
  { title: '模板名称', dataIndex: ['template', 'name'], width: 180 },
  { title: '业务类型', dataIndex: ['template', 'bizType'], width: 130 },
  { title: '审批节点', key: 'nodes' },
  { title: '启用', key: 'enabled', width: 80 },
  { title: '操作', key: 'action', width: 90 },
]

async function loadTodo() {
  const data: any = await approvalApi.todo({ page: todoPag.current, size: todoPag.pageSize })
  todoRows.value = data.records || []
  todoPag.total = data.total || 0
}

async function loadMine() {
  const data: any = await approvalApi.mine({ page: minePag.current, size: minePag.pageSize })
  mineRows.value = data.records || []
  minePag.total = data.total || 0
}

async function loadTemplates() {
  const data: any = await approvalApi.templates()
  templates.value = data || []
}

async function loadTab(tab: string) {
  loading.value = true
  try {
    if (tab === 'todo') await loadTodo()
    else if (tab === 'mine') await loadMine()
    else await loadTemplates()
  } finally {
    loading.value = false
  }
}

function onTabChange(key: string | number) {
  loadTab(String(key))
}

function onTodoPage(p: any) {
  todoPag.current = p.current
  todoPag.pageSize = p.pageSize
  loadTodo()
}

function onMinePage(p: any) {
  minePag.current = p.current
  minePag.pageSize = p.pageSize
  loadMine()
}

// ---------- 审批动作 ----------
const actionOpen = ref(false)
const actionApprove = ref(true)
const actionComment = ref('')
const actionRecord = ref<any>(null)

function openAction(record: any, approve: boolean) {
  actionRecord.value = record
  actionApprove.value = approve
  actionComment.value = ''
  actionOpen.value = true
}

async function submitAction() {
  if (!actionApprove.value && !actionComment.value.trim()) {
    message.warning('请填写驳回原因')
    return
  }
  acting.value = true
  try {
    if (actionApprove.value) {
      await approvalApi.approve(actionRecord.value.instanceId, actionComment.value)
      message.success('已同意')
    } else {
      await approvalApi.reject(actionRecord.value.instanceId, actionComment.value)
      message.success('已驳回')
    }
    actionOpen.value = false
    await loadTab(activeTab.value)
  } catch (e) {
    // 并发审批（他人已处理/已撤回）时关闭弹窗并刷新列表，避免继续在过期任务上操作
    actionOpen.value = false
    await loadTab(activeTab.value)
  } finally {
    acting.value = false
  }
}

async function onWithdraw(id: number) {
  try {
    await approvalApi.withdraw(id)
    message.success('已撤回')
  } catch (e) {
    // 拦截器已提示，刷新列表展示最新状态
  } finally {
    await loadTab(activeTab.value)
  }
}

// ---------- 详情 ----------
const detailOpen = ref(false)
const detail = ref<any>(null)

async function openDetail(instanceId: number) {
  const data: any = await approvalApi.detail(instanceId)
  detail.value = data
  detailOpen.value = true
}

const stepIndex = ref(0)
const nodeDesc = (n: any) => {
  const tasks = (detail.value?.tasks || []).filter((t: any) => t.nodeNo === n.nodeNo)
  if (!tasks.length) return approverLabel(n)
  return tasks
    .map((t: any) => `${t.approverName || t.approverId}：${{ 0: '待审批', 1: '已同意', 2: '已驳回', 3: '已失效' }[t.status as number] || t.status}`)
    .join('；')
}

// ---------- 模板 ----------
const tplOpen = ref(false)
const tplForm = reactive<any>({ id: undefined, name: '', bizType: 'CHANGE', description: '', nodes: [] })

function addNode() {
  tplForm.nodes.push({ nodeName: '', approverType: 'LEADER', approverValue: '', timeoutMinutes: null, timeoutAction: 'REMIND' })
}

function openTemplate(record?: any) {
  if (record) {
    Object.assign(tplForm, {
      id: record.template.id,
      name: record.template.name,
      bizType: record.template.bizType,
      description: record.template.description,
      nodes: (record.nodes || []).map((n: any) => ({
        nodeName: n.nodeName,
        approverType: n.approverType,
        approverValue: n.approverValue || '',
        timeoutMinutes: n.timeoutMinutes || null,
        timeoutAction: n.timeoutAction || 'REMIND',
      })),
    })
  } else {
    Object.assign(tplForm, {
      id: undefined,
      name: '',
      bizType: 'CHANGE',
      description: '',
      nodes: [{ nodeName: '直属主管审批', approverType: 'LEADER', approverValue: '', timeoutMinutes: null, timeoutAction: 'REMIND' }],
    })
  }
  tplOpen.value = true
}

async function saveTemplate() {
  if (!tplForm.name.trim() || !tplForm.nodes.length) {
    message.warning('请填写模板名称并至少配置一个节点')
    return
  }
  acting.value = true
  try {
    const payload = {
      name: tplForm.name,
      bizType: tplForm.bizType,
      description: tplForm.description,
      enabled: true,
      nodes: tplForm.nodes.map((n: any) => ({ ...n, approverValue: n.approverValue || null })),
    }
    if (tplForm.id) await approvalApi.updateTemplate(tplForm.id, payload)
    else await approvalApi.createTemplate(payload)
    message.success('模板已保存')
    tplOpen.value = false
    await loadTemplates()
  } finally {
    acting.value = false
  }
}

async function onToggleTemplate(template: any, checked: any) {
  await approvalApi.setTemplateStatus(template.id, !!checked)
  message.success(checked ? '已启用' : '已停用')
  await loadTemplates()
}

onMounted(() => loadTab(activeTab.value))
</script>

<style scoped>
.sub {
  font-size: 12px;
  color: rgba(0, 0, 0, 0.45);
}
.section-title {
  font-weight: 600;
}
.node-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}
</style>
