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
    <a-form ref="formRef" :model="form" :rules="rules" layout="vertical">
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
  </a-modal>
</template>

<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { message } from 'ant-design-vue'
import type { FormInstance } from 'ant-design-vue'
import { deptApi, ticketApi } from '@/api'
import { PRIORITY_OPTIONS } from '@/utils/format'

const props = defineProps<{ open: boolean }>()
const emit = defineEmits<{
  (e: 'update:open', value: boolean): void
  (e: 'created', ticket: any): void
}>()

const formRef = ref<FormInstance>()
const submitting = ref(false)
const depts = ref<any[]>([])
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

// 每次打开弹窗时加载启用中的处理组，保证后台新增的组能立即选到
watch(
  () => props.open,
  async (val) => {
    if (!val) return
    try {
      const list: any = await deptApi.list()
      depts.value = (list || []).filter((d: any) => d.enabled === 1)
    } catch (e) {
      depts.value = []
    }
  }
)

function close() {
  emit('update:open', false)
}

async function onSubmit() {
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
    form.title = ''
    form.description = ''
    form.priority = 1
    form.groupId = undefined
    emit('update:open', false)
    emit('created', created)
  } finally {
    submitting.value = false
  }
}
</script>
