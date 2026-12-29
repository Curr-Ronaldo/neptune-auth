<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api, type LedgerReconciliation, type LedgerReconciliationRow, type LedgerScopeAgent } from '../api'
import { toastError, toastSuccess } from '../composables/useToast'
import { money } from '../utils/money'
import TrendChart from '../components/charts/TrendChart.vue'

const route = useRoute()
const router = useRouter()

const loading = ref(true)
const period = ref(currentMonth())
const agentFilter = ref<number | 'all'>('all')
const scopeAgents = ref<LedgerScopeAgent[]>([])
const data = ref<LedgerReconciliation | null>(null)
const months = ref(6)

const thisMonth = currentMonth()
const isAll = computed(() => period.value === 'all')
const summary = computed(() => data.value?.summary)
const rows = computed(() => data.value?.items || [])
const trend = computed(() => data.value?.trend || [])
const trendLabels = computed(() => trend.value.map((x) => x.label || `${Number(x.month.slice(5))}月`))
const trendClosing = computed(() => trend.value.map((x) => Number(x.closing) || 0))
const periodText = computed(() => isAll.value ? '全部时间' : period.value)
const rangeText = computed(() => {
  const d = data.value
  if (!d) return ''
  if (d.from && d.to) return `${d.from} ~ ${d.to}`
  return d.label || '全部时间'
})
const residual = computed(() => Number(summary.value?.residual) || 0)
const hasResidual = computed(() => Math.abs(residual.value) > 0.005)
const canNext = computed(() => !isAll.value && period.value < thisMonth)

function currentMonth() {
  const d = new Date()
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`
}

const signed = (v: number | undefined) => {
  const n = Number(v) || 0
  return `${n >= 0 ? '+' : '-'}${money(Math.abs(n))}`
}
const queryText = (v: unknown) => Array.isArray(v) ? String(v[0] ?? '') : (v == null ? '' : String(v))

function shiftMonth(value: string, delta: number) {
  const [y, m] = value.split('-').map(Number)
  const d = new Date(y, m - 1 + delta, 1)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`
}

async function loadScope() {
  try {
    const res = await api.get<{ items: LedgerScopeAgent[] }>('/api/v1/agent/ledger/scope')
    scopeAgents.value = res.items || []
  } catch {
    scopeAgents.value = []
  }
}

function applyRouteQuery() {
  const p = queryText(route.query.period)
  if (p) period.value = p
  const aid = Number(queryText(route.query.agent_id))
  if (aid && scopeAgents.value.some((a) => a.id === aid)) {
    agentFilter.value = aid
  }
}

async function load() {
  loading.value = true
  try {
    const qs = new URLSearchParams()
    qs.set('scope', 'line')
    qs.set('period', period.value)
    qs.set('months', String(months.value))
    if (agentFilter.value !== 'all') qs.set('agent_id', String(agentFilter.value))
    const res = await api.get<LedgerReconciliation>(`/api/v1/agent/ledger/reconciliation?${qs}`)
    data.value = res
  } catch (e: any) {
    toastError(e?.message || '加载失败')
  } finally {
    loading.value = false
  }
}

function setMonth(offset: number) {
  period.value = shiftMonth(thisMonth, offset)
  load()
}

function setAll() {
  period.value = 'all'
  load()
}

function prevMonth() {
  if (isAll.value) return
  period.value = shiftMonth(period.value, -1)
  load()
}

function nextMonth() {
  if (!canNext.value) return
  period.value = shiftMonth(period.value, 1)
  load()
}

function changeAgent() {
  load()
}

function goLedger(row?: LedgerReconciliationRow) {
  const query: Record<string, string> = {}
  const agentId = row?.agent_id ?? (agentFilter.value !== 'all' ? agentFilter.value : null)
  if (agentId) query.agent_id = String(agentId)
  if (data.value?.from) query.from = data.value.from
  if (data.value?.to) query.to = data.value.to
  router.push({ path: '/agent_panel/ledger', query })
}

