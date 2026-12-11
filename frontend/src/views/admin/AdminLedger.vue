<script setup lang="ts">
import { alertDialog } from '../../composables/useDialog'
import { copyText } from '../../utils/clipboard'
import { computed, onMounted, ref } from 'vue'
import { adminApi } from '../../api/admin'

interface LedgerRow {
  id: number
  agent_id: number
  agent_name?: string
  amount: number
  balance_after: number
  type: string
  unit_price?: number
  ref?: string
  remark?: string
  create_time?: string
}

interface MonthRow {
  month: string
  recharge: number
  adjust: number
  generate: number
  refund: number
  net: number
  closing: number
  count: number
}

interface AgentOpt {
  id: number
  username: string
}

interface AgentRow {
  agent_id: number
  username: string
  charged: number
  spent: number
  refunded: number
  adjust: number
  net: number
  count: number
  balance: number
  last_time?: string
}

const mode = ref<'agents' | 'flow' | 'monthly'>('agents')

const items = ref<LedgerRow[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const keyword = ref('')
const agentFilter = ref<number>(0)
const bizFilter = ref('')
const daysFilter = ref<number>(0)
const loading = ref(true)
const error = ref('')
const refreshing = ref(false)
const showMore = ref(false)
const copiedRef = ref('')

const agents = ref<AgentOpt[]>([])

/* 汇总 */
const summary = ref<{ charged: number; spent: number; refunded: number; adjust: number; net: number; count: number; agent_count: number; balance: number }>({
  charged: 0, spent: 0, refunded: 0, adjust: 0, net: 0, count: 0, agent_count: 0, balance: 0,
})

/* 代理对账 */
const agentRows = ref<AgentRow[]>([])
const agentTotals = ref<any>({ charged: 0, spent: 0, refunded: 0, net: 0, balance: 0, count: 0, agent_count: 0 })
const agentLoading = ref(false)
const agentPage = ref(1)
const agentPageSize = ref(10)
const showPageSize = ref(false)

function setAgentPageSize(n: number) {
  agentPageSize.value = n
  agentPage.value = 1
  showPageSize.value = false
}
function setFlowPageSize(n: number) {
  pageSize.value = n
  page.value = 1
  showPageSize.value = false
  load()
}

/** 代理对账：前端分页（代理数量有限，接口返回全量） */
const pagedAgentRows = computed(() => {
  const start = (agentPage.value - 1) * agentPageSize.value
  return agentRows.value.slice(start, start + agentPageSize.value)
})

/* 月度对账单 */
const monthly = ref<MonthRow[]>([])
const monthlyMonths = ref(6)
const monthlyLoading = ref(false)
const monthlyTotals = ref({ recharge: 0, generate: 0 })

const BIZ_OPTIONS = [
  { key: '', label: '全部业务类型' },
  { key: 'recharge', label: '额度发放' },
  { key: 'generate', label: '代理消耗' },
  { key: 'refund', label: '作废退回' },
  { key: 'adjust', label: '人工调账' },
]

const DAY_OPTIONS = [
  { key: 0, label: '全部' },
  { key: 1, label: '今日' },
  { key: 7, label: '近 7 天' },
  { key: 30, label: '近 30 天' },
]

const TYPE_MAP: Record<string, { label: string; cls: string }> = {
  recharge: { label: '额度发放', cls: 'is-ok' },
  generate: { label: '代理消耗', cls: 'is-info' },
  refund: { label: '作废退回', cls: 'is-warn' },
  adjust: { label: '人工调账', cls: 'is-idle' },
}
function typeInfo(t: string) {
  return TYPE_MAP[t] || { label: t, cls: 'is-idle' }
}

/* ══ 加载流水 ══ */
async function load(showLoading = true) {
  if (showLoading) loading.value = true
  error.value = ''
  try {
    const qs = new URLSearchParams({ page: String(page.value), page_size: String(pageSize.value) })
    if (agentFilter.value) qs.set('agent_id', String(agentFilter.value))
    if (bizFilter.value) qs.set('biz_type', bizFilter.value)
    if (daysFilter.value) qs.set('days', String(daysFilter.value))
    if (keyword.value.trim()) qs.set('keyword', keyword.value.trim())
    const r = await adminApi.get<any>('/ledger?' + qs)
    items.value = r.items || []
    total.value = r.total || 0
  } catch (e: any) {
    error.value = e?.message || '读取失败'
    items.value = []
    total.value = 0
  } finally {
    if (showLoading) loading.value = false
  }
}

async function loadSummary() {
  try {
    const qs = new URLSearchParams()
    if (agentFilter.value) qs.set('agent_id', String(agentFilter.value))
    if (daysFilter.value) qs.set('days', String(daysFilter.value))
    const r = await adminApi.get<any>('/ledger/summary?' + qs)
    summary.value = {
      charged: Number(r.charged || 0),
      spent: Number(r.spent || 0),
      refunded: Number(r.refunded || 0),
      adjust: Number(r.adjust || 0),
      net: Number(r.net || 0),
      count: Number(r.count || 0),
      agent_count: Number(r.agent_count || 0),
      balance: Number(r.balance || 0),
    }
  } catch { /* 忽略 */ }
}

async function loadAgents2() {
  agentLoading.value = true
  try {
    const qs = new URLSearchParams()
    if (daysFilter.value) qs.set('days', String(daysFilter.value))
    const r = await adminApi.get<any>('/ledger/agents?' + qs)
    agentRows.value = (r.items || []).map((x: any) => ({
      agent_id: x.agent_id,
      username: x.username,
      charged: Number(x.charged || 0),
      spent: Number(x.spent || 0),
      refunded: Number(x.refunded || 0),
      adjust: Number(x.adjust || 0),
      net: Number(x.net || 0),
      count: Number(x.count || 0),
      balance: Number(x.balance || 0),
      last_time: x.last_time,
    }))
    const t = r.total || {}
    agentTotals.value = {
      charged: Number(t.charged || 0),
      spent: Number(t.spent || 0),
      refunded: Number(t.refunded || 0),
      net: Number(t.net || 0),
      balance: Number(t.balance || 0),
      count: Number(t.count || 0),
      agent_count: Number(t.agent_count || 0),
    }
    agentPage.value = 1
    // 统计卡跟随代理对账口径
    summary.value = {
      charged: agentTotals.value.charged,
      spent: agentTotals.value.spent,
      refunded: agentTotals.value.refunded,
      adjust: 0,
      net: agentTotals.value.net,
      count: agentTotals.value.count,
      agent_count: agentTotals.value.agent_count,
      balance: agentTotals.value.balance,
    }
  } catch {
    agentRows.value = []
  } finally {
    agentLoading.value = false
  }
}

async function loadMonthly(n = monthlyMonths.value) {
  monthlyLoading.value = true
  try {
    const r = await adminApi.get<any>('/ledger/monthly?months=' + n)
    monthly.value = (r.items || []).map((m: any) => ({
      month: m.month,
      recharge: Number(m.recharge || 0),
      adjust: Number(m.adjust || 0),
      generate: Number(m.generate || 0),
      refund: Number(m.refund || 0),
      net: Number(m.net || 0),
      closing: Number(m.closing || 0),
      count: Number(m.count || 0),
    }))
    monthlyTotals.value = {
      recharge: Number(r.recharge_total || 0),
      generate: Number(r.generate_total || 0),
    }
  } catch {
    monthly.value = []
  } finally {
    monthlyLoading.value = false
  }
}

async function loadAgents() {
  try {
    const r = await adminApi.get<any>('/agents?page=1&page_size=200')
    agents.value = (r.items || []).map((a: any) => ({ id: a.id, username: a.username }))
  } catch { /* 忽略 */ }
}

async function refresh() {
  refreshing.value = true
  if (mode.value === 'agents') {
    await loadAgents2()
  } else if (mode.value === 'flow') {
    await Promise.all([load(false), loadSummary()])
  } else {
    await loadMonthly()
  }
  setTimeout(() => { refreshing.value = false }, 400)
}

function search() { page.value = 1; load(); loadSummary() }
function setBiz(k: string) { bizFilter.value = k; page.value = 1; load() }
function setDays(d: number) { daysFilter.value = d; page.value = 1; agentPage.value = 1; load(); loadSummary() }
function setAgent(id: number) { agentFilter.value = id; page.value = 1; load(); loadSummary() }

function switchMode(m: 'agents' | 'flow' | 'monthly') {
  mode.value = m
  if (m === 'agents') loadAgents2()
  else if (m === 'monthly' && !monthly.value.length) loadMonthly()
}

/** 从代理对账下钻到该代理的逐笔流水 */
function drillAgent(row: AgentRow) {
  agentFilter.value = row.agent_id
  page.value = 1
  mode.value = 'flow'
  load()
  loadSummary()
}

/* ══ 图表：柱状图 + 折线（手绘 SVG）══ */
const CHART_W = 1200
const CHART_H = 340
const PAD = { top: 24, right: 20, bottom: 34, left: 56 }

const chart = computed(() => {
  const rows = [...monthly.value].reverse() // 时间正序
  if (!rows.length) return { rows: [], bars: [], line: '', ticks: [], labels: [], zeroY: 0, points: [], yOf: null as any }

  const values: number[] = []
  rows.forEach((r) => { values.push(r.recharge, r.generate, r.net) })
  let maxV = Math.max(...values, 0)
  let minV = Math.min(...values, 0)
  if (maxV === 0 && minV === 0) maxV = 1

  // 取「好看」的步长（1 / 2 / 5 × 10^n），保证刻度为整数且 Y 轴上下都有余量
  const niceStep = (raw: number) => {
    if (raw <= 0) return 1
    const exp = Math.floor(Math.log10(raw))
    const f = raw / Math.pow(10, exp)
    const nf = f <= 1 ? 1 : f <= 2 ? 2 : f <= 5 ? 5 : 10
    return nf * Math.pow(10, exp)
  }
  const TARGET_TICKS = 4
  const step = niceStep((maxV - minV) / TARGET_TICKS)
  maxV = Math.ceil(maxV / step) * step
  minV = Math.floor(minV / step) * step
  if (maxV === minV) maxV = minV + step

  const innerW = CHART_W - PAD.left - PAD.right
  const innerH = CHART_H - PAD.top - PAD.bottom
  const y = (v: number) => PAD.top + innerH * (maxV - v) / (maxV - minV)
  const zeroY = y(0)

  const slotW = innerW / rows.length
  const barW = Math.min(34, slotW * 0.26)
  const gap = 5

  const bars: { x: number; y: number; w: number; h: number; fill: string }[] = []
  const labels: { x: number; text: string }[] = []
  const pts: { x: number; y: number }[] = []

  rows.forEach((r, i) => {
    const cx = PAD.left + slotW * (i + 0.5)
    // 发放（绿）在左，消耗（蓝）在右
    const x1 = cx - barW - gap / 2
    const x2 = cx + gap / 2
    const h1 = Math.abs(y(r.recharge) - zeroY)
    const h2 = Math.abs(y(r.generate) - zeroY)
    const inZero = Math.abs(r.recharge) < 0.005
    const outZero = Math.abs(r.generate) < 0.005

    // 值为 0 的月份用淡色短柱占位，避免"凭空消失"
    bars.push({
      x: x1,
      y: inZero ? zeroY - 2 : (r.recharge >= 0 ? y(r.recharge) : zeroY),
      w: barW,
      h: inZero ? 2 : Math.max(h1, 2),
      fill: inZero ? '#e6f4ec' : '#00a03f',
    })
    bars.push({
      x: x2,
      y: outZero ? zeroY : (r.generate <= 0 ? zeroY : y(r.generate)),
      w: barW,
      h: outZero ? 2 : Math.max(h2, 2),
      fill: outZero ? '#e8eefb' : '#2563eb',
    })

    // X 轴标签过多时隔位显示
    const every = rows.length > 8 ? 2 : 1
    labels.push({ x: cx, text: i % every === 0 ? r.month : '' })
    pts.push({ x: cx, y: y(r.net) })
  })

  // 折线用平滑贝塞尔
  let line = ''
  pts.forEach((p, i) => {
    if (i === 0) { line = `M ${p.x} ${p.y}`; return }
    const prev = pts[i - 1]
    const mx = (prev.x + p.x) / 2
    line += ` C ${mx} ${prev.y} ${mx} ${p.y} ${p.x} ${p.y}`
  })

  // Y 轴刻度：按整步长铺满，保证每档都是整数
  const ticks: { y: number; text: string }[] = []
  const tickCount = Math.round((maxV - minV) / step)
  for (let i = 0; i <= tickCount; i++) {
    const v = minV + step * i
    ticks.push({ y: y(v), text: fmtAxis(v) })
  }

  const points = pts.map((p, i) => ({ x: p.x, y: p.y, active: Math.abs(rows[i].net) > 0.005 }))

  return { rows, bars, line, ticks, labels, zeroY, points, yOf: y }
})

/* ══ 图表 hover ══ */
const hoverIdx = ref(-1)
const hoverPx = ref({ x: 0, y: 0 })

const hoverRow = computed<MonthRow | null>(() => {
  const rows = chart.value.rows
  if (hoverIdx.value < 0 || hoverIdx.value >= rows.length) return null
  return rows[hoverIdx.value] as MonthRow
})

const hoverX = computed(() => {
  const rows = chart.value.rows
  if (!rows.length || hoverIdx.value < 0) return 0
  const innerW = CHART_W - PAD.left - PAD.right
  const slotW = innerW / rows.length
  return PAD.left + slotW * (hoverIdx.value + 0.5)
})

const hoverY = computed(() => {
  const r = hoverRow.value
  if (!r) return 0
  return chart.value.yOf ? chart.value.yOf(r.net) : 0
})

/** tooltip 位置：跟随鼠标，靠近右边界时翻到左侧 */
const tipStyle = computed(() => {
  const w = 190
  const left = hoverPx.value.x + 14 + w > 0 && hoverPx.value.x + 14 + w > 1180
    ? hoverPx.value.x - 14 - w
    : hoverPx.value.x + 14
  return { left: Math.max(8, left) + 'px', top: Math.max(8, hoverPx.value.y - 30) + 'px' }
})

function onChartMove(e: MouseEvent) {
  const svg = e.currentTarget as SVGSVGElement
  const box = svg.getBoundingClientRect()
  const rows = chart.value.rows
  if (!rows.length) return
  // 屏幕坐标 → viewBox 坐标（preserveAspectRatio="none" 时按宽度等比换算）
  const svgX = (e.clientX - box.left) * (CHART_W / box.width)
  const innerW = CHART_W - PAD.left - PAD.right
  const slotW = innerW / rows.length
  let idx = Math.floor((svgX - PAD.left) / slotW)
  idx = Math.max(0, Math.min(rows.length - 1, idx))
  hoverIdx.value = idx
  hoverPx.value = { x: e.clientX - box.left, y: e.clientY - box.top }
}

function onChartLeave() {
  hoverIdx.value = -1
}

function fmtAxis(v: number) {
  const abs = Math.abs(v)
  if (abs >= 1000) return (v < 0 ? '-' : '') + '¥' + (abs / 1000).toFixed(1).replace(/\.0$/, '') + 'k'
  return '¥' + Math.round(v)
}

/* ══ 工具 ══ */
function money(n?: number) {
  return n === undefined || n === null ? '—' : '¥' + Number(n).toFixed(2)
}
function signed(n?: number) {
  const v = Number(n || 0)
  return (v > 0 ? '+' : v < 0 ? '−' : '') + '¥' + Math.abs(v).toFixed(2)
}
function dt(s?: string) {
  return s ? s.replace('T', ' ').slice(0, 19) : '—'
}
function monthLabel(m: string) {
  return m
}
function rangeLabel() {
  if (!daysFilter.value) return '全部时间'
  const d = DAY_OPTIONS.find((o) => o.key === daysFilter.value)
  return d ? d.label : '全部时间'
}
const flowTotalPages = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)))
const agentTotalPages = computed(() => Math.max(1, Math.ceil(agentRows.value.length / agentPageSize.value)))

