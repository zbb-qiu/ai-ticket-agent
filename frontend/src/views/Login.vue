<template>
  <div class="login-bg">
    <div class="login-brand">
      <div style="font-size: 13px; letter-spacing: 2px; opacity: 0.8; margin-bottom: 12px">IT SERVICE MANAGEMENT · AI NATIVE</div>
      <h1>IT 运维智能工单平台</h1>
      <p>
        四角色 RBAC 与处理组数据隔离 · 工单全生命周期（指派/抢单/验收/重开/评价）<br />
        SLA 预警与超时升级 · RocketMQ 异步落库 · Redis 防重与分布式锁<br />
        RAG 知识库问答 · AI 分类/摘要/处理建议/相似工单/回复草稿 · 会话持久化
      </p>
      <div class="brand-points">
        <div class="brand-point"><ThunderboltOutlined /> 抢单毫秒级预占，异步落库最终一致</div>
        <div class="brand-point"><RobotOutlined /> 数字员工 7×24 小时答疑与辅助派单</div>
        <div class="brand-point"><SafetyCertificateOutlined /> 权限点 + 数据权限 + 审计日志全链路留痕</div>
      </div>
    </div>

    <div class="login-panel">
      <a-card class="login-card" :bordered="false">
        <div style="margin-bottom: 24px">
          <div style="font-size: 22px; font-weight: 700">欢迎登录</div>
          <div class="text-muted" style="margin-top: 6px">使用您的账号进入工作台</div>
        </div>
        <a-form layout="vertical" :model="form" @finish="onLogin">
          <a-form-item label="用户名" name="username" :rules="[{ required: true, message: '请输入用户名' }]">
            <a-input v-model:value="form.username" size="large" placeholder="请输入用户名" autocomplete="username">
              <template #prefix><UserOutlined /></template>
            </a-input>
          </a-form-item>
          <a-form-item label="密码" name="password" :rules="[{ required: true, message: '请输入密码' }]">
            <a-input-password v-model:value="form.password" size="large" placeholder="请输入密码" autocomplete="current-password">
              <template #prefix><LockOutlined /></template>
            </a-input-password>
          </a-form-item>
          <a-button type="primary" html-type="submit" size="large" block :loading="loading">登 录</a-button>
        </a-form>
        <div class="demo-accounts">
          <div class="text-muted" style="margin-bottom: 8px">演示账号（点击填入）</div>
          <div class="demo-tags">
            <a-tag color="red" class="clickable" @click="fill('admin', 'admin123')">管理员 admin</a-tag>
            <a-tag color="purple" class="clickable" @click="fill('supervisor', 'supervisor123')">主管 supervisor</a-tag>
            <a-tag color="blue" class="clickable" @click="fill('engineer', 'engineer123')">工程师 engineer</a-tag>
            <a-tag color="default" class="clickable" @click="fill('employee', 'employee123')">员工 employee</a-tag>
          </div>
        </div>
        <a-divider style="margin: 16px 0">还没有账号？</a-divider>
        <a-form layout="inline" :model="regForm" style="justify-content: center; row-gap: 8px" @finish="onRegister">
          <a-form-item>
            <a-input v-model:value="regForm.username" placeholder="用户名(3~50位)" style="width: 140px" autocomplete="username" />
          </a-form-item>
          <a-form-item>
            <a-input-password v-model:value="regForm.password" placeholder="密码(6~50位)" style="width: 150px" autocomplete="new-password" />
          </a-form-item>
          <a-form-item>
            <a-input-password v-model:value="regForm.confirmPassword" placeholder="确认密码" style="width: 140px" autocomplete="new-password" />
          </a-form-item>
          <a-form-item>
            <a-button html-type="submit" :loading="regLoading">注册为普通员工</a-button>
          </a-form-item>
        </a-form>
      </a-card>
    </div>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import {
  UserOutlined,
  LockOutlined,
  ThunderboltOutlined,
  RobotOutlined,
  SafetyCertificateOutlined,
} from '@ant-design/icons-vue'
import { useUserStore } from '@/stores/user'
import { authApi } from '@/api'

const router = useRouter()
const route = useRoute()
const userStore = useUserStore()

const loading = ref(false)
const regLoading = ref(false)
const form = reactive({ username: '', password: '' })
const regForm = reactive({ username: '', password: '', confirmPassword: '' })

function fill(username: string, password: string) {
  form.username = username
  form.password = password
}

async function onLogin() {
  loading.value = true
  try {
    await userStore.login(form.username.trim(), form.password)
    message.success('登录成功')
    const redirect = (route.query.redirect as string) || '/dashboard'
    router.push(redirect)
  } finally {
    loading.value = false
  }
}

async function onRegister() {
  const username = regForm.username.trim()
  // 前端先按后端规则校验，避免填完提交才被后端打回
  if (!username || !regForm.password) {
    message.warning('请填写用户名和密码')
    return
  }
  if (!/^[a-zA-Z0-9_]{3,50}$/.test(username)) {
    message.warning('用户名需为 3~50 位字母、数字或下划线')
    return
  }
  if (regForm.password.length < 6 || regForm.password.length > 50) {
    message.warning('密码长度需在 6~50 之间')
    return
  }
  if (regForm.password !== regForm.confirmPassword) {
    message.warning('两次输入的密码不一致')
    return
  }
  regLoading.value = true
  try {
    await authApi.register({ username, password: regForm.password })
    message.success('注册成功，已自动填入账号，请登录')
    form.username = username
    form.password = regForm.password
    regForm.username = ''
    regForm.password = ''
    regForm.confirmPassword = ''
  } finally {
    regLoading.value = false
  }
}
</script>

<style scoped>
.brand-points {
  margin-top: 32px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.brand-point {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 14px;
  opacity: 0.95;
}

.demo-accounts {
  margin-top: 20px;
}

.demo-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

@media (max-width: 900px) {
  .login-brand {
    display: none;
  }
}
</style>
