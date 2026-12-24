<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h2 class="page-title">服务目录</h2>
        <div class="page-subtitle">选择标准服务项提交申请，系统按动态表单校验并自动带入优先级与处理组</div>
      </div>
      <a-space>
        <a-button :loading="loading" @click="load"><ReloadOutlined /> 刷新</a-button>
        <a-button v-if="userStore.hasPerm('catalog:manage')" type="primary" @click="openManage">
          <SettingOutlined /> 管理目录项
        </a-button>
      </a-space>
    </div>

    <a-card :bordered="false" class="filter-card">
      <a-space wrap>
        <a-tag :color="activeCategory === '' ? 'blue' : 'default'" style="cursor: pointer" @click="onCategory('')">
          全部
        </a-tag>
        <a-tag
          v-for="c in categories"
          :key="c"
          :color="activeCategory === c ? 'blue' : 'default'"
          style="cursor: pointer"
          @click="onCategory(c)"
        >
          {{ c }}
        </a-tag>
      </a-space>
    </a-card>

    <a-spin :spinning="loading">
      <a-empty v-if="!loading && filtered.length === 0" description="暂无可用服务目录项" />
      <a-row :gutter="16">
        <a-col v-for="item in filtered" :key="item.id" :xs="24" :sm="12" :lg="8" style="margin-bottom: 16px">
          <a-card :bordered="false" hoverable>
            <template #title>
              <a-space>
                <AppstoreOutlined />
                <span>{{ item.name }}</span>
              </a-space>
            </template>
            <template #extra>
              <a-space>
                <a-tag v-if="item.approvalTemplateId" color="orange">需审批</a-tag>
                <a-tag color="blue">{{ item.category || '其他' }}</a-tag>
              </a-space>
            </template>
            <div class="desc">{{ item.description || '暂无描述' }}</div>
            <div class="meta">
              <span>默认优先级：</span>
              <a-tag :color="priorityMeta(item.defaultPriority ?? 1).color" style="margin: 0">
                {{ priorityMeta(item.defaultPriority ?? 1).label }}
              </a-tag>
              <span style="margin-left: 12px">字段数：{{ (item.formSchema || []).length }}</span>
            </div>
            <div style="margin-top: 16px; text-align: right">
              <a-button type="primary" @click="openApply(item)">发起申请</a-button>
            </div>
          </a-card>
        </a-col>
      </a-row>
    </a-spin>

    <!-- 发起申请：动态表单 -->
    <a-modal
      v-model:open="applyOpen"
      :title="applyItem ? `发起申请 - ${applyItem.name}` : '发起申请'"
      :confirm-loading="submitting"
      ok-text="提交工单"
      width="640px"
      @ok="submitApply"
    >
      <a-alert
        v-if="applyItem?.description"
        type="info"
        show-icon
        style="margin-bottom: 16px"
        :message="applyItem.description"
      />
      <a-form layout="vertical">
        <DynamicFormFields v-if="applyItem" v-model="applyForm" :schema="applyItem.formSchema || []" />
        <a-form-item label="补充说明（可选）">
          <a-textarea v-model:value="applyRemark" :rows="2" placeholder="可补充影响范围、联系方式等额外信息" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 管理目录项 -->
    <a-modal v-model:open="manageOpen" title="管理目录项" width="960px" :footer="null">
      <div style="margin-bottom: 12px; text-align: right">
        <a-button type="primary" @click="openEdit(null)"><PlusOutlined /> 新增目录项</a-button>
      </div>
      <a-table :columns="manageColumns" :data-source="allItems" :loading="manageLoading" row-key="id" size="small">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'category'">
            <a-tag color="blue">{{ record.category || '其他' }}</a-tag>
          </template>
          <template v-else-if="column.key === 'fieldCount'">{{ (record.formSchema || []).length }}</template>
          <template v-else-if="column.key === 'enabled'">
            <a-switch :checked="record.enabled === 1" @change="(v: any) => toggleStatus(record, !!v)" />
          </template>
          <template v-else-if="column.key === 'action'">
            <a-space>
              <a-button type="link" size="small" @click="openEdit(record)">编辑</a-button>
              <a-popconfirm title="确认删除该目录项？" @confirm="removeItem(record)">
                <a-button type="link" size="small" danger>删除</a-button>
              </a-popconfirm>
            </a-space>
          </template>
        </template>
      </a-table>
    </a-modal>

    <!-- 目录项编辑 -->
    <a-modal
      v-model:open="editOpen"
      :title="editForm.id ? '编辑目录项' : '新增目录项'"
      width="760px"
      :confirm-loading="saving"
      @ok="saveEdit"
    >
      <a-form layout="vertical">
        <a-row :gutter="16">
          <a-col :span="12">
            <a-form-item label="名称" required>
              <a-input v-model:value="editForm.name" :maxlength="64" placeholder="例如：VPN 权限开通" />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="分类">
              <a-select v-model:value="editForm.category" allow-clear placeholder="选择或输入分类">
                <a-select-option v-for="c in CATEGORY_PRESET" :key="c" :value="c">{{ c }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
        </a-row>
        <a-form-item label="说明">
          <a-input v-model:value="editForm.description" :maxlength="200" placeholder="展示在申请弹窗顶部，说明申请条件与注意事项" />
        </a-form-item>
        <a-row :gutter="16">
          <a-col :span="6">
            <a-form-item label="默认优先级">
              <a-select v-model:value="editForm.defaultPriority">
                <a-select-option v-for="p in PRIORITY_OPTIONS" :key="p.value" :value="p.value">{{ p.label }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="6">
            <a-form-item label="默认处理组">
              <a-select v-model:value="editForm.defaultGroupId" allow-clear placeholder="可选">
                <a-select-option v-for="d in depts" :key="d.id" :value="d.id">{{ d.name }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="6">
            <a-form-item label="审批模板（可选）">
              <a-select v-model:value="editForm.approvalTemplateId" allow-clear placeholder="不选则无需审批">
                <a-select-option v-for="t in approvalTemplates" :key="t.template.id" :value="t.template.id">
                  {{ t.template.name }}（{{ (t.nodes || []).length }} 级）
                </a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="3">
            <a-form-item label="排序">
              <a-input-number v-model:value="editForm.sort" :min="0" style="width: 100%" />
            </a-form-item>
          </a-col>
          <a-col :span="3">
            <a-form-item label="启用">
              <a-switch v-model:checked="editForm.enabled" />
            </a-form-item>
          </a-col>
        </a-row>

        <a-divider orientation="left" style="margin: 8px 0 12px">表单字段（最多 20 个）</a-divider>
        <div v-for="(field, idx) in editForm.formSchema" :key="idx" class="field-row">
          <a-input v-model:value="field.key" placeholder="key（字母数字下划线）" style="width: 150px" />
          <a-input v-model:value="field.label" placeholder="字段名称" style="width: 150px" />
          <a-select v-model:value="field.type" style="width: 110px">
            <a-select-option v-for="t in FIELD_TYPES" :key="t.value" :value="t.value">{{ t.label }}</a-select-option>
          </a-select>
          <a-checkbox v-model:checked="field.required">必填</a-checkbox>
          <a-input
            v-if="field.type === 'select' || field.type === 'radio'"
            v-model:value="field.optionsText"
            placeholder="选项，用逗号分隔"
            style="width: 180px"
          />
          <a-button type="link" danger size="small" @click="editForm.formSchema.splice(idx, 1)">删除</a-button>
        </div>
        <a-button type="dashed" block :disabled="editForm.formSchema.length >= 20" @click="addField">
          <PlusOutlined /> 添加字段
        </a-button>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import { AppstoreOutlined, PlusOutlined, ReloadOutlined, SettingOutlined } from '@ant-design/icons-vue'
import { useUserStore } from '@/stores/user'
import { approvalApi, catalogApi, deptApi, ticketApi } from '@/api'
import { PRIORITY_OPTIONS, priorityMeta } from '@/utils/format'
import DynamicFormFields from '@/components/DynamicFormFields.vue'

const CATEGORY_PRESET = ['账号权限', '网络与 VPN', '办公软件', '终端与硬件', '数据库与中间件', '其他']
const FIELD_TYPES = [
  { value: 'text', label: '单行文本' },
  { value: 'textarea', label: '多行文本' },
  { value: 'select', label: '下拉选择' },
  { value: 'radio', label: '单选' },
  { value: 'number', label: '数字' },
  { value: 'date', label: '日期' },
]

const router = useRouter()
const userStore = useUserStore()
const loading = ref(false)
const items = ref<any[]>([])
const activeCategory = ref('')

const categories = computed(() => Array.from(new Set(items.value.map((i) => i.category || '其他'))))
const filtered = computed(() =>
  activeCategory.value === '' ? items.value : items.value.filter((i) => (i.category || '其他') === activeCategory.value)
)

async function load() {
  loading.value = true
  try {
    const res: any = await catalogApi.list()
    items.value = res || []
  } finally {
    loading.value = false
  }
}

function onCategory(c: string) {
  activeCategory.value = c
}

// ---------- 发起申请 ----------
const applyOpen = ref(false)
const applyItem = ref<any>(null)
const applyForm = ref<Record<string, any>>({})
const applyRemark = ref('')
const submitting = ref(false)

function openApply(item: any) {
  applyItem.value = item
  applyForm.value = {}
  applyRemark.value = ''
  applyOpen.value = true
}

async function submitApply() {
  const schema: any[] = applyItem.value?.formSchema || []
  // 前端先做必填提示，最终校验仍以服务端 applyCatalog 为准
  for (const field of schema) {
    if (field.required) {
      const v = applyForm.value[String(field.key)]
      if (v === undefined || v === null || String(v).trim() === '') {
        message.warning(`请填写「${field.label}」`)
        return
      }
    }
  }
  submitting.value = true
  try {
    const created: any = await ticketApi.create({
      catalogId: applyItem.value.id,
      formData: applyForm.value,
      description: applyRemark.value.trim() || undefined,
      source: 'WEB',
    })
    message.success('申请已提交，工单已生成')
    applyOpen.value = false
    router.push(`/tickets/${created.id}`)
  } finally {
    submitting.value = false
  }
}

// ---------- 管理目录项 ----------
const manageOpen = ref(false)
const manageLoading = ref(false)
const allItems = ref<any[]>([])
const depts = ref<any[]>([])
const manageColumns = [
  { title: '名称', dataIndex: 'name', key: 'name' },
  { title: '分类', key: 'category', width: 120 },
  { title: '默认优先级', key: 'priority', width: 110 },
  { title: '字段数', key: 'fieldCount', width: 80 },
  { title: '排序', dataIndex: 'sort', key: 'sort', width: 70 },
  { title: '启用', key: 'enabled', width: 80 },
  { title: '操作', key: 'action', width: 140 },
]

const approvalTemplates = ref<any[]>([])

async function loadAll() {
  manageLoading.value = true
  try {
    const [list, deptList, tplList]: any = await Promise.all([
      catalogApi.manageList(),
      deptApi.list(),
      approvalApi.templates('SERVICE_REQUEST'),
    ])
    allItems.value = list || []
    depts.value = (deptList || []).filter((d: any) => d.enabled === 1)
    approvalTemplates.value = tplList || []
  } finally {
    manageLoading.value = false
  }
}

async function openManage() {
  manageOpen.value = true
  await loadAll()
}

async function toggleStatus(record: any, enabled: boolean) {
  await catalogApi.setStatus(record.id, enabled)
  message.success(enabled ? '已启用' : '已停用')
  await loadAll()
  await load()
}

async function removeItem(record: any) {
  await catalogApi.remove(record.id)
  message.success('已删除')
  await loadAll()
  await load()
}

const editOpen = ref(false)
const saving = ref(false)
const editForm = reactive<{
  id?: number
  name: string
  category?: string
  description: string
  defaultPriority: number
  defaultGroupId?: number
  approvalTemplateId?: number
  enabled: boolean
  sort: number
  formSchema: any[]
}>({ name: '', description: '', defaultPriority: 1, enabled: true, sort: 0, formSchema: [] })

function openEdit(record: any) {
  if (record) {
    editForm.id = record.id
    editForm.name = record.name
    editForm.category = record.category
    editForm.description = record.description || ''
    editForm.defaultPriority = record.defaultPriority ?? 1
    editForm.defaultGroupId = record.defaultGroupId ?? undefined
    editForm.approvalTemplateId = record.approvalTemplateId ?? undefined
    editForm.enabled = record.enabled === 1
    editForm.sort = record.sort ?? 0
    // 选项数组转为逗号文本，便于在单行输入框中编辑
    editForm.formSchema = (record.formSchema || []).map((f: any) => ({
      ...f,
      optionsText: Array.isArray(f.options) ? f.options.join(',') : '',
    }))
  } else {
    editForm.id = undefined
    editForm.name = ''
    editForm.category = undefined
    editForm.description = ''
    editForm.defaultPriority = 1
    editForm.defaultGroupId = undefined
    editForm.approvalTemplateId = undefined
    editForm.enabled = true
    editForm.sort = 0
    editForm.formSchema = []
  }
  editOpen.value = true
}

function addField() {
  editForm.formSchema.push({ key: '', label: '', type: 'text', required: false, optionsText: '' })
}

async function saveEdit() {
  if (!editForm.name.trim()) {
    message.warning('请输入目录名称')
    return
  }
  const schema = editForm.formSchema.map((f: any) => {
    const item: any = {
      key: (f.key || '').trim(),
      label: (f.label || '').trim(),
      type: f.type,
      required: !!f.required,
    }
    if (f.type === 'select' || f.type === 'radio') {
      item.options = (f.optionsText || '')
        .split(/[,，]/)
        .map((s: string) => s.trim())
        .filter((s: string) => s)
    }
    return item
  })
  saving.value = true
  try {
    const payload = {
      name: editForm.name.trim(),
      category: editForm.category,
      description: editForm.description,
      formSchema: schema,
      defaultPriority: editForm.defaultPriority,
      defaultGroupId: editForm.defaultGroupId || undefined,
      approvalTemplateId: editForm.approvalTemplateId || undefined,
      enabled: editForm.enabled,
      sort: editForm.sort,
    }
    if (editForm.id) {
      await catalogApi.update(editForm.id, payload)
    } else {
      await catalogApi.create(payload)
    }
    message.success('保存成功')
    editOpen.value = false
    await loadAll()
    await load()
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.desc {
  min-height: 44px;
  color: rgba(0, 0, 0, 0.65);
  font-size: 13px;
}
.meta {
  color: rgba(0, 0, 0, 0.45);
  font-size: 12px;
  margin-top: 8px;
}
.field-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}
</style>