function countLabel() {
  if (mode.value === 'monthly') return `${monthly.value.length} 个对账月份`
  if (mode.value === 'agents') return `${agentRows.value.length} 个代理`
  return `共 ${total.value} 笔`
}

async function copyRef(text?: string) {
  if (!text) return
  try {
  await copyText(text)
    copiedRef.value = text
    setTimeout(() => { copiedRef.value = '' }, 1200)
  } catch { /* 忽略 */ }
}

/* ══ 导出 CSV ══ */
function exportCsv() {
  if (mode.value === 'flow') {
    if (!items.value.length) { alertDialog('当前没有可导出的数据'); return }
    const head = ['发生时间', '代理', '业务类型', '变动金额', '变动后余额', '单价', '关联对象', '备注']
    const body = items.value.map((r) => [
      r.create_time ? r.create_time.replace('T', ' ').slice(0, 19) : '',
      r.agent_name || '#' + r.agent_id,
      typeInfo(r.type).label,
      Number(r.amount).toFixed(2),
      Number(r.balance_after).toFixed(2),
      r.unit_price == null ? '' : Number(r.unit_price).toFixed(2),
      r.ref || '',
      r.remark || '',
    ])
    const csv = [head, ...body].map((r) => r.map((v) => `"${String(v).replace(/"/g, '""')}"`).join(',')).join('\r\n')
    const blob = new Blob(['\uFEFF' + csv], { type: 'text/csv;charset=utf-8' })
    const a = document.createElement('a')
    a.href = URL.createObjectURL(blob)
    a.download = `余额流水_${new Date().toISOString().slice(0, 10)}.csv`
    a.click()
    URL.revokeObjectURL(a.href)
  } else {
    if (!monthly.value.length) { alertDialog('当前没有可导出的数据'); return }
    const head = ['月份', '发放', '人工调账', '消耗', '退回', '当月净增', '期末剩余', '笔数']
    const body = monthly.value.map((m) => [
      m.month,
      m.recharge.toFixed(2),
      m.adjust.toFixed(2),
      m.generate.toFixed(2),
      m.refund.toFixed(2),
      m.net.toFixed(2),
      m.closing.toFixed(2),
      String(m.count),
    ])
    const csv = [head, ...body].map((r) => r.map((v) => `"${String(v).replace(/"/g, '""')}"`).join(',')).join('\r\n')
    const blob = new Blob(['\uFEFF' + csv], { type: 'text/csv;charset=utf-8' })
    const a = document.createElement('a')
    a.href = URL.createObjectURL(blob)
    a.download = `月度对账单_${monthlyMonths.value}个月.csv`
    a.click()
    URL.revokeObjectURL(a.href)
  }
}

