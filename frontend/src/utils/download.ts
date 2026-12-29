/** 生成导出文件名用的本地时间戳：YYYYMMDD_HHmmss */
export function formatExportStamp(value?: string | number | Date | null): string {
  let date: Date
  if (typeof value === 'string') {
    const matched = value.match(/(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2}))?/)
    if (matched) {
      return `${matched[1]}${matched[2]}${matched[3]}_${matched[4]}${matched[5]}${matched[6] || '00'}`
    }
    date = new Date(value)
  } else if (value instanceof Date) {
    date = value
  } else if (typeof value === 'number') {
    date = new Date(value)
  } else {
    date = new Date()
  }
  if (Number.isNaN(date.getTime())) date = new Date()
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${date.getFullYear()}${pad(date.getMonth() + 1)}${pad(date.getDate())}_${pad(date.getHours())}${pad(date.getMinutes())}${pad(date.getSeconds())}`
}

export function safeFileNamePart(value: string | null | undefined, fallback: string): string {
  const cleaned = String(value || '')
    .trim()
    .replace(/[\\/:*?"<>|\r\n]+/g, '_')
    .replace(/[. ]+$/g, '')
    .slice(0, 80)
  return cleaned || fallback
}

/** 卡密导出文件名：按卡密类型和生成时间命名 */
export function cardCodesFileName(
  typeName: string | null | undefined,
  generatedAt?: string | number | Date | null,
): string {
  return `卡密_${safeFileNamePart(typeName, '卡密类型')}_${formatExportStamp(generatedAt)}.txt`
}

export function downloadTextFile(filename: string, content: string): void {
  const blob = new Blob([content], { type: 'text/plain;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  link.style.display = 'none'
  document.body.appendChild(link)
  link.click()
  link.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}
