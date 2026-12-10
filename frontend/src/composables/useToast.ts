import { ref } from 'vue'

export type ToastType = 'info' | 'success' | 'danger'

export interface ToastItem {
  id: number
  message: string
  type: ToastType
}

/** 全局 toast 队列（单例） */
export const toasts = ref<ToastItem[]>([])

let seq = 0

export function toast(message: string, type: ToastType = 'info', duration = 2600) {
  const id = ++seq
  toasts.value.push({ id, message, type })
  setTimeout(() => {
    toasts.value = toasts.value.filter((t) => t.id !== id)
  }, duration)
}

export function toastError(message: string) {
  toast(message, 'danger', 3600)
}

export function toastSuccess(message: string) {
  toast(message, 'success', 2400)
}