function exportMonth(m: MonthRow) {
  const head = ['项目', '金额']
  const body = [
    ['月份', m.month],
    ['发放', m.recharge.toFixed(2)],
    ['人工调账', m.adjust.toFixed(2)],
    ['消耗', m.generate.toFixed(2)],
    ['退回', m.refund.toFixed(2)],
    ['当月净增', m.net.toFixed(2)],
    ['期末剩余', m.closing.toFixed(2)],
    ['笔数', String(m.count)],
  ]
  const csv = [head, ...body].map((r) => r.map((v) => `"${String(v).replace(/"/g, '""')}"`).join(',')).join('\r\n')
  const blob = new Blob(['\uFEFF' + csv], { type: 'text/csv;charset=utf-8' })
  const a = document.createElement('a')
  a.href = URL.createObjectURL(blob)
  a.download = `对账单_${m.month}.csv`
  a.click()
  URL.revokeObjectURL(a.href)
}

/** 点月份跳到逐笔流水 */
function drillMonth(m: MonthRow) {
  mode.value = 'flow'
  keyword.value = ''
  bizFilter.value = ''
  daysFilter.value = 0
  page.value = 1
  load()
  loadSummary()
}

onMounted(() => {
  loadAgents2()
  loadAgents()
})
</script>

<template>
  <div class="admin-page lg-page">
    <!-- ══ 页头 ══ -->
    <header class="page-head a-rise">
      <div class="head-main">
        <h1 class="page-title">余额流水</h1>
        <p class="page-desc">
          对账视角：我们发放给代理多少额度、代理消耗多少、各自还剩多少
          <span class="chip">{{ mode === 'monthly' ? '按自然月对账' : '统计区间：' + rangeLabel() }}</span>
          <span class="chip">{{ countLabel() }}</span>
        </p>
      </div>

      <div class="head-actions">
        <div class="mode-switch">
          <button :class="{ active: mode === 'agents' }" @click="switchMode('agents')">代理对账</button>
          <button :class="{ active: mode === 'flow' }" @click="switchMode('flow')">逐笔流水</button>
          <button :class="{ active: mode === 'monthly' }" @click="switchMode('monthly')">月度对账单</button>
        </div>

        <button class="btn-line" @click="exportCsv">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
            <path d="M7 10l5 5 5-5M12 15V3" />
          </svg>
          导出 CSV
        </button>

        <button class="btn-icon" :class="{ 'is-spinning': refreshing }" title="刷新" @click="refresh">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M3 12a9 9 0 1 0 3-6.7L3 8" /><path d="M3 3v5h5" />
          </svg>
        </button>
      </div>
    </header>

    <div v-if="error" class="err-note a-rise">{{ error }}</div>

    <!-- ══ 5 张统计卡 ══ -->
    <div class="stat-row a-rise">
      <div class="stat-card">
        <div class="sc-head">
          <span class="sc-dot"></span>
          区间发放
          <span class="sc-help" title="我们发给代理的额度：充值卡密兑入 + 管理员手动充值">?</span>
        </div>
        <div class="sc-value is-in">{{ signed(summary.charged) }}</div>
        <div class="sc-foot">充值卡密兑入 + 管理员充值</div>
      </div>

      <div class="stat-card">
        <div class="sc-head">
          <span class="sc-dot is-off"></span>
          区间消耗
          <span class="sc-help" title="代理生成卡密时消耗掉的额度">?</span>
        </div>
        <div class="sc-value">{{ summary.spent > 0 ? '−¥' + summary.spent.toFixed(2) : '¥0.00' }}</div>
        <div class="sc-foot">代理制卡扣款</div>
      </div>

      <div class="stat-card">
        <div class="sc-head">
          <span class="sc-dot"></span>
          区间退回
          <span class="sc-help" title="作废 / 删卡时退还给代理的额度">?</span>
        </div>
        <div class="sc-value is-in">{{ signed(summary.refunded) }}</div>
        <div class="sc-foot">作废 / 删卡退回</div>
      </div>

      <div class="stat-card">
        <div class="sc-head">
          <span class="sc-dot"></span>
          区间净增
          <span class="sc-help" title="发放 − 消耗 + 退回，即代理手上额度的净变化">?</span>
        </div>
        <div class="sc-value" :class="summary.net >= 0 ? 'is-in' : 'is-out'">{{ signed(summary.net) }}</div>
        <div class="sc-foot">发放 − 消耗 + 退回 · {{ summary.count }} 笔</div>
      </div>

      <div class="stat-card">
        <div class="sc-head">
          <span class="sc-dot"></span>
          代理剩余额度
          <span class="sc-help" title="所有代理当前余额之和，即尚未消耗的额度">?</span>
        </div>
        <div class="sc-value">{{ money(summary.balance) }}</div>
        <div class="sc-foot">{{ summary.agent_count }} 个代理待消耗</div>
      </div>
    </div>

    <!-- ══════════ 代理对账（默认）══════════ -->
    <template v-if="mode === 'agents'">
      <!-- 时间范围 -->
      <div class="filter-row a-rise">
        <div class="range-only">
          <span class="ro-label">对账区间</span>
          <div class="status-tabs">
            <button
              v-for="d in DAY_OPTIONS"
              :key="d.key"
              class="status-tab"
              :class="{ active: daysFilter === d.key }"
              @click="setDays(d.key); loadAgents2()"
            >
              {{ d.label }}
            </button>
          </div>
        </div>
        <span class="ro-hint">剩余额度与最后变动时间不受区间限制</span>
      </div>

      <div class="panel a-rise">
        <div class="table-wrap">
          <table class="lg-table">
            <colgroup>
              <col />
              <col style="width: 132px" />
              <col style="width: 132px" />
              <col style="width: 118px" />
              <col style="width: 138px" />
              <col style="width: 158px" />
              <col style="width: 178px" />
              <col style="width: 118px" />
            </colgroup>
            <thead>
              <tr>
                <th>代理</th>
                <th>区间发放</th>
                <th>区间消耗</th>
                <th>区间退回</th>
                <th>区间净增</th>
                <th>剩余额度</th>
                <th>最后变动</th>
                <th class="col-op">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="agentLoading">
                <td colspan="8"><div class="table-loading">加载中…</div></td>
              </tr>
              <tr v-else-if="!agentRows.length">
                <td colspan="8">
                  <div class="empty-state">
                    <div class="es-icon">
                      <svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                           stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round">
                        <path d="M16 21v-2a4 4 0 0 0-4-4H5a4 4 0 0 0-4 4v2" />
                        <circle cx="8.5" cy="7" r="4" />
                        <path d="M20 8v6M23 11h-6" />
                      </svg>
                    </div>
                    <p class="es-title">还没有代理</p>
                    <p class="es-desc">先在「代理管理」里添加代理，再回来对账</p>
                  </div>
                </td>
              </tr>

              <tr v-for="a in pagedAgentRows" v-else :key="a.agent_id">
                <td>
                  <span class="agent-name">{{ a.username }}</span>
                  <span class="agent-count">{{ a.count }} 笔</span>
                </td>
                <td><span class="num" :class="a.charged ? 'is-in' : 'muted'">{{ a.charged ? signed(a.charged) : '—' }}</span></td>
                <td><span class="num" :class="a.spent ? 'is-out' : 'muted'">{{ a.spent ? ('−¥' + a.spent.toFixed(2)) : '—' }}</span></td>
                <td><span class="num" :class="a.refunded ? 'is-in' : 'muted'">{{ a.refunded ? signed(a.refunded) : '—' }}</span></td>
                <td><span class="num strong" :class="a.net >= 0 ? 'is-in' : 'is-out'">{{ a.net ? signed(a.net) : '¥0.00' }}</span></td>
                <td><span class="num strong big">{{ money(a.balance) }}</span></td>
                <td><span class="date-line">{{ a.last_time ? dt(a.last_time) : '—' }}</span></td>
                <td class="col-op">
                  <button class="link-btn" @click="drillAgent(a)">查看明细</button>
                </td>
              </tr>
            </tbody>

            <tfoot v-if="agentRows.length && !agentLoading">
              <tr class="total-row">
                <td>合计（{{ agentRows.length }} 个代理）</td>
                <td><span class="num is-in">{{ signed(agentTotals.charged) }}</span></td>
                <td><span class="num is-out">{{ agentTotals.spent ? ('−¥' + agentTotals.spent.toFixed(2)) : '¥0.00' }}</span></td>
                <td><span class="num is-in">{{ agentTotals.refunded ? signed(agentTotals.refunded) : '¥0.00' }}</span></td>
                <td><span class="num strong" :class="agentTotals.net >= 0 ? 'is-in' : 'is-out'">{{ signed(agentTotals.net) }}</span></td>
                <td><span class="num strong big">{{ money(agentTotals.balance) }}</span></td>
                <td colspan="2"></td>
              </tr>
            </tfoot>
          </table>
        </div>

        <div class="table-foot">
          <span class="tf-info">共 {{ agentRows.length }} 个代理</span>
          <div class="tf-right">
            <div class="pager">
              <button class="pg-btn" :disabled="agentPage === 1" title="上一页" @click="agentPage--">
                <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                     stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round">
                  <path d="m15 18-6-6 6-6" />
                </svg>
              </button>
              <span class="pg-current">{{ agentPage }}</span>
              <button
                class="pg-btn"
                :disabled="agentPage >= agentTotalPages"
                title="下一页"
                @click="agentPage++"
              >
                <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                     stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round">
                  <path d="m9 18 6-6-6-6" />
                </svg>
              </button>
            </div>
            <div class="page-size">
              <button class="page-size-btn" @click.stop="showPageSize = !showPageSize">
                {{ agentPageSize }} / page
                <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                     stroke-width="2" stroke-linecap="round" stroke-linejoin="round"
                     :style="{ transform: showPageSize ? 'rotate(180deg)' : 'none', transition: 'transform .16s ease' }">
                  <path d="m6 9 6 6 6-6" />
                </svg>
              </button>
              <div v-if="showPageSize" class="page-size-menu">
                <button
                  v-for="n in [10, 20, 50, 100]"
                  :key="n"
                  class="page-size-item"
                  :class="{ active: agentPageSize === n }"
                  @click="setAgentPageSize(n)"
                >
                  {{ n }} / page
                  <svg v-if="agentPageSize === n" width="13" height="13" viewBox="0 0 24 24" fill="none"
                       stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M20 6 9 17l-5-5" />
                  </svg>
                </button>
              </div>
            </div>
          </div>
        </div>
      </div>
    </template>

    <!-- ══════════ 逐笔流水 ══════════ -->
    <template v-if="mode === 'flow'">
      <!-- 筛选栏（3 容器）-->
      <div class="filter-row a-rise">
        <div class="fb-search">
          <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="2" stroke-linecap="round">
            <circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5" />
          </svg>
          <input v-model="keyword" placeholder="搜索关联编号或备注…" @keyup.enter="search" />
          <button v-if="keyword" class="fb-clear" @click="keyword = ''; search()">
            <svg width="10" height="10" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="2.4" stroke-linecap="round"><path d="M18 6L6 18M6 6l12 12" /></svg>
          </button>
        </div>

        <div class="status-tabs">
          <button
            v-for="d in DAY_OPTIONS"
            :key="d.key"
            class="status-tab"
            :class="{ active: daysFilter === d.key }"
            @click="setDays(d.key)"
          >
            {{ d.label }}
          </button>
        </div>

        <button class="more-btn" :class="{ 'is-open': showMore }" @click="showMore = !showMore">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round">
            <path d="M4 6h16M7 12h10M10 18h4" />
          </svg>
          更多筛选
        </button>
      </div>

      <!-- 更多筛选 -->
      <div v-if="showMore" class="more-panel a-rise">
        <label class="mp-field">
          <span>业务类型</span>
          <select v-model="bizFilter" class="mp-select" @change="setBiz(bizFilter)">
            <option v-for="o in BIZ_OPTIONS" :key="o.key" :value="o.key">{{ o.label }}</option>
          </select>
        </label>
        <label class="mp-field">
          <span>代理</span>
          <select v-model.number="agentFilter" class="mp-select" @change="setAgent(agentFilter)">
            <option :value="0">全部代理</option>
            <option v-for="a in agents" :key="a.id" :value="a.id">{{ a.username }}</option>
          </select>
        </label>
        <button
          v-if="agentFilter || bizFilter || daysFilter"
          class="btn-line"
          @click="agentFilter = 0; bizFilter = ''; daysFilter = 0; search()"
        >
          重置
        </button>
      </div>

      <!-- 表格 -->
      <div class="panel a-rise">
        <div class="table-wrap">
          <table class="lg-table">
            <colgroup>
              <col style="width: 178px" />
              <col style="width: 118px" />
              <col style="width: 122px" />
              <col style="width: 118px" />
              <col style="width: 126px" />
              <col style="width: 88px" />
              <col />
              <col style="width: 168px" />
            </colgroup>
            <thead>
              <tr>
                <th>发生时间</th>
                <th>代理</th>
                <th>业务类型</th>
                <th>变动金额</th>
                <th>变动后余额</th>
                <th>单价</th>
                <th>关联对象</th>
                <th>备注</th>
              </tr>
            </thead>
            <tbody>
              <template v-if="loading">
                <tr v-for="i in 5" :key="'sk' + i">
                  <td><div class="sk" :style="{ width: (128 - i * 8) + 'px', height: '12px' }"></div></td>
                  <td><div class="sk" style="width: 56px; height: 12px"></div></td>
                  <td><div class="sk" style="width: 68px; height: 19px; border-radius: 4px"></div></td>
                  <td><div class="sk" style="width: 72px; height: 12px"></div></td>
                  <td><div class="sk" style="width: 68px; height: 12px"></div></td>
                  <td><div class="sk" style="width: 42px; height: 12px"></div></td>
                  <td><div class="sk" :style="{ width: (140 - i * 12) + 'px', height: '12px' }"></div></td>
                  <td></td>
                </tr>
              </template>

              <tr v-else-if="!items.length">
                <td colspan="8">
                  <div class="empty-state">
                    <div class="es-icon">
                      <svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                           stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round">
                        <path d="M3 12h4l3-9 4 18 3-9h4" />
                      </svg>
                    </div>
                    <p class="es-title">没有符合条件的流水</p>
                    <p class="es-desc">换个关键字、业务类型或时间范围再试试</p>
                    <button
                      v-if="keyword || bizFilter || daysFilter || agentFilter"
                      class="btn-line"
                      style="margin-top: 14px"
                      @click="keyword = ''; bizFilter = ''; daysFilter = 0; agentFilter = 0; search()"
                    >
                      清除筛选
                    </button>
                  </div>
                </td>
              </tr>

              <tr v-for="r in items" v-else :key="r.id">
                <td><span class="date-line">{{ dt(r.create_time) }}</span></td>
                <td><span class="agent-name">{{ r.agent_name || '#' + r.agent_id }}</span></td>
                <td>
                  <span class="badge" :class="typeInfo(r.type).cls">{{ typeInfo(r.type).label }}</span>
                </td>
                <td>
                  <span class="amount" :class="Number(r.amount) >= 0 ? 'is-in' : 'is-out'">
                    {{ signed(r.amount) }}
                  </span>
                </td>
                <td><span class="balance">{{ money(r.balance_after) }}</span></td>
                <td>
                  <span class="unit">{{ r.unit_price == null ? '—' : '¥' + Number(r.unit_price).toFixed(2) }}</span>
                </td>
                <td>
                  <template v-if="r.ref">
                    <span class="ref-text" :title="r.ref">{{ r.ref.length > 20 ? r.ref.slice(0, 19) + '…' : r.ref }}</span>
                    <button class="icon-btn" title="复制关联编号" @click="copyRef(r.ref)">
                      <svg v-if="copiedRef !== r.ref" width="11" height="11" viewBox="0 0 24 24" fill="none"
                           stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                        <rect x="9" y="9" width="12" height="12" rx="2" />
                        <path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
                      </svg>
                      <svg v-else width="11" height="11" viewBox="0 0 24 24" fill="none"
                           stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                        <path d="m5 12 5 5L20 7" />
                      </svg>
                    </button>
                  </template>
                  <span v-else class="muted">—</span>
                </td>
                <td>
                  <span v-if="r.remark" class="remark-text" :title="r.remark">{{ r.remark }}</span>
                  <span v-else class="muted">—</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>

        <div class="table-foot">
          <span class="tf-info">共 {{ total }} 条记录</span>
          <div class="tf-right">
            <div class="pager">
              <button class="pg-btn" :disabled="page === 1" title="上一页" @click="page--; load(false)">
                <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                     stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round">
                  <path d="m15 18-6-6 6-6" />
                </svg>
              </button>
              <span class="pg-current">{{ page }}</span>
              <button
                class="pg-btn"
                :disabled="page >= flowTotalPages"
                title="下一页"
                @click="page++; load(false)"
              >
                <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                     stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round">
                  <path d="m9 18 6-6-6-6" />
                </svg>
              </button>
            </div>
            <div class="page-size">
              <button class="page-size-btn" @click.stop="showPageSize = !showPageSize">
                {{ pageSize }} / page
                <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                     stroke-width="2" stroke-linecap="round" stroke-linejoin="round"
                     :style="{ transform: showPageSize ? 'rotate(180deg)' : 'none', transition: 'transform .16s ease' }">
                  <path d="m6 9 6 6 6-6" />
                </svg>
              </button>
              <div v-if="showPageSize" class="page-size-menu">
                <button
                  v-for="n in [10, 20, 50, 100]"
                  :key="n"
                  class="page-size-item"
                  :class="{ active: pageSize === n }"
                  @click="setFlowPageSize(n)"
                >
                  {{ n }} / page
                  <svg v-if="pageSize === n" width="13" height="13" viewBox="0 0 24 24" fill="none"
                       stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M20 6 9 17l-5-5" />
                  </svg>
                </button>
              </div>
            </div>
          </div>
        </div>
      </div>
    </template>

    <!-- ══════════ 月度对账单 ══════════ -->
    <template v-if="mode === 'monthly'">
      <!-- 图表卡片 -->
      <section class="chart-card a-rise">
        <header class="cc-head">
          <div>
            <h2 class="cc-title">近 {{ monthlyMonths }} 个月发放与消耗走势</h2>
            <p class="cc-sub">柱状对比每月发放给代理的额度与代理消耗，折线追踪当月额度净增</p>
          </div>
          <div class="cc-right">
            <span class="legend"><i class="dot-green"></i>发放 {{ money(monthlyTotals.recharge) }}</span>
            <span class="legend"><i class="dot-blue"></i>消耗 {{ money(Math.abs(monthlyTotals.generate)) }}</span>
            <span class="legend"><i class="dot-orange"></i>当月净增</span>
            <div class="range-switch">
              <button :class="{ active: monthlyMonths === 6 }" @click="monthlyMonths = 6; loadMonthly()">近 6 个月</button>
              <button :class="{ active: monthlyMonths === 12 }" @click="monthlyMonths = 12; loadMonthly()">近 12 个月</button>
            </div>
          </div>
        </header>

        <div class="chart-wrap">
          <svg
            v-if="chart.rows.length"
            class="chart"
            :viewBox="`0 0 ${CHART_W} ${CHART_H}`"
            preserveAspectRatio="none"
            @mousemove="onChartMove"
            @mouseleave="onChartLeave"
          >
            <!-- 网格线 + Y 轴刻度 -->
            <g v-for="(t, i) in chart.ticks" :key="'t' + i">
              <line :x1="PAD.left" :y1="t.y" :x2="CHART_W - PAD.right" :y2="t.y"
                    stroke="#f0f0f0" stroke-width="1" />
              <text :x="PAD.left - 10" :y="t.y + 4" text-anchor="end" class="axis-text">{{ t.text }}</text>
            </g>

            <!-- 零线加深 -->
            <line :x1="PAD.left" :y1="chart.zeroY" :x2="CHART_W - PAD.right" :y2="chart.zeroY"
                  stroke="#dcdcdc" stroke-width="1" />

            <!-- 柱 -->
            <rect
              v-for="(b, i) in chart.bars"
              :key="'b' + i"
              :x="b.x" :y="b.y" :width="b.w" :height="b.h"
              :fill="b.fill" rx="1.5"
            />

            <!-- 折线 -->
            <path :d="chart.line" fill="none" stroke="#f88c13" stroke-width="2.2"
                  stroke-linecap="round" stroke-linejoin="round" />
            <!-- 折线数据点（有变动的月份加圆点，便于读数） -->
            <circle
              v-for="(p, i) in chart.points"
              :key="'p' + i"
              :cx="p.x" :cy="p.y" :r="p.active ? 3.5 : 0"
              fill="#fff" stroke="#f88c13" stroke-width="2"
            />

            <!-- hover 指示线 -->
            <line
              v-if="hoverIdx >= 0"
              :x1="hoverX" :y1="chart.zeroY - 200"
              :x2="hoverX" :y2="CHART_H - 24"
              stroke="#c4c4c4" stroke-width="1" stroke-dasharray="3 3"
            />
            <!-- hover 高亮点 -->
            <circle
              v-if="hoverRow"
              :cx="hoverX" :cy="hoverY" r="4.5"
              fill="#f88c13" stroke="#fff" stroke-width="2.2"
            />

            <!-- X 轴月份 -->
            <text
              v-for="(l, i) in chart.labels"
              :key="'l' + i"
              :x="l.x" :y="CHART_H - 12"
              text-anchor="middle" class="axis-text"
            >{{ l.text }}</text>
          </svg>
          <div v-else class="chart-empty">
            {{ monthlyLoading ? '加载中…' : '该区间暂无数据' }}
          </div>

          <!-- 悬浮详情 -->
          <div v-if="hoverRow" class="chart-tip" :style="tipStyle">
            <div class="ct-month">{{ hoverRow.month }}</div>
            <div class="ct-body">
              <div class="ct-row">
                <i class="dot-orange"></i>
                <span class="ct-label">当月净增</span>
                <span class="ct-val" :class="hoverRow.net >= 0 ? 'is-in' : 'is-out'">{{ signed(hoverRow.net) }}</span>
              </div>
              <div class="ct-row">
                <i class="dot-blue"></i>
                <span class="ct-label">代理消耗</span>
                <span class="ct-val is-out">{{ signed(hoverRow.generate) }}</span>
              </div>
              <div class="ct-row">
                <i class="dot-green"></i>
                <span class="ct-label">额度发放</span>
                <span class="ct-val" :class="hoverRow.recharge >= 0 ? 'is-in' : 'is-out'">{{ signed(hoverRow.recharge) }}</span>
              </div>
            </div>
            <div class="ct-foot">{{ hoverRow.count }} 笔变动 · 期末剩余 {{ money(hoverRow.closing) }}</div>
          </div>
        </div>
      </section>

      <!-- 对账表格 -->
      <section class="monthly-head a-rise">
        <div>
          <h2 class="mh-title">月度对账单</h2>
          <p class="mh-sub">按自然月对账 · 点击任意月份即可切至「逐笔流水」查看当月明细</p>
        </div>
        <span class="mh-count">共 {{ monthly.length }} 个对账月份</span>
      </section>

      <div class="panel a-rise">
        <div class="table-wrap">
          <table class="lg-table">
            <colgroup>
              <col style="width: 138px" />
              <col style="width: 130px" />
              <col style="width: 130px" />
              <col style="width: 130px" />
              <col style="width: 130px" />
              <col style="width: 140px" />
              <col style="width: 140px" />
              <col />
            </colgroup>
            <thead>
              <tr>
                <th>月份</th>
                <th>发放</th>
                <th>人工调账</th>
                <th>消耗</th>
                <th>退回</th>
                <th>当月净增</th>
                <th>期末剩余</th>
                <th class="col-op">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="monthlyLoading">
                <td colspan="8"><div class="table-loading">加载中…</div></td>
              </tr>
              <tr v-else-if="!monthly.length">
                <td colspan="8">
                  <div class="empty-state">
                    <div class="es-icon">
                      <svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                           stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round">
                        <rect x="3" y="4" width="18" height="17" rx="2" />
                        <path d="M8 2v4M16 2v4M3 10h18M8 15h2M14 15h2" />
                      </svg>
                    </div>
                    <p class="es-title">该区间暂无对账数据</p>
                    <p class="es-desc">等代理产生充值或制卡扣款后再查看</p>
                  </div>
                </td>
              </tr>

              <tr v-for="m in monthly" v-else :key="m.month">
                <td>
                  <button class="month-chip" @click="drillMonth(m)">
                    {{ monthLabel(m.month) }}
                    <svg width="10" height="10" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M7 17L17 7M9 7h8v8" />
                    </svg>
                  </button>
                </td>
                <td><span class="num" :class="m.recharge ? 'is-in' : 'muted'">{{ m.recharge ? signed(m.recharge) : '—' }}</span></td>
                <td><span class="num" :class="m.adjust ? '' : 'muted'">{{ m.adjust ? signed(m.adjust) : '—' }}</span></td>
                <td><span class="num" :class="m.generate ? 'is-out' : 'muted'">{{ m.generate ? signed(m.generate) : '—' }}</span></td>
                <td><span class="num" :class="m.refund ? 'is-in' : 'muted'">{{ m.refund ? signed(m.refund) : '—' }}</span></td>
                <td><span class="num strong" :class="m.net >= 0 ? 'is-in' : 'is-out'">{{ signed(m.net) }}</span></td>
                <td><span class="num strong">{{ money(m.closing) }}</span></td>
                <td class="col-op">
                  <button class="link-btn" @click="drillMonth(m)">明细</button>
                  <button class="link-btn" @click="exportMonth(m)">
                    <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
                      <path d="M7 10l5 5 5-5M12 15V3" />
                    </svg>
                    CSV
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </template>
  </div>
