import http from './http'

// ---------- 认证 ----------
export const authApi = {
  login: (data: { username: string; password: string }) => http.post('/auth/login', data),
  register: (data: { username: string; password: string }) => http.post('/auth/register', data),
  me: () => http.get('/auth/me'),
  changePassword: (data: { oldPassword: string; newPassword: string }) => http.post('/auth/password', data),
}

// ---------- 工单 ----------
export const ticketApi = {
  page: (params: any) => http.get('/tickets', { params }),
  pool: (params: any) => http.get('/tickets/pool', { params }),
  create: (data: any) => http.post('/tickets', data),
  detail: (id: number | string) => http.get(`/tickets/${id}`),
  update: (id: number | string, data: any) => http.put(`/tickets/${id}`, data),
  assign: (id: number | string, data: any) => http.post(`/tickets/${id}/assign`, data),
  batchAssign: (data: { ids: number[]; handlerId?: number; groupId?: number; remark?: string }) =>
    http.post('/tickets/batch-assign', data),
  transfer: (id: number | string, data: any) => http.post(`/tickets/${id}/transfer`, data),
  resolve: (id: number | string, remark?: string) => http.post(`/tickets/${id}/resolve`, { remark }),
  accept: (id: number | string, remark?: string) => http.post(`/tickets/${id}/accept`, { remark }),
  reject: (id: number | string, remark?: string) => http.post(`/tickets/${id}/reject`, { remark }),
  close: (id: number | string, remark?: string) => http.post(`/tickets/${id}/close`, { remark }),
  reopen: (id: number | string, remark?: string) => http.post(`/tickets/${id}/reopen`, { remark }),
  rate: (id: number | string, data: any) => http.post(`/tickets/${id}/rate`, data),
  classify: (id: number | string) => http.post(`/tickets/${id}/classify`),
  grab: (id: number | string) => http.post(`/tickets/${id}/grab`),
  comments: (id: number | string) => http.get(`/tickets/${id}/comments`),
  addComment: (id: number | string, data: { content: string; internal: boolean }) =>
    http.post(`/tickets/${id}/comments`, data),
  uploadAttachment: (id: number | string, file: File) => {
    const fd = new FormData()
    fd.append('file', file)
    return http.post(`/tickets/${id}/attachments`, fd)
  },
  downloadAttachment: (attachmentId: number | string) =>
    http.get(`/attachments/${attachmentId}`, { responseType: 'blob' }),
  aiSuggestion: (id: number | string) => http.post(`/tickets/${id}/ai/suggestion`),
  aiSimilar: (id: number | string) => http.post(`/tickets/${id}/ai/similar`),
  aiSummary: (id: number | string) => http.post(`/tickets/${id}/ai/summary`),
  aiReplyDraft: (id: number | string) => http.post(`/tickets/${id}/ai/reply-draft`),
  // v3.1：智能派单、关联/子任务/合并、沉淀知识
  autoAssign: (id: number | string) => http.post(`/tickets/${id}/auto-assign`),
  relations: (id: number | string) => http.get(`/tickets/${id}/relations`),
  addRelation: (id: number | string, data: any) => http.post(`/tickets/${id}/relations`, data),
  removeRelation: (relationId: number | string) => http.delete(`/tickets/relations/${relationId}`),
  createChild: (id: number | string, data: any) => http.post(`/tickets/${id}/children`, data),
  merge: (id: number | string, data: any) => http.post(`/tickets/${id}/merge`, data),
  toKb: (id: number | string) => http.post(`/tickets/${id}/to-kb`),
}

// ---------- AI 会话 ----------
export const chatApi = {
  sessions: (keyword?: string) => http.get('/chat/sessions', { params: { keyword } }),
  createSession: (title?: string) => http.post('/chat/sessions', { title }),
  renameSession: (id: number, title: string) => http.patch(`/chat/sessions/${id}`, { title }),
  deleteSession: (id: number) => http.delete(`/chat/sessions/${id}`),
  messages: (id: number) => http.get(`/chat/sessions/${id}/messages`),
  feedback: (messageId: number, feedback: number) => http.post(`/chat/messages/${messageId}/feedback`, { feedback }),
}

