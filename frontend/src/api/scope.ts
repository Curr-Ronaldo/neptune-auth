/**
 * 端点作用域（scope）：代理端与作者端共用同一套页面组件，只换三样东西
 *
 * - 接口前缀：/api/v1/agent  vs  /api/v1/admin
 * - 令牌 key：neptune_token   vs  neptune-admin-token
 * - 登录页：/agent_panel/login vs /admin_panel/login
 *
 * 另外 4 个 normalize* 负责把作者端接口的字段名拉平到代理端的形状：
 * 作者端返回 create_time / expire_time / activated_time / total_cost / count，
 * 代理端返回 created_at / expire_at / activated_at / amount / cards。
 * 共享组件只认代理端形状，作者端数据先归一化，页面模板才不用写两套。
 */
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import type { BatchItem, CardItem, CardType, RedeemOrder } from './index'

export type Scope = 'agent' | 'admin'

interface ScopeConfig {
  base: string
  tokenKey: string
  loginPath: string
}

const CONFIG: Record<Scope, ScopeConfig> = {
  agent: {
    base: '/api/v1/agent',
    tokenKey: 'neptune_token',
    loginPath: '/agent_panel/login',
  },
  admin: {
    base: '/api/v1/admin',
    tokenKey: 'neptune-admin-token',
    loginPath: '/admin_panel/login',
  },
}

/** 代理端路径 → 作者端对应路径（共享组件里的 router-link 用） */
const ADMIN_LINK: Record<string, string> = {
  '/dashboard': '/admin_panel/dashboard',
  '/generate': '/admin_panel/cards-generate',
  '/cards': '/admin_panel/cards',
  '/card-types': '/admin_panel/card-types',
  '/batches': '/admin_panel/batches',
  '/redeem-orders': '/admin_panel/redeem-orders',
  '/recharge': '/admin_panel/recharge-codes',
  '/ledger': '/admin_panel/ledger',
  '/logs': '/admin_panel/card-logs',
}

export function getScopeToken(scope: Scope): string {
  return localStorage.getItem(CONFIG[scope].tokenKey) || ''
}

async function request<T>(
  scope: Scope,
  method: string,
  path: string,
  body?: unknown,
): Promise<T> {
  const cfg = CONFIG[scope]
  const headers: Record<string, string> = { 'Content-Type': 'application/json; charset=utf-8' }
  const token = getScopeToken(scope)
  if (token) {
    headers['Authorization'] = `Bearer ${token}`
  }

  const res = await fetch(cfg.base + path, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  })

  const isLoginRequest = path === '/auth/login' || path === '/auth/login/2fa'
  if (res.status === 401 && !isLoginRequest) {
    localStorage.removeItem(cfg.tokenKey)
    if (!location.pathname.endsWith('/login')) {
      location.href = cfg.loginPath
    }
    throw new Error('登录已过期，请重新登录')
  }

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
    const msg = (data && (data.error || data.message)) || `请求失败（${res.status}）`
    throw new Error(msg)
  }
  return data as T
}

export interface ScopeClient {
  get: <T>(path: string) => Promise<T>
  post: <T>(path: string, body?: unknown) => Promise<T>
  put: <T>(path: string, body?: unknown) => Promise<T>
  del: <T>(path: string) => Promise<T>
}

export function createScopeClient(scope: Scope): ScopeClient {
  return {
    get: <T>(path: string) => request<T>(scope, 'GET', path),
    post: <T>(path: string, body?: unknown) => request<T>(scope, 'POST', path, body),
    put: <T>(path: string, body?: unknown) => request<T>(scope, 'PUT', path, body),
    del: <T>(path: string) => request<T>(scope, 'DELETE', path),
  }
}

/**
 * 共享组件入口。
 *
 * 作用域来自路由 meta.scope（作者端路由写 scope: 'admin'，代理端写 'agent'）。
 * 一个组件实例只服务一个作用域，所以 api 在 setup 时创建一次即可。
 */
export function useScope() {
  const route = useRoute()
  const scope = computed<Scope>(() => (route.meta.scope === 'admin' ? 'admin' : 'agent'))
  const isAdmin = computed(() => scope.value === 'admin')
  const api = createScopeClient(scope.value)

  /** 代理端路径 → 当前作用域路径（带查询串也能处理） */
  const link = (path: string): string => {
    const [rawPath, query] = path.split('?')
    const target = isAdmin.value ? ADMIN_LINK[rawPath] || rawPath : `/agent_panel${rawPath}`
    return query ? `${target}?${query}` : target
  }

  return { scope, isAdmin, api, link }
}

// ══ 字段归一化 ══════════════════════════════════════════════════

const DAY_MS = 86_400_000

function remainDaysOf(expire: string | null | undefined): number | undefined {
  if (!expire) return undefined
  const t = new Date(expire).getTime()
  if (Number.isNaN(t)) return undefined
  return Math.max(0, Math.ceil((t - Date.now()) / DAY_MS))
}

export interface SharedCard extends CardItem {
  agent_name?: string
  user_id?: number | null
  user_name?: string | null
}

