<script setup lang="ts">
import { copyWithToast } from '../utils/clipboard'
import { money } from '../utils/money'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api, type AgentInfo, type LedgerItem, type LedgerScopeAgent, type LedgerSummary, type PageResult } from '../api'
import { toastError, toastSuccess } from '../composables/useToast'

const props = defineProps<{ agent?: AgentInfo | null }>()
const route = useRoute()
const router = useRouter()

const loading = ref(true)
const items = ref<LedgerItem[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const keyword = ref('')
const filterBiz = ref<string>('')
const filterDays = ref<'1' | '7' | '30' | 'all'>('all')
const filterFrom = ref('')
const filterTo = ref('')
const filterAgentId = ref<number | 'all'>('all')
const scopeAgents = ref<LedgerScopeAgent[]>([])
const showPageSize = ref(false)
const showBizMenu = ref(false)
const bizSelectRef = ref<HTMLElement | null>(null)

const emptySummary = (): LedgerSummary => ({
  opening: 0,
  increase: 0,
  decrease: 0,
  net: 0,
  closing: 0,
  balance: 0,
  difference: 0,
  residual: 0,
  count: 0,
  agent_count: 0,
  recharge: 0,
  generate: 0,
  refund: 0,
  resume: 0,
  share: 0,
  transfer_in: 0,
  transfer_out: 0,
  adjust: 0,
})
const summary = ref<LedgerSummary>(emptySummary())

const signed = (v: number | undefined) => {
  const n = Number(v) || 0
  return `${n >= 0 ? '+' : '-'}${money(Math.abs(n))}`
}

const totalPages = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)))

const pageNumbers = computed(() => {
  const arr: (number | '...')[] = []
  const tp = totalPages.value
  const cur = page.value
  if (tp <= 7) {
    for (let i = 1; i <= tp; i++) arr.push(i)
    return arr
  }
  arr.push(1)
  if (cur > 3) arr.push('...')
  for (let i = Math.max(2, cur - 1); i <= Math.min(tp - 1, cur + 1); i++) arr.push(i)
  if (cur < tp - 2) arr.push('...')
  arr.push(tp)
  return arr
})

const rangeTabs: Array<{ key: '1' | '7' | '30' | 'all'; label: string }> = [
  { key: '1', label: '今日' },
  { key: '7', label: '近 7 天' },
  { key: '30', label: '近 30 天' },
  { key: 'all', label: '全部' },
]

/** 业务类型：标签 + 配色 */
const BIZ: Record<string, { label: string; cls: string }> = {
  recharge: { label: '充值入账', cls: 'is-success' },
  generate: { label: '制卡扣款', cls: 'is-info' },
  refund: { label: '作废退回', cls: 'is-warn' },
  resume: { label: '恢复卡密', cls: 'is-neutral' },
  subagent_transfer_in: { label: '上级划拨', cls: 'is-success' },
  subagent_transfer_out: { label: '划拨下级', cls: 'is-info' },
  subagent_share: { label: '下级分润', cls: 'is-success' },
  adjust: { label: '人工调账', cls: 'is-warn' },
}
const bizLabel = (t: string) => BIZ[t]?.label || t
const bizCls = (t: string) => BIZ[t]?.cls || 'is-neutral'
function operatorLabel(value?: string) {
  if (!value) return '—'
  if (value.startsWith('agent:')) return value.slice(6) || '代理'
  if (value === 'admin') return '平台管理员'
  if (value === 'system') return '系统'
  return value
}

const bizOptions = [
  { key: '', label: '全部业务类型' },
  { key: 'recharge', label: '充值入账' },
  { key: 'generate', label: '制卡扣款' },
  { key: 'refund', label: '作废退回' },
  { key: 'resume', label: '恢复卡密' },
  { key: 'subagent_transfer_in', label: '上级划拨' },
  { key: 'subagent_transfer_out', label: '划拨下级' },
  { key: 'subagent_share', label: '下级分润' },
  { key: 'adjust', label: '人工调账' },
]

const rangeText = computed(() => {
  if (filterFrom.value || filterTo.value) {
    return `${filterFrom.value || '最早'} ~ ${filterTo.value || '今天'}`
  }
  const r = rangeTabs.find((x) => x.key === filterDays.value)
  return r ? r.label : '全部'
})

const scopeText = computed(() => {
  if (filterAgentId.value !== 'all') return `当前代理：${selectedAgentName.value}`
  const downline = Math.max(0, scopeAgents.value.length - 1)
  return downline > 0 ? `本人及 ${downline} 位下级` : '仅本人'
})

