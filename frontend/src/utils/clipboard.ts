import { toastError, toastSuccess } from '../composables/useToast'

/**
 * 复制文本到剪贴板。
 *
 * 为什么不能只用 navigator.clipboard：
 *   非安全上下文（http、file ）、页面没有焦点、浏览器剪贴板策略都会让它直接 reject，
 *   而很多人写 `clipboard.writeText(x)` 不 catch —— 表现就是"点了没反应"。
 * 这里先试现代 API，失败退回 textarea + execCommand。
 */
export async function copyText(text: string): Promise<boolean> {
  if (!text) return false
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(text)
      return true
    }
  } catch {
    /* 继续走兜底 */
  }
  try {
    const ta = document.createElement('textarea')
    ta.value = text
    ta.setAttribute('readonly', '')
    ta.style.position = 'fixed'
    ta.style.top = '0'
    ta.style.left = '-9999px'
    document.body.appendChild(ta)
    ta.select()
    ta.setSelectionRange(0, ta.value.length)
    const ok = document.execCommand('copy')
    document.body.removeChild(ta)
    return ok
  } catch {
    return false
  }
}

/** 复制并给出统一提示（成功/失败都会提示） */
export async function copyWithToast(
  text: string,
  okMessage = '已复制',
  failMessage = '复制失败，请手动选中复制',
): Promise<boolean> {
  const ok = await copyText(text)
  if (ok) toastSuccess(okMessage)
  else toastError(failMessage)
  return ok
}