function exportCsv() {
  if (!rows.value.length) {
    toastError('当前没有可导出的数据')
    return
  }
  const head = ['代理', '身份', '期初余额', '本期入账', '本期出账', '净变动', '期末余额', '流水差', '当前余额', '较期末', '笔数', '最后变动']
  const body = rows.value.map((r) => {
    const roles = [
      r.is_self ? '本人' : '',
      r.is_top ? '总代理' : (r.is_leader ? '队长' : '下级'),
    ].filter(Boolean).join('/')
    return [
      r.username,
      roles,
      r.opening,
      r.increase,
      r.decrease,
      r.net,
      r.closing,
      r.residual,
      r.balance,
      r.difference,
      r.count,
      (r.last_time || '').replace('T', ' ').slice(0, 19),
    ]
  })
  const csv = [head, ...body]
    .map((r) => r.map((v) => `"${String(v ?? '').replace(/"/g, '""')}"`).join(','))
    .join('\n')
  const blob = new Blob(['\ufeff' + csv], { type: 'text/csv;charset=utf-8' })
  const a = document.createElement('a')
  a.href = URL.createObjectURL(blob)
  a.download = `agent-reconciliation-${period.value}.csv`
  a.click()
  URL.revokeObjectURL(a.href)
  toastSuccess('已导出 CSV')
}

