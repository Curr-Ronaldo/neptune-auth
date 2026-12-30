/**
 * 移动端表格 → 卡片（<=768px）
 * ──────────────────────────────────────────────────────────────
 * 给每个单元格打上角色（data-mt-role），由 styles/mobile-tables.css
 * 渲染成分层卡片：
 *
 *   title  主标识（第一列 / 卡号 / 账号 / 批次号…）—— 卡片头，加粗
 *   chip   状态类徽标（.pill / .a-badge / .status-pill…）—— 徽标行
 *   key    必须一眼看到的字段（金额 / 余额 / 数量 / 状态 / 到期…）
 *   more   次要字段（时间 / IP / 机器码 / 备注 / 说明…）—— 默认折叠
 *   action 操作列 —— 卡片底部按钮条
 *   check  复选框 —— 卡片右上角
 *
 * 表头里若含复选框（全选），表头会保留成一条「全选」操作栏。
 *
 * 只改属性 / 类名，不移动 DOM 节点，Vue 的 patch 不受影响；
 * 重绘后 MutationObserver 会重新打标。
 */

const MQ = '(max-width: 768px)'

/** 主标识：按优先级挑一个列当卡片标题（越靠前越重要） */
const TITLE_PREF: RegExp[] = [
  /(名称)/,
  /(卡密编码|编码)/,
  /(批次号|订单号|充值码|卡号)/,
  /(账号|用户)/,
  /(代理)/,
  /(版本|标识)/,
  /(文件)/,
  /(参数名|状态码|字段|月份)/,
]

/** 必显字段：金额、数量、状态、到期、归属这类一眼要看的信息 */
const KEY_RE = new RegExp(
  [
    '余额', '金额', '面值', '单价', '价格', '价', '净增', '净变动', '变动',
    '入账', '出账', '消费', '充值', '发放', '调账', '退回', '消耗', '额度', '扣款',
    '数量', '张数', '笔数', '次数', '库存', '现存', '可退', '累计', '剩余', '差',
    '到期', '有效期', '时长', '点数', '折扣', '等级', '级别',
    '状态', '结果', '类型', '模式', '启用', '必填', '策略',
    '账号', '用户', '代理', '卡号', '卡密', '身份', '版本', '大小',
    '命中', '豁免', '白名单', '封禁', '摘要', '位置', '进制', '含义', '场景',
  ].join('|'),
)

const TIME_RE = /(时间|日期)/

/** 状态徽标的类名 */
const CHIP_SEL =
  '.status-pill, .a-badge, .pill, .chip, .act-pill, .biz-pill, .ax-chip, .ax-pill, ' +
  '.online-pill, .user-pill, .pd-chip, .scope-chip, .uc-pill, .month-chip, .seg-pill'

const MQ_ATTRS = ['data-label', 'data-mt-role', 'data-mt-wide', 'data-mt-more']

let observer: MutationObserver | null = null
let clickBound = false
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

function textOf(cell: Element): string {
  return (cell.textContent || '').replace(/\s+/g, ' ').trim()
}

function hasControl(cell: Element): boolean {
  return !!cell.querySelector('button, a, input, select, textarea')
}

function isChipCell(cell: HTMLElement, label: string): boolean {
  if (!cell.querySelector(CHIP_SEL)) return false
  return textOf(cell).length <= 12
}