/** 卡密行：代理端与作者端字段名不同，统一成代理端形状 */
export function normalizeCard(row: any): SharedCard {
  const expire = row.expire_at ?? row.expire_time ?? undefined
  const remainder = row.remain_days ?? remainDaysOf(expire)
  const unitPrice = Number(row.unit_price) || 0
  return {
    id: row.id,
    code: row.code ?? '',
    card_type_id: row.card_type_id,
    type_name: row.type_name ?? '',
    status: row.status ?? 'unused',
    batch_id: row.batch_id ?? '',
    duration_days: Number(row.duration_days) || 0,
    duration_hours: Number(row.duration_hours) || 0,
    unit_price: unitPrice,
    points_cost: Number(row.points_cost) || 0,
    machine_code: row.machine_code ?? '',
    redeemed_count: Number(row.redeemed_count) || 0,
    remain_days: remainder,
    remain_hours: row.remain_hours == null ? undefined : Number(row.remain_hours),
    residual_value: row.residual_value ?? (remainder == null ? undefined : remainder * unitPrice),
    activated_at: row.activated_at ?? row.activated_time ?? undefined,
    expire_at: expire,
    last_redeem_at: row.last_redeem_at ?? row.last_redeem_time ?? undefined,
    disabled_reason: row.disabled_reason ?? undefined,
    disabled_by: row.disabled_by ?? undefined,
    disabled_by_agent_id: row.disabled_by_agent_id ?? null,
    disabled_by_admin_id: row.disabled_by_admin_id ?? null,
    login_guard_locked: row.login_guard_locked === true || row.login_guard_locked === 1,
    can_unlock: row.can_unlock === true,
    can_disable: row.can_disable == null ? undefined : row.can_disable === true,
    agent_id: row.agent_id == null ? undefined : Number(row.agent_id),
    created_at: row.created_at ?? row.create_time ?? '',
    agent_name: row.agent_name,
    user_id: row.user_id ?? null,
    user_name: row.user_name ?? null,
  }
}

export interface SharedCardType extends CardType {
  creator?: string
  /** 平台卡型对代理只读（代理无卡密类型权限时回退显示平台卡型） */
  readonly?: boolean
}

/** 卡种行：作者端多了 creator、少了 points_per_hour，时间字段名也不同 */
export function normalizeCardType(row: any): SharedCardType {
  return {
    id: row.id,
    agent_id: row.agent_id,
    name: row.name ?? '',
    prefix: row.prefix ?? '',
    duration_days: Number(row.duration_days) || 0,
    duration_hours: Number(row.duration_hours) || 0,
    total_hours: row.total_hours == null ? undefined : Number(row.total_hours),
    points_per_day: Number(row.points_per_day) || 0,
    points_cost: Number(row.points_cost) || 0,
    unit_price: Number(row.unit_price) || 0,
    original_price: Number(row.original_price) || 0,
    price: Number(row.price) || 0,
    original_total: Number(row.original_total) || 0,
    enabled: Number(row.enabled) || 0,
    once_per_machine: Number(row.once_per_machine) || 0,
    stock: Number(row.stock) || 0,
    sort_order: Number(row.sort_order) || 0,
    remark: row.remark,
    created_at: row.created_at ?? row.create_time ?? '',
    creator: row.creator,
    readonly: row.readonly === true,
  }
}

export interface SharedBatch extends BatchItem {
  agent_name?: string
  /** 作者端批次接口不返回状态分布，页面据此隐藏那几列 */
  has_breakdown: boolean
}

/** 批次行：代理端是"按批次聚合"，作者端是"批次表一行"，字段完全不同 */
export function normalizeBatch(row: any): SharedBatch {
  const hasBreakdown =
    row.unused !== undefined ||
    row.expired !== undefined ||
    row.activated !== undefined
  return {
    batch_id: row.batch_id ?? '',
    cards: Number(row.cards ?? row.count) || 0,
    days_each: Number(row.days_each ?? row.duration_days) || 0,
    hours_each: Number(row.hours_each) || 0,
    amount: Number(row.amount ?? row.total_cost) || 0,
    unit_price: Number(row.unit_price) || 0,
    card_type_id: row.card_type_id,
    card_type_name: row.card_type_name ?? '',
    remark: row.remark,
    unused: Number(row.unused) || 0,
    activated: Number(row.activated) || 0,
    expiring: Number(row.expiring) || 0,
    expired: Number(row.expired) || 0,
    disabled: Number(row.disabled) || 0,
    created_at: row.created_at ?? row.create_time ?? '',
    agent_name: row.agent_name,
    has_breakdown: hasBreakdown,
  }
}

export interface SharedRedeemOrder extends RedeemOrder {
  agent_name?: string
}

/** 领取记录：作者端用 success 布尔，代理端用 result 字符串 */
export function normalizeRedeemOrder(row: any): SharedRedeemOrder {
  const result =
    row.result ?? (row.success === true || row.success === 1 ? 'ok' : row.success === false ? 'fail' : '')
  return {
    id: row.id,
    order_no: row.order_no ?? '',
    card_id: row.card_id,
    card_code: row.card_code ?? '',
    card_type_name: row.card_type_name ?? '',
    machine_code: row.machine_code ?? '',
    client_ip: row.client_ip ?? '',
    result,
    message: row.message,
    created_at: row.created_at ?? row.create_time ?? '',
    agent_name: row.agent_name,
  }
}