</template>

<style scoped>
.lg-page {
  max-width: 1400px;

  --fs-body: 14px;
  --fs-caption: 12px;
  --fs-sm: 12px;
  --fs-2xs: 11px;

  --lb-text: #1f1f1f;
  --lb-text-2: #666666;
  --lb-text-3: #8a8a8a;
  --lb-text-4: #b0b0b0;
  --lb-border: #e3e3e3;
  --lb-border-2: #eeeeee;
  --lb-fill: #0000001f;
  --lb-fill-2: #0000000f;
  --lb-fill-3: #00000008;
  --lb-fill-4: #00000004;
  --lb-bg: #ffffff;
  --lb-bg-layout: #f8f8f8;

  --lb-radius: 8px;
  --lb-radius-sm: 6px;
  --lb-radius-xs: 4px;

  font-family: "HarmonyOS Sans", -apple-system, BlinkMacSystemFont,
    "Segoe UI Variable Display", "Segoe UI", Roboto, "Helvetica Neue", Arial,
    "HarmonyOS Sans SC", "PingFang SC", "Hiragino Sans GB",
    "Microsoft YaHei UI", "Microsoft YaHei", "Source Han Sans SC",
    "Noto Sans CJK SC", ui-sans-serif, system-ui, sans-serif;
  font-feature-settings: "cv01", "tnum", "kern";
  font-variation-settings: "opsz" auto, tabular-nums;
  text-autospace: normal;
  -webkit-font-smoothing: antialiased;
  text-wrap: pretty;
  font-synthesis: style;
  color: var(--lb-text);
}

