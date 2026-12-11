import { toastError, toastSuccess } from '../composables/useToast'

/**
 * 剪贴板工具。
 *
 * 为什么这么复杂：navigator.clipboard 在非安全上下文、页面失焦、浏览器策略下会直接 reject；
 * execCommand('copy') 也可能返回 false（部分浏览器/扩展）。任何一条路失败都不能假装成功，
 * 所以最后一级是弹出可手动复制的浮层，保证「一定有办法复制」。
 */

async function tryClipboardApi(text: string): Promise<boolean> {
  try {
    if (!navigator.clipboard || !window.isSecureContext) return false
    await navigator.clipboard.writeText(text)
    return true
  } catch {
    return false
  }
}

function tryExecCommand(text: string): boolean {
  try {
    const ta = document.createElement('textarea')
    ta.value = text
    ta.setAttribute('readonly', '')
    ta.style.position = 'fixed'
    ta.style.top = '0'
    ta.style.left = '-9999px'
    ta.style.opacity = '0'
    document.body.appendChild(ta)
    ta.focus()
    ta.select()
    ta.setSelectionRange(0, text.length)
    const ok = document.execCommand('copy')
    document.body.removeChild(ta)
    return ok
  } catch {
    return false
  }
}

/** 兜底：弹出可手动复制的浮层（已自动全选，Ctrl+C 即可） */
function showManualCopyBox(text: string, hint = '浏览器阻止了自动复制，内容已选中，按 Ctrl+C 复制'): void {
  const mask = document.createElement('div')
  mask.style.cssText =
    'position:fixed;inset:0;z-index:9999;background:rgba(24,24,27,.32);display:grid;place-items:center;'
  const box = document.createElement('div')
  box.style.cssText =
    'width:min(560px,92vw);background:#fff;border-radius:12px;padding:16px 18px;box-shadow:0 20px 48px rgba(24,24,27,.24);font:13px/1.6 system-ui,-apple-system,"Segoe UI",sans-serif;color:#18181b;'
  const title = document.createElement('div')
  title.textContent = hint
  title.style.cssText = 'font-size:12.5px;color:#6b7280;margin-bottom:10px;'
  const ta = document.createElement('textarea')
  ta.value = text
  ta.style.cssText =
    'width:100%;height:72px;resize:vertical;border:1px solid #e4e4e7;border-radius:8px;padding:8px 10px;font:12px ui-monospace,Consolas,monospace;color:#18181b;'
  const foot = document.createElement('div')
  foot.style.cssText = 'display:flex;justify-content:flex-end;gap:8px;margin-top:12px;'
  const close = document.createElement('button')
  close.textContent = '关闭'
  close.style.cssText =
    'height:28px;padding:0 12px;border:1px solid #e4e4e7;border-radius:8px;background:#fff;color:#3f3f46;cursor:pointer;font-size:12px;'
  close.onclick = () => mask.remove()
  mask.onclick = (e) => {
    if (e.target === mask) mask.remove()
  }
  foot.appendChild(close)
  box.appendChild(title)
  box.appendChild(ta)
  box.appendChild(foot)
  mask.appendChild(box)
  document.body.appendChild(mask)
  // 自动全选，用户直接 Ctrl+C
  ta.focus()
  ta.select()
}

/** 复制文本：API → execCommand → 手动浮层；返回是否"自动复制成功" */
export async function copyText(text: string): Promise<boolean> {
  if (!text) return false
  if (await tryClipboardApi(text)) return true
  if (tryExecCommand(text)) return true
  showManualCopyBox(text)
  return false
}

/** 复制并提示（成功绿色 toast，失败也给明确指引） */
export async function copyWithToast(
  text: string,
  okMessage = '已复制',
  failMessage = '已弹出复制框，请按 Ctrl+C',
): Promise<boolean> {
  if (!text) {
    toastError('没有可复制的内容')
    return false
  }
  const ok = await copyText(text)
  if (ok) toastSuccess(okMessage)
  else toastError(failMessage)
  return ok
}
