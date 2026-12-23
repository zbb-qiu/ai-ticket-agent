<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h2 class="page-title">值班与技能</h2>
        <div class="page-subtitle">维护各组每周值班排班与工程师技能标签，供智能派单优先命中值班人与匹配技能</div>
      </div>
      <a-button :loading="loading" @click="loadSchedules"><ReloadOutlined /> 刷新</a-button>
    </div>

    <a-card :bordered="false">
      <a-tabs v-model:activeKey="activeTab">
        <a-tab-pane key="schedule" tab="排班表">
          <a-form layout="inline" style="margin-bottom: 12px" @finish="onSearch">
            <a-form-item label="处理组">
              <a-select v-model:value="query.deptId" placeholder="全部" allow-clear style="width: 160px">
                <a-select-option v-for="d in depts" :key="d.id" :value="d.id">{{ d.name }}</a-select-option>
              </a-select>
            </a-form-item>
            <a-form-item label="日期区间">
              <a-range-picker v-model:value="query.range" value-format="YYYY-MM-DD" style="width: 240px" />
            </a-form-item>
            <a-form-item>
              <a-space>
                <a-button type="primary" html-type="submit"><SearchOutlined /> 查询</a-button>
                <a-button @click="onReset">重置</a-button>
              </a-space>
            </a-form-item>
            <a-form-item style="margin-left: auto">
              <a-button v-if="userStore.hasPerm('oncall:manage')" type="primary" @click="openSchedule(null)">
                <PlusOutlined /> 新增排班
              </a-button>
            </a-form-item>
          </a-form>

          <a-table :columns="scheduleColumns" :data-source="schedules" :loading="loading" row-key="id" :pagination="false">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'deptName'">{{ record.deptName || `#${record.deptId}` }}</template>
              <template v-else-if="column.key === 'primaryUserName'">
                {{ record.primaryUserName || `用户#${record.primaryUserId}` }}
              </template>
              <template v-else-if="column.key === 'backupUserName'">
                {{ record.backupUserName || '-' }}
              </template>
              <template v-else-if="column.key === 'action'">
                <a-space v-if="userStore.hasPerm('oncall:manage')">
                  <a-button type="link" size="small" @click="openSchedule(record)">编辑</a-button>
                  <a-popconfirm title="确认删除该排班？" @confirm="removeSchedule(record)">
                    <a-button type="link" size="small" danger>删除</a-button>
                  </a-popconfirm>
                </a-space>
                <span v-else class="sub">-</span>
              </template>
            </template>
          </a-table>
        </a-tab-pane>

        <a-tab-pane key="skills" tab="技能管理">
          <a-form layout="inline" style="margin-bottom: 12px" @finish="loadSkills">
            <a-form-item label="处理组">
              <a-select v-model:value="skillDeptId" placeholder="全部" allow-clear style="width: 160px" @change="loadSkills">
                <a-select-option v-for="d in depts" :key="d.id" :value="d.id">{{ d.name }}</a-select-option>
              </a-select>
            </a-form-item>
            <a-form-item>
              <a-button type="primary" html-type="submit"><SearchOutlined /> 查询</a-button>
            </a-form-item>
          </a-form>
          <a-table :columns="skillColumns" :data-source="skillUsers" :loading="skillLoading" row-key="userId" :pagination="false">
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'user'">
                {{ record.nickname || record.username }}
                <span class="sub">（{{ record.username }}）</span>
              </template>
              <template v-else-if="column.key === 'skills'">
                <a-tag v-for="s in record.skills || []" :key="s.skillCode" color="blue">
                  {{ s.skillName || s.skillCode }} · L{{ s.level }}
                </a-tag>
                <span v-if="!(record.skills || []).length" class="sub">未配置技能</span>
              </template>
              <template v-else-if="column.key === 'action'">
                <a-button v-if="userStore.hasPerm('skill:manage')" type="link" size="small" @click="openSkills(record)">编辑技能</a-button>
                <span v-else class="sub">-</span>
              </template>
            </template>
          </a-table>
        </a-tab-pane>
      </a-tabs>
    </a-card>

    <!-- 排班编辑 -->
    <a-modal
      v-model:open="scheduleOpen"
      :title="scheduleForm.id ? '编辑排班' : '新增排班'"
      :confirm-loading="saving"
      @ok="saveSchedule"
    >
      <a-form layout="vertical">
        <a-form-item label="处理组" required>
          <a-select v-model:value="scheduleForm.deptId" placeholder="请选择处理组">
            <a-select-option v-for="d in depts" :key="d.id" :value="d.id">{{ d.name }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="值班日期区间" required>
          <a-range-picker v-model:value="scheduleForm.range" value-format="YYYY-MM-DD" style="width: 100%" />
        </a-form-item>
        <a-form-item label="主值班人" required>
          <a-select v-model:value="scheduleForm.primaryUserId" placeholder="请选择主值班人" show-search option-filter-prop="label">
            <a-select-option v-for="u in engineers" :key="u.id" :value="u.id" :label="u.nickname || u.username">
              {{ u.nickname || u.username }}（{{ u.username }}）
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="备班人（可选）">
          <a-select v-model:value="scheduleForm.backupUserId" placeholder="请选择备班人" allow-clear show-search option-filter-prop="label">
            <a-select-option v-for="u in engineers" :key="u.id" :value="u.id" :label="u.nickname || u.username">
              {{ u.nickname || u.username }}（{{ u.username }}）
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="备注">
          <a-input v-model:value="scheduleForm.remark" :maxlength="255" placeholder="可选" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 技能编辑 -->
    <a-modal v-model:open="skillOpen" :title="`编辑技能 - ${skillUser?.nickname || skillUser?.username || ''}`" :confirm-loading="savingSkill" @ok="saveSkills">
      <div v-for="(s, idx) in skillForm" :key="idx" class="builder-row">
        <a-input v-model:value="s.skillCode" placeholder="编码，如 NETWORK" style="width: 150px" />
        <a-input v-model:value="s.skillName" placeholder="技能名称" style="width: 150px" />
        <a-select v-model:value="s.level" style="width: 110px">
          <a-select-option :value="1">L1 初级</a-select-option>
          <a-select-option :value="2">L2 中级</a-select-option>
          <a-select-option :value="3">L3 高级</a-select-option>
        </a-select>
        <a-button type="link" danger size="small" @click="skillForm.splice(idx, 1)">删除</a-button>
      </div>
      <a-button type="dashed" block @click="skillForm.push({ skillCode: '', skillName: '', level: 1 })">
        <PlusOutlined /> 添加技能
      </a-button>
      <div class="sub" style="margin-top: 8px">
        常用编码：NETWORK 网络 / VPN、ACCOUNT 账号权限、OFFICE_SOFTWARE 办公软件、ENDPOINT 终端硬件、DB 数据库
      </div>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { message } from 'ant-design-vue'
import { PlusOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons-vue'
import { useUserStore } from '@/stores/user'
import { deptApi, oncallApi, userApi } from '@/api'

const userStore = useUserStore()
const activeTab = ref('schedule')
const depts = ref<any[]>([])
const engineers = ref<any[]>([])

const loading = ref(false)
const schedules = ref<any[]>([])
const query = reactive<{ deptId?: number; range?: [string, string] }>({})
const scheduleColumns = [
  { title: '处理组', key: 'deptName', width: 160 },
  { title: '开始日期', dataIndex: 'startDate', key: 'startDate', width: 120 },
  { title: '结束日期', dataIndex: 'endDate', key: 'endDate', width: 120 },
  { title: '主值班人', key: 'primaryUserName', width: 140 },
  { title: '备班人', key: 'backupUserName', width: 140 },
  { title: '备注', dataIndex: 'remark', key: 'remark' },
  { title: '操作', key: 'action', width: 130 },
]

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

async function loadSchedules() {
  loading.value = true
  try {
    const res: any = await oncallApi.list({
      deptId: query.deptId || undefined,
      from: query.range?.[0] || undefined,
      to: query.range?.[1] || undefined,
    })
    schedules.value = res || []
  } finally {
    loading.value = false
  }
}

function onSearch() {
  loadSchedules()
}

function onReset() {
  query.deptId = undefined
  query.range = undefined
  loadSchedules()
}

const scheduleOpen = ref(false)
const saving = ref(false)
const scheduleForm = reactive<{
  id?: number
  deptId?: number
  range?: [string, string]
  primaryUserId?: number
  backupUserId?: number
  remark: string
}>({ remark: '' })

function openSchedule(record: any) {
  loadOptions()
  if (record) {
    scheduleForm.id = record.id
    scheduleForm.deptId = record.deptId
    scheduleForm.range = [record.startDate, record.endDate]
    scheduleForm.primaryUserId = record.primaryUserId
    scheduleForm.backupUserId = record.backupUserId ?? undefined
    scheduleForm.remark = record.remark || ''
  } else {
    scheduleForm.id = undefined
    scheduleForm.deptId = query.deptId
    scheduleForm.range = undefined
    scheduleForm.primaryUserId = undefined
    scheduleForm.backupUserId = undefined
    scheduleForm.remark = ''
  }
  scheduleOpen.value = true
}

async function saveSchedule() {
  if (!scheduleForm.deptId || !scheduleForm.range || !scheduleForm.primaryUserId) {
    message.warning('请填写处理组、日期区间与主值班人')
    return
  }
  saving.value = true
  try {
    const payload = {
      deptId: scheduleForm.deptId,
      startDate: scheduleForm.range[0],
      endDate: scheduleForm.range[1],
      primaryUserId: scheduleForm.primaryUserId,
      backupUserId: scheduleForm.backupUserId || undefined,
      remark: scheduleForm.remark,
    }
    if (scheduleForm.id) {
      await oncallApi.update(scheduleForm.id, payload)
    } else {
      await oncallApi.create(payload)
    }
    message.success('排班已保存')
    scheduleOpen.value = false
    await loadSchedules()
  } finally {
    saving.value = false
  }
}

async function removeSchedule(record: any) {
  await oncallApi.remove(record.id)
  message.success('排班已删除')
  await loadSchedules()
}

// ---------- 技能 ----------
const skillDeptId = ref<number | undefined>(undefined)
const skillLoading = ref(false)
const skillUsers = ref<any[]>([])
const skillColumns = [
  { title: '用户', key: 'user' },
  { title: '处理组', dataIndex: 'deptName', key: 'deptName', width: 160 },
  { title: '技能标签', key: 'skills' },
  { title: '操作', key: 'action', width: 110 },
]

async function loadSkills() {
  skillLoading.value = true
  try {
    const res: any = await oncallApi.skills(skillDeptId.value)
    skillUsers.value = res || []
  } finally {
    skillLoading.value = false
  }
}

const skillOpen = ref(false)
const savingSkill = ref(false)
const skillUser = ref<any>(null)
const skillForm = ref<any[]>([])

function openSkills(record: any) {
  skillUser.value = record
  skillForm.value = (record.skills || []).map((s: any) => ({
    skillCode: s.skillCode,
    skillName: s.skillName || '',
    level: s.level || 1,
  }))
  skillOpen.value = true
}

async function saveSkills() {
  for (const s of skillForm.value) {
    if (!s.skillCode.trim()) {
      message.warning('请填写技能编码')
      return
    }
  }
  savingSkill.value = true
  try {
    await oncallApi.saveSkills(
      skillUser.value.userId,
      skillForm.value.map((s: any) => ({
        skillCode: s.skillCode.trim().toUpperCase(),
        skillName: s.skillName.trim() || s.skillCode.trim().toUpperCase(),
        level: s.level,
      }))
    )
    message.success('技能已保存')
    skillOpen.value = false
    await loadSkills()
  } finally {
    savingSkill.value = false
  }
}

onMounted(async () => {
  await loadOptions()
  await Promise.all([loadSchedules(), loadSkills()])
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
