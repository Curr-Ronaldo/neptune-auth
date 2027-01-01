/**
 * 管理员端 API 封装。
 *
 * 与代理端完全隔离：
 * - 令牌存 localStorage['neptune-admin-token']（代理端是 'neptune-token'）
 * - 走 /api/v1/admin/** 前缀
 * - 401 时清令牌并跳 /admin_panel/login
 */

const ADMIN_TOKEN_KEY = 'neptune-admin-token'
const ADMIN_BASE = '/api/v1/admin'

export function getAdminToken(): string {
  return localStorage.getItem(ADMIN_TOKEN_KEY) || ''
}

export function setAdminToken(token: string) {
  localStorage.setItem(ADMIN_TOKEN_KEY, token)
}

export function clearAdminToken() {
  localStorage.removeItem(ADMIN_TOKEN_KEY)
}

/** 登录页路径 */
const LOGIN_PATH = '/admin_panel/login'

async function request<T>(method: string, path: string, body?: unknown): Promise<T> {
  const headers: Record<string, string> = { 'Content-Type': 'application/json' }
  const token = getAdminToken()
  if (token) {
    headers['Authorization'] = `Bearer ${token}`
  }

  let resp: Response
  try {
    resp = await fetch(ADMIN_BASE + path, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    })
  } catch {
    throw new Error('管理端服务连接失败，请检查后端服务和网络连接')
  }

  const isLoginRequest = path === '/auth/login' || path === '/auth/login/2fa'
  if (resp.status === 401 && !isLoginRequest) {
    clearAdminToken()
    if (!location.pathname.endsWith('/login')) {
      location.href = LOGIN_PATH
    }
    throw new Error('登录已过期，请重新登录')
  }

  const text = await resp.text()
  let data: any = null
  try {
    data = text ? JSON.parse(text) : null
  } catch {
    data = text
  }

  if (!resp.ok) {
    const msg = (data && (data.error || data.message)) || `请求失败（${resp.status}）`
    throw new Error(msg)
  }
  return data as T
}

export const adminApi = {
  get: <T>(path: string) => request<T>('GET', path),
  post: <T>(path: string, body?: unknown) => request<T>('POST', path, body),
  put: <T>(path: string, body?: unknown) => request<T>('PUT', path, body),
  del: <T>(path: string) => request<T>('DELETE', path),
}

// ── 类型 ────────────────────────────────────────────────────────────

export interface AdminInfo {
  id: number
  username: string
  role: 'superadmin' | 'operator' | 'support'
  enabled: number
  last_login_time?: string
  last_login_ip?: string
  create_time?: string
}

export interface AdminLoginResult {
  ok: boolean
  token: string
  expires_in: number
  admin: AdminInfo
}