onMounted(async () => {
  await loadScope()
  applyRouteQuery()
  await load()
})
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="head-main">
        <span class="head-mark">
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <rect x="4" y="3" width="16" height="18" rx="3" />
            <path d="M8 7h8M8 11h2M12 11h4M8 15h2M12 15h4" />
          </svg>
        </span>
        <div class="hero-copy">
          <div class="hero-eyebrow"><span class="hero-pulse"></span> AGENT RECONCILIATION</div>
          <h1 class="a-title">代理对账</h1>
          <p class="hero-sub">总代理看整条线，下级队长看自己的子树；期初 + 本期入账 - 本期出账 = 期末。</p>
        </div>
      </div>
      <div class="head-actions">
        <span class="scope-chip"><i class="live-dot"></i>{{ summary?.agent_count || 0 }} 位代理</span>
        <button class="btn btn-outline btn-sm" @click="exportCsv">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10l5 5 5-5M12 15V3" />
          </svg>
          导出 CSV
        </button>
        <button class="btn btn-outline btn-icon" title="刷新" @click="load">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 12a9 9 0 1 1-3-6.7M21 3v6h-6" />
          </svg>
        </button>
      </div>
    </header>

    <section class="toolbar">
      <div class="period-switch">
        <button class="period-arrow" aria-label="上个月" :disabled="isAll" @click="prevMonth">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="m15 18-6-6 6-6" />
          </svg>
        </button>
        <button class="period-current" @click="setMonth(0)">{{ periodText }}</button>
        <button class="period-arrow" aria-label="下个月" :disabled="!canNext" @click="nextMonth">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="m9 18 6-6-6-6" />
          </svg>
        </button>
      </div>

      <div class="quick-periods">
        <button :class="{ active: period === thisMonth }" @click="setMonth(0)">本月</button>
        <button :class="{ active: period === shiftMonth(thisMonth, -1) }" @click="setMonth(-1)">上月</button>
        <button :class="{ active: isAll }" @click="setAll">全部</button>
      </div>

      <select v-model="agentFilter" class="filter-select" aria-label="代理范围" @change="changeAgent">
        <option value="all">全部代理</option>
        <option v-for="a in scopeAgents" :key="a.id" :value="a.id">
          {{ a.username }}{{ a.is_self ? '（本人）' : '' }}{{ !a.is_top && a.is_leader ? ' · 队长' : '' }}
        </option>
      </select>

      <span class="toolbar-note">{{ rangeText }} · 共 {{ summary?.count || 0 }} 笔</span>
    </section>

    <section class="stat-grid">
      <div class="stat-card">
        <div class="stat-label"><i class="dot"></i>期初余额</div>
        <div class="stat-value">{{ money(summary?.opening) }}</div>
        <div class="stat-foot">{{ rangeText }}</div>
      </div>
      <div class="stat-card is-in">
        <div class="stat-label"><i class="dot is-green"></i>本期入账</div>
        <div class="stat-value is-green">{{ signed(summary?.increase) }}</div>
        <div class="stat-foot">充值 + 划拨 + 分润 + 退回 + 调账增加</div>
      </div>
      <div class="stat-card">
        <div class="stat-label"><i class="dot is-red"></i>本期出账</div>
        <div class="stat-value">-{{ money(summary?.decrease) }}</div>
        <div class="stat-foot">制卡 + 划拨下级 + 恢复 + 调账减少</div>
      </div>
      <div class="stat-card">
        <div class="stat-label"><i class="dot"></i>净变动</div>
        <div class="stat-value" :class="Number(summary?.net) >= 0 ? 'is-green' : 'is-red'">{{ signed(summary?.net) }}</div>
        <div class="stat-foot">共 {{ summary?.count || 0 }} 笔</div>
      </div>
      <div class="stat-card is-in">
        <div class="stat-label"><i class="dot is-green"></i>期末余额</div>
        <div class="stat-value">{{ money(summary?.closing) }}</div>
        <div class="stat-foot">{{ hasResidual ? `流水差 ${money(residual)}` : '期初 + 入账 - 出账' }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label"><i class="dot"></i>当前范围余额</div>
        <div class="stat-value">{{ money(summary?.balance) }}</div>
        <div class="stat-foot">{{ summary?.agent_count || 0 }} 位代理实时余额合计</div>
      </div>
    </section>

    <section v-if="hasResidual" class="diff-banner">
      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
        <path d="M12 9v4M12 17h.01" />
        <path d="M10.3 3.9 2.6 17.2A2 2 0 0 0 4.3 20h15.4a2 2 0 0 0 1.7-2.8L13.7 3.9a2 2 0 0 0-3.4 0Z" />
      </svg>
      <div>
        <strong>流水金额与期末余额存在 {{ money(residual) }} 差额</strong>
        <span>部分历史流水的变动后余额与相邻记录不连续，常见于历史人工调账或并发写入未记流水；新的调账已补记流水，可按代理继续核对。</span>
      </div>
    </section>

    <section class="card chart-card">
      <div class="section-head">
        <div>
          <div class="eyebrow">TREND</div>
          <h2>近 {{ data?.months || months }} 个月余额趋势</h2>
          <p>期末余额按月汇总，悬停查看明细。</p>
        </div>
        <div class="chart-legend">
          <span><i class="legend-dot primary"></i>期末余额</span>
        </div>
      </div>
      <TrendChart
        :values="trendClosing"
        :labels="trendLabels"
        primary-label="期末余额"
        unit=" 元"
        :height="230"
        tone="blue"
        force-line
      />
    </section>

    <section class="card table-card">
      <div class="section-head">
        <div>
          <div class="eyebrow">DETAIL</div>
          <h2>对账明细</h2>
          <p>按代理拆分，点击“查看流水”自动带上当前代理和日期。</p>
        </div>
        <span class="chip chip-plain">共 {{ rows.length }} 位</span>
      </div>

      <div class="table-wrap">
        <table class="table recon-table">
          <thead>
            <tr>
              <th style="width: 170px">代理</th>
              <th style="width: 120px">身份</th>
              <th class="num" style="width: 115px">期初余额</th>
              <th class="num" style="width: 115px">本期入账</th>
              <th class="num" style="width: 115px">本期出账</th>
              <th class="num" style="width: 115px">净变动</th>
              <th class="num" style="width: 115px">期末余额</th>
              <th class="num" style="width: 100px">流水差</th>
              <th class="num" style="width: 115px">当前余额</th>
              <th class="num" style="width: 70px">笔数</th>
              <th style="width: 150px">最后变动</th>
              <th style="width: 90px">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading">
              <td colspan="12"><div class="skeleton" style="height: 44px; margin: 6px 0"></div></td>
            </tr>
            <tr v-else-if="!rows.length">
              <td colspan="12"><div class="table-empty">当前范围没有对账数据</div></td>
            </tr>
            <tr v-for="r in rows" :key="r.agent_id">
              <td>
                <div class="agent-cell">
                  <span class="agent-name">{{ r.username }}</span>
                  <span v-if="r.is_self" class="mini-badge is-self">本人</span>
                </div>
              </td>
              <td>
                <div class="role-badges">
                  <span v-if="r.is_top" class="role-badge is-top">总代理</span>
                  <span v-else-if="r.is_leader" class="role-badge is-leader">队长</span>
                  <span v-else class="role-badge">下级</span>
                  <span v-if="r.depth > 0" class="depth-text">L{{ r.depth }}</span>
                </div>
              </td>
              <td class="num mono">{{ money(r.opening) }}</td>
              <td class="num mono is-up">+{{ money(r.increase) }}</td>
              <td class="num mono">-{{ money(r.decrease) }}</td>
              <td class="num mono" :class="Number(r.net) >= 0 ? 'is-up' : 'is-down'">{{ signed(r.net) }}</td>
              <td class="num mono strong">{{ money(r.closing) }}</td>
              <td class="num mono" :class="{ 'is-warn': Math.abs(Number(r.residual) || 0) > 0.005 }" :title="Math.abs(Number(r.residual) || 0) > 0.005 ? `流水金额与期末余额差额 ${money(r.residual)}` : ''">
                {{ money(r.residual) }}
              </td>
              <td class="num mono">
                {{ money(r.balance) }}
              </td>
              <td class="num mono">{{ r.count }}</td>
              <td><span class="muted mono">{{ (r.last_time || '').replace('T', ' ').slice(0, 19) || '—' }}</span></td>
              <td><button class="link-btn" @click="goLedger(r)">查看流水</button></td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <p class="footnote">对账口径：期初 + 本期入账 - 本期出账 = 期末；团队合计中，上下级划拨一进一出自动抵消，个人行仍保留划拨记录。</p>
  </div>
</template>

<style scoped>
.page {
  display: flex;
  flex-direction: column;
  gap: 14px;
  width: 100%;
  max-width: 1500px;
  margin: 0 auto;
}

.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.head-main {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.head-mark {
  width: 42px;
  height: 42px;
  border-radius: 13px;
  display: grid;
  place-items: center;
  flex: none;
  color: #fff;
  background: linear-gradient(135deg, var(--accent-blue), color-mix(in srgb, var(--accent-blue) 55%, var(--accent-green)));
  box-shadow: 0 8px 20px color-mix(in srgb, var(--accent-blue) 24%, transparent);
}

.eyebrow {
  margin-bottom: 4px;
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.14em;
  color: var(--text-tertiary);
}

.page-title {
  margin: 0 0 4px;
  font-size: var(--fs-title);
  font-weight: 600;
  letter-spacing: -0.3px;
}

.page-desc {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  line-height: 1.5;
}

.head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
}

.scope-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 30px;
  padding: 0 10px;
  border: 1px solid var(--border-subtle);
  border-radius: 999px;
  background: var(--bg-container);
  font-size: var(--fs-caption);
  color: var(--text-secondary);
  white-space: nowrap;
}