const selectedAgentName = computed(() => {
  if (filterAgentId.value === 'all') return '全部代理'
  return scopeAgents.value.find((a) => a.id === filterAgentId.value)?.username || '指定代理'
})

const queryText = (v: unknown) => Array.isArray(v) ? String(v[0] ?? '') : (v == null ? '' : String(v))

function applyRouteQuery() {
  const aid = Number(queryText(route.query.agent_id))
  if (aid && scopeAgents.value.some((a) => a.id === aid)) {
    filterAgentId.value = aid
  }
  const from = queryText(route.query.from)
  const to = queryText(route.query.to)
  if (from) filterFrom.value = from
  if (to) filterTo.value = to
  if (from || to) filterDays.value = 'all'
}

function buildParams() {
  const qs = new URLSearchParams()
  qs.set('scope', 'line')
  if (filterAgentId.value !== 'all') qs.set('agent_id', String(filterAgentId.value))
  if (filterFrom.value) qs.set('from', filterFrom.value)
  if (filterTo.value) qs.set('to', filterTo.value)
  if (!filterFrom.value && !filterTo.value && filterDays.value !== 'all') qs.set('days', filterDays.value)
  return qs
}

async function loadScope() {
  try {
    const res = await api.get<{ items: LedgerScopeAgent[] }>('/api/v1/agent/ledger/scope')
    scopeAgents.value = res.items || []
    const self = scopeAgents.value.find((a) => a.is_self)
    if (self) filterAgentId.value = self.id
  } catch {
    scopeAgents.value = []
  }
}

async function loadSummary() {
  try {
    const qs = buildParams()
    const res = await api.get<LedgerSummary>(`/api/v1/agent/ledger/summary?${qs}`)
    summary.value = { ...emptySummary(), ...res }
  } catch {
    /* ignore */
  }
}

async function load() {
  loading.value = true
  try {
    const qs = buildParams()
    qs.set('page', String(page.value))
    qs.set('page_size', String(pageSize.value))
    if (filterBiz.value) qs.set('biz_type', filterBiz.value)
    if (keyword.value.trim()) qs.set('keyword', keyword.value.trim())

    const res = await api.get<PageResult<LedgerItem>>(`/api/v1/agent/ledger?${qs}`)
    items.value = res.items || []
    total.value = res.total || 0
  } catch (e: any) {
    toastError(e?.message || '加载失败')
  } finally {
    loading.value = false
  }
}

function search() {
  page.value = 1
  load()
}

function changeAgent() {
  page.value = 1
  load()
  loadSummary()
}

function setRange(key: '1' | '7' | '30' | 'all') {
  filterFrom.value = ''
  filterTo.value = ''
  filterDays.value = key
  page.value = 1
  load()
  loadSummary()
}

function applyCustomRange() {
  if (filterFrom.value && filterTo.value && filterFrom.value > filterTo.value) {
    toastError('开始日期需早于结束日期')
    return
  }
  filterDays.value = 'all'
  page.value = 1
  load()
  loadSummary()
}

function clearCustomRange() {
  filterFrom.value = ''
  filterTo.value = ''
  page.value = 1
  load()
  loadSummary()
}

function reset() {
  keyword.value = ''
  filterBiz.value = ''
  filterDays.value = 'all'
  filterFrom.value = ''
  filterTo.value = ''
  filterAgentId.value = scopeAgents.value.find((a) => a.is_self)?.id ?? 'all'
  page.value = 1
  load()
  loadSummary()
}

function goPage(p: number) {
  if (p < 1 || p > totalPages.value) return
  page.value = p
  load()
}

function setPageSize(n: number) {
  pageSize.value = n
  showPageSize.value = false
  page.value = 1
  load()
}

function pickBiz(k: string) {
  filterBiz.value = k
  showBizMenu.value = false
  page.value = 1
  load()
}

function goReconciliation() {
  router.push('/agent_panel/reconciliation')
}

function copyText(t: string, label = '已复制') {
  void copyWithToast(t, label)
}

function exportCsv() {
  if (!items.value.length) {
    toastError('当前没有可导出的数据')
    return
  }
  const head = ['时间', '代理', '业务类型', '变动金额', '变动后余额', '单价', '操作人', '备注']
  const rows = items.value.map((l) => [
    (l.created_at || '').replace('T', ' ').slice(0, 19),
    l.agent_name || '',
    bizLabel(l.biz_type),
    l.amount,
    l.balance_after,
    l.unit_price ?? '',
    operatorLabel(l.operator),
    l.remark || '',
  ])
  const csv = [head, ...rows]
    .map((r) => r.map((v) => `"${String(v).replace(/"/g, '""')}"`).join(','))
    .join('\n')
  const blob = new Blob(['\ufeff' + csv], { type: 'text/csv;charset=utf-8' })
  const a = document.createElement('a')
  a.href = URL.createObjectURL(blob)
  a.download = `ledger-${new Date().toISOString().slice(0, 10)}.csv`
  a.click()
  URL.revokeObjectURL(a.href)
  toastSuccess('已导出 CSV')
}