// ---------- 知识库 ----------
export const kbApi = {
  list: () => http.get('/kb/documents'),
  upload: (file: File, category: string) => {
    const fd = new FormData()
    fd.append('file', file)
    fd.append('category', category)
    return http.post('/kb/documents', fd)
  },
  setStatus: (id: number, status: number) => http.put(`/kb/documents/${id}/status`, { status }),
  reindex: (id: number) => http.post(`/kb/documents/${id}/reindex`),
  remove: (id: number) => http.delete(`/kb/documents/${id}`),
  search: (question: string, topK = 5) => http.post('/kb/search', { question, topK }),
  // v3.1：知识审核
  drafts: () => http.get('/kb/drafts'),
  approve: (id: number) => http.post(`/kb/documents/${id}/approve`),
  reject: (id: number, remark?: string) => http.post(`/kb/documents/${id}/reject`, { remark }),
  // v3.3：知识缺口（AI 未命中问题）与处理
  gaps: (limit = 50) => http.get('/kb/gaps', { params: { limit } }),
  resolveGap: (id: number) => http.post(`/kb/gaps/${id}/resolved`),
}

// ---------- 统计 ----------
export const statsApi = {
  overview: () => http.get('/stats/overview'),
  trend: (days = 7) => http.get('/stats/trend', { params: { days } }),
  categoryDist: () => http.get('/stats/category-dist'),
  priorityDist: () => http.get('/stats/priority-dist'),
  workload: () => http.get('/stats/workload'),
  // v3.1：满意度分析与 CSV 导出
  csat: (params: any) => http.get('/stats/csat', { params }),
  exportTickets: (params: any) => http.get('/stats/export/tickets', { params, responseType: 'blob' }),
}

// ---------- 通知 ----------
export const notificationApi = {
  page: (params: any) => http.get('/notifications', { params }),
  unreadCount: () => http.get('/notifications/unread-count'),
  read: (ids: number[]) => http.post('/notifications/read', { ids }),
  readAll: () => http.post('/notifications/read-all'),
}

// ---------- 用户下拉 ----------
export const userApi = {
  options: (params?: any) => http.get('/users/options', { params }),
  list: (params?: any) => http.get('/users', { params }),
}

// ---------- 处理组 ----------
export const deptApi = {
  list: () => http.get('/departments'),
  create: (data: any) => http.post('/admin/departments', data),
  update: (id: number, data: any) => http.put(`/admin/departments/${id}`, data),
  disable: (id: number) => http.delete(`/admin/departments/${id}`),
}

// ---------- 管理后台 ----------
export const adminApi = {
  users: (params: any) => http.get('/admin/users', { params }),
  createUser: (data: any) => http.post('/admin/users', data),
  updateUser: (id: number, data: any) => http.put(`/admin/users/${id}`, data),
  disableUser: (id: number) => http.delete(`/admin/users/${id}`),
  roles: () => http.get('/admin/roles'),
  permissions: () => http.get('/admin/permissions'),
  updateRolePerms: (code: string, perms: string[]) => http.put(`/admin/roles/${code}/permissions`, { perms }),
  slaPolicies: () => http.get('/admin/sla-policies'),
  createSla: (data: any) => http.post('/admin/sla-policies', data),
  updateSla: (id: number, data: any) => http.put(`/admin/sla-policies/${id}`, data),
  auditLogs: (params: any) => http.get('/admin/audit-logs', { params }),
  aiLogs: (params: any) => http.get('/admin/ai/logs', { params }),
  reindexTickets: () => http.post('/admin/ai/reindex-tickets'),
}

// ---------- 问题管理（v3.0） ----------
export const problemApi = {
  page: (params: any) => http.get('/problems', { params }),
  create: (data: any) => http.post('/problems', data),
  detail: (id: number | string) => http.get(`/problems/${id}`),
  update: (id: number | string, data: any) => http.put(`/problems/${id}`, data),
  claim: (id: number | string) => http.post(`/problems/${id}/claim`),
  resolve: (id: number | string, data: any) => http.post(`/problems/${id}/resolve`, data),
  close: (id: number | string, data?: any) => http.post(`/problems/${id}/close`, data || {}),
  reopen: (id: number | string) => http.post(`/problems/${id}/reopen`),
  cancel: (id: number | string, data?: any) => http.post(`/problems/${id}/cancel`, data || {}),
  linkTickets: (id: number | string, ticketIds: number[]) => http.post(`/problems/${id}/tickets`, { ticketIds }),
  unlinkTicket: (id: number | string, ticketId: number) => http.delete(`/problems/${id}/tickets/${ticketId}`),
  toKb: (id: number | string) => http.post(`/problems/${id}/to-kb`),
}

