/**
 * API 封装：统一处理令牌、错误提示、401 跳转。
 */
const BASE = ''

export class ApiError extends Error {
  status: number
  constructor(message: string, status: number) {
    super(message)
    this.status = status
  }
}

let onUnauthorized: (() => void) | null = null
let onPasswordChangeRequired: (() => void) | null = null

export function setUnauthorizedHandler(fn: () => void) {
  onUnauthorized = fn
}

export function setPasswordChangeRequiredHandler(fn: (() => void) | null) {
  onPasswordChangeRequired = fn
}

export function getToken(): string {
  return localStorage.getItem('neptune_token') || ''
}

export function setToken(token: string) {
  localStorage.setItem('neptune_token', token)
}

export function clearToken() {
  localStorage.removeItem('neptune_token')
  localStorage.removeItem('neptune_agent')
}

async function request<T>(method: string, path: string, body?: unknown): Promise<T> {
  const headers: Record<string, string> = {
    'Content-Type': 'application/json; charset=utf-8',
  }
  const token = getToken()
  if (token) {
    headers['Authorization'] = `Bearer ${token}`
  }

  const res = await fetch(BASE + path, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  })

  const text = await res.text()
  let data: any = null
  if (text) {
    try {
      data = JSON.parse(text)
    } catch {
      data = { error: text.slice(0, 200) }
    }
  }

  if (!res.ok) {
    const message = (data && data.error) || `请求失败（${res.status}）`
    const isLoginRequest = path === '/api/v1/agent/login' || path === '/api/v1/agent/login/2fa'
    if (res.status === 401 && onUnauthorized && !isLoginRequest) {
      onUnauthorized()
    }
    if (data?.code === 'must_change_password') {
      onPasswordChangeRequired?.()
    }
    throw new ApiError(message, res.status)
  }
  return data as T
}

export const api = {
  get: <T>(path: string) => request<T>('GET', path),
  post: <T>(path: string, body?: unknown) => request<T>('POST', path, body),
  put: <T>(path: string, body?: unknown) => request<T>('PUT', path, body),
  del: <T>(path: string) => request<T>('DELETE', path),
}

// ── 业务接口类型 ────────────────────────────────────────────────────────

export interface AgentInfo {
  id: number
  username: string
  balance: number
  discount: number
  unit_price: number
  agent_unit_price: number
  enabled: number
  max_batch: number
  can_create_type: number
  must_change_password: boolean
  last_login_time?: string
  created_at: string
  /** 页面+操作级权限 key，如 cards:view；未配置时为全部 key */
  perms?: string[]
  /** true = 该代理未配置权限（默认全部允许） */
  perms_default?: boolean
  /** 上级代理 ID，null = 总代理 */
  parent_id?: number | null
  /** true = 总代理（无上级，可充值） */
  is_root?: boolean
}

export interface CardType {
  id: number
  agent_id: number
  name: string
  prefix: string
  duration_days: number
  duration_hours?: number
  total_hours?: number
  points_per_day: number
  points_cost: number
  unit_price: number
  original_price: number
  price: number
  original_total: number
  enabled: number
  /** 一机一次：1 开启后同一台机器只能激活一次该类型卡密 */
  once_per_machine?: number
  /** 当前未使用卡密数量（后端按卡种统计） */
  stock?: number
  sort_order: number
  remark?: string
  created_at: string
}

export interface CardItem {
  id: number
  code: string
  card_type_id: number
  type_name: string
  status: 'unused' | 'activated' | 'expired' | 'disabled'
  batch_id: string
  /** 卡片所属代理；代理端 scope=line 时用于识别下级卡片 */
  agent_id?: number | null
  agent_name?: string
  duration_days: number
  duration_hours?: number
  unit_price: number
  points_cost: number
  machine_code: string
  redeemed_count: number
  /** 兑换到这张卡的客户端账号（未兑换为 null） */
  user_id?: number | null
  user_name?: string | null
  /** 剩余天数（后端算好返回） */
  remain_days?: number
  /** 剩余小时（小时卡密使用） */
  remain_hours?: number
  /** 剩余价值 = 剩余天数 × 单价 */
  residual_value?: number
  activated_at?: string
  expire_at?: string
  last_redeem_at?: string
  disabled_reason?: string
  disabled_by?: string
  disabled_by_agent_id?: number | null
  disabled_by_admin_id?: number | null
  login_guard_locked?: boolean
  can_unlock?: boolean
  can_disable?: boolean
  created_at: string
}

export interface BatchItem {
  batch_id: string
  cards: number
  days_each: number
  hours_each?: number
  amount: number
  unit_price: number
  card_type_id: number
  card_type_name: string
  /** 批次备注（生成时填的） */
  remark?: string
  unused: number
  activated: number
  /** 使用中且 3 天内到期 */
  expiring?: number
  expired: number
  disabled: number
  created_at: string
}

export interface LedgerItem {
  id: number
  agent_id?: number
  agent_name?: string
  agent_depth?: number
  agent_is_self?: boolean
  agent_is_top?: boolean
  agent_is_leader?: boolean
  amount: number
  balance_after: number
  biz_type: string
  unit_price: number
  ref: string
  remark?: string
  operator: string
  created_at: string
}

export interface LedgerScopeAgent {
  id: number
  username: string
  parent_id?: number | null
  depth: number
  is_self: boolean
  is_top: boolean
  is_leader: boolean
  children_count: number
  balance: number
  enabled?: number
}

export interface LedgerSummary {
  opening: number
  increase: number
  decrease: number
  net: number
  closing: number
  balance: number
  difference: number
  residual: number
  count: number
  agent_count?: number
  recharge: number
  generate: number
  refund: number
  resume: number
  share: number
  transfer_in: number
  transfer_out: number
  adjust: number
  charged?: number
  spent?: number
  refunded?: number
}

export interface LedgerReconciliationRow extends LedgerSummary {
  agent_id: number
  username: string
  parent_id?: number | null
  depth: number
  is_self: boolean
  is_top: boolean
  is_leader: boolean
  children_count: number
  last_time?: string | null
}

export interface LedgerReconciliation {
  scope: 'line' | 'self'
  period: string | null
  from: string | null
  to: string | null
  label: string
  self: { id: number; username: string }
  summary: LedgerSummary & { agent_count: number }
  items: LedgerReconciliationRow[]
  trend: Array<LedgerSummary & { month: string; label: string; agent_count: number }>
  months: number
}

export interface RedeemOrder {
  id: number
  order_no: string
  card_id: number
  card_code: string
  card_type_name: string
  machine_code: string
  client_ip: string
  result: string
  message?: string
  created_at: string
}

export interface LogItem {
  id: number
  trace_id: string
  category: string
  action: string
  level: string
  message: string
  operator: string
  source_ip: string
  created_at: string
}

export interface PageResult<T> {
  items: T[]
  total: number
  page?: number
  page_size?: number
}

export interface DashboardData {
  balance: number
  total_cards: number
  unused: number
  sellable: number
  activated: number
  expiring: number
  expired: number
  disabled: number
  today_count: number
  today_amount: number
  today_refund: number
  today_redeems: number
  total_charged: number
  total_redeems: number
  week_amount: number
  discount: number
  unit_price: number
  quota_price: number
  agent_quota_price: number
  agent_unit_price: number
  spend_trend: { label: string; amount: number }[]
  redeems_trend: { label: string; count: number }[]
  generate_trend: { label: string; count: number }[]
  type_distribution: { type_id: number; type_name: string; count: number }[]
}