.live-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--accent-green);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--accent-green) 16%, transparent);
}

.toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  padding: 10px 12px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-card);
  background: var(--bg-container);
}

.period-switch,
.quick-periods {
  display: flex;
  align-items: center;
  gap: 2px;
  padding: 3px;
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}

.period-arrow {
  width: 26px;
  height: 26px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
}

.period-arrow:hover:not(:disabled) {
  background: var(--fill-hover);
  color: var(--text-primary);
}

.period-arrow:disabled {
  opacity: 0.35;
}

.period-current {
  height: 26px;
  padding: 0 12px;
  border-radius: var(--radius-small);
  background: var(--bg-container);
  color: var(--text-primary);
  font-size: var(--fs-caption);
  font-weight: 600;
  box-shadow: var(--shadow-seg);
}

.quick-periods button {
  height: 26px;
  padding: 0 10px;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
  font-size: var(--fs-caption);
}

.quick-periods button:hover:not(.active) {
  color: var(--text-secondary);
}

.quick-periods button.active {
  background: var(--bg-container);
  color: var(--text-primary);
  font-weight: 500;
  box-shadow: var(--shadow-seg);
}

.filter-select {
  height: 34px;
  min-width: 150px;
  max-width: 100%;
  padding: 0 28px 0 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  color: var(--text-primary);
  font-size: var(--fs-caption);
  outline: none;
  cursor: pointer;
}

.filter-select:focus {
  border-color: var(--border-strong);
}

.toolbar-note {
  margin-left: auto;
  font-size: var(--fs-small);
  color: var(--text-tertiary);
  white-space: nowrap;
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 10px;
}

.stat-card {
  min-width: 0;
  padding: 14px 15px 15px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-card);
  background: var(--bg-container);
}

.stat-card.is-in {
  border-color: var(--border-success-soft);
}

.stat-label {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 8px;
  font-size: var(--fs-small);
  color: var(--text-tertiary);
  white-space: nowrap;
}

.dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--border-strong);
  flex: none;
}

.dot.is-green {
  background: var(--accent-green);
}

.dot.is-red {
  background: var(--danger);
}

.stat-value {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 21px;
  font-weight: 700;
  line-height: 1.2;
  letter-spacing: -0.5px;
  font-variant-numeric: tabular-nums;
  color: var(--text-primary);
}

.stat-value.is-green {
  color: var(--success-text);
}

.stat-value.is-red {
  color: var(--danger-text);
}

.stat-foot {
  margin-top: 6px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 11px;
  color: var(--text-tertiary);
}