/* ══ 页头 ══ */
.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 20px;
  margin-bottom: 16px;
  flex-wrap: wrap;
}
.head-main { min-width: 0; }
.page-title {
  margin: 0;
  font-size: 24px;
  font-weight: 600;
  letter-spacing: -0.3px;
  line-height: 1.33;
  color: var(--lb-text);
}
.page-desc {
  margin: 6px 0 0;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: var(--fs-body);
  line-height: 22px;
  color: var(--lb-text-2);
}

.chip {
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 8px;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-fill-4);
  box-shadow: inset 0 0 0 1px var(--lb-fill-2);
  font-size: var(--fs-caption);
  color: var(--lb-text-2);
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, Menlo, Consolas, monospace;
  font-variant-numeric: tabular-nums;
  font-feature-settings: "tnum";
}

.head-actions { display: flex; align-items: center; gap: 8px; flex: none; }

/* 模式切换（分段控件） */
.mode-switch {
  display: flex;
  gap: 2px;
  padding: 3px;
  border-radius: 10px;
  background: #f4f4f5;
}
.mode-switch button {
  height: 28px;
  padding: 0 12px;
  border-radius: 8px;
  font-size: var(--fs-caption);
  color: var(--lb-text-2);
  cursor: pointer;
  white-space: nowrap;
  transition: background 0.15s ease, color 0.15s ease, box-shadow 0.15s ease;
}
.mode-switch button:hover:not(.active) { color: var(--lb-text); }
.mode-switch button.active {
  background: var(--lb-bg);
  color: var(--lb-text);
  font-weight: 500;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.06);
}

