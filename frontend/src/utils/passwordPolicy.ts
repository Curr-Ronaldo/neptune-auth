/**
 * 密码强度前端校验（与后端 PasswordPolicy 对齐）。
 * 管理员 / 代理账号：≥12 位，含大写、小写、数字、符号，不含弱口令与用户名。
 * 客户端玩家账号沿用 ≥6 位。
 */

export const ADMIN_PASSWORD_MIN = 12
export const CUSTOMER_PASSWORD_MIN = 6

const WEAK = [
  'password', 'passw0rd', '123456', '12345678', '123456789', '1234567890',
  'qwerty', 'qwertyuiop', 'abc123', '111111', 'admin', 'admin123', 'root',
  'letmein', 'iloveyou', 'welcome', 'monkey', 'dragon', 'sunshine',
  'neptune', 'rankpubg', 'qazwsx', '1qaz2wsx', 'zxcvbnm', 'asdfghjkl',
]

function hasSequence(s: string): boolean {
  let asc = 1
  let desc = 1
  for (let i = 1; i < s.length; i++) {
    const d = s.charCodeAt(i) - s.charCodeAt(i - 1)
    asc = d === 1 ? asc + 1 : 1
    desc = d === -1 ? desc + 1 : 1
    if (asc >= 4 || desc >= 4) return true
  }
  return false
}

function hasRepeated(s: string): boolean {
  let streak = 1
  for (let i = 1; i < s.length; i++) {
    streak = s[i] === s[i - 1] ? streak + 1 : 1
    if (streak >= 4) return true
  }
  return false
}

/** 返回错误文案；通过返回 null */
export function validateAdminPassword(password: string, username?: string): string | null {
  if (!password) return '密码不能为空'
  if (password.length < ADMIN_PASSWORD_MIN) return `密码至少 ${ADMIN_PASSWORD_MIN} 位`
  if (password.length > 128) return '密码最长 128 位'

  let upper = false
  let lower = false
  let digit = false
  let symbol = false
  for (const c of password) {
    if (c >= 'A' && c <= 'Z') upper = true
    else if (c >= 'a' && c <= 'z') lower = true
    else if (c >= '0' && c <= '9') digit = true
    else if (c > ' ' && c.charCodeAt(0) !== 127) symbol = true
  }
  const missing: string[] = []
  if (!upper) missing.push('大写字母')
  if (!lower) missing.push('小写字母')
  if (!digit) missing.push('数字')
  if (!symbol) missing.push('符号')
  if (missing.length) return `密码还需包含 ${missing.join('、')}`

  if (hasSequence(password) || hasRepeated(password)) return '密码不能是连续或重复的字符'
  const lowered = password.toLowerCase()
  if (WEAK.some((w) => lowered.includes(w))) return '密码过于常见，请换一个'
  if (username && username.trim().length >= 3 && lowered.includes(username.trim().toLowerCase())) {
    return '密码不能包含用户名'
  }
  return null
}

export function validateCustomerPassword(password: string): string | null {
  if (!password || password.length < CUSTOMER_PASSWORD_MIN) {
    return `密码至少 ${CUSTOMER_PASSWORD_MIN} 位`
  }
  return null
}
