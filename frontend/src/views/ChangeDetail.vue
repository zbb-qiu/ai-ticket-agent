<template>
  <div class="page">
    <div class="page-header">
      <div>
        <a-space>
          <a-button size="small" @click="router.back()"><ArrowLeftOutlined /> 返回</a-button>
          <h2 class="page-title" style="margin: 0">{{ c?.code }} · {{ c?.title }}</h2>
          <a-tag v-if="c" :color="statusMeta(c.status).color">{{ statusMeta(c.status).label }}</a-tag>
          <a-tag v-if="c" :color="typeMeta(c.changeType).color">{{ typeMeta(c.changeType).label }}</a-tag>
        </a-space>
      </div>
      <a-space v-if="c">
        <a-button v-if="c.status === 0 || c.status === 5" type="primary" :loading="acting" @click="openSubmit">
          <SendOutlined /> 提交审批
        </a-button>
        <a-button v-if="c.status === 2" type="primary" :loading="acting" @click="onStart">
          <PlayCircleOutlined /> 开始实施
        </a-button>
        <a-button v-if="c.status === 3" type="primary" :loading="acting" @click="completeOpen = true">
          <CheckCircleOutlined /> 完成变更
        </a-button>
        <a-button v-if="c.status === 0 || c.status === 5" @click="openEdit"><EditOutlined /> 编辑</a-button>
        <a-button v-if="[0, 1, 2, 5].includes(c.status)" danger @click="onCancel">取消</a-button>
      </a-space>
    </div>

    <a-row :gutter="16">
      <a-col :xs="24" :lg="15">
        <a-card title="变更说明" :bordered="false" style="margin-bottom: 16px">
          <div class="text-pre">{{ c?.description || '-' }}</div>
        </a-card>
        <a-card title="实施计划" :bordered="false" style="margin-bottom: 16px">
          <div class="text-pre">{{ c?.plan || '（未填写）' }}</div>
        </a-card>
        <a-card title="回滚方案" :bordered="false" style="margin-bottom: 16px">
          <div class="text-pre">{{ c?.rollbackPlan || '（未填写）' }}</div>
        </a-card>

        <a-card :bordered="false" style="margin-bottom: 16px">
          <template #title>影响配置项（{{ cis.length }}）</template>
          <a-table :columns="ciColumns" :data-source="cis" row-key="id" size="small" :pagination="false">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'name'">
                <a @click="router.push(`/cmdb/${record.id}`)">{{ record.name }}</a>
                <span class="sub">（{{ record.ciCode }}）</span>
              </template>
            </template>
          </a-table>
        </a-card>

        <a-card v-if="approval" :bordered="false">
          <template #title>审批进度</template>
          <a-steps :current="currentStep" size="small" style="margin-bottom: 16px">
            <a-step v-for="n in approval.nodes" :key="n.nodeNo" :title="n.nodeName" />
          </a-steps>
          <a-table :columns="taskColumns" :data-source="approval.tasks" row-key="id" size="small" :pagination="false" style="margin-bottom: 12px">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'status'">
                <a-tag :color="taskStatusMeta(record.status).color">{{ taskStatusMeta(record.status).label }}</a-tag>
              </template>
              <template v-else-if="column.key === 'handledTime'">{{ formatTime(record.handledTime) }}</template>
            </template>
          </a-table>
          <a-timeline>
            <a-timeline-item v-for="r in approval.records" :key="r.id" :color="recordColor(r.action)">
              {{ actionLabel(r.action) }} · {{ r.approverName || '系统' }} · {{ formatTime(r.createTime) }}
              <div v-if="r.comment" class="sub">意见：{{ r.comment }}</div>
            </a-timeline-item>
          </a-timeline>
        </a-card>
      </a-col>

      <a-col :xs="24" :lg="9">
        <a-card title="变更属性" :bordered="false">
          <a-descriptions :column="1" size="small">
            <a-descriptions-item label="编号">{{ c?.code }}</a-descriptions-item>
            <a-descriptions-item label="风险等级">
              <a-tag :color="riskMeta(c?.riskLevel ?? 1).color">{{ riskMeta(c?.riskLevel ?? 1).label }}</a-tag>
            </a-descriptions-item>
            <a-descriptions-item label="变更窗口">
              {{ c?.windowStart ? `${formatTime(c.windowStart)} ~ ${formatTime(c.windowEnd)}` : '未设置' }}
            </a-descriptions-item>
            <a-descriptions-item label="申请人">{{ applicantName || '-' }}</a-descriptions-item>
            <a-descriptions-item label="实施人">{{ implementerName || '-' }}</a-descriptions-item>
            <a-descriptions-item label="创建时间">{{ formatTime(c?.createTime) }}</a-descriptions-item>
            <a-descriptions-item label="完成时间">{{ formatTime(c?.finishTime) }}</a-descriptions-item>
            <a-descriptions-item label="实施结果">{{ c?.resultRemark || '-' }}</a-descriptions-item>
          </a-descriptions>
        </a-card>
      </a-col>
    </a-row>

    <a-modal v-model:open="submitOpen" title="提交审批" :confirm-loading="acting" @ok="onSubmit">
      <a-form layout="vertical">
        <a-form-item label="审批模板" required>
          <a-select v-model:value="submitForm.templateId" placeholder="选择审批模板">
            <a-select-option v-for="t in templates" :key="t.template.id" :value="t.template.id">
              {{ t.template.name }}（{{ t.nodes.length }} 级）
            </a-select-option>
          </a-select>
        </a-form-item>
        <div class="sub">普通/标准变更需两级及以上审批；紧急变更可使用单级模板。</div>
      </a-form>
    </a-modal>

    <a-modal v-model:open="completeOpen" title="完成变更" :confirm-loading="acting" @ok="onComplete">
      <a-form layout="vertical">
        <a-form-item label="实施结果说明">
          <a-textarea v-model:value="completeRemark" :rows="3" placeholder="变更是否成功、验证结果、遗留问题" />
        </a-form-item>
      </a-form>
    </a-modal>

    <a-modal v-model:open="editOpen" title="编辑变更单" width="640px" :confirm-loading="acting" @ok="onEdit">
      <a-form layout="vertical">
        <a-form-item label="标题" required><a-input v-model:value="editForm.title" :maxlength="200" /></a-form-item>
        <a-form-item label="变更说明" required><a-textarea v-model:value="editForm.description" :rows="3" /></a-form-item>
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="变更类型">
              <a-select v-model:value="editForm.changeType">
                <a-select-option v-for="t in TYPE_OPTIONS" :key="t.value" :value="t.value">{{ t.label }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="风险等级">
              <a-select v-model:value="editForm.riskLevel">
                <a-select-option v-for="r in RISK_OPTIONS" :key="r.value" :value="r.value">{{ r.label }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
        </a-row>
        <a-form-item label="实施计划"><a-textarea v-model:value="editForm.plan" :rows="3" /></a-form-item>
        <a-form-item label="回滚方案"><a-textarea v-model:value="editForm.rollbackPlan" :rows="2" /></a-form-item>
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="变更窗口开始">
              <a-date-picker v-model:value="editForm.windowStart" show-time value-format="YYYY-MM-DD HH:mm:ss" style="width: 100%" />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="变更窗口结束">
              <a-date-picker v-model:value="editForm.windowEnd" show-time value-format="YYYY-MM-DD HH:mm:ss" style="width: 100%" />
            </a-form-item>
          </a-col>
        </a-row>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import {
  ArrowLeftOutlined,
  CheckCircleOutlined,
  EditOutlined,
  PlayCircleOutlined,
  SendOutlined,
} from '@ant-design/icons-vue'
import { approvalApi, changeApi } from '@/api'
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
const taskStatusMeta = (code: number) =>
  ({ 0: { label: '待审批', color: 'orange' }, 1: { label: '已同意', color: 'green' }, 2: { label: '已驳回', color: 'red' }, 3: { label: '已失效', color: 'default' } } as any)[code] ||
  { label: '未知', color: 'default' }
const actionLabel = (a: string) => ({ SUBMIT: '提交', APPROVE: '同意', REJECT: '驳回', WITHDRAW: '撤回' } as any)[a] || a
const recordColor = (a: string) => ({ SUBMIT: 'blue', APPROVE: 'green', REJECT: 'red', WITHDRAW: 'gray' } as any)[a] || 'blue'

const route = useRoute()
const router = useRouter()
const changeId = computed(() => Number(route.params.id))

const c = ref<any>(null)
const cis = ref<any[]>([])
const approval = ref<any>(null)
const applicantName = ref('')
const implementerName = ref('')
const acting = ref(false)

const ciColumns = [
  { title: '配置项', key: 'name', ellipsis: true },
  { title: '类型', dataIndex: 'ciType', width: 100 },
  { title: '环境', dataIndex: 'env', width: 80, customRender: ({ text }: any) => ['生产', '测试', '办公'][text] || '-' },
  { title: 'IP', dataIndex: 'ip', width: 130 },
]
const taskColumns = [
  { title: '节点', dataIndex: 'nodeName', width: 130 },
  { title: '审批人', dataIndex: 'approverName', width: 110 },
  { title: '状态', key: 'status', width: 90 },
  { title: '处理时间', key: 'handledTime', width: 150 },
  { title: '意见', dataIndex: 'comment', ellipsis: true },
]

const currentStep = computed(() => {
  if (!approval.value) return 0
  const inst = approval.value.instance
  if (inst.status === 1) return (approval.value.nodes || []).length
  return Math.max(0, (inst.currentNodeNo || 1) - 1)
})

async function load() {
  const data: any = await changeApi.detail(changeId.value)
  c.value = data.change
  cis.value = data.cis || []
  approval.value = data.approval || null
  applicantName.value = data.applicantName || ''
  implementerName.value = data.implementerName || ''
}

const submitOpen = ref(false)
const templates = ref<any[]>([])
const submitForm = reactive<{ templateId?: number }>({})

async function openSubmit() {
  submitForm.templateId = undefined
  submitOpen.value = true
  try {
    const list: any = await approvalApi.templates('CHANGE')
    templates.value = list || []
  } catch (e) {
    templates.value = []
  }
}

async function onSubmit() {
  if (!submitForm.templateId) {
    message.warning('请选择审批模板')
    return
  }
  acting.value = true
  try {
    await changeApi.submit(changeId.value, submitForm.templateId)
    message.success('已提交审批，等待审批人处理')
    submitOpen.value = false
    await load()
  } catch (e) {
    submitOpen.value = false
    await load()
  } finally {
    acting.value = false
  }
}

async function onStart() {
  acting.value = true
  try {
    await changeApi.start(changeId.value)
    message.success('已开始实施')
    await load()
  } catch (e) {
    // 并发状态变更/时间窗冲突：刷新展示最新状态
    await load()
  } finally {
    acting.value = false
  }
}

const completeOpen = ref(false)
const completeRemark = ref('')

async function onComplete() {
  acting.value = true
  try {
    await changeApi.complete(changeId.value, completeRemark.value)
    message.success('变更已完成')
    completeOpen.value = false
    completeRemark.value = ''
    await load()
  } catch (e) {
    completeOpen.value = false
    await load()
  } finally {
    acting.value = false
  }
}

async function onCancel() {
  acting.value = true
  try {
    await changeApi.cancel(changeId.value)
    message.success('变更已取消')
    await load()
  } catch (e) {
    await load()
  } finally {
    acting.value = false
  }
}

const editOpen = ref(false)
const editForm = reactive<any>({})

function openEdit() {
  Object.assign(editForm, {
    title: c.value?.title || '',
    description: c.value?.description || '',
    changeType: c.value?.changeType ?? 1,
    riskLevel: c.value?.riskLevel ?? 1,
    plan: c.value?.plan || '',
    rollbackPlan: c.value?.rollbackPlan || '',
    windowStart: c.value?.windowStart || null,
    windowEnd: c.value?.windowEnd || null,
  })
  editOpen.value = true
}

async function onEdit() {
  acting.value = true
  try {
    await changeApi.update(changeId.value, { ...editForm })
    message.success('已保存')
    editOpen.value = false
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
.sub {
  font-size: 12px;
  color: rgba(0, 0, 0, 0.45);
}
</style>