.btn-line {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 10px;
  border-radius: var(--radius-control);
  border: 1px solid var(--lb-border);
  background: var(--lb-bg);
  color: var(--lb-text-2);
  font-size: var(--fs-caption);
  cursor: pointer;
  transition: background var(--dur) var(--ease-standard), color var(--dur) var(--ease-standard);
}
.btn-line:hover { background: #fafafa; color: var(--lb-text); }

.btn-icon {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: var(--radius-control);
  border: 1px solid var(--lb-border);
  background: var(--lb-bg);
  color: var(--lb-text-3);
  cursor: pointer;
  transition: background var(--dur) var(--ease-standard), color var(--dur) var(--ease-standard);
}
.btn-icon:hover { background: #fafafa; color: var(--lb-text); }
.btn-icon.is-spinning svg { animation: spin 0.6s linear; }
@keyframes spin { to { transform: rotate(360deg); } }

.err-note {
  padding: 10px 14px;
  margin-bottom: 12px;
  border-radius: var(--radius-control);
  background: var(--surface-tint-danger);
  box-shadow: inset 0 0 0 1px var(--border-danger);
  font-size: var(--fs-caption);
  color: var(--danger-text);
}

/* ══ 5 张统计卡 ══ */
.stat-row {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 10px;
  margin-bottom: 12px;
}
@media (max-width: 1200px) { .stat-row { grid-template-columns: repeat(3, minmax(0, 1fr)); } }
@media (max-width: 760px) { .stat-row { grid-template-columns: repeat(2, minmax(0, 1fr)); } }

.stat-card {
  padding: 14px 16px 13px;
  border-radius: 12px;
  border: 1px solid #ebebeb;
  background: var(--lb-bg);
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}
.stat-card:hover {
  border-color: #c8e6d4;
  box-shadow: 0 1px 4px rgba(0, 134, 78, 0.06);
}

.sc-head {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: var(--lb-text-2);
}
.sc-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #00a03f;
  flex: none;
}
.sc-dot.is-off { background: #b0b0b0; }
.sc-help {
  width: 13px;
  height: 13px;
  display: inline-grid;
  place-items: center;
  border-radius: 50%;
  border: 1px solid #d4d4d4;
  color: #b0b0b0;
  font-size: 9px;
  cursor: help;
  flex: none;
}

.sc-value {
  margin-top: 8px;
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, SFMono-Regular,
    "SF Mono", Menlo, "Cascadia Code", Consolas, "Liberation Mono", monospace;
  font-size: 23px;
  font-weight: 600;
  letter-spacing: -0.5px;
  line-height: 1.15;
  color: var(--lb-text);
  font-variant-numeric: tabular-nums;
  font-feature-settings: "tnum";
}
.sc-value.is-in { color: #00864e; }
.sc-value.is-out { color: var(--lb-text); }

.sc-foot {
  margin-top: 6px;
  font-size: 11.5px;
  color: var(--lb-text-4);
  line-height: 1.4;
}

/* ══ 筛选栏 ══ */
.filter-row {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
}
.fb-search {
  display: flex;
  align-items: center;
  gap: 9px;
  flex: 1;
  min-width: 0;
  height: 40px;
  padding: 0 14px;
  background: var(--lb-bg);
  border: 1px solid var(--lb-border);
  border-radius: 10px;
  color: var(--lb-text-3);
  transition: border-color 0.15s ease;
}
.fb-search:focus-within { border-color: #cccccc; color: var(--lb-text-2); }
.fb-search input {
  flex: 1;
  min-width: 0;
  border: none;
  outline: none;
  background: transparent;
  font-size: 13px;
  color: var(--lb-text);
}
.fb-search input::placeholder { color: var(--lb-text-4); }
.fb-clear {
  flex: none;
  width: 18px;
  height: 18px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  color: var(--lb-text-3);
  background: var(--lb-fill-3);
  cursor: pointer;
}
.fb-clear:hover { background: var(--lb-fill-2); color: var(--lb-text); }

.status-tabs {
  display: flex;
  align-items: center;
  gap: 2px;
  flex: none;
  height: 40px;
  padding: 3px;
  border-radius: 10px;
  background: #f4f4f5;
}
.status-tab {
  height: 34px;
  padding: 0 13px;
  border-radius: 8px;
  font-size: 13px;
  color: var(--lb-text-2);
  cursor: pointer;
  white-space: nowrap;
  transition: background 0.15s ease, color 0.15s ease, box-shadow 0.15s ease;
}
.status-tab:hover:not(.active) { color: var(--lb-text); }
.status-tab.active {
  background: var(--lb-bg);
  color: var(--lb-text);
  font-weight: 500;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.06);
}

.more-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex: none;
  height: 40px;
  padding: 0 14px;
  border-radius: 10px;
  border: 1px solid var(--lb-border);
  background: var(--lb-bg);
  color: var(--lb-text-2);
  font-size: 13px;
  cursor: pointer;
  transition: background 0.15s ease, color 0.15s ease, border-color 0.15s ease;
}
.more-btn:hover { background: #fafafa; color: var(--lb-text); }
.more-btn.is-open { background: #f4f4f5; border-color: #e0e0e0; color: var(--lb-text); }

.more-panel {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 12px 16px;
  margin-bottom: 10px;
  background: #fafafa;
  border: 1px solid var(--lb-border-2);
  border-radius: 10px;
  flex-wrap: wrap;
}
.mp-field {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--lb-text-3);
}
.mp-select {
  height: 30px;
  padding: 0 8px;
  border: 1px solid var(--lb-border);
  border-radius: 6px;
  background: var(--lb-bg);
  font-size: 12px;
  color: var(--lb-text);
  outline: none;
  cursor: pointer;
  max-width: 200px;
}

/* ══ 图表卡片 ══ */
.chart-card {
  padding: 16px 18px 10px;
  margin-bottom: 16px;
  border-radius: 12px;
  border: 1px solid var(--lb-border-2);
  background: var(--lb-bg);
}
.cc-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}
.cc-title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--lb-text);
}
.cc-sub {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--lb-text-3);
}
.cc-right {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
  flex: none;
}
.legend {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: var(--lb-text-2);
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, Menlo, Consolas, monospace;
  font-variant-numeric: tabular-nums;
}
.legend i {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex: none;
}
.dot-green { background: #00a03f; }
.dot-blue { background: #2563eb; }
.dot-orange { background: #f88c13; }

.range-switch {
  display: flex;
  gap: 2px;
  padding: 2px;
  border-radius: 8px;
  background: #f4f4f5;
}
.range-switch button {
  height: 24px;
  padding: 0 10px;
  border-radius: 6px;
  font-size: 11.5px;
  color: var(--lb-text-2);
  cursor: pointer;
}
.range-switch button.active {
  background: var(--lb-bg);
  color: var(--lb-text);
  font-weight: 500;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.05);
}

.chart-wrap {
  position: relative;
  width: 100%;
  height: 340px;
}
.chart {
  width: 100%;
  height: 100%;
  display: block;
  overflow: hidden;
  cursor: crosshair;
}
.axis-text {
  font-size: 11px;
  fill: #9a9a9a;
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, Menlo, Consolas, monospace;
}
.chart-empty {
  height: 100%;
  display: grid;
  place-items: center;
  font-size: 13px;
  color: var(--lb-text-4);
}

/* 悬浮详情 */
.chart-tip {
  position: absolute;
  z-index: 20;
  width: 190px;
  padding: 11px 13px 10px;
  border-radius: 10px;
  background: var(--lb-bg);
  border: 1px solid #e8e8e8;
  box-shadow: 0 6px 20px rgba(0, 0, 0, 0.1), 0 2px 6px rgba(0, 0, 0, 0.05);
  pointer-events: none;
  animation: tip-in 0.12s ease-out;
}
@keyframes tip-in {
  from { opacity: 0; transform: translateY(-3px); }
  to { opacity: 1; transform: translateY(0); }
}

.ct-month {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--lb-text);
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, Menlo, Consolas, monospace;
  padding-bottom: 8px;
  border-bottom: 1px solid #f0f0f0;
}

.ct-body {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 8px 0 7px;
}
.ct-row {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
}
.ct-row i {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex: none;
}
.ct-label {
  color: var(--lb-text-2);
  flex: 1;
  min-width: 0;
}
.ct-val {
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, Menlo, Consolas, monospace;
  font-variant-numeric: tabular-nums;
  font-weight: 600;
  color: var(--lb-text);
  flex: none;
}
.ct-val.is-in { color: #00864e; }
.ct-val.is-out { color: var(--lb-text); }

.ct-foot {
  font-size: 11px;
  color: var(--lb-text-4);
  padding-top: 7px;
  border-top: 1px solid #f0f0f0;
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, Menlo, Consolas, monospace;
  font-variant-numeric: tabular-nums;
}

/* ══ 月度对账单标题 ══ */
.monthly-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 10px;
  flex-wrap: wrap;
}
.mh-title {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
  color: var(--lb-text);
}
.mh-sub {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--lb-text-3);
}
.mh-count { font-size: 12px; color: var(--lb-text-3); flex: none; }