.diff-banner {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  padding: 10px 12px;
  border: 1px solid color-mix(in srgb, var(--warning) 35%, var(--border));
  border-radius: var(--radius-card);
  background: color-mix(in srgb, var(--warning-bg) 65%, var(--bg-container));
  color: var(--text-secondary);
  font-size: var(--fs-caption);
  line-height: 1.55;
}

.diff-banner svg {
  flex: none;
  margin-top: 2px;
  color: var(--warning-text);
}

.diff-banner strong {
  display: block;
  margin-bottom: 1px;
  color: var(--warning-text);
}

.card {
  padding: 14px 16px 12px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-card);
  background: var(--bg-container);
}

.section-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
}

.section-head h2 {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  letter-spacing: -0.2px;
}

.section-head p {
  margin: 4px 0 0;
  font-size: var(--fs-small);
  color: var(--text-tertiary);
}

.chart-legend {
  display: flex;
  align-items: center;
  gap: 12px;
  flex: none;
  font-size: var(--fs-small);
  color: var(--text-tertiary);
  white-space: nowrap;
}

.legend-dot {
  display: inline-block;
  width: 7px;
  height: 7px;
  margin-right: 5px;
  border-radius: 50%;
}

.legend-dot.primary {
  background: var(--accent-blue);
}

.table-card {
  padding-bottom: 8px;
}

.table-wrap {
  overflow-x: auto;
  margin: 0 -2px;
}

.table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--fs-caption);
}

.table th {
  padding: 8px;
  border-bottom: 1px solid var(--border-subtle);
  color: var(--text-tertiary);
  font-size: 11px;
  font-weight: 500;
  text-align: left;
  white-space: nowrap;
}

.table td {
  padding: 10px 8px;
  border-bottom: 1px solid var(--border-subtle);
  vertical-align: middle;
  white-space: nowrap;
}

.table tbody tr:last-child td {
  border-bottom: none;
}

.table .num {
  text-align: right;
}

.agent-cell {
  display: flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
}

.agent-name {
  max-width: 130px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12.5px;
  font-weight: 500;
  color: var(--text-primary);
}

.mini-badge,
.role-badge {
  display: inline-flex;
  align-items: center;
  flex: none;
  height: 17px;
  padding: 0 5px;
  border-radius: 4px;
  font-size: 10px;
  font-weight: 500;
  white-space: nowrap;
}

.mini-badge.is-self {
  background: var(--surface-tint-blue);
  color: var(--accent-blue);
}

.role-badges {
  display: flex;
  align-items: center;
  gap: 5px;
}

.role-badge {
  background: var(--surface-subtle);
  color: var(--text-secondary);
}

.role-badge.is-top {
  background: color-mix(in srgb, var(--accent-green) 12%, transparent);
  color: var(--success-text);
}

.role-badge.is-leader {
  background: var(--surface-tint-blue);
  color: var(--accent-blue);
}

.depth-text {
  font-size: 10px;
  color: var(--text-tertiary);
  font-variant-numeric: tabular-nums;
}

.mono {
  font-variant-numeric: tabular-nums;
}

.muted {
  color: var(--text-tertiary);
  font-size: 11.5px;
}

.strong {
  font-weight: 600;
  color: var(--text-primary);
}

.is-up {
  color: var(--success-text);
}

.is-down {
  color: var(--text-primary);
}

.is-warn {
  color: var(--warning-text);
}

.link-btn {
  padding: 0;
  color: var(--accent-blue);
  font-size: var(--fs-caption);
  font-weight: 500;
  white-space: nowrap;
}

.link-btn:hover {
  text-decoration: underline;
}

.table-empty {
  padding: 34px 0;
  text-align: center;
  color: var(--text-tertiary);
  font-size: var(--fs-caption);
}

.skeleton {
  border-radius: 8px;
  background: linear-gradient(90deg, var(--surface-subtle) 25%, var(--fill-hover) 37%, var(--surface-subtle) 63%);
  background-size: 400% 100%;
  animation: shimmer 1.4s infinite;
}

@keyframes shimmer {
  0% { background-position: 100% 50%; }
  100% { background-position: 0 50%; }
}

.footnote {
  margin: 0;
  font-size: 11px;
  line-height: 1.6;
  color: var(--text-tertiary);
}

@media (max-width: 1280px) {
  .stat-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

@media (max-width: 760px) {
  .stat-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .toolbar-note {
    width: 100%;
    margin-left: 0;
  }

  .filter-select {
    width: 180px;
    max-width: 100%;
  }

  .section-head {
    flex-wrap: wrap;
  }
}
</style>