// ---------- 变更管理（v3.0） ----------
export const changeApi = {
  page: (params: any) => http.get('/changes', { params }),
  create: (data: any) => http.post('/changes', data),
  detail: (id: number | string) => http.get(`/changes/${id}`),
  update: (id: number | string, data: any) => http.put(`/changes/${id}`, data),
  submit: (id: number | string, templateId: number) => http.post(`/changes/${id}/submit`, { templateId }),
  start: (id: number | string) => http.post(`/changes/${id}/start`),
  complete: (id: number | string, resultRemark: string) => http.post(`/changes/${id}/complete`, { resultRemark }),
  cancel: (id: number | string, remark?: string) => http.post(`/changes/${id}/cancel`, { remark }),
  replaceCis: (id: number | string, ciIds: number[]) => http.post(`/changes/${id}/cis`, { ciIds }),
  removeCi: (id: number | string, ciId: number) => http.delete(`/changes/${id}/cis/${ciId}`),
  calendar: (params: { start?: string; end?: string }) => http.get('/changes/calendar', { params }),
}

// ---------- 审批中心（v3.0） ----------
export const approvalApi = {
  templates: (bizType?: string) => http.get('/approval/templates', { params: { bizType } }),
  templateDetail: (id: number) => http.get(`/approval/templates/${id}`),
  createTemplate: (data: any) => http.post('/approval/templates', data),
  updateTemplate: (id: number, data: any) => http.put(`/approval/templates/${id}`, data),
  setTemplateStatus: (id: number, enabled: boolean) => http.put(`/approval/templates/${id}/status`, { enabled }),
  todo: (params: any) => http.get('/approvals/todo', { params }),
  mine: (params: any) => http.get('/approvals/mine', { params }),
  detail: (id: number | string) => http.get(`/approvals/${id}`),
  approve: (id: number | string, comment?: string) => http.post(`/approvals/${id}/approve`, { comment }),
  reject: (id: number | string, comment?: string) => http.post(`/approvals/${id}/reject`, { comment }),
  withdraw: (id: number | string) => http.post(`/approvals/${id}/withdraw`),
}

// ---------- CMDB 配置项（v3.0） ----------
export const cmdbApi = {
  page: (params: any) => http.get('/cmdb', { params }),
  stats: () => http.get('/cmdb/stats'),
  create: (data: any) => http.post('/cmdb', data),
  detail: (id: number | string) => http.get(`/cmdb/${id}`),
  update: (id: number | string, data: any) => http.put(`/cmdb/${id}`, data),
  remove: (id: number | string) => http.delete(`/cmdb/${id}`),
  addRelation: (id: number | string, data: any) => http.post(`/cmdb/${id}/relations`, data),
  removeRelation: (relationId: number) => http.delete(`/cmdb/relations/${relationId}`),
  impact: (id: number | string) => http.get(`/cmdb/${id}/impact`),
  byBiz: (bizType: string, bizId: number | string) => http.get('/cmdb/by-biz', { params: { bizType, bizId } }),
  link: (data: any) => http.post('/cmdb/links', data),
  unlink: (params: any) => http.delete('/cmdb/links', { params }),
}

// ---------- 服务目录（v3.0） ----------
export const catalogApi = {
  list: (category?: string) => http.get('/catalog', { params: { category } }),
  detail: (id: number | string) => http.get(`/catalog/${id}`),
  manageList: () => http.get('/catalog/manage/list'),
  create: (data: any) => http.post('/catalog/manage', data),
  update: (id: number | string, data: any) => http.put(`/catalog/manage/${id}`, data),
  setStatus: (id: number | string, enabled: boolean) => http.put(`/catalog/manage/${id}/status`, { enabled }),
  remove: (id: number | string) => http.delete(`/catalog/manage/${id}`),
}

// ---------- 自动化规则（v3.1） ----------
export const automationApi = {
  page: (params: any) => http.get('/automations', { params }),
  create: (data: any) => http.post('/automations', data),
  update: (id: number | string, data: any) => http.put(`/automations/${id}`, data),
  remove: (id: number | string) => http.delete(`/automations/${id}`),
  setStatus: (id: number | string, enabled: boolean) => http.put(`/automations/${id}/status`, { enabled }),
  test: (data: any) => http.post('/automations/test', data),
  logs: (params: any) => http.get('/automations/logs', { params }),
}

// ---------- 值班排班与技能（v3.1） ----------
export const oncallApi = {
  list: (params: any) => http.get('/oncall', { params }),
  today: (deptId?: number) => http.get('/oncall/today', { params: { deptId } }),
  create: (data: any) => http.post('/oncall', data),
  update: (id: number | string, data: any) => http.put(`/oncall/${id}`, data),
  remove: (id: number | string) => http.delete(`/oncall/${id}`),
  skills: (deptId?: number) => http.get('/skills', { params: { deptId } }),
  saveSkills: (userId: number | string, skills: any[]) => http.put(`/skills/${userId}`, { skills }),
}

// ---------- 全局搜索 ----------
export const searchApi = {
  search: (keyword: string) => http.get('/search', { params: { keyword } }),
}

export { getToken, setToken } from './http'