/* ══ 表格 ══ */
.panel {
  background: var(--lb-bg);
  border: 1px solid var(--lb-border-2);
  border-radius: 12px;
  overflow: hidden;
}
.table-wrap { overflow-x: auto; }

.lg-table {
  width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
  font-size: var(--fs-body);
  line-height: 20px;
}
.lg-table thead th {
  height: 40px;
  padding: 0 14px;
  text-align: left;
  font-size: 13px;
  font-weight: 500;
  color: var(--lb-text-2);
  background: #fafafa;
  border-bottom: 1px solid #e8e8e8;
  white-space: nowrap;
}
.lg-table thead th.col-op { text-align: right; padding-right: 18px; }
.lg-table tbody td {
  overflow: hidden;
  text-overflow: ellipsis;
  padding: 12px 14px;
  border-bottom: 1px solid #0000000a;
  white-space: nowrap;
  vertical-align: middle;
  color: var(--lb-text);
  line-height: 20px;
}
.lg-table tbody tr:last-child td { border-bottom: none; }
.lg-table tbody tr { transition: background var(--dur) var(--ease-standard); }
.lg-table tbody tr:hover { background: #00000008; }
.lg-table tbody td.col-op { text-align: right; padding-right: 18px; }

.date-line {
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, SFMono-Regular,
    "SF Mono", Menlo, "Cascadia Code", Consolas, "Liberation Mono", monospace;
  font-size: 12.5px;
  color: var(--lb-text-2);
  font-variant-numeric: tabular-nums;
  font-feature-settings: "tnum";
}
.agent-name { font-size: 13px; font-weight: 500; color: var(--lb-text); }
.muted { color: var(--lb-text-4); }

.amount, .balance, .unit, .num {
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, SFMono-Regular,
    "SF Mono", Menlo, "Cascadia Code", Consolas, "Liberation Mono", monospace;
  font-variant-numeric: tabular-nums;
  font-feature-settings: "tnum";
  letter-spacing: 0;
}
.amount { font-size: 13px; font-weight: 600; }
.amount.is-in { color: #00864e; }
.amount.is-out { color: var(--lb-text); }
.balance { font-size: 12.5px; color: var(--lb-text-2); }
.unit { font-size: 12.5px; color: var(--lb-text-3); }
.num { font-size: 12.5px; color: var(--lb-text); }
.num.is-in { color: #00864e; }
.num.is-out { color: var(--lb-text); }
.num.strong { font-weight: 600; }
.num.muted { color: var(--lb-text-4); }

.ref-text {
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, SFMono-Regular,
    "SF Mono", Menlo, "Cascadia Code", Consolas, "Liberation Mono", monospace;
  font-size: 12px;
  color: var(--lb-text-2);
  vertical-align: middle;
}
.icon-btn {
  display: inline-grid;
  place-items: center;
  width: 20px;
  height: 20px;
  margin-left: 4px;
  border-radius: 4px;
  color: var(--lb-text-4);
  cursor: pointer;
  vertical-align: middle;
  opacity: 0;
  transition: opacity 0.15s ease, background 0.15s ease, color 0.15s ease;
}
.lg-table tbody tr:hover .icon-btn { opacity: 0.8; }
.icon-btn:hover { opacity: 1 !important; background: var(--lb-fill-3); color: var(--lb-text); }

.remark-text {
  display: inline-block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  vertical-align: middle;
  font-size: 12.5px;
  color: var(--lb-text-2);
}

/* 徽章 */
.badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 20px;
  padding: 0 7px;
  border-radius: var(--lb-radius-xs);
  font-size: var(--fs-caption);
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
}
.badge.is-ok {
  background: #f8fbf1;
  box-shadow: inset 0 0 0 1px #d4eccc;
  color: #00864e;
}
.badge.is-info {
  background: #f8f9ff;
  box-shadow: inset 0 0 0 1px #d7e6ff;
  color: #0060cc;
}
.badge.is-warn {
  background: #fff8f3;
  box-shadow: inset 0 0 0 1px #ffe1b3;
  color: #d78f00;
}
.badge.is-idle {
  background: var(--lb-fill-4);
  box-shadow: inset 0 0 0 1px var(--lb-fill-2);
  color: var(--lb-text-2);
}

/* ══ 代理对账 ══ */
.range-only {
  display: flex;
  align-items: center;
  gap: 12px;
}
.ro-label {
  font-size: 12.5px;
  color: var(--lb-text-3);
  white-space: nowrap;
}
.ro-hint {
  margin-left: auto;
  font-size: 11.5px;
  color: var(--lb-text-4);
}

.agent-count {
  margin-left: 7px;
  font-size: 11px;
  color: var(--lb-text-4);
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, Menlo, Consolas, monospace;
  font-variant-numeric: tabular-nums;
}

.num.big {
  font-size: 13px;
  color: var(--lb-text);
}

/* 合计行 */
.lg-table tfoot td {
  height: 46px;
  padding: 0 14px;
  background: #fafafa;
  border-top: 1px solid #e8e8e8;
  font-size: 13px;
  font-weight: 600;
  color: var(--lb-text);
  white-space: nowrap;
}
.lg-table tfoot td.col-op { text-align: right; padding-right: 18px; }

/* 月份芯片 */
.month-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 24px;
  padding: 0 8px;
  border-radius: var(--lb-radius-sm);
  border: 1px solid var(--lb-border);
  background: var(--lb-bg);
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, Menlo, Consolas, monospace;
  font-size: 12px;
  color: var(--lb-text);
  cursor: pointer;
  transition: background 0.15s ease, border-color 0.15s ease;
}
.month-chip:hover { background: #f4f4f5; border-color: #d8d8d8; }

.link-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 24px;
  padding: 0 7px;
  border-radius: var(--lb-radius-sm);
  font-size: 12px;
  color: var(--lb-text-2);
  cursor: pointer;
  transition: background 0.15s ease, color 0.15s ease;
}
.link-btn:hover { background: var(--lb-fill-3); color: var(--lb-text); }

/* 骨架 / 空态 / 加载 */
.sk {
  background: var(--lb-fill-3);
  border-radius: 4px;
  animation: sk-shimmer 1.4s ease-in-out infinite;
}
@keyframes sk-shimmer {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.45; }
}

