import { createRouter, createWebHashHistory } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { getToken } from '@/api'

const routes = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/Login.vue'),
    meta: { public: true, title: '登录' },
  },
  {
    path: '/',
    component: () => import('@/layouts/BasicLayout.vue'),
    redirect: '/dashboard',
    children: [
      {
        path: 'dashboard',
        name: 'Dashboard',
        component: () => import('@/views/Dashboard.vue'),
        meta: { title: '工作台', icon: 'DashboardOutlined' },
      },
      {
        path: 'tickets',
        name: 'Tickets',
        component: () => import('@/views/TicketList.vue'),
        meta: { title: '工单中心', icon: 'ProfileOutlined', perms: ['ticket:view:self'] },
      },
      {
        path: 'pool',
        name: 'Pool',
        component: () => import('@/views/TicketList.vue'),
        meta: { title: '抢单池', icon: 'ThunderboltOutlined', perms: ['ticket:grab'], pool: true },
      },
      {
        path: 'tickets/:id',
        name: 'TicketDetail',
        component: () => import('@/views/TicketDetail.vue'),
        meta: { title: '工单详情', hidden: true, activeMenu: '/tickets' },
      },
      {
        path: 'problems',
        name: 'Problems',
        component: () => import('@/views/ProblemList.vue'),
        meta: { title: '问题管理', icon: 'BugOutlined', perms: ['problem:view'] },
      },
      {
        path: 'problems/:id',
        name: 'ProblemDetail',
        component: () => import('@/views/ProblemDetail.vue'),
        meta: { title: '问题详情', hidden: true, activeMenu: '/problems' },
      },
      {
        path: 'changes',
        name: 'Changes',
        component: () => import('@/views/ChangeList.vue'),
        meta: { title: '变更管理', icon: 'SwapOutlined', perms: ['change:view'] },
      },
      {
        path: 'changes/:id',
        name: 'ChangeDetail',
        component: () => import('@/views/ChangeDetail.vue'),
        meta: { title: '变更详情', hidden: true, activeMenu: '/changes' },
      },
      {
        path: 'approvals',
        name: 'Approvals',
        component: () => import('@/views/ApprovalCenter.vue'),
        meta: { title: '审批中心', icon: 'AuditOutlined', perms: ['approval:view'] },
      },
      {
        path: 'cmdb',
        name: 'Cmdb',
        component: () => import('@/views/Cmdb.vue'),
        meta: { title: '配置项 CMDB', icon: 'DatabaseOutlined', perms: ['cmdb:view'] },
      },
      {
        path: 'cmdb/:id',
        name: 'CmdbDetail',
        component: () => import('@/views/CmdbDetail.vue'),
        meta: { title: '配置项详情', hidden: true, activeMenu: '/cmdb' },
      },
      {
        path: 'catalog',
        name: 'Catalog',
        component: () => import('@/views/Catalog.vue'),
        meta: { title: '服务目录', icon: 'AppstoreOutlined', perms: ['catalog:view'] },
      },
      {
        path: 'automations',
        name: 'Automations',
        component: () => import('@/views/Automation.vue'),
        meta: { title: '自动化规则', icon: 'ThunderboltFilled', perms: ['automation:view'] },
      },
      {
        path: 'oncall',
        name: 'Oncall',
        component: () => import('@/views/Oncall.vue'),
        meta: { title: '值班与技能', icon: 'ScheduleOutlined', perms: ['oncall:view'] },
      },
      {
        path: 'ai',
        name: 'AiAssistant',
        component: () => import('@/views/AiAssistant.vue'),
        meta: { title: 'AI 助手', icon: 'RobotOutlined', perms: ['chat:use'] },
      },
      {
        path: 'kb',
        name: 'KnowledgeBase',
        component: () => import('@/views/KnowledgeBase.vue'),
        meta: { title: '知识库', icon: 'BookOutlined', perms: ['kb:view'] },
      },
      {
        path: 'stats',
        name: 'Stats',
        component: () => import('@/views/Stats.vue'),
        meta: { title: '统计报表', icon: 'BarChartOutlined', perms: ['stats:view'] },
      },
      {
        path: 'admin',
        name: 'Admin',
        component: () => import('@/views/Admin.vue'),
        meta: {
          title: '管理后台',
          icon: 'SettingOutlined',
          perms: ['user:manage', 'role:manage', 'sla:manage', 'audit:view'],
        },
      },
      {
        path: 'profile',
        name: 'Profile',
        component: () => import('@/views/Profile.vue'),
        meta: { title: '个人中心', icon: 'UserOutlined', hidden: true },
      },
    ],
  },
  { path: '/:pathMatch(.*)*', redirect: '/dashboard' },
]

const router = createRouter({
  history: createWebHashHistory(),
  routes,
})

router.beforeEach(async (to) => {
  const store = useUserStore()
  if (to.meta.public) {
    if (getToken() && to.path === '/login') return '/dashboard'
    return true
  }
  if (!getToken()) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  if (!store.user) {
    try {
      await store.fetchMe()
    } catch (e) {
      store.logout()
      return { path: '/login' }
    }
  }
  const required = (to.meta.perms as string[]) || []
  if (required.length && !store.hasAnyPerm(required)) {
    return '/dashboard'
  }
  return true
})

export default router
