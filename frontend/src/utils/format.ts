import dayjs from 'dayjs'

export const STATUS_OPTIONS = [
  { value: 0, label: '待处理', color: 'orange' },
  { value: 1, label: '处理中', color: 'blue' },
  { value: 2, label: '待验收', color: 'purple' },
  { value: 3, label: '已解决', color: 'green' },
  { value: 4, label: '已关闭', color: 'default' },
]

export const PRIORITY_OPTIONS = [
  { value: 0, label: '低', color: 'default' },
  { value: 1, label: '中', color: 'blue' },
  { value: 2, label: '高', color: 'orange' },
  { value: 3, label: '紧急', color: 'red' },
]

export const SLA_OPTIONS = [
  { value: 0, label: '正常', color: 'green' },
  { value: 1, label: '预警', color: 'orange' },
  { value: 2, label: '超时', color: 'red' },
]

export const ROLE_OPTIONS = [
  { value: 0, label: '系统管理员', color: 'red' },
  { value: 1, label: '服务台主管', color: 'purple' },
  { value: 2, label: '工程师', color: 'blue' },
  { value: 3, label: '普通员工', color: 'default' },
]

export const CATEGORY_OPTIONS = ['网络/VPN', '账号权限', '硬件设备', '软件应用', '邮箱/OA', '数据库', '其他']

export const NOTIFICATION_TYPES: Record<string, string> = {
  ASSIGN: '指派',
  GRAB: '抢单',
  COMMENT: '回复',
  RESOLVE: '待验收',
  ACCEPT: '验收',
  REJECT: '驳回',
  CLOSE: '关闭',
  REOPEN: '重开',
  RATE: '评价',
  MENTION: '提及',
  SLA_WARN: 'SLA 预警',
  SLA_BREACH: 'SLA 超时',
}

export function statusMeta(code: number) {
  return STATUS_OPTIONS.find((x) => x.value === code) || { value: code, label: '未知', color: 'default' }
}

export function priorityMeta(code: number) {
  return PRIORITY_OPTIONS.find((x) => x.value === code) || { value: code, label: '未知', color: 'default' }
}

export function slaMeta(code: number) {
  return SLA_OPTIONS.find((x) => x.value === code) || { value: code, label: '正常', color: 'green' }
}

export function roleMeta(code: number) {
  return ROLE_OPTIONS.find((x) => x.value === code) || { value: code, label: '未知', color: 'default' }
}

export function formatTime(value?: string | null, pattern = 'YYYY-MM-DD HH:mm') {
  if (!value) return '-'
  const d = dayjs(value)
  return d.isValid() ? d.format(pattern) : String(value)
}

/** 把分钟数格式化为「x 小时 y 分钟」 */
export function formatMinutes(minutes?: number | null) {
  if (minutes === null || minutes === undefined || Number.isNaN(Number(minutes))) return '-'
  const m = Math.round(Number(minutes))
  if (m < 60) return `${m} 分钟`
  const h = Math.floor(m / 60)
  const rest = m % 60
  return rest === 0 ? `${h} 小时` : `${h} 小时 ${rest} 分`
}

/** SLA 剩余时间文案（基于截止时间） */
export function slaCountdown(dueTime?: string | null) {
  if (!dueTime) return null
  const diff = dayjs(dueTime).diff(dayjs(), 'minute')
  if (diff >= 0) {
    if (diff < 60) return `剩余 ${diff} 分钟`
    if (diff < 1440) return `剩余 ${Math.floor(diff / 60)} 小时 ${diff % 60} 分`
    return `剩余 ${Math.floor(diff / 1440)} 天`
  }
  const over = Math.abs(diff)
  if (over < 60) return `已超时 ${over} 分钟`
  if (over < 1440) return `已超时 ${Math.floor(over / 60)} 小时`
  return `已超时 ${Math.floor(over / 1440)} 天`
}

export function percent(value?: number | null) {
  if (value === null || value === undefined) return '-'
  return `${(Number(value) * 100).toFixed(1)}%`
}