const onDocClick = (e: MouseEvent) => {
  if (!showBizMenu.value) return
  const el = bizSelectRef.value
  if (el && !el.contains(e.target as Node)) showBizMenu.value = false
}

onMounted(async () => {
  document.addEventListener('click', onDocClick)
  await loadScope()
  applyRouteQuery()
  await Promise.all([load(), loadSummary()])
})

onBeforeUnmount(() => document.removeEventListener('click', onDocClick))
</script>

<template>
  <div class="page">
    <!-- ── 页头 ──────────────────────────────────────────────── -->
    <header class="page-head">
      <div class="hero-copy">
        <div class="hero-eyebrow"><span class="hero-pulse"></span> AGENT LEDGER</div>
        <h1 class="a-title">代理流水</h1>
        <p class="hero-sub">
          默认查看本人流水，可切换到名下代理；每笔记录显示业务、金额、经手人和备注。
          <span class="chip chip-plain">统计区间：{{ rangeText }}</span>
          <span class="chip chip-plain">共 {{ summary.count }} 笔</span>
          <span class="chip chip-plain">范围：{{ scopeText }}</span>
        </p>
      </div>
      <div class="head-actions">
        <div class="view-toggle">
          <button class="active">逐笔流水</button>
          <button @click="goReconciliation">代理对账</button>
        </div>
        <button class="btn btn-outline btn-sm" @click="exportCsv">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10l5 5 5-5M12 15V3" />
          </svg>
          导出 CSV
        </button>
        <button class="btn btn-outline btn-icon" title="刷新" @click="load(); loadSummary()">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 12a9 9 0 1 1-3-6.7M21 3v6h-6" />
          </svg>
        </button>
      </div>
    </header>

    <!-- ── 五张统计卡 ─────────────────────────────────────────── -->
    <div class="stat-row">
      <div class="stat-card tone-in">
        <div class="stat-label">
          <i class="dot is-green"></i>区间总入账
          <svg class="help" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
            <circle cx="12" cy="12" r="9" />
            <path d="M9.2 9.2a2.9 2.9 0 0 1 5.6 1c0 1.9-2.8 2.9-2.8 2.9M12 17h.01" />
          </svg>
        </div>
        <div class="stat-value is-green">{{ signed(summary.increase) }}</div>
        <div class="stat-foot">充值 + 划拨 + 分润 + 退回 + 调账增加</div>
      </div>

      <div class="stat-card">
        <div class="stat-label">
          <i class="dot"></i>区间总出账
          <svg class="help" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
            <circle cx="12" cy="12" r="9" />
            <path d="M9.2 9.2a2.9 2.9 0 0 1 5.6 1c0 1.9-2.8 2.9-2.8 2.9M12 17h.01" />
          </svg>
        </div>
        <div class="stat-value">-{{ money(summary.decrease) }}</div>
        <div class="stat-foot">制卡 + 划拨下级 + 恢复 + 调账减少</div>
      </div>

      <div class="stat-card tone-in">
        <div class="stat-label">
          <i class="dot is-green"></i>区间净变动
          <svg class="help" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
            <circle cx="12" cy="12" r="9" />
            <path d="M9.2 9.2a2.9 2.9 0 0 1 5.6 1c0 1.9-2.8 2.9-2.8 2.9M12 17h.01" />
          </svg>
        </div>
        <div class="stat-value" :class="{ 'is-green': summary.net >= 0 }">{{ signed(summary.net) }}</div>
        <div class="stat-foot">{{ rangeText }} · 共 {{ summary.count }} 笔</div>
      </div>

      <div class="stat-card tone-in">
        <div class="stat-label">
          <i class="dot is-green"></i>期末余额
          <svg class="help" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
            <circle cx="12" cy="12" r="9" />
            <path d="M9.2 9.2a2.9 2.9 0 0 1 5.6 1c0 1.9-2.8 2.9-2.8 2.9M12 17h.01" />
          </svg>
        </div>
        <div class="stat-value">{{ money(summary.closing) }}</div>
        <div class="stat-foot">期初 {{ money(summary.opening) }} · 流水差 {{ money(summary.residual) }}</div>
      </div>

      <div class="stat-card tone-in">
        <div class="stat-label">
          <i class="dot is-green"></i>当前范围余额
          <svg class="help" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
            <circle cx="12" cy="12" r="9" />
            <path d="M9.2 9.2a2.9 2.9 0 0 1 5.6 1c0 1.9-2.8 2.9-2.8 2.9M12 17h.01" />
          </svg>
        </div>
        <div class="stat-value is-green">{{ money(summary.balance) }}</div>
        <div class="stat-foot">{{ scopeText }} · 实时余额合计</div>
      </div>
    </div>

    <!-- ── 筛选栏 ────────────────────────────────────────────── -->
    <div class="filter-bar">
      <div class="agent-select">
        <select v-model="filterAgentId" class="filter-select" aria-label="代理范围" @change="changeAgent">
          <option value="all">全部代理</option>
          <option v-for="a in scopeAgents" :key="a.id" :value="a.id">
            {{ a.username }}{{ !a.is_top && a.is_leader ? ' · 队长' : '' }}
          </option>
        </select>
      </div>

      <div class="filter-group">
        <div class="filter-field">
          <svg class="search-icon" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
            <circle cx="11" cy="11" r="7" />
            <path d="m20 20-3.5-3.5" />
          </svg>
          <input v-model="keyword" class="filter-input" placeholder="搜索代理名或备注…" @keyup.enter="search" />
          <button v-if="keyword" class="clear-btn" title="清空搜索关键词" @click.stop="keyword = ''">
            <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round">
              <path d="M18 6L6 18M6 6l12 12" />
            </svg>
          </button>
        </div>
        <span class="filter-sep"></span>

        <div class="biz-select filter-field" ref="bizSelectRef">
          <button class="biz-trigger" @click.stop="showBizMenu = !showBizMenu">
            <span>{{ bizOptions.find(o => o.key === filterBiz)?.label }}</span>
            <svg
              class="biz-chevron"
              :class="{ open: showBizMenu }"
              width="12" height="12" viewBox="0 0 24 24"
              fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"
            >
              <path d="m6 9 6 6 6-6" />
            </svg>
          </button>
          <Transition name="menu-drop">
            <div v-if="showBizMenu" class="biz-menu">
              <button
                v-for="o in bizOptions"
                :key="o.key"
                class="biz-item"
                :class="{ active: filterBiz === o.key }"
                @click="pickBiz(o.key)"
              >
                {{ o.label }}
                <svg v-if="filterBiz === o.key" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M20 6 9 17l-5-5" />
                </svg>
              </button>
            </div>
          </Transition>
        </div>
      <button
        v-if="keyword"
        class="search-submit-btn"
        title="查询"
        @click.stop="search"
      >
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
          <path d="M9 10 4 15l5 5" />
          <path d="M4 15h11a5 5 0 0 0 0-10h-3" />
        </svg>
        查询
      </button>
      </div>

      <div class="date-range">
        <input v-model="filterFrom" type="date" class="date-input" aria-label="开始日期" />
        <span class="date-sep">至</span>
        <input v-model="filterTo" type="date" class="date-input" aria-label="结束日期" />
        <button class="date-apply" @click="applyCustomRange">应用</button>
        <button v-if="filterFrom || filterTo" class="date-clear" title="清除日期" @click="clearCustomRange">×</button>
      </div>

      <div class="range-tabs">
        <button
          v-for="r in rangeTabs"
          :key="r.key"
          class="range-tab"
          :class="{ active: filterDays === r.key && !filterFrom && !filterTo }"
          @click="setRange(r.key)"
        >
          {{ r.label }}
        </button>
      </div>

      <button class="btn btn-outline btn-sm more-btn" @click="reset">
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
          <path d="M4 6h16M7 12h10M10 18h4" />
        </svg>
        重置筛选
      </button>
    </div>

    <!-- ── 表格 ──────────────────────────────────────────────── -->
    <div class="table-wrap">
      <table class="table">
        <thead>
          <tr>
            <th style="width: 180px">时间</th>
            <th style="width: 150px">代理</th>
            <th style="width: 130px">业务类型</th>
            <th style="width: 130px">变动金额</th>
            <th style="width: 130px">变动后余额</th>
            <th style="width: 90px">单价</th>
            <th style="width: 150px">操作人</th>
            <th>备注</th>
          </tr>
        </thead>
        <tbody>
          <tr v-if="loading">
            <td colspan="8"><div class="skeleton" style="height: 44px; margin: 6px 0"></div></td>
          </tr>
          <tr v-else-if="!items.length">
            <td colspan="8"><div class="table-empty">没有符合条件的流水</div></td>
          </tr>

          <tr v-for="l in items" :key="l.id">
            <td><span class="muted mono">{{ (l.created_at || '').replace('T', ' ').slice(0, 19) }}</span></td>

            <td>
              <div class="agent-cell">
                <span class="agent-name">{{ l.agent_name || '—' }}</span>
              </div>
            </td>

            <td>
              <span class="biz-pill" :class="bizCls(l.biz_type)">{{ bizLabel(l.biz_type) }}</span>
            </td>

            <td>
              <span class="amount" :class="Number(l.amount) >= 0 ? 'is-up' : 'is-down'">
                {{ signed(l.amount) }}
              </span>
            </td>

            <td><span class="strong mono">{{ money(l.balance_after) }}</span></td>

            <td><span class="muted mono">{{ l.unit_price != null ? money(l.unit_price) : '—' }}</span></td>

            <td><span class="operator-name">{{ operatorLabel(l.operator) }}</span></td>

            <td><span class="remark-cell">{{ l.remark || '—' }}</span></td>
          </tr>
        </tbody>
      </table>

      <!-- ── 分页 ──────────────────────────────────────────── -->
      <div class="pager">
        <span class="pager-total">共 {{ total }} 条记录</span>
        <div class="pager-right">
          <button class="pager-arrow" aria-label="上一页" :disabled="page === 1" @click="goPage(page - 1)">
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="m15 18-6-6 6-6" />
            </svg>
          </button>
          <button
            v-for="(p, i) in pageNumbers"
            :key="i"
            class="pager-num"
            :class="{ active: p === page }"
            :aria-label="p === '...' ? '更多页码' : `第 ${p} 页`"
            :aria-current="p === page ? 'page' : undefined"
            :disabled="p === '...'"
            @click="typeof p === 'number' && goPage(p)"
          >
            {{ p }}
          </button>
          <button class="pager-arrow" aria-label="下一页" :disabled="page === totalPages" @click="goPage(page + 1)">
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="m9 18 6-6-6-6" />
            </svg>
          </button>

          <div class="page-size">
            <button class="page-size-btn" @click="showPageSize = !showPageSize">
              {{ pageSize }} / page
              <svg
                width="11" height="11" viewBox="0 0 24 24"
                fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"
                :style="{ transform: showPageSize ? 'rotate(180deg)' : 'none', transition: 'transform .16s ease' }"
              >
                <path d="m6 9 6 6 6-6" />
              </svg>
            </button>
            <div v-if="showPageSize" class="page-size-menu">
              <button
                v-for="n in [10, 20, 50, 100]"
                :key="n"
                class="page-size-item"
                :class="{ active: pageSize === n }"
                @click="setPageSize(n)"
              >
                {{ n }} / page
                <svg v-if="pageSize === n" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M20 6 9 17l-5-5" />
                </svg>
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.page {
  display: flex;
  flex-direction: column;
  gap: 12px;
  width: 100%;
  max-width: 1500px;
  margin: 0 auto;
}