function markTable(table: HTMLTableElement) {
  if (!table.classList.contains('mt-cards')) table.classList.add('mt-cards')
  const wrap = table.parentElement
  if (wrap && !wrap.classList.contains('mt-wrap')) wrap.classList.add('mt-wrap')

  // 表头：只保留全选复选框所在的那一格
  const head = table.tHead
  if (head) {
    for (const th of Array.from(head.querySelectorAll('th'))) {
      const check = !!th.querySelector('input[type="checkbox"]')
      if (check) {
        if (!th.hasAttribute('data-mt-check')) th.setAttribute('data-mt-check', '')
      } else if (th.hasAttribute('data-mt-check')) {
        th.removeAttribute('data-mt-check')
      }
    }
    const hasCheck = !!head.querySelector('th[data-mt-check]')
    table.classList.toggle('mt-has-check', hasCheck)
  }

  if (!table.tBodies) return
  const labels = headerLabels(table)

  for (const body of Array.from(table.tBodies)) {
    for (const row of Array.from(body.rows)) {
      const cells = Array.from(row.cells)
      const fields: Array<{ cell: HTMLTableCellElement; label: string }> = []
      let col = 0
      let more = 0

      // 第一遍：基础角色（check / action / field）
      for (const cell of cells) {
        const span = Math.max(1, cell.colSpan)
        if (span > 1) {
          // 空态 / 骨架 / 展开详情之类的整行单元格
          clearCell(cell)
          col += span
          continue
        }
        const label = labels[col] ?? ''
        if (cell.dataset.label !== label) cell.dataset.label = label

        const check = !!cell.querySelector('input[type="checkbox"]')
        let role: string
        if (check && label === '') role = 'check'
        else if (label === '操作' || (label === '' && !check)) role = 'action'
        else role = 'field'
        setRole(cell, role)
        if (role === 'field') fields.push({ cell, label })
        col += span
      }

      // 第二遍：field → chip / title / key / more
      // 小表（字段 <= 4）全部展开，不做折叠
      const foldable = fields.length > 4
      let titleCell: HTMLTableCellElement | null = null
      const chips: Array<{ cell: HTMLTableCellElement; label: string }> = []
      const rest: Array<{ cell: HTMLTableCellElement; label: string }> = []

      for (const f of fields) {
        if (isChipCell(f.cell, f.label)) chips.push(f)
        else rest.push(f)
      }

      // 标题：按 TITLE_PREF 优先级挑主标识列，挑不到就用第一个字段
      // 纯时间列不做标题（时间在卡片里是次要字段），除非整张表只有时间
      const candidates = rest.filter((f) => !TIME_RE.test(f.label))
      const pool = candidates.length ? candidates : rest
      for (const re of TITLE_PREF) {
        const hit = pool.find(
          (f) => re.test(f.label) && textOf(f.cell) && textOf(f.cell) !== '—',
        )
        if (hit) {
          titleCell = hit.cell
          break
        }
      }
      if (!titleCell && pool.length) {
        titleCell = (pool.find((f) => textOf(f.cell) && textOf(f.cell) !== '—') ?? pool[0]).cell
      }

      const firstCell = fields.length ? fields[0].cell : null

      for (const f of rest) {
        const cell = f.cell
        if (cell === titleCell) {
          setRole(cell, 'title')
          setWide(cell, true)
          continue
        }
        const mustShow =
          !foldable ||
          KEY_RE.test(f.label) ||
          (cell === firstCell && TIME_RE.test(f.label))
        setRole(cell, mustShow ? 'key' : 'more')
        setWide(cell, mustShow ? isWideCell(cell) : isWideCell(cell))
        if (!mustShow) more++
      }

      for (const c of chips) {
        setRole(c.cell, 'chip')
        setWide(c.cell, false)
      }

      if (titleCell) setWide(titleCell, true)

      if (more > 0) {
        row.setAttribute('data-mt-more', String(more))
      } else {
        row.removeAttribute('data-mt-more')
        row.classList.remove('is-expanded')
      }
    }
  }
}

/** 长字段：文字多、或带按钮（卡密 / 机器码 / 说明…）→ 整行铺满 */
function isWideCell(cell: HTMLElement): boolean {
  if (hasControl(cell)) return true
  return textOf(cell).length > 14
}

function setRole(cell: HTMLElement, role: string) {
  if (cell.dataset.mtRole !== role) cell.dataset.mtRole = role
}

function setWide(cell: HTMLElement, wide: boolean) {
  if (wide) {
    if (!cell.hasAttribute('data-mt-wide')) cell.setAttribute('data-mt-wide', '')
  } else if (cell.hasAttribute('data-mt-wide')) {
    cell.removeAttribute('data-mt-wide')
  }
}

function clearCell(cell: HTMLElement) {
  for (const a of MQ_ATTRS) {
    if (cell.hasAttribute(a)) cell.removeAttribute(a)
  }
}

function clearTable(table: HTMLTableElement) {
  table.classList.remove('mt-cards', 'mt-has-check')
  table.parentElement?.classList.remove('mt-wrap')
  if (table.tHead) {
    for (const th of Array.from(table.tHead.querySelectorAll('th'))) {
      if (th.hasAttribute('data-mt-check')) th.removeAttribute('data-mt-check')
    }
  }
  if (!table.tBodies) return
  for (const body of Array.from(table.tBodies)) {
    for (const row of Array.from(body.rows)) {
      row.removeAttribute('data-mt-more')
      row.classList.remove('is-expanded')
      for (const cell of Array.from(row.cells)) clearCell(cell)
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

/** 点卡片展开 / 收起次要字段；按钮、链接、输入控件不触发 */
function onDocumentClick(ev: MouseEvent) {
  if (!window.matchMedia(MQ).matches) return
  const target = ev.target as Element | null
  if (!target || typeof target.closest !== 'function') return
  if (target.closest('button, a, input, select, textarea, label, summary, [role="button"]')) return
  const row = target.closest('table.mt-cards > tbody > tr[data-mt-more]')
  if (!row) return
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
