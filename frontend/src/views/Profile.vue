<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h2 class="page-title">个人中心</h2>
        <div class="page-subtitle">账号信息、权限点与我的工单概览</div>
      </div>
      <a-button @click="openPwdModal"><LockOutlined /> 修改密码</a-button>
    </div>

    <a-row :gutter="16">
      <a-col :xs="24" :lg="8">
        <a-card :bordered="false" style="margin-bottom: 16px">
          <div class="profile-head">
            <a-avatar :size="64" style="background: #1677ff; font-size: 26px">
              {{ (userStore.displayName || 'U').slice(0, 1) }}
            </a-avatar>
            <div>
              <div style="font-size: 18px; font-weight: 600">{{ userStore.displayName }}</div>
              <div class="text-muted" style="font-size: 13px; margin-top: 4px">
                @{{ userStore.user?.username }} · {{ userStore.user?.deptName || '未分组' }}
              </div>
              <a-space style="margin-top: 8px">
                <a-tag :color="roleMeta(userStore.user?.role ?? 3).color">
                  {{ userStore.user?.roleName || roleMeta(userStore.user?.role ?? 3).label }}
                </a-tag>
                <a-tag :color="userStore.user?.enabled === 1 ? 'green' : 'default'">
                  {{ userStore.user?.enabled === 1 ? '账号正常' : '已停用' }}
                </a-tag>
              </a-space>
            </div>
          </div>
          <a-divider style="margin: 16px 0 12px" />
          <a-descriptions :column="1" size="small">
            <a-descriptions-item label="用户 ID">{{ userStore.user?.id }}</a-descriptions-item>
            <a-descriptions-item label="所属处理组">{{ userStore.user?.deptName || '未分组' }}</a-descriptions-item>
            <a-descriptions-item label="权限点数量">{{ userStore.perms.length }} 个</a-descriptions-item>
          </a-descriptions>
        </a-card>

        <a-card :bordered="false" title="我的权限点" size="small">
          <a-space wrap>
            <a-tag v-for="p in userStore.perms" :key="p" color="blue">{{ p }}</a-tag>
          </a-space>
          <a-empty v-if="!userStore.perms.length" description="暂无权限点" :image-style="{ height: '40px' }" />
        </a-card>
      </a-col>

      <a-col :xs="24" :lg="16">
        <a-row :gutter="16">
          <a-col v-for="card in cards" :key="card.title" :xs="12" :sm="6">
            <a-card :bordered="false" class="stat-card" :loading="loading" style="margin-bottom: 16px">
              <a-statistic :title="card.title" :value="card.value" :value-style="{ color: card.color, fontSize: '24px' }" />
            </a-card>
          </a-col>
        </a-row>

        <a-card :bordered="false" title="与我相关的最近工单">
          <template #extra>
            <a-space>
              <a-button size="small" @click="router.push('/tickets')">工单中心</a-button>
              <a-button v-if="userStore.hasPerm('chat:use')" size="small" type="primary" @click="router.push('/ai')">
                <RobotOutlined /> AI 助手
              </a-button>
            </a-space>
          </template>
          <a-table :columns="columns" :data-source="recent" :loading="loading" :pagination="false" row-key="id" size="small">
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
              <template v-else-if="column.key === 'createTime'">
                {{ formatTime(record.createTime, 'MM-DD HH:mm') }}
              </template>
            </template>
            <template #emptyText>
              <a-empty description="暂无工单" :image-style="{ height: '48px' }" />
            </template>
          </a-table>
        </a-card>
      </a-col>
    </a-row>

    <!-- 自助修改密码：不再需要找管理员重置 -->
    <a-modal
      v-model:open="pwdOpen"
      title="修改密码"
      :confirm-loading="pwdSubmitting"
      ok-text="确认修改"
      @ok="submitPwd"
      @cancel="resetPwdForm"
    >
      <a-form ref="pwdFormRef" :model="pwdForm" :rules="pwdRules" layout="vertical">
        <a-form-item label="原密码" name="oldPassword">
          <a-input-password v-model:value="pwdForm.oldPassword" placeholder="请输入当前密码" autocomplete="current-password" />
        </a-form-item>
        <a-form-item label="新密码" name="newPassword">
          <a-input-password v-model:value="pwdForm.newPassword" placeholder="6~50 位" autocomplete="new-password" />
        </a-form-item>
        <a-form-item label="确认新密码" name="confirmPassword">
          <a-input-password v-model:value="pwdForm.confirmPassword" placeholder="再次输入新密码" autocomplete="new-password" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import type { FormInstance } from 'ant-design-vue'
