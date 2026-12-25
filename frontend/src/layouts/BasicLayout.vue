<template>
  <a-layout style="min-height: 100vh">
    <a-layout-sider v-model:collapsed="collapsed" :trigger="null" collapsible :width="216" theme="dark">
      <div class="logo">
        <RobotOutlined style="font-size: 22px; color: #69b1ff" />
        <span v-if="!collapsed" class="logo-text">IT 运维智能工单</span>
      </div>
      <a-menu theme="dark" mode="inline" :selected-keys="[selectedKey]" @click="onMenuClick">
        <a-menu-item v-for="m in menus" :key="m.path">
          <component :is="icons[m.icon]" />
          <span>{{ m.title }}</span>
        </a-menu-item>
      </a-menu>
      <div v-if="!collapsed" class="sider-footer">
        <div class="sider-role">{{ userStore.user?.roleName }}</div>
        <div class="sider-dept">{{ userStore.user?.deptName || '未分组' }}</div>
      </div>
    </a-layout-sider>

    <a-layout>
      <a-layout-header class="header">
        <div class="header-left">
          <a-button type="text" @click="collapsed = !collapsed">
            <MenuUnfoldOutlined v-if="collapsed" />
            <MenuFoldOutlined v-else />
          </a-button>
          <span class="header-title">{{ route.meta.title || '工作台' }}</span>
        </div>
        <div class="header-right">
          <a-input-search
            v-model:value="keyword"
            placeholder="搜索工单 / 知识库文档"
            style="width: 240px"
            allow-clear
            @search="onGlobalSearch"
          />
          <a-popover v-model:open="notifOpen" trigger="click" placement="bottomRight" :overlay-style="{ width: '380px' }">
            <template #content>
              <div class="notif-panel">
                <div class="notif-head">
                  <span style="font-weight: 600">通知中心</span>
                  <a-button type="link" size="small" @click="onReadAll">全部已读</a-button>
                </div>
                <div class="notif-list">
                  <a-empty v-if="!notifStore.list.length" description="暂无通知" :image-style="{ height: '60px' }" />
                  <div
                    v-for="n in notifStore.list"
                    :key="n.id"
                    class="notif-item"
                    :class="{ unread: n.readFlag === 0 }"
                    @click="onNotificationClick(n)"
                  >
                    <div class="notif-title">
                      <a-tag :color="notifColor(n.type)" style="margin-right: 6px">{{ notifType(n.type) }}</a-tag>
                      {{ n.title }}
                    </div>
                    <div class="notif-content">{{ n.content }}</div>
                    <div class="notif-time">{{ formatTime(n.createTime, 'MM-DD HH:mm') }}</div>
                  </div>
                </div>
              </div>
            </template>
            <a-badge :count="notifStore.unread" :offset="[-4, 4]">
              <a-button type="text"><BellOutlined style="font-size: 18px" /></a-button>
            </a-badge>
          </a-popover>

          <a-dropdown>
            <div class="user-chip">
              <a-avatar :size="30" style="background: #1677ff">{{ (userStore.displayName || 'U').slice(0, 1) }}</a-avatar>
              <span class="user-name">{{ userStore.displayName }}</span>
              <a-tag :color="roleMeta(userStore.user?.role || 3).color" style="margin: 0">{{ userStore.user?.roleName }}</a-tag>
            </div>
            <template #overlay>
              <a-menu @click="onUserMenu">
                <a-menu-item key="profile"><UserOutlined /> 个人中心</a-menu-item>
                <a-menu-divider />
                <a-menu-item key="logout"><LogoutOutlined /> 退出登录</a-menu-item>
              </a-menu>
            </template>
          </a-dropdown>
        </div>
      </a-layout-header>

      <a-layout-content>
        <router-view />
      </a-layout-content>
    </a-layout>

    <a-modal v-model:open="searchOpen" title="全局搜索" :footer="null" width="640px">
      <a-spin :spinning="searching">
        <a-input-search
          v-model:value="searchModalKeyword"
          placeholder="输入标题关键词，回车搜索"
          @search="doSearch"
          style="margin-bottom: 12px"
        />
        <div class="section-title">工单（{{ searchResult.tickets.length }}）</div>
        <a-empty v-if="!searchResult.tickets.length" description="无匹配工单" :image-style="{ height: '40px' }" />
        <div v-for="t in searchResult.tickets" :key="t.id" class="search-item" @click="goTicket(t.id)">
          <a-tag :color="statusMeta(t.status).color">{{ statusMeta(t.status).label }}</a-tag>
          <span>#{{ t.id }} {{ t.title }}</span>
        </div>
        <div class="section-title" style="margin-top: 16px">知识库文档（{{ searchResult.documents.length }}）</div>
        <a-empty v-if="!searchResult.documents.length" description="无匹配文档" :image-style="{ height: '40px' }" />
        <div v-for="d in searchResult.documents" :key="d.id" class="search-item" @click="goKb(d)">
          <FileTextOutlined style="color: #1677ff" />
          <span>{{ d.docName }}</span>
          <a-tag style="margin-left: 8px">{{ d.category }}</a-tag>
        </div>
      </a-spin>
    </a-modal>
  </a-layout>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import {
  BellOutlined,
  DashboardOutlined,
  ProfileOutlined,
  ThunderboltOutlined,
  RobotOutlined,
  BookOutlined,
  BarChartOutlined,
  SettingOutlined,
  UserOutlined,
  LogoutOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined,
  FileTextOutlined,
  BugOutlined,
  SwapOutlined,
  AuditOutlined,
  DatabaseOutlined,
  AppstoreOutlined,
  ScheduleOutlined,
  ThunderboltFilled,
} from '@ant-design/icons-vue'
import { useUserStore } from '@/stores/user'
import { useNotificationStore } from '@/stores/notification'
import { useGrabStore } from '@/stores/grab'
import { searchApi } from '@/api'
import { formatTime, roleMeta, statusMeta, NOTIFICATION_TYPES } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const notifStore = useNotificationStore()
const grabStore = useGrabStore()

