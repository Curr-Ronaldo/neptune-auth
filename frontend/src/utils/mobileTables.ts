/**
 * 移动端表格卡片化（<=768px）
 * ──────────────────────────────────────────────────────────────
 * 1. 给每张表的 td 打 data-label（取自表头文字），由
 *    styles/mobile-tables.css 渲染成「列名 / 值」的卡片行，取消横向滚动。
 * 2. 字段多的表（>3 个有列名的列）只保留前 2 个字段，其余打上
 *    data-mt-fold 折叠，点卡片任意位置展开/收起 —— 「点一下看详情」。
 *
 * 只改属性 / 类名，不移动 DOM 节点，Vue 的 patch 不受影响；
 * 重绘后 MutationObserver 会重新打标。
 */

const MQ = '(max-width: 768px)'
/** 折叠后保留的字段数（不含复选框 / 操作列） */
const VISIBLE_FIELDS = 2

let observer: MutationObserver | null = null
let clickBound = false
let scheduled = false
let installed = false

/** 表头文字 → 列名（复合表头只取主名） */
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
      let shown = 0
      let foldable = false

      for (const cell of cells) {
        const span = Math.max(1, cell.colSpan)
        if (span > 1) {
          // 空态 / 骨架 / 展开详情之类的整行单元格：不参与标签布局
          if (cell.hasAttribute('data-label')) cell.removeAttribute('data-label')
          if (cell.hasAttribute('data-mt-fold')) cell.removeAttribute('data-mt-fold')
          col += span
          continue
        }
        const want = labels[col] ?? ''
        if (cell.dataset.label !== want) cell.dataset.label = want

        // 无列名（复选框）/ 操作列 永不折叠；其余列为字段，超出 VISIBLE_FIELDS 才折叠
        let fold = false
        if (want === '' || isActionColumn(cell, want)) {
          fold = false
        } else {
          shown++
          fold = shown > VISIBLE_FIELDS
        }
        if (fold) {
          foldable = true
          if (!cell.hasAttribute('data-mt-fold')) cell.setAttribute('data-mt-fold', '')
        } else if (cell.hasAttribute('data-mt-fold')) {
          cell.removeAttribute('data-mt-fold')
        }
        col += span
      }

      if (foldable) {
        if (!row.hasAttribute('data-mt-foldable')) row.setAttribute('data-mt-foldable', '')
      } else {
        if (row.hasAttribute('data-mt-foldable')) row.removeAttribute('data-mt-foldable')
        row.classList.remove('is-expanded')
      }
    }
  }
}

/** 操作列：列名就是「操作」，或单元格里含按钮 / 链接 / 输入控件，永远展开 */
function isActionColumn(cell: HTMLElement, label: string): boolean {
  if (label === '操作') return true
  return !!cell.querySelector('button, a, input, select, textarea, label')
}

function clearTable(table: HTMLTableElement) {
  table.classList.remove('mt-cards')
  table.parentElement?.classList.remove('mt-wrap')
  if (!table.tBodies) return
  for (const body of Array.from(table.tBodies)) {
    for (const row of Array.from(body.rows)) {
      row.classList.remove('is-expanded')
      for (const cell of Array.from(row.cells)) {
        if (cell.hasAttribute('data-label')) cell.removeAttribute('data-label')
        if (cell.hasAttribute('data-mt-fold')) cell.removeAttribute('data-mt-fold')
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

/** 点卡片展开 / 收起被折叠的字段；表内可交互元素与操作列不触发 */
function onDocumentClick(ev: MouseEvent) {
  if (!window.matchMedia(MQ).matches) return
  const target = ev.target as Element | null
  if (!target || typeof target.closest !== 'function') return
  if (target.closest('button, a, input, select, textarea, label, summary, [role="button"]')) return
  const cell = target.closest('td')
  if (cell && cell.querySelector('button, a, input, select, textarea, label')) return
  const row = target.closest('table.mt-cards > tbody > tr')
  if (!row || !row.hasAttribute('data-mt-foldable')) return
  row.classList.toggle('is-expanded')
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
  if (!clickBound) {
    clickBound = true
    document.addEventListener('click', onDocumentClick)
  }
  schedule()
}