.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 52px 20px 56px;
  text-align: center;
}
.es-icon {
  display: grid;
  place-items: center;
  width: 52px;
  height: 52px;
  border-radius: 10px;
  background: var(--lb-fill-4);
  box-shadow: inset 0 0 0 1px var(--lb-fill-2);
  color: var(--lb-text-4);
}
.es-title {
  margin: 14px 0 0;
  font-size: var(--fs-body);
  font-weight: 500;
  color: var(--lb-text-2);
}
.es-desc {
  margin: 5px 0 0;
  font-size: var(--fs-caption);
  color: var(--lb-text-3);
  max-width: 340px;
  line-height: 1.6;
}
.table-loading {
  padding: 40px 0;
  text-align: center;
  font-size: 13px;
  color: var(--lb-text-4);
}

/* 表尾 */
.table-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 11px 16px;
  border-top: 1px solid var(--lb-fill-2);
  flex-wrap: wrap;
}
.tf-info { font-size: var(--fs-caption); color: var(--lb-text-3); }
.tf-right { display: flex; align-items: center; gap: 12px; }

.pager { display: flex; align-items: center; gap: 4px; }
/* 左右翻页按钮：明确描边 + 深色图标 */
.pg-btn {
  width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  flex: none;
  border-radius: var(--radius-control);
  border: none;
  background: transparent;
  color: var(--text-tertiary);
  cursor: pointer;
  transition: background 0.12s ease, color 0.12s ease;
}
.pg-btn:hover:not(:disabled) {
  background: #f2f2f3;
  border-color: #cccccc;
  color: #000;
}
.pg-btn:disabled {
  color: #7a7a7a;
  border-color: #dcdcdc;
  background: #f7f7f7;
  cursor: not-allowed;
}

/* 数字页码 */
.pg-current {
  min-width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  flex: none;
  border-radius: var(--radius-control);
  background: var(--surface-sunken);
  color: var(--text-primary);
  font-size: var(--fs-caption);
  font-weight: 500;
}
/* 每页条数（自定义浮层，同代理端） */
.page-size {
  position: relative;
  flex: none;
}
.page-size-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 34px;
  padding: 0 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: 13px;
  color: var(--text-secondary);
  cursor: pointer;
  white-space: nowrap;
  transition: background 0.12s ease, border-color 0.12s ease, color 0.12s ease;
}
.page-size-btn:hover {
  background: #fafafa;
  border-color: #d6d6d6;
  color: var(--lb-text);
}

/* 向上弹出（分页在页面底部） */
.page-size-menu {
  position: absolute;
  right: 0;
  bottom: calc(100% + 6px);
  z-index: 40;
  width: 106px;
  padding: 4px;
  border-radius: 8px;
  background: var(--lb-bg);
  border: 1px solid #ececec;
  box-shadow: 0 6px 18px rgba(0, 0, 0, 0.09), 0 1px 4px rgba(0, 0, 0, 0.05);
}

.page-size-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 4px;
  width: 100%;
  height: 30px;
  padding: 0 8px;
  border-radius: 5px;
  font-size: var(--fs-caption);
  color: var(--lb-text-2);
  cursor: pointer;
  transition: background 0.1s ease, color 0.1s ease;
}
.page-size-item:hover { background: #f4f4f5; color: var(--lb-text); }
.page-size-item.active {
  color: var(--lb-text);
  font-weight: 500;
}
.page-size-item.active svg { color: #00864e; flex: none; }

@media (max-width: 1200px) {
  .lg-table { min-width: 1080px; }
}
@media (max-width: 800px) {
  .filter-row { flex-wrap: wrap; }
  .fb-search { flex: 1 1 100%; }
  .status-tabs { flex-wrap: wrap; height: auto; }
  .more-btn { width: 100%; justify-content: center; }
}
</style>