const icons: Record<string, any> = {
  DashboardOutlined,
  ProfileOutlined,
  ThunderboltOutlined,
  RobotOutlined,
  BookOutlined,
  BarChartOutlined,
  SettingOutlined,
  BugOutlined,
  SwapOutlined,
  AuditOutlined,
  DatabaseOutlined,
  AppstoreOutlined,
  ScheduleOutlined,
  ThunderboltFilled,
}

const collapsed = ref(false)
const keyword = ref('')
const notifOpen = ref(false)
const searchOpen = ref(false)
const searching = ref(false)
const searchModalKeyword = ref('')
const searchResult = reactive<{ tickets: any[]; documents: any[] }>({ tickets: [], documents: [] })

const layoutChildren = computed(() => {
  const root = router.options.routes.find((r) => r.path === '/')
  return (root?.children || []).filter((c: any) => !c.meta?.hidden)
})

const menus = computed(() =>
  layoutChildren.value
    .filter((c: any) => userStore.hasAnyPerm((c.meta?.perms as string[]) || []))
    .map((c: any) => ({
      path: '/' + c.path,
      title: c.meta?.title,
      icon: c.meta?.icon,
    }))
)

const selectedKey = computed(() => {
  const active = route.meta.activeMenu as string | undefined
  return active || route.path
})

function onMenuClick({ key }: { key: string }) {
  if (key !== route.path) router.push(key)
}

function onGlobalSearch(value: string) {
  if (!value || !value.trim()) return
  searchModalKeyword.value = value.trim()
  searchOpen.value = true
  doSearch(value.trim())
}

async function doSearch(value?: string) {
  const kw = (value || searchModalKeyword.value || '').trim()
  if (!kw) return
  searching.value = true
  try {
    const data: any = await searchApi.search(kw)
    searchResult.tickets = data.tickets || []
    searchResult.documents = data.documents || []
  } finally {
    searching.value = false
  }
}

function goTicket(id: number) {
  searchOpen.value = false
  router.push(`/tickets/${id}`)
}

function goKb(doc?: any) {
  searchOpen.value = false
  // 带上文档名，知识库页自动筛选到该文档，而不是只跳到泛列表
  if (doc?.docName) router.push({ path: '/kb', query: { keyword: doc.docName } })
  else router.push('/kb')
}

function notifType(type: string) {
  return NOTIFICATION_TYPES[type] || type
}

