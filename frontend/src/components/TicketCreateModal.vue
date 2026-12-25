<template>
  <a-modal
    :open="open"
    title="新建工单"
    width="640px"
    :confirm-loading="submitting"
    ok-text="提交工单"
    @ok="onSubmit"
    @cancel="close"
  >
    <a-alert
      type="info"
      show-icon
      style="margin-bottom: 16px"
      message="提交后 AI 会自动完成分类、摘要与处理组推荐，服务台主管可据此指派或工程师直接抢单。"
    />

    <a-radio-group v-model:value="mode" button-style="solid" style="margin-bottom: 16px" @change="onModeChange">
      <a-radio-button value="free">自由描述</a-radio-button>
      <a-radio-button value="catalog" :disabled="catalogs.length === 0">服务目录</a-radio-button>
    </a-radio-group>

    <a-form v-if="mode === 'free'" ref="formRef" :model="form" :rules="rules" layout="vertical">
      <a-form-item label="工单标题" name="title">
        <a-input v-model:value="form.title" :maxlength="200" show-count placeholder="一句话描述问题，例如：VPN 连接后无法访问内网系统" />
      </a-form-item>
      <a-form-item label="问题描述" name="description">
        <a-textarea
          v-model:value="form.description"
          :rows="5"
          :maxlength="5000"
          show-count
          placeholder="请描述现象、影响范围、出现时间、已尝试的操作等，信息越完整处理越快"
        />
      </a-form-item>
      <a-row :gutter="16">
        <a-col :span="12">
          <a-form-item label="优先级" name="priority">
            <a-select v-model:value="form.priority">
              <a-select-option v-for="p in PRIORITY_OPTIONS" :key="p.value" :value="p.value">
                <a-tag :color="p.color" style="margin: 0">{{ p.label }}</a-tag>
              </a-select-option>
            </a-select>
          </a-form-item>
        </a-col>
        <a-col :span="12">
          <a-form-item label="处理组（可选）" name="groupId">
            <a-select v-model:value="form.groupId" allow-clear placeholder="不选则由 AI 推荐并自动分组">
              <a-select-option v-for="d in depts" :key="d.id" :value="d.id">{{ d.name }}</a-select-option>
            </a-select>
          </a-form-item>
        </a-col>
      </a-row>
    </a-form>

    <!-- 服务目录模式：选择目录项后渲染动态表单，优先级/处理组由目录默认值带入 -->
    <a-form v-else layout="vertical">
      <a-form-item label="服务目录项" required>
        <a-select v-model:value="catalogId" placeholder="请选择要申请的服务" @change="onCatalogChange">
          <a-select-option v-for="c in catalogs" :key="c.id" :value="c.id">
            {{ c.name }}（{{ c.category || '其他' }}）
          </a-select-option>
        </a-select>
      </a-form-item>
      <a-alert
        v-if="currentCatalog?.description"
        type="info"
        show-icon
        style="margin-bottom: 16px"
        :message="currentCatalog.description"
      />
      <template v-if="currentCatalog">
        <DynamicFormFields v-model="formData" :schema="currentCatalog.formSchema || []" />
        <a-form-item label="补充说明（可选）">
          <a-textarea v-model:value="catalogRemark" :rows="2" placeholder="可补充影响范围、联系方式等额外信息" />
        </a-form-item>
      </template>
    </a-form>
  </a-modal>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { message } from 'ant-design-vue'
import type { FormInstance } from 'ant-design-vue'
import { catalogApi, deptApi, ticketApi } from '@/api'
import { PRIORITY_OPTIONS } from '@/utils/format'
import DynamicFormFields from '@/components/DynamicFormFields.vue'

// preset 用于「AI 未命中 → 转人工建单」场景，把用户问题预填到标题与描述
const props = defineProps<{ open: boolean; preset?: { title?: string; description?: string } }>()
const emit = defineEmits<{
  (e: 'update:open', value: boolean): void
  (e: 'created', ticket: any): void
}>()

const formRef = ref<FormInstance>()
const submitting = ref(false)
const depts = ref<any[]>([])
const catalogs = ref<any[]>([])
const mode = ref<'free' | 'catalog'>('free')
const catalogId = ref<number | undefined>(undefined)
const formData = ref<Record<string, any>>({})
const catalogRemark = ref('')
const currentCatalog = computed(() => catalogs.value.find((c) => c.id === catalogId.value))

const form = reactive<{ title: string; description: string; priority: number; groupId?: number }>({
  title: '',
  description: '',
  priority: 1,
  groupId: undefined,
})

const rules = {
  title: [{ required: true, message: '请输入工单标题', trigger: 'blur' }],
  description: [{ required: true, message: '请输入问题描述', trigger: 'blur' }],
  priority: [{ required: true, message: '请选择优先级', trigger: 'change' }],
}

// 每次打开弹窗时加载启用中的处理组与可用服务目录项，保证后台新增的数据能立即选到
watch(
  () => props.open,
  async (val) => {
    if (!val) return
    // 每次打开先重置，避免上次未提交的输入残留；再按需回填预设内容
    resetAll()
    if (props.preset) {
      form.title = props.preset.title || ''
      form.description = props.preset.description || ''
    }
    try {
      const [list, catalogList]: any = await Promise.all([deptApi.list(), catalogApi.list()])
      depts.value = (list || []).filter((d: any) => d.enabled === 1)
      catalogs.value = catalogList || []
    } catch (e) {
      depts.value = []
      catalogs.value = []
    }
  }
)

function onModeChange() {
  // 切换模式时清空另一模式的输入，避免脏数据提交
  catalogId.value = undefined
  formData.value = {}
  catalogRemark.value = ''
}

function onCatalogChange() {
  formData.value = {}
  catalogRemark.value = ''
}

function close() {
  emit('update:open', false)
}

function resetAll() {
  form.title = ''
  form.description = ''
  form.priority = 1
  form.groupId = undefined
  catalogId.value = undefined
  formData.value = {}
  catalogRemark.value = ''
  mode.value = 'free'
}

async function onSubmit() {
  if (mode.value === 'free') {
    try {
      await formRef.value?.validate()
    } catch (e) {
      return
    }
    submitting.value = true
    try {
      const created: any = await ticketApi.create({
        title: form.title.trim(),
        description: form.description.trim(),
        priority: form.priority,
        groupId: form.groupId || undefined,
        source: 'WEB',
      })
      message.success('工单已提交，AI 正在自动分类并推荐处理组')
      resetAll()
      emit('update:open', false)
      emit('created', created)
    } finally {
      submitting.value = false
    }
    return
  }

  // 服务目录模式
  if (!catalogId.value) {
    message.warning('请选择服务目录项')
    return
  }
  const schema: any[] = currentCatalog.value?.formSchema || []
  for (const field of schema) {
    if (field.required) {
      const v = formData.value[String(field.key)]
      if (v === undefined || v === null || String(v).trim() === '') {
        message.warning(`请填写「${field.label}」`)
        return
      }
    }
  }
  submitting.value = true
  try {
    const created: any = await ticketApi.create({
      catalogId: catalogId.value,
      formData: formData.value,
      description: catalogRemark.value.trim() || undefined,
      source: 'WEB',
    })
    message.success('工单已提交')
    resetAll()
    emit('update:open', false)
    emit('created', created)
  } finally {
    submitting.value = false
  }
}
</script>
