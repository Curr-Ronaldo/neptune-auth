import { ref } from 'vue'

/**
 * 站内确认/提示对话框（替代原生 confirm / alert）。
 *
 * 为什么不用原生：Chrome 弹过一次后会显示「阻止此页面创建更多对话框」，
 * 之后 confirm 静默返回 false、alert 直接不弹，用户看到的就是"点了没反应"。
 */

export interface DialogState {
  open: boolean
  kind: 'confirm' | 'alert'
  title: string
  message: string
  okText: string
  cancelText: string
  danger: boolean
}

export const dialogState = ref<DialogState>({
  open: false,
  kind: 'alert',
  title: '',
  message: '',
  okText: '确定',
  cancelText: '取消',
  danger: false,
})

let resolver: ((ok: boolean) => void) | null = null

function open(state: Omit<DialogState, 'open'>): Promise<boolean> {
  // 上一个还没关就当成取消，避免 Promise 悬挂
  if (resolver) {
    resolver(false)
    resolver = null
  }
  dialogState.value = { ...state, open: true }
  return new Promise<boolean>((resolve) => {
    resolver = resolve
  })
}

export function settle(ok: boolean) {
  dialogState.value = { ...dialogState.value, open: false }
  const r = resolver
  resolver = null
  r?.(ok)
}

export interface ConfirmOptions {
  title?: string
  okText?: string
  cancelText?: string
  danger?: boolean
}

/** 二次确认，返回 true = 用户点了确定 */
export function confirmDialog(message: string, opts: ConfirmOptions = {}): Promise<boolean> {
  return open({
    kind: 'confirm',
    title: opts.title ?? '请确认',
    message,
    okText: opts.okText ?? '确定',
    cancelText: opts.cancelText ?? '取消',
    danger: opts.danger ?? false,
  })
}

/** 单纯提示（只有一个"知道了"） */
export function alertDialog(message: string, opts: ConfirmOptions = {}): Promise<boolean> {
  return open({
    kind: 'alert',
    title: opts.title ?? '提示',
    message,
    okText: opts.okText ?? '知道了',
    cancelText: '',
    danger: opts.danger ?? false,
  })
}