function notifColor(type: string) {
  if (type.startsWith('SLA')) return 'red'
  if (type === 'MENTION' || type === 'COMMENT') return 'blue'
  if (type === 'REJECT') return 'orange'
  if (type === 'ACCEPT' || type === 'RATE') return 'green'
  return 'default'
}

async function onNotificationClick(n: any) {
  if (n.readFlag === 0) {
    try {
      await notifStore.markRead([n.id])
      n.readFlag = 1
    } catch (e) {
      // 忽略
    }
  }
  notifOpen.value = false
  // 通知按 refType 跳转到对应业务详情；此前只处理工单，变更/问题/审批通知点了没反应
  const refType = n.refType || ''
  if (refType === 'APPROVAL') {
    router.push('/approvals')
  } else if (refType === 'CHANGE' && n.refId) {
    router.push(`/changes/${n.refId}`)
  } else if (refType === 'PROBLEM' && n.refId) {
    router.push(`/problems/${n.refId}`)
  } else if (n.refId) {
    router.push(`/tickets/${n.refId}`)
  }
}

async function onReadAll() {
  await notifStore.markAllRead()
  message.success('已全部标记为已读')
}

function onUserMenu({ key }: { key: string }) {
  if (key === 'profile') router.push('/profile')
  if (key === 'logout') {
    notifStore.disconnect()
    notifStore.reset()
    grabStore.disconnect()
    grabStore.reset()
    userStore.logout()
    router.push('/login')
  }
}

let timer: any = null

onMounted(() => {
  notifStore.refreshUnread()
  notifStore.fetchList({ page: 1, size: 20 })
  notifStore.connect()
  // 抢单结果推送：有 ticket:grab 权限才需要建连
  if (userStore.hasPerm('ticket:grab')) grabStore.connect()
  timer = setInterval(() => notifStore.refreshUnread(), 60000)
})

onUnmounted(() => {
  if (timer) clearInterval(timer)
  notifStore.disconnect()
  grabStore.disconnect()
})

watch(
  () => route.fullPath,
  () => {
    if (notifOpen.value) notifStore.fetchList({ page: 1, size: 20 })
  }
)
</script>

<style scoped>
.logo {
  height: 56px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  color: #fff;
  font-weight: 600;
  font-size: 15px;
  white-space: nowrap;
  overflow: hidden;
}

.logo-text {
  letter-spacing: 0.5px;
}

.sider-footer {
  position: absolute;
  bottom: 16px;
  left: 0;
  right: 0;
  padding: 0 20px;
  color: rgba(255, 255, 255, 0.45);
  font-size: 12px;
  line-height: 1.8;
}

.sider-role {
  color: rgba(255, 255, 255, 0.75);
}

.header {
  height: 56px;
  line-height: 56px;
  background: #fff;
  padding: 0 20px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  box-shadow: 0 1px 4px rgba(0, 21, 41, 0.06);
  position: sticky;
  top: 0;
  z-index: 10;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 8px;
}

.header-title {
  font-size: 15px;
  font-weight: 600;
}

.header-right {
  display: flex;
  align-items: center;
  gap: 14px;
}

.user-chip {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  padding: 0 4px;
}

.user-name {
  font-size: 13px;
}

.notif-panel {
  margin: -4px;
}

.notif-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 4px 4px 8px;
  border-bottom: 1px solid #f0f0f0;
}

.notif-list {
  max-height: 380px;
  overflow-y: auto;
}

.notif-item {
  padding: 10px 6px;
  border-bottom: 1px solid #f5f5f5;
  cursor: pointer;
  border-radius: 6px;
}

.notif-item:hover {
  background: #fafafa;
}

.notif-item.unread {
  background: #f0f7ff;
}

.notif-title {
  font-size: 13px;
  font-weight: 500;
  margin-bottom: 4px;
}

.notif-content {
  font-size: 12px;
  color: rgba(0, 0, 0, 0.55);
  line-height: 1.6;
}

.notif-time {
  font-size: 11px;
  color: rgba(0, 0, 0, 0.35);
  margin-top: 4px;
}

.search-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 6px;
  border-radius: 6px;
  cursor: pointer;
  font-size: 13px;
}

.search-item:hover {
  background: #f5f7fa;
}
</style>