/* ── 页头 ─────────────────────────────────────────────────── */
.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.page-title {
  margin: 0 0 4px;
  font-size: var(--fs-title);
  font-weight: 600;
  letter-spacing: -0.3px;
}

.page-desc {
  margin: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
}

.head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
}

.btn-icon {
  width: 32px;
  height: 32px;
  padding: 0;
}

/* 视图切换 */
.view-toggle {
  display: flex;
  gap: 1px;
  padding: 3px;
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}

.view-toggle button {
  height: 26px;
  padding: 0 12px;
  border-radius: var(--radius-small);
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  white-space: nowrap;
}

.view-toggle button.active {
  background: var(--bg-container);
  color: var(--text-primary);
  font-weight: 500;
  box-shadow: var(--shadow-seg);
}

.view-toggle button:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

/* ── 五张统计卡 ───────────────────────────────────────────── */
.stat-row {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 10px;
}

.stat-card {
  padding: 14px 16px 16px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-card);
  background: var(--bg-container);
}

/* 入账类卡片用淡绿描边 */
.stat-card.tone-in {
  border-color: var(--border-success-soft);
  background: var(--bg-container);
}

.stat-label {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-small);
  color: var(--text-tertiary);
  margin-bottom: 9px;
  white-space: nowrap;
}