import { LockOutlined, RobotOutlined } from '@ant-design/icons-vue'
import { useUserStore } from '@/stores/user'
import { authApi, ticketApi } from '@/api'
import { formatTime, priorityMeta, roleMeta, statusMeta } from '@/utils/format'

const router = useRouter()
const userStore = useUserStore()

const loading = ref(false)
const recent = ref<any[]>([])
const counts = reactive({ total: 0, pending: 0, processing: 0, waitingAccept: 0, resolved: 0 })

const cards = computed(() => [
  { title: '与我相关', value: counts.total, color: '#1677ff' },
  { title: '待处理', value: counts.pending, color: '#fa8c16' },
  { title: '处理中', value: counts.processing, color: '#13c2c2' },
  { title: '待验收', value: counts.waitingAccept, color: '#722ed1' },
])

const columns = [
  { title: '工单', key: 'title', ellipsis: true },
  { title: '状态', key: 'status', width: 90 },
  { title: '优先级', key: 'priority', width: 80 },
  { title: '创建时间', key: 'createTime', width: 110 },
]

async function load() {
  loading.value = true
  try {
    // 并行拉取各状态数量与最近列表，避免多次串行等待
    const [all, p0, p1, p2, p3, list] = await Promise.all([
      ticketApi.page({ scope: 'mine', size: 1, page: 1 }),
      ticketApi.page({ scope: 'mine', status: 0, size: 1, page: 1 }),
      ticketApi.page({ scope: 'mine', status: 1, size: 1, page: 1 }),
      ticketApi.page({ scope: 'mine', status: 2, size: 1, page: 1 }),
      ticketApi.page({ scope: 'mine', status: 3, size: 1, page: 1 }),
      ticketApi.page({ scope: 'mine', size: 5, page: 1 }),
    ])
    counts.total = (all as any).total || 0
    counts.pending = (p0 as any).total || 0
    counts.processing = (p1 as any).total || 0
    counts.waitingAccept = (p2 as any).total || 0
    counts.resolved = (p3 as any).total || 0
    recent.value = (list as any).records || []
  } finally {
    loading.value = false
  }
}

onMounted(async () => {
  if (!userStore.user) {
    try {
      await userStore.fetchMe()
    } catch (e) {
      // 拦截器已处理跳转
    }
  }
  load()
})

// ---------- 修改密码 ----------
const pwdOpen = ref(false)
const pwdSubmitting = ref(false)
const pwdFormRef = ref<FormInstance>()
const pwdForm = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })
const pwdRules = {
  oldPassword: [{ required: true, message: '请输入原密码', trigger: 'blur' }],
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    { min: 6, max: 50, message: '新密码长度需在 6~50 之间', trigger: 'blur' },
  ],
  confirmPassword: [
    { required: true, message: '请再次输入新密码', trigger: 'blur' },
    {
      validator: (_: any, value: string) =>
        !value || value === pwdForm.newPassword
          ? Promise.resolve()
          : Promise.reject(new Error('两次输入的新密码不一致')),
      trigger: 'blur',
    },
  ],
}

function openPwdModal() {
  resetPwdForm()
  pwdOpen.value = true
}

function resetPwdForm() {
  pwdForm.oldPassword = ''
  pwdForm.newPassword = ''
  pwdForm.confirmPassword = ''
}

async function submitPwd() {
  try {
    await pwdFormRef.value?.validate()
  } catch (e) {
    return
  }
  if (pwdForm.newPassword === pwdForm.oldPassword) {
    message.warning('新密码不能与原密码相同')
    return
  }
  pwdSubmitting.value = true
  try {
    await authApi.changePassword({ oldPassword: pwdForm.oldPassword, newPassword: pwdForm.newPassword })
    message.success('密码已修改，下次登录请使用新密码')
    pwdOpen.value = false
    resetPwdForm()
  } finally {
    pwdSubmitting.value = false
  }
}
</script>

<style scoped>
.profile-head {
  display: flex;
  align-items: center;
  gap: 16px;
}
</style>
