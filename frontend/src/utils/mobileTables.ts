/**
 * 移动端表格 → 卡片（<=768px）
 * ──────────────────────────────────────────────────────────────
 * 1. 给每个 td 打上 data-label（取自表头），由 styles/mobile-tables.css
 *    渲染成「列名 / 值」的卡片字段，彻底取消横向滚动。
 * 2. 卡片内部是两列栅格：短字段两两并排填满宽度，长字段（时间 / 卡密 /
 *    机器码 / 说明…）、操作列与复选框整行铺满。
 *
 * 只改属性 / 类名，不移动 DOM 节点，Vue 的 patch 不受影响；
 * 重绘后 MutationObserver 会重新打标。
 */

const MQ = '(max-width: 768px)'

let observer: MutationObserver | null = null
let scheduled = false
let installed = false

/** 表头文字 → 列名（复合表头只取主名、去掉括号补充） */
function labelOf(th: Element): string {
  const raw = (th.textContent || '').replace(/\s+/g, ' ').trim()
  if (!raw) return ''
  return raw
    .split(' / ')[0]
    .replace(/[（(][^）)]*[）)]/g, '')
    .trim()
}

/** 表头 → 列标签数组（按 colspan 展开，被合并的列留空） */
function headerLabels(table: HTMLTableElement): string[] {
  const head = table.tHead
  if (!head || !head.rows.length) return []
  const row = head.rows[head.rows.length - 1]
  const labels: string[] = []
  for (const cell of Array.from(row.cells)) {
    const span = Math.max(1, cell.colSpan)
    for (let i = 0; i < span; i++) labels.push(i === 0 ? labelOf(cell) : '')
  }
  return labels
}

/** 操作列：列名为「操作」，或无列名的空列（部分页面操作列表头留空） */
function isActionCell(cell: HTMLElement, label: string, hasCheck: boolean): boolean {
  if (label === '操作') return true
  if (label === '' && !hasCheck) return true
  return false
}

/** 长字段：文字多、或带按钮的（时间 / 卡密 / 机器码 / 说明…）整行铺满 */
function isWideCell(cell: HTMLElement): boolean {
  if (cell.querySelector('button, a, input, select, textarea')) return true
  const text = (cell.textContent || '').replace(/\s+/g, ' ').trim()
  return text.length > 14
}

function markTable(table: HTMLTableElement) {
  if (!table.classList.contains('mt-cards')) table.classList.add('mt-cards')
  const wrap = table.parentElement
  if (wrap && !wrap.classList.contains('mt-wrap')) wrap.classList.add('mt-wrap')
  if (!table.tBodies) return

  const labels = headerLabels(table)
  for (const body of Array.from(table.tBodies)) {
    for (const row of Array.from(body.rows)) {
      const cells = Array.from(row.cells)
      let col = 0
      for (const cell of cells) {
        const span = Math.max(1, cell.colSpan)
        if (span > 1) {
          // 空态 / 骨架 / 展开详情之类的整行单元格：不参与栅格
          if (cell.hasAttribute('data-label')) cell.removeAttribute('data-label')
          if (cell.hasAttribute('data-mt-wide')) cell.removeAttribute('data-mt-wide')
          if (cell.hasAttribute('data-mt-action')) cell.removeAttribute('data-mt-action')
          if (cell.hasAttribute('data-mt-check')) cell.removeAttribute('data-mt-check')
          col += span
          continue
        }
        const want = labels[col] ?? ''
        if (cell.dataset.label !== want) cell.dataset.label = want

        const hasCheck = !!cell.querySelector('input[type="checkbox"]')
        const check = hasCheck && want === ''
        if (check) {
          if (!cell.hasAttribute('data-mt-check')) cell.setAttribute('data-mt-check', '')
        } else if (cell.hasAttribute('data-mt-check')) {
          cell.removeAttribute('data-mt-check')
        }

        const action = isActionCell(cell, want, hasCheck)
        if (action) {
          if (!cell.hasAttribute('data-mt-action')) cell.setAttribute('data-mt-action', '')
        } else if (cell.hasAttribute('data-mt-action')) {
          cell.removeAttribute('data-mt-action')
        }

        // 操作列 / 复选框列永远整行；其余按内容宽窄决定
        const wide = action || check || isWideCell(cell)
        if (wide) {
          if (!cell.hasAttribute('data-mt-wide')) cell.setAttribute('data-mt-wide', '')
        } else if (cell.hasAttribute('data-mt-wide')) {
          cell.removeAttribute('data-mt-wide')
        }
        col += span
      }
    }
  }
}

function clearTable(table: HTMLTableElement) {
  table.classList.remove('mt-cards')
  table.parentElement?.classList.remove('mt-wrap')
  if (!table.tBodies) return
  for (const body of Array.from(table.tBodies)) {
    for (const row of Array.from(body.rows)) {
      for (const cell of Array.from(row.cells)) {
        if (cell.hasAttribute('data-label')) cell.removeAttribute('data-label')
        if (cell.hasAttribute('data-mt-wide')) cell.removeAttribute('data-mt-wide')
        if (cell.hasAttribute('data-mt-action')) cell.removeAttribute('data-mt-action')
        if (cell.hasAttribute('data-mt-check')) cell.removeAttribute('data-mt-check')
      }
    }
  }
}

function flush() {
  scheduled = false
  const mobile = window.matchMedia(MQ).matches
  for (const table of Array.from(document.querySelectorAll<HTMLTableElement>('table'))) {
    if (mobile) markTable(table)
    else if (table.classList.contains('mt-cards')) clearTable(table)
  }
}

function schedule() {
  if (scheduled) return
  scheduled = true
  requestAnimationFrame(flush)
}

export function installMobileTables() {
  if (installed || typeof window === 'undefined') return
  installed = true

  observer = new MutationObserver(schedule)
  observer.observe(document.body, {
    childList: true,
    subtree: true,
    attributes: true,
    attributeFilter: ['class'],
  })
  window.matchMedia(MQ).addEventListener('change', schedule)
  schedule()
}