.stat-label .dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--border-strong);
  flex: none;
}

.stat-label .dot.is-green {
  background: var(--accent-green);
}

.stat-label .help {
  opacity: 0.45;
  flex: none;
}

.stat-value {
  font-size: 22px;
  font-weight: 700;
  letter-spacing: -0.6px;
  line-height: 1.2;
  color: var(--text-primary);
}

.stat-value.is-green {
  color: var(--success-text);
}

.stat-foot {
  margin-top: 6px;
  font-size: 11px;
  color: var(--text-tertiary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* ── 筛选栏 ───────────────────────────────────────────────── */
.filter-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.agent-select {
  flex: none;
}

.filter-select {
  height: 38px;
  min-width: 150px;
  max-width: 100%;
  padding: 0 28px 0 12px;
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

.date-range {
  display: flex;
  align-items: center;
  gap: 6px;
  height: 38px;
  padding: 0 6px 0 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  flex: none;
}

.date-input {
  height: 30px;
  border: none;
  outline: none;
  background: transparent;
  color: var(--text-primary);
  font-size: var(--fs-caption);
  color-scheme: light dark;
}

.date-sep {
  color: var(--text-tertiary);
  font-size: var(--fs-caption);
}

.date-apply {
  height: 26px;
  padding: 0 9px;
  border-radius: var(--radius-small);
  background: var(--surface-tint-blue);
  color: var(--accent-blue);
  font-size: var(--fs-caption);
  font-weight: 500;
}

.date-apply:hover {
  filter: brightness(0.97);
}

.date-clear {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  color: var(--text-tertiary);
  font-size: 15px;
  line-height: 1;
}

.date-clear:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

.filter-group {
  display: flex;
  align-items: center;
  flex: 1;
  min-width: 380px;
  height: 38px;
  padding: 0 6px 0 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  transition: border-color 0.12s ease;
}

.filter-group:focus-within {
  border-color: var(--border-strong);
}

/* 每个筛选项各自成块，桌面横排、窄屏纵排都不再互相挤压 */
.filter-field {
  display: flex;
  align-items: center;
  flex: 1 1 0;
  min-width: 0;
}

.biz-select.filter-field { flex: 0 0 auto; display: flex; }

.search-icon {
  flex: none;
  color: var(--text-tertiary);
  margin-right: 7px;
}

.filter-input {
  flex: 1;
  min-width: 0;
  height: 100%;
  border: none;
  outline: none;
  background: transparent;
  font-size: var(--fs-caption);
  color: var(--text-primary);
}

.filter-input::placeholder {
  color: var(--text-tertiary);
}

.filter-sep {
  width: 1px;
  height: 16px;
  margin: 0 10px;
  background: var(--border);
  flex: none;
}

/* 业务类型下拉 */
.biz-select {
  position: relative;
  flex: 0 0 auto;
  height: 100%;
  display: flex;
  align-items: center;
}

.biz-trigger {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 100%;
  padding: 0 8px 0 4px;
  font-size: var(--fs-caption);
  color: var(--text-primary);
  white-space: nowrap;
  border-radius: var(--radius-small);
}

.biz-trigger:hover {
  background: var(--fill-hover);
}

.biz-chevron {
  color: var(--text-tertiary);
  flex: none;
  transition: all var(--dur) var(--ease-standard);
}

.biz-chevron.open {
  transform: rotate(180deg);
}

.biz-menu {
  position: absolute;
  top: calc(100% + 8px);
  right: 0;
  z-index: 40;
  min-width: 160px;
  padding: 5px;
  border-radius: var(--radius-card);
  border: 1px solid var(--border);
  background: var(--bg-container);
  box-shadow: var(--shadow-pop);
}

.biz-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
  height: 32px;
  padding: 0 10px;
  border-radius: var(--radius-small);
  font-size: var(--fs-caption);
  color: var(--text-secondary);
  text-align: left;
}

.biz-item:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

.biz-item.active {
  background: var(--surface-tint-blue);
  color: var(--accent-blue);
  font-weight: 500;
}

.menu-drop-enter-active,
.menu-drop-leave-active {
  transition: opacity 0.14s ease, transform 0.14s ease;
}

.menu-drop-enter-from,
.menu-drop-leave-to {
  opacity: 0;
  transform: translateY(-6px);
}

/* 时间范围 */
.range-tabs {
  display: flex;
  gap: 1px;
  margin-left: auto;
  padding: 3px;
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  flex: none;
}

.range-tab {
  height: 26px;
  padding: 0 11px;
  border-radius: var(--radius-small);
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  white-space: nowrap;
  transition: background 0.12s ease, color 0.12s ease, box-shadow 0.12s ease;
}

.range-tab:hover:not(.active) {
  color: var(--text-secondary);
}

.range-tab.active {
  background: var(--bg-container);
  color: var(--text-primary);
  font-weight: 500;
  box-shadow: var(--shadow-seg);
}

.more-btn {
  flex: none;
}

/* ── 表格 ─────────────────────────────────────────────────── */
.table-wrap {
  background: var(--bg-container);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-card);
  overflow: hidden;
  /* 窄屏下只让表格区域横向滚动，页面本身不产生横滚 */
  overflow-x: auto;
  overscroll-behavior-x: contain;
}

.table {
  width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
  font-size: var(--fs-caption);
}

.table thead th {
  height: 44px;
  padding: 0 16px;
  text-align: left;
  font-size: var(--fs-small);
  font-weight: 500;
  color: var(--text-tertiary);
  background: var(--surface-soft);
  border-bottom: 1px solid var(--border-subtle);
  white-space: nowrap;
}

.table tbody td {
  padding: 12px 16px;
  border-bottom: 1px solid var(--border-subtle);
  vertical-align: middle;
  overflow: hidden;
  text-overflow: ellipsis;
}

.table tbody tr:last-child td {
  border-bottom: none;
}

.table tbody tr:hover {
  background: var(--surface-row-hover);
}

.table tbody tr[role='button'],
.table tbody tr.is-clickable {
  cursor: pointer;
}

.muted {
  color: var(--text-tertiary);
}

.strong {
  font-weight: 600;
  font-size: 12.5px;
}

/* 业务类型胶囊 */
.biz-pill {
  display: inline-flex;
  align-items: center;
  flex-shrink: 0;
  height: 22px;
  padding: 0 9px;
  border-radius: var(--radius-small);
  font-size: 11.5px;
  white-space: nowrap;
}

.biz-pill.is-info {
  background: var(--surface-tint-info);
  color: var(--info-text);
}

.biz-pill.is-warn {
  background: var(--surface-tint-warning);
  color: var(--warning-text);
}

.biz-pill.is-success {
  background: var(--surface-tint-success);
  color: var(--success-text);
}

.biz-pill.is-neutral {
  background: var(--surface-hover);
  color: var(--text-secondary);
}

/* 代理 */
.agent-cell {
  display: flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
  flex-wrap: wrap;
}

.agent-name {
  max-width: 120px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12.5px;
  font-weight: 500;
  color: var(--text-primary);
}

.operator-name {
  color: var(--text-secondary);
  font-size: 12px;
}

.remark-cell {
  color: var(--text-tertiary);
  overflow-wrap: anywhere;
}

/* 金额 */
.amount {
  font-size: 12.5px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.amount.is-up {
  color: var(--success-text);
}

.amount.is-down {
  color: var(--text-primary);
}

/* ── 分页 ─────────────────────────────────────────────────── */
.pager {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 16px;
  border-top: 1px solid var(--border-subtle);
}

.pager-total {
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
}

.pager-right {
  display: flex;
  align-items: center;
  gap: 4px;
}

.pager-arrow,
.pager-num {
  min-width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  padding: 0 6px;
  border: none;
  border-radius: var(--radius-control);
  background: transparent;
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  transition: background 0.12s ease, color 0.12s ease;
}

.pager-arrow:hover:not(:disabled),
.pager-num:hover:not(:disabled):not(.active) {
  background: var(--surface-subtle);
  color: var(--text-primary);
}

.pager-arrow:disabled {
  opacity: 0.3;
  cursor: not-allowed;
}

.pager-num.active {
  background: var(--surface-sunken);
  color: var(--text-primary);
  font-weight: 500;
}

.pager-num:disabled {
  cursor: default;
  opacity: 0.45;
}

/* 每页条数 */
.page-size {
  position: relative;
  margin-left: 8px;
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
  transition: background 0.12s ease, border-color 0.12s ease;
}

.page-size-btn:hover {
  background: var(--surface-soft);
  border-color: var(--border-strong);
}

.page-size-menu {
  position: absolute;
  right: 0;
  bottom: calc(100% + 8px);
  z-index: 30;
  width: 108px;
  padding: 5px;
  border-radius: var(--radius-card);
  background: var(--bg-container);
  box-shadow: var(--shadow-pop);
  animation: sizeMenuIn 0.14s ease;
}

@keyframes sizeMenuIn {
  from { opacity: 0; transform: translateY(6px); }
  to   { opacity: 1; transform: translateY(0); }
}

.page-size-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 4px;
  width: 100%;
  height: 36px;
  padding: 0 5px;
  border: 0;
  outline: 0;
  border-radius: var(--radius-control);
  background: transparent;
  font-size: 13px;
  color: var(--text-primary);
  text-align: left;
}

.page-size-item:hover {
  background: var(--surface-hover);
}

.page-size-item.active {
  background: transparent;
  color: var(--info-text);
  font-weight: 500;
}

.page-size-item.active:hover {
  background: var(--surface-hover);
}

.page-size-item.active svg {
  color: var(--accent-blue);
  flex: none;
}

@media (max-width: 1500px) {
  .stat-row {
    grid-template-columns: repeat(3, 1fr);
  }
}

@media (max-width: 1100px) {
  .stat-row {
    grid-template-columns: repeat(2, 1fr);
  }
  .filter-bar {
    flex-direction: column;
    align-items: stretch;
  }
  .agent-select {
    max-width: 100%;
  }
  .filter-select {
    width: 180px;
    max-width: 100%;
  }
  .range-tabs {
    margin-left: 0;
  }
}

/* ── 窄屏表格适配：列宽不再锁死，靠容器横滚保证可读 ─────────── */
@media (max-width: 1024px) {
  .table {
    table-layout: auto;
    min-width: 860px;
  }

  .table thead th {
    white-space: nowrap;
  }

  /* 长 token 在窄屏允许折行，避免撑破 */
  .table tbody td .mono,
  .table tbody td .code,
  .table tbody td .trace-text {
    word-break: break-all;
    overflow-wrap: anywhere;
  }
}

/* ── 极窄屏：分页换行，不挤压 ─────────────────────────────── */
@media (max-width: 640px) {
  /* 页头：标题独占一行，操作按钮铺满，不再把标题挤成竖排 */
  .page-head { flex-wrap: wrap; gap: 12px; }
  .hero-copy { flex: 1 1 100%; min-width: 0; }
  .head-actions { flex: 1 1 100%; flex-wrap: wrap; }
  .head-actions > .btn { flex: 1 1 auto; justify-content: center; }
  .head-actions > .btn-icon { flex: none; }

  /* 移动端：筛选项各自成块，搜索 / 业务类型 / 日期 / 代理均为整行宽度 */
  .filter-group {
    flex: none;
    flex-wrap: wrap;
    gap: 8px;
    height: auto;
    min-width: 0;
    padding: 0;
    border: 0;
    background: transparent;
  }
  .filter-group:focus-within { border-color: transparent; }
  .filter-group .filter-sep { display: none; }
  .stat-row { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
  .stat-card:last-child:nth-child(odd) { grid-column: 1 / -1; }
  .filter-field {
    flex: 1 1 100%;
    height: 38px;
    padding: 0 10px;
    border: 1px solid var(--border);
    border-radius: var(--radius-control);
    background: var(--bg-container);
  }
  .filter-field:focus-within { border-color: var(--border-strong); }
  .biz-select.filter-field { flex: 1 1 100%; }
  .filter-field .biz-trigger { flex: 1; justify-content: space-between; }
  .filter-field .search-icon { margin-right: 8px; }
  .filter-field .filter-input { font-size: 13px; }
  .filter-group > .search-submit-btn { flex: 1 1 100%; height: 38px; margin-left: 0; justify-content: center; }

  .agent-select { flex: 1 1 100%; }
  .filter-select { width: 100%; }

  .date-range {
    flex: 1 1 100%;
    height: auto;
    min-height: 38px;
    flex-wrap: wrap;
    gap: 6px;
    padding: 6px 10px;
  }
  .date-input { flex: 1; width: auto; min-width: 0; }
  .date-apply { flex: none; height: 32px; padding: 0 12px; }

  .range-tabs { width: 100%; margin-left: 0; height: 36px; }
  .range-tab { flex: 1; height: 28px; }
  .more-btn { width: 100%; justify-content: center; }

  .pager {
    flex-wrap: wrap;
    gap: 8px;
    padding: 12px;
  }

  .pager-right {
    flex-wrap: wrap;
    margin-left: 0;
  }

  .page-size {
    margin-left: 0;
  }
}

/* 输入框内的清除按钮 */
.clear-btn {
  flex: none;
  width: 18px;
  height: 18px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  color: var(--text-tertiary);
  background: var(--surface-subtle);
  cursor: pointer;
  transition: background var(--dur-fast) ease, color var(--dur-fast) ease;
}

.clear-btn:hover {
  background: var(--surface-sunken);
  color: var(--text-primary);
}

/* 有输入内容时的查询按钮 */
.search-submit-btn {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 30px;
  margin-left: 6px;
  padding: 0 12px;
  border-radius: var(--radius-small);
  background: var(--primary);
  color: var(--btn-primary-text);
  font-size: var(--fs-caption);
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
  transition: background var(--dur-fast) ease;
}

.search-submit-btn:hover {
  background: var(--primary-hover);
}
</style>
