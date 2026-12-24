<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h2 class="page-title">管理后台</h2>
        <div class="page-subtitle">用户与处理组、角色权限点、SLA 策略、审计日志与 AI 调用日志统一管理</div>
      </div>
      <a-button :loading="loading" @click="reloadCurrent"><ReloadOutlined /> 刷新</a-button>
    </div>

    <a-card :bordered="false">
      <a-tabs v-model:activeKey="activeKey" @change="onTabChange">
        <!-- ============ 用户管理 ============ -->
        <a-tab-pane v-if="hasPerm('user:manage')" key="users" tab="用户管理">
          <a-form layout="inline" style="margin-bottom: 16px" @finish="loadUsers(1)">
            <a-form-item label="关键词">
              <a-input v-model:value="userQuery.keyword" placeholder="用户名/昵称" allow-clear style="width: 160px" />
            </a-form-item>
            <a-form-item label="角色">
              <a-select v-model:value="userQuery.role" placeholder="全部" allow-clear style="width: 130px">
                <a-select-option v-for="r in ROLE_OPTIONS" :key="r.value" :value="r.value">{{ r.label }}</a-select-option>
              </a-select>
            </a-form-item>
            <a-form-item label="处理组">
              <a-select v-model:value="userQuery.deptId" placeholder="全部" allow-clear style="width: 140px">
                <a-select-option v-for="d in depts" :key="d.id" :value="d.id">{{ d.name }}</a-select-option>
              </a-select>
            </a-form-item>
            <a-form-item>
              <a-space>
                <a-button type="primary" html-type="submit"><SearchOutlined /> 查询</a-button>
                <a-button type="primary" ghost @click="openUserModal()"><PlusOutlined /> 新建用户</a-button>
              </a-space>
            </a-form-item>
          </a-form>

          <a-table
            :columns="userColumns"
            :data-source="users"
            :loading="userLoading"
            :pagination="userPagination"
            row-key="id"
            size="middle"
            @change="onUserTableChange"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'role'">
                <a-tag :color="roleMeta(record.role).color">{{ record.roleName || roleMeta(record.role).label }}</a-tag>
              </template>
              <template v-else-if="column.key === 'deptName'">
                {{ record.deptName || '未分组' }}
              </template>
              <template v-else-if="column.key === 'enabled'">
                <a-tag :color="record.enabled === 1 ? 'green' : 'default'">
                  {{ record.enabled === 1 ? '启用' : '停用' }}
                </a-tag>
              </template>
              <template v-else-if="column.key === 'action'">
                <a-space :size="4">
                  <a-button type="link" size="small" @click="openUserModal(record)">编辑</a-button>
                  <a-popconfirm
                    v-if="record.enabled === 1"
                    :title="`确定停用用户「${record.nickname || record.username}」吗？`"
                    ok-text="停用"
                    cancel-text="取消"
                    @confirm="onDisableUser(record)"
                  >
                    <a-button type="link" size="small" danger>停用</a-button>
                  </a-popconfirm>
                </a-space>
              </template>
            </template>
          </a-table>
        </a-tab-pane>

        <!-- ============ 处理组管理 ============ -->
        <a-tab-pane v-if="hasPerm('user:manage')" key="depts" tab="处理组管理">
          <div style="margin-bottom: 16px; display: flex; justify-content: space-between; align-items: center">
            <span class="text-muted" style="font-size: 13px">处理组决定工单流转与工程师抢单范围，工单只能被本组或未分组工程师抢单</span>
            <a-button type="primary" @click="openDeptModal()"><PlusOutlined /> 新建处理组</a-button>
          </div>
          <a-table :columns="deptColumns" :data-source="depts" :loading="deptLoading" row-key="id" size="middle" :pagination="false">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'leaderId'">
                {{ userName(record.leaderId) }}
              </template>
              <template v-else-if="column.key === 'enabled'">
                <a-tag :color="record.enabled === 1 ? 'green' : 'default'">{{ record.enabled === 1 ? '启用' : '停用' }}</a-tag>
              </template>
              <template v-else-if="column.key === 'action'">
                <a-space :size="4">
                  <a-button type="link" size="small" @click="openDeptModal(record)">编辑</a-button>
                  <a-popconfirm
                    v-if="record.enabled === 1"
                    :title="`确定停用处理组「${record.name}」吗？`"
                    ok-text="停用"
                    cancel-text="取消"
                    @confirm="onDisableDept(record)"
                  >
                    <a-button type="link" size="small" danger>停用</a-button>
                  </a-popconfirm>
                </a-space>
              </template>
            </template>
          </a-table>
        </a-tab-pane>

        <!-- ============ 角色权限 ============ -->
        <a-tab-pane v-if="hasPerm('role:manage')" key="roles" tab="角色权限">
          <a-alert
            type="warning"
            show-icon
            style="margin-bottom: 16px"
            message="权限点变更保存后实时生效：系统通过权限版本号识别旧 token 并自动回源刷新权限，无需用户重新登录；被停用用户的旧 token 将立即失效。"
          />
          <a-row :gutter="16">
            <a-col :xs="24" :lg="6">
              <a-card size="small" title="角色列表">
                <div
                  v-for="r in roles"
                  :key="r.code"
                  class="role-item"
                  :class="{ active: activeRoleCode === r.code }"
                  @click="selectRole(r)"
                >
                  <div style="font-weight: 500">{{ r.name }}</div>
                  <div class="text-muted" style="font-size: 12px">{{ r.code }} · {{ (r.perms || []).length }} 个权限点</div>
                </div>
              </a-card>
            </a-col>
            <a-col :xs="24" :lg="18">
              <a-card size="small" :title="`权限点配置：${activeRole?.name || '-'}`">
                <template #extra>
                  <a-space>
                    <a-button size="small" @click="selectAllPerms">全选</a-button>
                    <a-button size="small" @click="rolePerms = []">清空</a-button>
                    <a-button type="primary" size="small" :loading="savingPerms" @click="saveRolePerms">保存</a-button>
                  </a-space>
                </template>
                <a-checkbox-group v-model:value="rolePerms" style="width: 100%">
                  <div v-for="group in permGroups" :key="group.module" class="perm-group">
                    <div class="perm-module">{{ moduleName(group.module) }}</div>
                    <a-row :gutter="[8, 8]">
                      <a-col v-for="p in group.items" :key="p.code" :xs="24" :sm="12" :lg="8">
                        <a-checkbox :value="p.code">
                          <span style="font-weight: 500">{{ p.name }}</span>
                          <span class="text-muted perm-code">{{ p.code }}</span>
                        </a-checkbox>
                      </a-col>
                    </a-row>
                  </div>
                </a-checkbox-group>
              </a-card>
            </a-col>
          </a-row>
        </a-tab-pane>

        <!-- ============ SLA 策略 ============ -->
        <a-tab-pane v-if="hasPerm('sla:manage')" key="sla" tab="SLA 策略">
          <div style="margin-bottom: 16px; display: flex; justify-content: space-between; align-items: center">
            <span class="text-muted" style="font-size: 13px">按优先级匹配策略；响应超时触发预警，解决超时标记超时并通过 RocketMQ 延时消息 + 定时扫描双保险</span>
            <a-button type="primary" @click="openSlaModal()"><PlusOutlined /> 新建策略</a-button>
          </div>
          <a-table :columns="slaColumns" :data-source="slaPolicies" :loading="slaLoading" row-key="id" size="middle" :pagination="false">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'priority'">
                <a-tag :color="priorityMeta(record.priority).color">{{ priorityMeta(record.priority).label }}</a-tag>
              </template>
              <template v-else-if="column.key === 'responseMinutes'">
                {{ formatMinutes(record.responseMinutes) }}
              </template>
              <template v-else-if="column.key === 'resolveMinutes'">
                {{ formatMinutes(record.resolveMinutes) }}
              </template>
              <template v-else-if="column.key === 'enabled'">
                <a-tag :color="record.enabled === 1 ? 'green' : 'default'">{{ record.enabled === 1 ? '启用' : '停用' }}</a-tag>
              </template>
              <template v-else-if="column.key === 'action'">
                <a-button type="link" size="small" @click="openSlaModal(record)">编辑</a-button>
              </template>
            </template>
          </a-table>
        </a-tab-pane>

        <!-- ============ 审计日志 ============ -->
        <a-tab-pane v-if="hasPerm('audit:view')" key="audit" tab="审计日志">
          <a-form layout="inline" style="margin-bottom: 16px" @finish="loadAudit(1)">
            <a-form-item label="操作类型">
              <a-input v-model:value="auditQuery.action" placeholder="如 ASSIGN / LOGIN" allow-clear style="width: 170px" />
            </a-form-item>
            <a-form-item label="操作人">
              <a-input v-model:value="auditQuery.operator" placeholder="用户名/昵称" allow-clear style="width: 150px" />
            </a-form-item>
            <a-form-item>
              <a-button type="primary" html-type="submit"><SearchOutlined /> 查询</a-button>
            </a-form-item>
          </a-form>
          <a-table
            :columns="auditColumns"
            :data-source="auditLogs"
            :loading="auditLoading"
            :pagination="auditPagination"
            row-key="id"
            size="small"
            @change="onAuditTableChange"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'action'">
                <a-tag color="blue">{{ record.action }}</a-tag>
              </template>
              <template v-else-if="column.key === 'createTime'">
                {{ formatTime(record.createTime, 'YYYY-MM-DD HH:mm:ss') }}
              </template>
              <template v-else-if="column.key === 'detail'">
                <span class="text-muted" style="font-size: 12px">{{ record.detail }}</span>
              </template>
            </template>
          </a-table>
        </a-tab-pane>

        <!-- ============ AI 调用日志 ============ -->
        <a-tab-pane v-if="hasPerm('audit:view')" key="ai" tab="AI 调用日志">
          <div style="margin-bottom: 16px; display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap">
            <a-space>
              <span class="text-muted" style="font-size: 13px">场景：</span>
              <a-select v-model:value="aiQuery.scene" placeholder="全部场景" allow-clear style="width: 160px" @change="loadAiLogs(1)">
                <a-select-option v-for="s in AI_SCENES" :key="s" :value="s">{{ s }}</a-select-option>
              </a-select>
            </a-space>
            <a-popconfirm
              title="将已解决/已关闭工单批量写入向量库，供相似工单检索使用，确定执行吗？"
              ok-text="执行"
              cancel-text="取消"
              @confirm="onReindexTickets"
            >
              <a-button :loading="reindexing" type="primary" ghost><SyncOutlined /> 重建工单向量索引</a-button>
            </a-popconfirm>
          </div>
          <a-table
            :columns="aiColumns"
            :data-source="aiLogs"
            :loading="aiLoading"
            :pagination="aiPagination"
            row-key="id"
            size="small"
            @change="onAiTableChange"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'scene'">
                <a-tag color="purple">{{ record.scene }}</a-tag>
              </template>
              <template v-else-if="column.key === 'success'">
                <a-tag :color="record.success === 1 ? 'green' : 'red'">{{ record.success === 1 ? '成功' : '失败' }}</a-tag>
              </template>
              <template v-else-if="column.key === 'createTime'">
                {{ formatTime(record.createTime, 'MM-DD HH:mm:ss') }}
              </template>
              <template v-else-if="column.key === 'latencyMs'">
                {{ record.latencyMs != null ? `${record.latencyMs} ms` : '-' }}
              </template>
              <template v-else-if="column.key === 'errorMsg'">
                <span class="text-muted" style="font-size: 12px">{{ record.errorMsg || '-' }}</span>
              </template>
            </template>
          </a-table>
        </a-tab-pane>
      </a-tabs>
    </a-card>

    <!-- 用户弹窗 -->
    <a-modal v-model:open="userModalOpen" :title="userForm.id ? '编辑用户' : '新建用户'" :confirm-loading="saving" @ok="saveUser">
      <a-form ref="userFormRef" :model="userForm" :rules="userRules" layout="vertical">
        <a-form-item label="用户名" name="username">
          <a-input v-model:value="userForm.username" :disabled="!!userForm.id" placeholder="3~50 位字母、数字、下划线" />
        </a-form-item>
        <a-form-item :label="userForm.id ? '重置密码（留空不修改）' : '初始密码'" name="password">
          <a-input-password v-model:value="userForm.password" placeholder="6~50 位" />
        </a-form-item>
        <a-form-item label="昵称" name="nickname">
          <a-input v-model:value="userForm.nickname" :maxlength="64" placeholder="显示名称，例如：网络工程师-张三" />
        </a-form-item>
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="角色" name="role">
              <a-select v-model:value="userForm.role">
                <a-select-option v-for="r in ROLE_OPTIONS" :key="r.value" :value="r.value">{{ r.label }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="处理组" name="deptId">
              <a-select v-model:value="userForm.deptId" allow-clear placeholder="未分组">
                <a-select-option v-for="d in depts" :key="d.id" :value="d.id">{{ d.name }}</a-select-option>
              </a-select>
            </a-form-item>
          </a-col>
        </a-row>
        <a-form-item label="状态" name="enabled">
          <a-radio-group v-model:value="userForm.enabled">
            <a-radio :value="1">启用</a-radio>
            <a-radio :value="0">停用</a-radio>
          </a-radio-group>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 处理组弹窗 -->
    <a-modal v-model:open="deptModalOpen" :title="deptForm.id ? '编辑处理组' : '新建处理组'" :confirm-loading="saving" @ok="saveDept">
      <a-form :model="deptForm" layout="vertical">
        <a-form-item label="处理组名称" required>
          <a-input v-model:value="deptForm.name" :maxlength="64" placeholder="例如：网络运维组" />
        </a-form-item>
        <a-form-item label="描述">
          <a-textarea v-model:value="deptForm.description" :rows="2" :maxlength="255" />
        </a-form-item>
        <a-form-item label="组长">
          <a-select v-model:value="deptForm.leaderId" allow-clear show-search option-filter-prop="label" placeholder="可选">
            <a-select-option v-for="u in allUsers" :key="u.id" :value="u.id" :label="u.nickname || u.username">
              {{ u.nickname || u.username }}（{{ u.username }}）
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="状态">
          <a-radio-group v-model:value="deptForm.enabled">
            <a-radio :value="1">启用</a-radio>
            <a-radio :value="0">停用</a-radio>
          </a-radio-group>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- SLA 策略弹窗 -->
    <a-modal v-model:open="slaModalOpen" :title="slaForm.id ? '编辑 SLA 策略' : '新建 SLA 策略'" :confirm-loading="saving" @ok="saveSla">
      <a-form :model="slaForm" layout="vertical">
        <a-form-item label="策略名称" required>
          <a-input v-model:value="slaForm.name" :maxlength="64" placeholder="例如：紧急工单 SLA" />
        </a-form-item>
        <a-form-item label="适用优先级" required>
          <a-select v-model:value="slaForm.priority">
            <a-select-option v-for="p in PRIORITY_OPTIONS" :key="p.value" :value="p.value">{{ p.label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item label="首次响应时限（分钟）" required>
              <a-input-number v-model:value="slaForm.responseMinutes" :min="1" style="width: 100%" />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item label="解决时限（分钟）" required>
              <a-input-number v-model:value="slaForm.resolveMinutes" :min="1" style="width: 100%" />
            </a-form-item>
          </a-col>
        </a-row>
        <a-form-item label="状态">
          <a-radio-group v-model:value="slaForm.enabled">
            <a-radio :value="1">启用</a-radio>
            <a-radio :value="0">停用</a-radio>
          </a-radio-group>
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { message } from 'ant-design-vue'
import type { FormInstance } from 'ant-design-vue'
import { PlusOutlined, ReloadOutlined, SearchOutlined, SyncOutlined } from '@ant-design/icons-vue'
import { useUserStore } from '@/stores/user'
import { adminApi, deptApi, userApi } from '@/api'
import {
  PRIORITY_OPTIONS,
  ROLE_OPTIONS,
  formatMinutes,
  formatTime,
  priorityMeta,
  roleMeta,
} from '@/utils/format'

const userStore = useUserStore()
const hasPerm = (p: string) => userStore.hasPerm(p)

const AI_SCENES = ['CLASSIFY', 'CHAT', 'SUGGESTION', 'SUMMARY', 'REPLY_DRAFT', 'SIMILAR', 'KB_SEARCH']

const MODULE_NAMES: Record<string, string> = {
  ticket: '工单',
  kb: '知识库',
  stats: '统计',
  admin: '管理',
  notification: '通知',
  ai: 'AI',
}

const activeKey = ref('')
const loading = ref(false)
const saving = ref(false)

// 处理组与用户下拉（多处复用）
const depts = ref<any[]>([])
const allUsers = ref<any[]>([])

function userName(id?: number | null) {
  if (!id) return '未指定'
  const u = allUsers.value.find((x) => x.id === id)
  return u ? `${u.nickname || u.username}` : `#${id}`
}

// ================= 用户管理 =================
const users = ref<any[]>([])
const userLoading = ref(false)
const userQuery = reactive<{ keyword: string; role?: number; deptId?: number }>({ keyword: '' })
const userPagination = reactive({ current: 1, pageSize: 10, total: 0, showSizeChanger: true, showTotal: (t: number) => `共 ${t} 人` })
const userColumns = [
  { title: 'ID', dataIndex: 'id', key: 'id', width: 70 },
  { title: '用户名', dataIndex: 'username', key: 'username', width: 130 },
  { title: '昵称', dataIndex: 'nickname', key: 'nickname', width: 150 },
  { title: '角色', key: 'role', width: 110 },
  { title: '处理组', key: 'deptName', width: 120 },
  { title: '状态', key: 'enabled', width: 80 },
  { title: '操作', key: 'action', width: 130 },
]

async function loadUsers(page = 1) {
  userLoading.value = true
  try {
    const data: any = await adminApi.users({
      keyword: userQuery.keyword?.trim() || undefined,
      role: userQuery.role,
      deptId: userQuery.deptId,
      page,
      size: userPagination.pageSize,
    })
    users.value = data.records || []
    userPagination.total = Number(data.total || 0)
    userPagination.current = Number(data.page || page)
  } finally {
    userLoading.value = false
  }
}

function onUserTableChange(pag: any) {
  userPagination.pageSize = pag.pageSize
  loadUsers(pag.current)
}

const userModalOpen = ref(false)
const userFormRef = ref<FormInstance>()
const userForm = reactive<{
  id?: number
  username: string
  password: string
  nickname: string
  role: number
  deptId?: number
  enabled: number
}>({ username: '', password: '', nickname: '', role: 2, deptId: undefined, enabled: 1 })

const userRules = computed(() => ({
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: userForm.id
    ? []
    : [
        { required: true, message: '请输入初始密码', trigger: 'blur' },
        { min: 6, message: '密码至少 6 位', trigger: 'blur' },
      ],
  role: [{ required: true, message: '请选择角色', trigger: 'change' }],
}))

function openUserModal(record?: any) {
  if (record) {
    Object.assign(userForm, {
      id: record.id,
      username: record.username,
      password: '',
      nickname: record.nickname || '',
      role: record.role,
      deptId: record.deptId || undefined,
      enabled: record.enabled ?? 1,
    })
  } else {
    Object.assign(userForm, { id: undefined, username: '', password: '', nickname: '', role: 2, deptId: undefined, enabled: 1 })
  }
  userModalOpen.value = true
}

async function saveUser() {
  try {
    await userFormRef.value?.validate()
  } catch (e) {
    return
  }
  saving.value = true
  try {
    const payload: any = {
      username: userForm.username.trim(),
      nickname: userForm.nickname?.trim() || undefined,
      role: userForm.role,
      deptId: userForm.deptId || undefined,
      enabled: userForm.enabled,
    }
    if (userForm.password) payload.password = userForm.password
    if (userForm.id) {
      await adminApi.updateUser(userForm.id, payload)
      message.success('用户已更新')
    } else {
      await adminApi.createUser(payload)
      message.success('用户已创建')
    }
    userModalOpen.value = false
    await loadUsers(userPagination.current)
  } finally {
    saving.value = false
  }
}

async function onDisableUser(record: any) {
  await adminApi.disableUser(record.id)
  message.success('用户已停用')
  await loadUsers(userPagination.current)
}

// ================= 处理组 =================
const deptLoading = ref(false)
const deptColumns = [
  { title: 'ID', dataIndex: 'id', key: 'id', width: 70 },
  { title: '处理组名称', dataIndex: 'name', key: 'name', width: 180 },
  { title: '描述', dataIndex: 'description', key: 'description', ellipsis: true },
  { title: '组长', key: 'leaderId', width: 140 },
  { title: '状态', key: 'enabled', width: 80 },
  { title: '操作', key: 'action', width: 130 },
]

async function loadDepts() {
  deptLoading.value = true
  try {
    const list: any = await deptApi.list()
    depts.value = list || []
  } finally {
    deptLoading.value = false
  }
}

const deptModalOpen = ref(false)
const deptForm = reactive<{ id?: number; name: string; description: string; leaderId?: number; enabled: number }>({
  name: '',
  description: '',
  leaderId: undefined,
  enabled: 1,
})

function openDeptModal(record?: any) {
  if (record) {
    Object.assign(deptForm, {
      id: record.id,
      name: record.name,
      description: record.description || '',
      leaderId: record.leaderId || undefined,
      enabled: record.enabled ?? 1,
    })
  } else {
    Object.assign(deptForm, { id: undefined, name: '', description: '', leaderId: undefined, enabled: 1 })
  }
  deptModalOpen.value = true
}

async function saveDept() {
  if (!deptForm.name.trim()) {
    message.warning('请输入处理组名称')
    return
  }
  saving.value = true
  try {
    const payload = {
      name: deptForm.name.trim(),
      description: deptForm.description?.trim() || undefined,
      leaderId: deptForm.leaderId || undefined,
      enabled: deptForm.enabled,
    }
    if (deptForm.id) {
      await deptApi.update(deptForm.id, payload)
      message.success('处理组已更新')
    } else {
      await deptApi.create(payload)
      message.success('处理组已创建')
    }
    deptModalOpen.value = false
    await loadDepts()
  } finally {
    saving.value = false
  }
}

async function onDisableDept(record: any) {
  await deptApi.disable(record.id)
  message.success('处理组已停用')
  await loadDepts()
}

// ================= 角色权限 =================
const roles = ref<any[]>([])
const permissions = ref<any[]>([])
const activeRoleCode = ref<string>('')
const rolePerms = ref<string[]>([])
const savingPerms = ref(false)

const activeRole = computed(() => roles.value.find((r) => r.code === activeRoleCode.value))

// 权限点按模块分组展示，便于管理员按业务域配置
const permGroups = computed(() => {
  const map = new Map<string, any[]>()
  for (const p of permissions.value) {
    const mod = p.module || 'other'
    if (!map.has(mod)) map.set(mod, [])
    map.get(mod)!.push(p)
  }
  return Array.from(map.entries()).map(([module, items]) => ({ module, items }))
})

function moduleName(m: string) {
  return MODULE_NAMES[m] || m
}

function selectRole(role: any) {
  activeRoleCode.value = role.code
  rolePerms.value = [...(role.perms || [])]
}

function selectAllPerms() {
  rolePerms.value = permissions.value.map((p) => p.code)
}

async function loadRoles() {
  const [r, p]: any = await Promise.all([adminApi.roles(), adminApi.permissions()])
  roles.value = r || []
  permissions.value = p || []
  if (!activeRoleCode.value && roles.value.length) {
    selectRole(roles.value[0])
  } else if (activeRoleCode.value) {
    const current = roles.value.find((x) => x.code === activeRoleCode.value)
    if (current) selectRole(current)
  }
}

async function saveRolePerms() {
  if (!activeRoleCode.value) return
  savingPerms.value = true
  try {
    await adminApi.updateRolePerms(activeRoleCode.value, rolePerms.value)
    message.success('权限点已保存并实时生效')
    await loadRoles()
  } finally {
    savingPerms.value = false
  }
}

// ================= SLA 策略 =================
const slaPolicies = ref<any[]>([])
const slaLoading = ref(false)
const slaColumns = [
  { title: 'ID', dataIndex: 'id', key: 'id', width: 70 },
  { title: '策略名称', dataIndex: 'name', key: 'name', width: 200 },
  { title: '优先级', key: 'priority', width: 100 },
  { title: '响应时限', key: 'responseMinutes', width: 130 },
  { title: '解决时限', key: 'resolveMinutes', width: 130 },
  { title: '状态', key: 'enabled', width: 80 },
  { title: '操作', key: 'action', width: 90 },
]

async function loadSla() {
  slaLoading.value = true
  try {
    const list: any = await adminApi.slaPolicies()
    slaPolicies.value = list || []
  } finally {
    slaLoading.value = false
  }
}

const slaModalOpen = ref(false)
const slaForm = reactive<{
  id?: number
  name: string
  priority: number
  responseMinutes: number
  resolveMinutes: number
  enabled: number
}>({ name: '', priority: 1, responseMinutes: 30, resolveMinutes: 240, enabled: 1 })

function openSlaModal(record?: any) {
  if (record) {
    Object.assign(slaForm, {
      id: record.id,
      name: record.name,
      priority: record.priority,
      responseMinutes: record.responseMinutes,
      resolveMinutes: record.resolveMinutes,
      enabled: record.enabled ?? 1,
    })
  } else {
    Object.assign(slaForm, { id: undefined, name: '', priority: 1, responseMinutes: 30, resolveMinutes: 240, enabled: 1 })
  }
  slaModalOpen.value = true
}

async function saveSla() {
  if (!slaForm.name.trim()) {
    message.warning('请输入策略名称')
    return
  }
  saving.value = true
  try {
    const payload = {
      name: slaForm.name.trim(),
      priority: slaForm.priority,
      responseMinutes: slaForm.responseMinutes,
      resolveMinutes: slaForm.resolveMinutes,
      enabled: slaForm.enabled,
    }
    if (slaForm.id) {
      await adminApi.updateSla(slaForm.id, payload)
      message.success('策略已更新')
    } else {
      await adminApi.createSla(payload)
      message.success('策略已创建')
    }
    slaModalOpen.value = false
    await loadSla()
  } finally {
    saving.value = false
  }
}

// ================= 审计日志 =================
const auditLogs = ref<any[]>([])
const auditLoading = ref(false)
const auditQuery = reactive({ action: '', operator: '' })
const auditPagination = reactive({ current: 1, pageSize: 10, total: 0, showSizeChanger: true, showTotal: (t: number) => `共 ${t} 条` })
const auditColumns = [
  { title: '时间', key: 'createTime', width: 160 },
  { title: '操作人', dataIndex: 'operatorName', key: 'operatorName', width: 110 },
  { title: '操作类型', key: 'action', width: 150 },
  { title: '对象', key: 'target', width: 130 },
  { title: '详情', key: 'detail', ellipsis: true },
  { title: 'IP', dataIndex: 'ip', key: 'ip', width: 120 },
]

async function loadAudit(page = 1) {
  auditLoading.value = true
  try {
    const data: any = await adminApi.auditLogs({
      action: auditQuery.action?.trim() || undefined,
      operator: auditQuery.operator?.trim() || undefined,
      page,
      size: auditPagination.pageSize,
    })
    auditLogs.value = data.records || []
    auditPagination.total = Number(data.total || 0)
    auditPagination.current = Number(data.page || page)
  } finally {
    auditLoading.value = false
  }
}

function onAuditTableChange(pag: any) {
  auditPagination.pageSize = pag.pageSize
  loadAudit(pag.current)
}

// ================= AI 调用日志 =================
const aiLogs = ref<any[]>([])
const aiLoading = ref(false)
const reindexing = ref(false)
const aiQuery = reactive<{ scene?: string }>({ scene: undefined })
const aiPagination = reactive({ current: 1, pageSize: 10, total: 0, showSizeChanger: true, showTotal: (t: number) => `共 ${t} 条` })
const aiColumns = [
  { title: '时间', key: 'createTime', width: 130 },
  { title: '场景', key: 'scene', width: 120 },
  { title: '模型', dataIndex: 'model', key: 'model', width: 150, ellipsis: true },
  { title: 'Prompt', dataIndex: 'promptTokens', key: 'promptTokens', width: 80 },
  { title: 'Completion', dataIndex: 'completionTokens', key: 'completionTokens', width: 96 },
  { title: '总 Token', dataIndex: 'totalTokens', key: 'totalTokens', width: 86 },
  { title: '耗时', key: 'latencyMs', width: 86 },
  { title: '结果', key: 'success', width: 76 },
  { title: '错误信息', key: 'errorMsg', ellipsis: true },
]

async function loadAiLogs(page = 1) {
  aiLoading.value = true
  try {
    const data: any = await adminApi.aiLogs({
      scene: aiQuery.scene,
      page,
      size: aiPagination.pageSize,
    })
    aiLogs.value = data.records || []
    aiPagination.total = Number(data.total || 0)
    aiPagination.current = Number(data.page || page)
  } finally {
    aiLoading.value = false
  }
}

function onAiTableChange(pag: any) {
  aiPagination.pageSize = pag.pageSize
  loadAiLogs(pag.current)
}

async function onReindexTickets() {
  reindexing.value = true
  try {
    const res: any = await adminApi.reindexTickets()
    message.success(`已重建 ${res?.indexed ?? 0} 条工单的向量索引`)
  } finally {
    reindexing.value = false
  }
}

// ================= Tab 切换与初始化 =================
function loadTab(key: string) {
  if (key === 'users' && hasPerm('user:manage')) {
    loadUsers(userPagination.current)
    loadAllUsers()
  }
  if (key === 'depts' && hasPerm('user:manage')) {
    loadDepts()
    loadAllUsers()
  }
  if (key === 'roles' && hasPerm('role:manage')) loadRoles()
  if (key === 'sla' && hasPerm('sla:manage')) loadSla()
  if (key === 'audit' && hasPerm('audit:view')) loadAudit(auditPagination.current)
  if (key === 'ai' && hasPerm('audit:view')) loadAiLogs(aiPagination.current)
}

function onTabChange(key: string | number) {
  loadTab(String(key))
}

async function loadAllUsers() {
  try {
    const list: any = await userApi.list()
    allUsers.value = list || []
  } catch (e) {
    allUsers.value = []
  }
}

function reloadCurrent() {
  loading.value = true
  try {
    loadTab(activeKey.value)
    if (hasPerm('user:manage')) loadDepts()
  } finally {
    setTimeout(() => (loading.value = false), 300)
  }
}

onMounted(async () => {
  // 按权限决定默认激活的 Tab，避免无权访问的页签空白
  if (hasPerm('user:manage')) activeKey.value = 'users'
  else if (hasPerm('role:manage')) activeKey.value = 'roles'
  else if (hasPerm('sla:manage')) activeKey.value = 'sla'
  else if (hasPerm('audit:view')) activeKey.value = 'audit'
  if (hasPerm('user:manage')) {
    await Promise.all([loadDepts(), loadAllUsers()])
  }
  loadTab(activeKey.value)
})
</script>

<style scoped>
.role-item {
  padding: 10px 12px;
  border-radius: 8px;
  cursor: pointer;
  border: 1px solid transparent;
  margin-bottom: 6px;
}

.role-item:hover {
  background: #f5f7fa;
}

.role-item.active {
  background: #e6f4ff;
  border-color: #91caff;
}

.perm-group {
  padding: 10px 0;
  border-bottom: 1px dashed #f0f0f0;
}

.perm-group:last-child {
  border-bottom: none;
}

.perm-module {
  font-weight: 600;
  font-size: 13px;
  margin-bottom: 8px;
  color: rgba(0, 0, 0, 0.75);
}

.perm-code {
  display: block;
  font-size: 11px;
  line-height: 1.3;
}
</style>
