<script setup lang="ts">
import { copyWithToast } from '../utils/clipboard'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { AgentInfo, PageResult } from '../api'
import {
  useScope,
  normalizeCard,
  normalizeCardType,
  type SharedCard,
  type SharedCardType,
} from '../api/scope'
import { toastError, toastSuccess } from '../composables/useToast'

const props = defineProps<{ agent?: AgentInfo | null }>()

/** 共享组件：作用域由路由 meta.scope 决定（代理端 / 作者端） */
const { api, isAdmin, link } = useScope()
const emit = defineEmits<{ (e: 'refresh-agent'): void }>()

const loading = ref(true)
const items = ref<SharedCard[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(10)
const types = ref<SharedCardType[]>([])
const filterType = ref<number | ''>('')
const filterStatus = ref('all')
const keyword = ref('')
const batchKeyword = ref('')
const route = useRoute()
const router = useRouter()
/** 点批次号：跳到「生成批次」页并按该批次筛选 */
function openBatch(batchId?: string) {
  if (!batchId) return
  const name = isAdmin.value ? 'adminBatches' : 'batches'
  router.push({ name, query: { batch: batchId } })
}

/** 跳到「领取记录」页并筛选这张卡 */
function goRedeem(code?: string) {
  if (!code) return
  const name = isAdmin.value ? 'adminCardRedeemOrders' : 'redeemOrders'
  router.push({ name, query: { card: code } })
}

const selectedIds = ref<number[]>([])
const showPageSize = ref(false)
const showTypeMenu = ref(false)
const typeSelectRef = ref<HTMLElement | null>(null)

function pickType(id: number | '') {
  filterType.value = id
  showTypeMenu.value = false
}

/** 点击下拉外部时收起 */
function onDocClick(e: MouseEvent) {
  if (!showTypeMenu.value) return
  const el = typeSelectRef.value
  if (el && !el.contains(e.target as Node)) {
    showTypeMenu.value = false
  }
}

const totalPages = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)))
const allChecked = computed(
  () => items.value.length > 0 && items.value.every((c) => selectedIds.value.includes(c.id)),
)
const money = (v: number | undefined) => `¥${(Number(v) || 0).toFixed(2)}`

/** 状态标签组（对齐 Vento 的 7 个 tab） */
const statusTabs = [
  { key: 'all', label: '全部' },
  { key: 'unused', label: '可用未用' },
  { key: 'activated', label: '使用中' },
  { key: 'expiring', label: '部分剩余' },
  { key: 'expired', label: '已用完' },
  { key: 'disabled', label: '作废' },
]

const statusMeta: Record<string, { label: string; cls: string; dot: string }> = {
  unused: { label: '未使用', cls: 'is-success', dot: 'var(--accent-green)' },
  activated: { label: '使用中', cls: 'is-info', dot: 'var(--accent-blue)' },
  expiring: { label: '部分剩余', cls: 'is-warn', dot: 'var(--accent-amber)' },
  expired: { label: '已用完', cls: 'is-neutral', dot: 'var(--neutral)' },
  disabled: { label: '已作废', cls: 'is-danger', dot: 'var(--danger)' },
}

/** 单张卡当前展示状态 */
function rowStatus(c: CardItem): string {
  if (c.status === 'activated') {
    const exp = c.expire_at ? new Date(c.expire_at).getTime() : 0
    const days = exp ? Math.floor((exp - Date.now()) / 86400000) : 0
    return days > 0 && days <= 3 ? 'expiring' : 'activated'
  }
  return c.status
}

/** 已用天数 = 总量 - 剩余（未激活为 0） */
function usedDays(c: CardItem): number {
  if (c.status === 'unused') return 0
  return Math.max(0, (c.duration_days || 0) - (c.remain_days ?? 0))
}

/** 进度条 = 已用占比（越满越接近用完，与 Vento 一致） */
function remainPercent(c: CardItem): number {
  const total = c.duration_days || 1
  return Math.min(100, Math.max(0, (usedDays(c) / total) * 100))
}

/** 卡密过长时截断显示 */
function shortCode(code: string): string {
  return code.length > 26 ? code.slice(0, 26) + '…' : code
}

/** 卡种名过长时截断显示 */
function shortType(name: string): string {
  return name.length > 10 ? name.slice(0, 10) + '…' : name
}

async function loadTypes() {
  try {
    const res = await api.get<{ items: any[] }>('/card-types')
    types.value = (res.items || []).map(normalizeCardType)
  } catch {
    /* ignore */
  }
}

async function load() {
  loading.value = true
  try {
    const qs = new URLSearchParams({
      page: String(page.value),
      page_size: String(pageSize.value),
    })
    if (filterType.value !== '') qs.set('card_type_id', String(filterType.value))
    // 后端只认 unused/activated/expired/disabled；expiring 由前端过滤
    if (filterStatus.value !== 'all' && filterStatus.value !== 'expiring') {
      qs.set('status', filterStatus.value)
    }
    if (keyword.value.trim()) qs.set('keyword', keyword.value.trim())
    const res = await api.get<PageResult<any>>(`/cards?${qs}`)
    items.value = (res.items || []).map(normalizeCard)
    total.value = res.total || 0
    selectedIds.value = []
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

function reset() {
  filterType.value = ''
  filterStatus.value = 'all'
  keyword.value = ''
  batchKeyword.value = ''
  page.value = 1
  load()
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

function toggleAll() {
  if (allChecked.value) {
    selectedIds.value = []
  } else {
    selectedIds.value = items.value.map((c) => c.id)
  }
}

function toggleOne(id: number) {
  const i = selectedIds.value.indexOf(id)
  if (i >= 0) selectedIds.value.splice(i, 1)
  else selectedIds.value.push(id)
}

const copiedCode = ref<string>('')
let copiedTimer: number | undefined

function copyCode(code: string) {
  // 兜底：极少数情况下列表里的 code 为空（例如接口裁剪），给明确提示而不是静默
  if (!code) {
    toastError('该卡密没有可复制的编码')
    return
  }
  void copyWithToast(code, '已复制卡密').then((ok) => {
    if (!ok) return
    // 按钮自身也给反馈：1.6 秒内变绿勾
    copiedCode.value = code
    if (copiedTimer) window.clearTimeout(copiedTimer)
    copiedTimer = window.setTimeout(() => (copiedCode.value = ''), 1600)
  })
}

/** 查看单张卡密的明细（右侧抽屉） */
const detailCard = ref<CardItem | null>(null)
/** 抽屉内容折叠（头部 chevron 按钮） */
const detailCollapsed = ref(false)
const confirmAction = ref<{ label: string; action: 'disable' | 'enable' | 'delete' } | null>(null)

function showCardLog(c: CardItem) {
  detailCard.value = c
}

async function batchAction(action: 'disable' | 'enable' | 'delete') {
  if (!selectedIds.value.length) {
    toastError('请先勾选卡密')
    return
  }
  const label = action === 'disable' ? '作废' : action === 'enable' ? '恢复' : '删除'
  // 不用原生 confirm：浏览器「阻止更多对话框」后它会静默返回 false，表现就是点了没反应
  confirmAction.value = { label, action }
  return
}

async function doBatchAction(action: 'disable' | 'enable' | 'delete') {
  const label = action === 'disable' ? '作废' : action === 'enable' ? '恢复' : '删除'
  try {
    const res = await api.post<{ affected: number; refund: number; resume_cost?: number }>(
      '/cards/batch-action',
      { ids: selectedIds.value, action },
    )
    toastSuccess(`已${label} ${res.affected} 张${res.refund > 0 ? `，退回 ${money(res.refund)}` : ''}${res.resume_cost ? `，按当前价扣费 ${money(res.resume_cost)}` : ''}`)
    emit('refresh-agent')
    await load()
  } catch (e: any) {
    toastError(e?.message || `${label}失败`)
  }
}

/** 导出当前列表为 CSV */
function exportCsv() {
  if (!items.value.length) {
    toastError('当前没有可导出的数据')
    return
  }
  const head = ['卡密', '卡种', '状态', '有效期(天)', '剩余(天)', '单价', '批次号', '绑定机器', '到期时间', '创建时间']
  const rows = items.value.map((c) => [
    c.code,
    c.type_name,
    statusMeta[rowStatus(c)]?.label || c.status,
    c.duration_days,
    c.remain_days ?? 0,
    c.unit_price,
    c.batch_id,
    c.machine_code || '',
    c.expire_at || '',
    c.created_at || '',
  ])
  const csv = [head, ...rows].map((r) => r.map((v) => `"${String(v).replace(/"/g, '""')}"`).join(',')).join('\n')
  const blob = new Blob(['\ufeff' + csv], { type: 'text/csv;charset=utf-8' })
  const a = document.createElement('a')
  a.href = URL.createObjectURL(blob)
  a.download = `cards-${new Date().toISOString().slice(0, 10)}.csv`
  a.click()
  URL.revokeObjectURL(a.href)
  toastSuccess('已导出 CSV')
}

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

watch([filterType, filterStatus], () => {
  page.value = 1
  load()
})

onMounted(async () => {
  document.addEventListener('click', onDocClick)
  // 从「生成批次」跳回来：?batch=xxx 直接筛这个批次
  const fromQuery = String(route.query.batch || '').trim()
  if (fromQuery) batchKeyword.value = fromQuery
  await loadTypes()
  await load()
})

onBeforeUnmount(() => {
  document.removeEventListener('click', onDocClick)
})
</script>

<template>
  <div class="page">
    <!-- ── 页头 ──────────────────────────────────────────────── -->
    <header class="page-head">
      <div>
        <h1 class="page-title">我的卡密</h1>
        <p class="page-desc">
          管理名下全部卡密库存与有效期使用进度，支持作废实时退回余额与按最新价格恢复
          <span class="chip chip-plain">共 {{ total }} 张</span>
          <span class="chip chip-success">可用余额 {{ money(agent?.balance) }}</span>
          <span class="chip chip-plain">折后单价 {{ money(agent?.agent_unit_price) }}/小时</span>
        </p>
      </div>
      <div class="head-actions">
        <button class="btn btn-outline btn-sm" @click="exportCsv">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10l5 5 5-5M12 15V3" />
          </svg>
          导出 CSV
        </button>
        <router-link :to="link('/generate')" class="btn btn-primary btn-sm">
          <span class="plus-circle">
            <svg width="9" height="9" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round">
              <path d="M12 5v14M5 12h14" />
            </svg>
          </span>
          立即制卡
        </router-link>
        <button class="btn btn-outline btn-icon" title="刷新" @click="load">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 12a9 9 0 1 1-3-6.7M21 3v6h-6" />
          </svg>
        </button>
      </div>
    </header>

    <!-- ── 筛选栏（搜索+批次+卡种 同一个容器，竖线分隔）── -->
    <div class="filter-bar">
      <div class="filter-group">
        <svg class="search-icon" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
          <circle cx="11" cy="11" r="7" />
          <path d="m20 20-3.5-3.5" />
        </svg>
        <input v-model="keyword" class="filter-input" placeholder="搜索卡密编码或前缀…" @keyup.enter="search" />
        <button v-if="keyword" class="clear-btn" title="清空" @click.stop="keyword = ''">
          <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round">
            <path d="M18 6L6 18M6 6l12 12" />
          </svg>
        </button>
        <span class="filter-sep"></span>
        <input v-model="batchKeyword" class="filter-input is-batch" placeholder="筛选批次号…" @keyup.enter="search" />
        <button v-if="batchKeyword" class="clear-btn" title="清空批次号" @click.stop="batchKeyword = ''">
          <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round">
            <path d="M18 6L6 18M6 6l12 12" />
          </svg>
        </button>
        <span class="filter-sep"></span>
        <!-- 自定义卡种下拉（原生 select 的 option 无法美化） -->
        <div class="type-select" ref="typeSelectRef">
          <button class="type-trigger" @click.stop="showTypeMenu = !showTypeMenu">
            <span class="type-trigger-text">{{ filterType === '' ? '全部卡种' : (types.find(t => t.id === filterType)?.name || '全部卡种') }}</span>
            <svg
              class="type-chevron"
              :class="{ open: showTypeMenu }"
              width="12" height="12" viewBox="0 0 24 24"
              fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"
            >
              <path d="m6 9 6 6 6-6" />
            </svg>
          </button>

          <Transition name="menu-drop">
            <div v-if="showTypeMenu" class="type-menu">
              <button
                class="type-item"
                :class="{ active: filterType === '' }"
                @click="pickType('')"
              >
                全部卡种
                <svg v-if="filterType === ''" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M20 6 9 17l-5-5" />
                </svg>
              </button>
              <button
                v-for="t in types"
                :key="t.id"
                class="type-item"
                :class="{ active: filterType === t.id }"
                @click="pickType(t.id)"
              >
                {{ t.name }}
                <svg v-if="filterType === t.id" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M20 6 9 17l-5-5" />
                </svg>
              </button>
            </div>
          </Transition>
        </div>

          <!-- 有输入内容才显示查询按钮 -->
          <button
            v-if="keyword || batchKeyword"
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

      <div class="status-tabs">
        <button
          v-for="s in statusTabs"
          :key="s.key"
          class="status-tab"
          :class="{ active: filterStatus === s.key }"
          @click="filterStatus = s.key"
        >
          {{ s.label }}
        </button>
      </div>

      <button class="btn btn-outline btn-sm more-btn">
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
          <path d="M4 6h16M7 12h10M10 18h4" />
        </svg>
        更多筛选
      </button>

    </div>

    <!-- ── 提示条（Vento 只有提示 + 全选，操作用底部浮动条）── -->
    <div class="hint-bar">
      <span class="hint-text">
        勾选下方卡密可批量作废 / 恢复 / 删除；点击任意卡密行可查看明细与退款估算
      </span>
      <div class="hint-actions">
        <span v-if="selectedIds.length" class="hint-count">已选 {{ selectedIds.length }} 张</span>
        <button class="btn btn-outline btn-sm" @click="toggleAll">
          {{ allChecked ? '取消本页全选' : '本页全选' }}
        </button>
      </div>
    </div>

    <!-- ── 表格 ──────────────────────────────────────────────── -->
    <div class="table-wrap">
      <table class="table">
        <thead>
          <tr>
            <th class="col-check">
              <input type="checkbox" :checked="allChecked" @change="toggleAll" />
            </th>
            <th style="width: 300px">卡密编码 / 批次</th>
            <th v-if="isAdmin" style="width: 130px">所属代理</th>
            <th style="width: 150px">卡密类型</th>
            <th style="width: 110px">状态</th>
            <th style="width: 270px">剩余额度</th>
            <th style="width: 140px">单价 / 可退价值</th>
            <th style="width: 170px">有效期 / 创建</th>
            <th style="width: 150px"></th>
          </tr>
        </thead>
        <tbody>
          <tr v-if="loading">
            <td :colspan="isAdmin ? 9 : 8"><div class="skeleton" style="height: 48px; margin: 6px 0"></div></td>
          </tr>
          <tr v-else-if="!items.length">
            <td :colspan="isAdmin ? 9 : 8"><div class="table-empty">没有符合条件的卡密</div></td>
          </tr>
          <tr v-for="c in items" :key="c.id" :class="{ 'is-selected': selectedIds.includes(c.id) }">
            <td class="col-check">
              <input
                type="checkbox"
                :checked="selectedIds.includes(c.id)"
                @change="toggleOne(c.id)"
              />
            </td>

            <!-- 卡密编码 / 批次 -->
            <td>
              <div class="code-row">
                <span class="code mono">{{ shortCode(c.code) }}</span>
                <button
                  class="copy-btn"
                  :class="{ 'is-copied': copiedCode === c.code }"
                  :title="copiedCode === c.code ? '已复制' : '复制完整卡密'"
                  @click.stop.prevent="copyCode(c.code)"
                >
                  <svg v-if="copiedCode === c.code" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M20 6 9 17l-5-5" />
                  </svg>
                  <svg v-else width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <rect x="9" y="9" width="12" height="12" rx="2" />
                    <path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
                  </svg>
                </button>
              </div>
              <div class="code-sub">
                <button class="batch-link mono" :title="`点击筛选同批次 ${c.batch_id}`"
                        @click.stop.prevent="openBatch(c.batch_id)">{{ c.batch_id }}</button>
                <span class="hash">#{{ c.id }}</span>
              </div>
            </td>

            <!-- 所属代理（仅作者端有 agent_name / user_id） -->
            <td v-if="isAdmin">
              <div class="type-name">{{ c.agent_name || '—' }}</div>
            </td>

            <!-- 卡种 -->
            <td>
              <div class="type-name">{{ shortType(c.type_name) }}</div>
            </td>

            <!-- 状态 -->
            <td>
              <span class="status-pill" :class="statusMeta[rowStatus(c)]?.cls">
                <i class="status-dot" :style="{ background: statusMeta[rowStatus(c)]?.dot }"></i>
                {{ statusMeta[rowStatus(c)]?.label || c.status }}
              </span>
            </td>

            <!-- 剩余额度：已用/总量 + 进度条 + 校验次数 -->
            <td>
              <div class="quota-row">
                <span class="quota-num">
                  {{ usedDays(c) }}
                  <span class="quota-sep">/</span>
                  {{ c.duration_days }}
                </span>
                <span class="quota-unit">天</span>
                <span class="quota-hint" :class="{ 'is-idle': c.status === 'unused' }">
                  {{ c.status === 'unused' ? '未激活' : `剩余 ${c.remain_days ?? 0} 天` }}
                </span>
              </div>
              <div class="quota-bar">
                <div
                  class="quota-fill"
                  :class="{
                    'is-done': remainPercent(c) >= 100,
                    'is-warn': rowStatus(c) === 'expiring',
                    'is-idle': c.status === 'unused',
                  }"
                  :style="{ width: remainPercent(c) + '%' }"
                ></div>
              </div>
              <div v-if="c.redeemed_count > 0" class="quota-sub">
                累计校验 {{ c.redeemed_count }} 次
              </div>
            </td>

            <!-- 单价 / 可退价值 -->
            <td>
              <div class="price-cell">{{ money(c.unit_price) }}/小时</div>
              <div class="price-sub">剩余价值 {{ money(c.residual_value) }}</div>
            </td>

            <!-- 有效期 / 创建 -->
            <td>
              <div class="valid-cell">
                {{ c.expire_at ? c.expire_at.slice(0, 10) : `${c.duration_days} 天` }}
              </div>
              <div class="valid-sub">制于 {{ (c.created_at || '').slice(5, 16).replace('T', ' ') }}</div>
            </td>

            <!-- 操作：横排，日志图标 + 作废/恢复（对齐 Vento 单行样式） -->
            <td>
              <div class="row-actions">
                <button class="row-icon-btn" title="查看日志" @click="showCardLog(c)">
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                    <rect x="8" y="2" width="8" height="4" rx="1" />
                    <path d="M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2" />
                    <path d="M9 12h6M9 16h4" />
                  </svg>
                </button>
                <button
                  v-if="c.status !== 'disabled'"
                  class="row-btn"
                  @click="selectedIds = [c.id]; batchAction('disable')"
                >
                  <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                    <circle cx="12" cy="12" r="9" />
                    <path d="m6 6 12 12" />
                  </svg>
                  作废退回
                </button>
                <button
                  v-else
                  class="row-btn is-success"
                  @click="selectedIds = [c.id]; batchAction('enable')"
                >
                  <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M3 12a9 9 0 1 0 3-6.7M3 3v6h6" />
                  </svg>
                  恢复
                </button>
              </div>
            </td>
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

          <!-- 每页条数下拉 -->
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

    <!-- ── 底部浮动批量操作条（Vento 的勾选交互）───────────── -->
    <Transition name="float-up">
      <div v-if="selectedIds.length" class="float-bar">
        <span class="float-count">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
            <circle cx="12" cy="12" r="9" />
            <path d="M8 12l3 3 5-6" />
          </svg>
          已选 {{ selectedIds.length }} 张卡密
        </span>

        <span class="float-sep"></span>

        <button class="float-btn" @click="batchAction('disable')">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <circle cx="12" cy="12" r="9" />
            <path d="m6 6 12 12" />
          </svg>
          批量作废
          <i class="float-badge">{{ selectedIds.length }}</i>
        </button>

        <button class="float-btn" @click="batchAction('enable')">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M3 12a9 9 0 1 0 3-6.7M3 3v6h6" />
          </svg>
          批量恢复
          <i class="float-badge">{{ selectedIds.length }}</i>
        </button>

        <button class="float-btn is-danger" @click="batchAction('delete')">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M3 6h18M8 6V4a1 1 0 0 1 1-1h6a1 1 0 0 1 1 1v2M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6" />
          </svg>
          批量删除
          <i class="float-badge">{{ selectedIds.length }}</i>
        </button>

        <span class="float-sep"></span>

        <button class="float-clear" @click="selectedIds = []">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
            <path d="M18 6L6 18M6 6l12 12" />
          </svg>
          清空
        </button>
      </div>
    </Transition>
  </div>

    <!-- 卡密详情（右侧抽屉） -->
    <Teleport to="body">
      <Transition name="np-drawer-fade">
        <div v-if="detailCard" class="np-drawer-mask" @click.self="detailCard = null">
          <aside class="np-drawer">
            <!-- 头部 -->
            <header class="np-drawer-head">
              <div class="np-drawer-head-main">
                <h3 class="np-drawer-title">卡密详情</h3>
                <p class="np-drawer-sub">#{{ detailCard.id }} · {{ detailCard.type_name || '—' }}</p>
              </div>
              <div class="np-drawer-actions">
                <button class="np-icon-btn" :title="detailCollapsed ? '展开详情' : '收起详情'"
                        @click="detailCollapsed = !detailCollapsed">
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                       stroke-width="2" stroke-linecap="round" stroke-linejoin="round"
                       :style="{ transform: detailCollapsed ? 'rotate(180deg)' : 'none', transition: 'transform .15s ease' }">
                    <path d="m6 9 6 6 6-6" />
                  </svg>
                </button>
                <button class="np-icon-btn" title="关闭" @click="detailCard = null">
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                       stroke-width="2" stroke-linecap="round"><path d="M18 6L6 18M6 6l12 12" /></svg>
                </button>
              </div>
            </header>

            <!-- 内容 -->
            <div v-show="!detailCollapsed" class="np-drawer-body">
              <!-- 卡密本体 -->
              <section class="np-card is-plain">
                <div class="np-code-row">
                  <span class="np-code mono">{{ detailCard.code }}</span>
                  <button class="np-soft-btn" @click="copyCode(detailCard!.code)">
                    <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <rect width="14" height="14" x="8" y="8" rx="2" ry="2" />
                      <path d="M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2" />
                    </svg>
                    复制卡密
                  </button>
                </div>
                <span class="np-status" :class="statusMeta[rowStatus(detailCard)]?.cls">
                  <i :style="{ background: statusMeta[rowStatus(detailCard)]?.dot }"></i>
                  {{ statusMeta[rowStatus(detailCard)]?.label || detailCard.status }}
                </span>
              </section>

              <!-- 额度与有效期 -->
              <section class="np-card">
                <div class="np-card-head">
                  <h4>额度与有效期</h4>
                  <span class="np-card-extra">共 {{ detailCard.duration_days }} 天</span>
                </div>
                <div class="np-quota">
                  <b>{{ usedDays(detailCard) }} / {{ detailCard.duration_days }} 天</b>
                  <span>{{ detailCard.status === 'unused' ? '未激活' : `剩余 ${detailCard.remain_days ?? 0} 天` }}</span>
                </div>
                <div class="np-bar">
                  <div class="np-bar-fill" :style="{ width: remainPercent(detailCard) + '%' }"></div>
                </div>
                <div class="np-tiles">
                  <div class="np-tile">
                    <span>剩余天数</span>
                    <b>{{ detailCard.remain_days ?? 0 }} 天</b>
                  </div>
                  <div class="np-tile">
                    <span>单价</span>
                    <b>{{ money(detailCard.unit_price) }} / 小时</b>
                  </div>
                  <div class="np-tile">
                    <span>剩余价值</span>
                    <b>{{ money(detailCard.residual_value) }}</b>
                  </div>
                  <div class="np-tile">
                    <span>校验次数</span>
                    <b>{{ detailCard.redeemed_count }} 次</b>
                  </div>
                  <div class="np-tile">
                    <span>卡密类型</span>
                    <b>{{ detailCard.type_name || '—' }}</b>
                  </div>
                  <div class="np-tile">
                    <span>所属批次</span>
                    <button v-if="detailCard.batch_id" class="batch-link mono"
                            :title="`点击筛选同批次 ${detailCard.batch_id}`"
                            @click="openBatch(detailCard!.batch_id)">
                      {{ detailCard.batch_id }} ↗
                    </button>
                    <b v-else>—</b>
                  </div>
                </div>
              </section>

              <!-- 时间记录与备注 -->
              <section class="np-card">
                <div class="np-card-head">
                  <h4>时间记录与备注</h4>
                </div>
                <div class="np-pairs">
                  <div class="np-pair">
                    <span>激活时间</span>
                    <div>{{ detailCard.activated_at || '未激活' }}</div>
                  </div>
                  <div class="np-pair">
                    <span>到期时间</span>
                    <div>{{ detailCard.expire_at || '—' }}</div>
                  </div>
                  <div class="np-pair">
                    <span>创建时间</span>
                    <div>{{ detailCard.created_at || '—' }}</div>
                  </div>
                  <div class="np-pair">
                    <span>绑定机器</span>
                    <div class="mono">{{ detailCard.machine_code || '未绑定' }}</div>
                  </div>
                </div>
              </section>
            </div>

            <!-- 底部 -->
            <footer class="np-drawer-foot">
              <a class="np-foot-link" href="#" @click.prevent="goRedeem(detailCard.code)">
                <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                     stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <rect width="8" height="4" x="8" y="2" rx="1" ry="1" />
                  <path d="M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2" />
                  <path d="M12 11h4M12 16h4M8 11h.01M8 16h.01" />
                </svg>
                查看领取记录
                <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                     stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M7 7h10v10" /><path d="M7 17 17 7" />
                </svg>
              </a>
              <button class="np-ghost-btn" :disabled="!(detailCard.residual_value > 0)">
                <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                     stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <circle cx="12" cy="12" r="10" /><path d="M4.929 4.929 19.07 19.071" />
                </svg>
                {{ detailCard.residual_value > 0 ? `可退 ${money(detailCard.residual_value)}` : '无可退余款' }}
              </button>
            </footer>
          </aside>
        </div>
      </Transition>
    </Teleport>

    <!-- 二次确认 -->
    <Teleport to="body">
      <div v-if="confirmAction" class="np-mask" @click.self="confirmAction = null">
        <div class="np-modal">
          <h3 class="np-modal-title">确认{{ confirmAction.label }}</h3>
          <p class="np-modal-text">
            将{{ confirmAction.label }}选中的 {{ selectedIds.length }} 张卡密。
            <template v-if="confirmAction.action === 'disable'">作废会按当前价格立即退回余额。</template>
            <template v-else-if="confirmAction.action === 'enable'">恢复会按当前平台价重新计费。</template>
          </p>
          <div class="np-modal-foot">
            <button class="btn btn-ghost btn-sm" @click="confirmAction = null">取消</button>
            <button
              class="btn btn-primary btn-sm"
              @click="confirmAction && doBatchAction(confirmAction.action!); confirmAction = null"
            >确认{{ confirmAction.label }}</button>
          </div>
        </div>
      </div>
    </Teleport>
</template>

<style scoped>
.page {
  display: flex;
  flex-direction: column;
  gap: 12px;
  /* 固定宽度 + 居中：页面缩放时表格大小不变（对齐 Vento） */
  width: 100%;
  max-width: 1500px;
  margin: 0 auto;
}

/* ── 页头（标题在上，无右侧按钮）────────────────────────── */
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

/* ── 筛选栏 ───────────────────────────────────────────────── */
.filter-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

/* 筛选容器：搜索 + 批次 + 卡种 全部收进同一个圆角框 */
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

/* 批次输入占 38% 宽 */
.filter-input.is-batch {
  flex: 0 1 38%;
}

.filter-input::placeholder {
  color: var(--text-tertiary);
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

/* 有输入内容时的查询按钮（黑底白字） */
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



/* 竖线分隔符 */
.filter-sep {
  width: 1px;
  height: 16px;
  margin: 0 10px;
  background: var(--border);
  flex: none;
}

/* 卡种下拉：融入筛选容器，弹出层自定义美化 */
.type-select {
  position: relative;
  flex: 0 0 auto;
  height: 100%;
  display: flex;
  align-items: center;
}

.type-trigger {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 100%;
  padding: 0 8px 0 4px;
  font-size: var(--fs-caption);
  color: var(--text-primary);
  white-space: nowrap;
  border-radius: var(--radius-small);
  transition: background 0.12s ease;
}

.type-trigger:hover {
  background: var(--fill-hover);
}

.type-trigger-text {
  max-width: 120px;
  overflow: hidden;
  text-overflow: ellipsis;
}

.type-chevron {
  color: var(--text-tertiary);
  flex: none;
  transition: all var(--dur) var(--ease-standard);
}

.type-chevron.open {
  transform: rotate(180deg);
}

/* 弹出菜单 */
.type-menu {
  position: absolute;
  top: calc(100% + 8px);
  right: 0;
  z-index: 40;
  min-width: 168px;
  max-height: 280px;
  overflow-y: auto;
  padding: 5px;
  border-radius: var(--radius-card);
  border: 1px solid var(--border);
  background: var(--bg-container);
  box-shadow: var(--shadow-pop);
}

.type-item {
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
  transition: background 0.1s ease, color 0.1s ease;
}

.type-item:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

.type-item.active {
  background: var(--surface-tint-blue);
  color: var(--accent-blue);
  font-weight: 500;
}

/* 下拉展开动画 */
.menu-drop-enter-active,
.menu-drop-leave-active {
  transition: opacity 0.14s ease, transform 0.14s ease;
}

.menu-drop-enter-from,
.menu-drop-leave-to {
  opacity: 0;
  transform: translateY(-6px);
}

.status-tabs {
  display: flex;
  gap: 1px;
  margin-left: auto;
  padding: 3px;
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  flex: none;
}

.status-tab {
  height: 26px;
  padding: 0 11px;
  border-radius: var(--radius-small);
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  white-space: nowrap;
  transition: background 0.12s ease, color 0.12s ease, box-shadow 0.12s ease;
}

.status-tab:hover:not(.active) {
  color: var(--text-secondary);
}

.status-tab.active {
  /* 选中的页签用绿色高亮（对齐客户端 充值/注册 那种绿） */
  background: #12b76a;
  color: #fff;
  font-weight: 500;
  box-shadow: 0 2px 8px rgba(18, 183, 106, 0.28);
}
.status-tab.active:hover { background: #0fa860; color: #fff; }

/* 更多筛选紧跟状态组，不再推到最右 */
.more-btn {
  flex: none;
}

/* ── 提示条（比之前矮 10px）───────────────────────────────── */
.hint-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 4px 14px;
  min-height: 28px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-control);
  background: var(--surface-soft);
  font-size: var(--fs-caption);
  line-height: 1.4;
  color: var(--text-tertiary);
}

.hint-text {
  min-width: 0;
}

.hint-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: none;
}

.hint-count {
  color: var(--text-primary);
  font-weight: 500;
}

/* ── 底部浮动批量操作条 ───────────────────────────────────── */
.float-bar {
  position: fixed;
  left: 50%;
  bottom: 32px;
  transform: translateX(-50%);
  z-index: 60;
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 10px;
  border-radius: var(--radius-card);
  border: 1px solid var(--border);
  background: color-mix(in srgb, var(--bg-container) 94%, transparent);
  backdrop-filter: none;
  box-shadow: var(--shadow-pop-lg);
  white-space: nowrap;
}

.float-count {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 0 8px;
  font-size: var(--fs-caption);
  font-weight: 500;
  color: var(--text-primary);
}

.float-count svg {
  color: var(--accent-blue);
}

.float-sep {
  width: 1px;
  height: 16px;
  background: var(--border);
  flex: none;
}

.float-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 11px;
  border-radius: var(--radius-control);
  font-size: var(--fs-caption);
  color: var(--text-secondary);
  transition: background 0.12s ease, color 0.12s ease;
}

.float-btn:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

.float-btn.is-danger {
  color: var(--danger-text-bright);
}

.float-btn.is-danger:hover {
  background: var(--surface-tint-danger);
  color: var(--danger-text);
}

/* 数量角标 */
.float-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 17px;
  height: 17px;
  padding: 0 4px;
  border-radius: 999px;
  background: var(--surface-sunken);
  font-size: 10.5px;
  font-style: normal;
  font-weight: 600;
  color: var(--text-secondary);
}

.float-btn.is-danger .float-badge {
  background: var(--badge-danger-bg);
  color: var(--danger-text);
}

.float-clear {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 32px;
  padding: 0 11px;
  border-radius: var(--radius-control);
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  transition: background 0.12s ease, color 0.12s ease;
}

.float-clear:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

/* 浮出动画 */
.float-up-enter-active,
.float-up-leave-active {
  transition: all var(--dur) var(--ease-standard);
}

.float-up-enter-from,
.float-up-leave-to {
  opacity: 0;
  transform: translate(-50%, 16px);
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
  /* 固定布局：列宽严格按 th 设定，不被内容撑开、不随页面缩放变化 */
  table-layout: fixed;
  border-collapse: collapse;
  font-size: var(--fs-caption);
}

/* 单元格内文字超长时省略，避免撑破固定列宽 */
.table tbody td {
  overflow: hidden;
  text-overflow: ellipsis;
}

.table thead th {
  /* 与「生成批次」同样的呼吸感 */
  height: 44px;
  padding: 0 14px;
  text-align: left;
  font-size: var(--fs-small);
  font-weight: 500;
  letter-spacing: 0;
  color: var(--text-tertiary);
  background: var(--bg-layout);
  border-bottom: 1px solid var(--border);
  white-space: nowrap;
}

.table tbody td {
  /* 与「生成批次」一致：上下留白 10px，行高更舒展 */
  padding: 10px 14px;
  font-size: var(--fs-small);
  color: var(--text-secondary);
  border-bottom: 1px solid var(--a-line-faint);
  vertical-align: middle;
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

.table tbody tr.is-selected {
  background: var(--surface-row-selected);
}

.col-check {
  width: 42px;
  padding-left: 16px !important;
}

.col-check input {
  width: 15px;
  height: 15px;
  accent-color: var(--primary);
  cursor: pointer;
}

/* 卡密编码 */
.code-row {
  display: flex;
  align-items: center;
  gap: 6px;
}

.code {
  font-family: var(--font-mono);
  font-size: var(--fs-small);
  /* 加深一档：灰色太虚，跟批次号区分开（批次号仍是灰的） */
  font-weight: 600;
  font-feature-settings: var(--font-mono-feature);
  font-variant-numeric: tabular-nums;
  font-optical-sizing: auto;
  letter-spacing: 0;
  color: #111;                 /* 近黑：比 --text-secondary 实，跟灰批次号区分开 */
  word-break: break-all;
}

/* 复制按钮：常驻显示（Vento 不靠悬停） */
.copy-btn {
  flex: none;
  width: 20px;
  height: 20px;
  display: grid;
  place-items: center;
  border-radius: 4px;
  color: var(--text-tertiary);
  opacity: 0.55;
  transition: opacity 0.12s ease, background 0.12s ease;
}

tr:hover .copy-btn {
  opacity: 1;
}

.copy-btn:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

.code-sub {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 3px;
  font-size: 11px;
  color: var(--text-tertiary);
}

.hash {
  opacity: 0.75;
}

/* 卡种 */
.type-name {
  font-size: var(--fs-small);
  font-weight: 600;              /* 正文统一：与卡密编码同档 */
  color: #111;
}

.type-sub {
  margin-top: 2px;
  font-size: 11px;
  color: var(--text-tertiary);
}

/* 状态胶囊 */
.status-pill {
  display: inline-flex;
  align-items: center;
  flex-shrink: 0;
  gap: 5px;
  height: 24px;
  padding: 0 9px;
  border-radius: 999px;
  border: 1px solid var(--border-subtle);
  background: var(--surface-soft);
  font-size: 11.5px;
  color: var(--text-secondary);
  white-space: nowrap;
}

.status-dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  flex: none;
}

.status-pill.is-success { border-color: var(--border-success); background: var(--surface-tint-success); color: var(--success-text); }
.status-pill.is-info    { border-color: var(--border-info); background: var(--surface-tint-info); color: var(--info-text); }
.status-pill.is-warn    { border-color: var(--border-warning); background: var(--surface-tint-warning); color: var(--warning-text); }
.status-pill.is-neutral { border-color: var(--border-subtle); background: var(--surface-soft); color: var(--neutral-text); }
.status-pill.is-danger  { border-color: var(--border-danger); background: var(--surface-tint-danger); color: var(--danger-text); }

/* 剩余额度 */
.quota-row {
  display: flex;
  align-items: baseline;
  gap: 4px;
  margin-bottom: 6px;
}

.quota-num {
  font-size: var(--fs-small);
  font-weight: 500;
  color: var(--text-secondary);
}

.quota-sep {
  opacity: 0.4;
  margin: 0 1px;
}

.quota-unit {
  font-size: 11px;
  color: var(--text-tertiary);
}

.quota-hint {
  margin-left: 6px;
  font-size: var(--fs-small);
  font-weight: 600;
  color: #111;              /* 「剩余 X 天 / 未激活」当正文显示 */
}
/* 未激活：与正文同色同粗细，只是不再突出 */
.quota-hint.is-idle { color: #111; }

.quota-bar {
  height: 6px;
  border-radius: 999px;
  background: var(--surface-sunken);
  overflow: hidden;
}

.quota-fill {
  height: 100%;
  border-radius: 999px;
  background: var(--accent-blue);
  transition: all var(--dur-slow) var(--ease-standard);
}

/* 已用完：灰色满格（对齐 Vento 的灰条） */
.quota-fill.is-done {
  background: var(--border-strong);
}

/* 即将到期：黄色 */
.quota-fill.is-warn {
  background: var(--accent-amber);
}

/* 未激活：不显示填充 */
.quota-fill.is-idle {
  background: transparent;
}

.quota-sub {
  margin-top: 5px;
  font-size: 11px;
  color: var(--text-tertiary);
}

/* 单价 / 价值 */
.price-cell {
  font-size: var(--fs-small);
  font-weight: 600;              /* 正文统一 */
  color: #111;
}

.price-sub {
  margin-top: 2px;
  font-size: 11px;
  color: var(--text-tertiary);
}

/* 有效期 / 创建 */
.valid-cell {
  font-size: var(--fs-small);
  color: var(--text-secondary);
}

.valid-sub {
  margin-top: 2px;
  font-size: 11px;
  color: var(--text-tertiary);
}

/* 行操作：图标 + 文字横排，间距 14px（对齐 Vento） */
.row-actions {
  display: flex;
  align-items: center;
  gap: 14px;
  white-space: nowrap;
}

/* 日志图标按钮 */
.row-icon-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border-radius: var(--radius-tiny);
  color: var(--text-tertiary);
  transition: background 0.12s ease, color 0.12s ease;
}

.row-icon-btn:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

.row-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: var(--fs-caption);
  color: var(--text-secondary);
  transition: color 0.12s ease;
}

.row-btn:hover {
  color: var(--text-primary);
}

.row-btn.is-success:hover {
  color: var(--success-text);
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

/* 箭头纯图标：悬停才出浅灰底 */
.pager-arrow:hover:not(:disabled),
.pager-num:hover:not(:disabled):not(.active) {
  background: var(--surface-subtle);
  color: var(--text-primary);
}

.pager-arrow:disabled {
  opacity: 0.3;
  cursor: not-allowed;
}

/* 当前页：浅灰底 + 黑字（对齐 Vento，不用黑底反白） */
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

/* 浮层：用极细描边阴影代替 border，视觉更干净 */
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

/* 选项：无边框无描边，选中项淡蓝底 + 蓝字 */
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
  transition: background 0.1s ease, color 0.1s ease;
}

.page-size-item:hover {
  background: var(--surface-hover);
}

.page-size-item:focus-visible {
  background: var(--surface-hover);
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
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

@media (max-width: 1300px) {
  .filter-bar {
    flex-direction: column;
    align-items: stretch;
  }
  .search-group {
    max-width: none;
  }
  .more-btn {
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
  .table tbody td .ref-text,
  .table tbody td .trace-text {
    word-break: break-all;
    overflow-wrap: anywhere;
  }
}

/* ── 极窄屏：分页换行，不挤压 ─────────────────────────────── */
@media (max-width: 640px) {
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
/* 轻量弹窗（卡密明细 / 二次确认） */
.np-mask {
  position: fixed;
  inset: 0;
  z-index: 1200;
  display: grid;
  place-items: center;
  background: rgba(24, 24, 27, 0.32);
}
.np-modal {
  width: min(460px, 92vw);
  padding: 18px 20px 14px;
  border-radius: 14px;
  background: var(--bg-container);
  border: 1px solid var(--border);
  box-shadow: 0 20px 48px rgba(24, 24, 27, 0.22);
}
.np-modal-title { margin: 0 0 10px; font-size: var(--fs-subtitle); font-weight: 600; color: var(--text-primary); }
.np-modal-text { margin: 0 0 6px; font-size: var(--fs-caption); color: var(--text-secondary); line-height: 1.7; }
.np-modal-list {
  list-style: none;
  margin: 0;
  padding: 10px 12px;
  max-height: 260px;
  overflow-y: auto;
  border-radius: 10px;
  background: var(--bg-layout);
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.np-modal-list li { font-size: var(--fs-small); color: var(--text-secondary); font-family: var(--font-mono); word-break: break-all; }
.np-modal-foot { display: flex; justify-content: flex-end; gap: 8px; margin-top: 14px; }
/* 复制成功：图标变绿勾 */
.copy-btn.is-copied {
  color: #12b76a;
  border-color: rgba(18, 183, 106, 0.45);
  background: rgba(18, 183, 106, 0.10);
}

/* 批次号：默认跟普通小字一样（灰、11px）；hover 出下划线 + 加深到卡密同色 */
.batch-link {
  border: none;
  background: transparent;
  padding: 0;
  margin: 0;
  font: inherit;
  line-height: 1.15;                       /* 收紧行高，下划线贴近文字 */
  color: inherit;
  cursor: pointer;
  text-decoration: none;
  transition: color 0.12s ease;
}
.batch-link:hover {
  color: #111;                             /* 与卡密编码同一档黑 */
  text-decoration: underline;
  text-decoration-thickness: 1px;
  text-underline-offset: 1px;              /* 1px 即可，紧贴基线 */
}
.batch-link:active { color: #111; }
/* 详情里的跳转链接（批次 / 领取记录） */
.np-modal-links {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  padding: 4px 2px 10px;
  font-size: 12.5px;
}
.np-modal-links .batch-link { color: var(--text-secondary); }
.np-modal-links .batch-link:hover { color: #111; text-decoration: underline; text-decoration-thickness: 1px; text-underline-offset: 1px; }

/* ══ 卡密详情抽屉（右侧滑出，对齐 Lobe Drawer） ══════════════════ */
.np-drawer-mask {
  position: fixed;
  inset: 0;
  z-index: 900;
  background: rgba(0, 0, 0, 0.32);
  display: flex;
  justify-content: flex-end;
}
.np-drawer {
  width: min(660px, 94vw);
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--surface, #fff);
  border-left: 1px solid var(--border-subtle, #eee);
  box-shadow: -6px 0 24px rgba(0, 0, 0, 0.06);
}

/* 头部：标题 15px 600，副标题 12px 灰 */
.np-drawer-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 18px 24px;
  border-bottom: 1px solid var(--border-subtle, #eee);
}
.np-drawer-title {
  margin: 0 0 3px;
  font-size: 15px;
  font-weight: 600;
  color: #111;
  letter-spacing: -0.1px;
}
.np-drawer-sub {
  margin: 0;
  font-size: 12px;
  color: var(--text-tertiary, #8a8a8a);
}
.np-drawer-actions { display: flex; align-items: center; gap: 4px; }
.np-icon-btn {
  border: 1px solid var(--border-subtle, #eee);
  background: #fff;
  color: var(--text-tertiary, #8a8a8a);
  width: 26px;
  height: 26px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 7px;
  cursor: pointer;
  padding: 0;
  transition: background 0.12s ease, color 0.12s ease;
}
.np-icon-btn:hover { background: var(--surface-row-hover, #f5f5f5); color: #111; }

/* 内容区：20/24 内边距，卡片间距 14 */
.np-drawer-body {
  flex: 1;
  overflow-y: auto;
  padding: 18px 24px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

/* 卡片：白底细边框圆角；纯展示卡（卡密本体）用浅灰底无边框 */
.np-card {
  border: 1px solid var(--border-subtle, #eee);
  border-radius: 12px;
  padding: 16px 18px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  background: #fff;
}
.np-card.is-plain {
  background: var(--surface-row-hover, #fafafa);
  border-color: transparent;
  gap: 10px;
}
.np-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.np-card-head h4 {
  margin: 0;
  font-size: 13px;
  font-weight: 600;
  color: #111;
}
.np-card-extra { font-size: 12px; color: var(--text-tertiary, #8a8a8a); }

/* 卡密行 */
.np-code-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
}
.np-code {
  font-size: 14px;
  font-weight: 700;
  color: #111;
  letter-spacing: 0;
  word-break: break-all;
  line-height: 1.4;
}
.np-soft-btn {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 12px;
  border-radius: 7px;
  border: 1px solid var(--border-subtle, #e6e6e6);
  background: #fff;
  color: #111;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition: background 0.12s ease, border-color 0.12s ease;
}
.np-soft-btn:hover { background: #fff; border-color: #d0d0d0; }

/* 状态药丸 */
.np-status {
  align-self: flex-start;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 500;
  background: #fff;
  border: 1px solid var(--border-subtle, #eee);
  color: var(--text-secondary, #666);
}
.np-status i { width: 5px; height: 5px; border-radius: 50%; }

/* 额度行 + 进度条 */
.np-quota { display: flex; align-items: baseline; gap: 10px; }
.np-quota b { font-size: 13px; font-weight: 600; color: #111; }
.np-quota span { font-size: 12px; color: var(--text-tertiary, #8a8a8a); }
.np-bar {
  height: 4px;
  border-radius: 999px;
  background: var(--surface-row-hover, #f0f0f0);
  overflow: hidden;
}
.np-bar-fill {
  height: 100%;
  border-radius: 999px;
  background: #111;
  opacity: 0.75;
  transition: width 0.2s ease;
}

/* 数值小卡：三列浅灰块 */
.np-tiles {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.np-tile {
  background: var(--surface-row-hover, #fafafa);
  border-radius: 9px;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 5px;
  min-width: 0;
}
.np-tile > span {
  font-size: 11.5px;
  color: var(--text-tertiary, #8a8a8a);
  line-height: 1.2;
}
.np-tile > b {
  font-size: 13px;
  font-weight: 600;
  color: #111;
  line-height: 1.3;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 时间记录：两列，标签灰小字 + 值常规字重 */
.np-pairs {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px 20px;
}
.np-pair { display: flex; flex-direction: column; gap: 4px; min-width: 0; }
.np-pair > span { font-size: 11.5px; color: var(--text-tertiary, #8a8a8a); }
.np-pair > div {
  font-size: 12.5px;
  font-weight: 500;
  color: #111;
  word-break: break-all;
}

/* 底部 */
.np-drawer-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 24px;
  border-top: 1px solid var(--border-subtle, #eee);
}
.np-foot-link {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: var(--text-secondary, #666);
  text-decoration: none;
}
.np-foot-link:hover { color: #111; }
.np-ghost-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 28px;
  padding: 0 12px;
  border-radius: 7px;
  border: 1px solid var(--border-subtle, #eee);
  background: #fff;
  color: var(--text-tertiary, #8a8a8a);
  font-size: 12px;
  cursor: not-allowed;
}
.np-ghost-btn:not(:disabled) { color: #111; cursor: pointer; }
.np-ghost-btn:not(:disabled):hover { border-color: #d0d0d0; }

/* 进出场 */
.np-drawer-fade-enter-active,
.np-drawer-fade-leave-active { transition: opacity 0.18s ease; }
.np-drawer-fade-enter-active .np-drawer,
.np-drawer-fade-leave-active .np-drawer { transition: transform 0.18s ease; }
.np-drawer-fade-enter-from,
.np-drawer-fade-leave-to { opacity: 0; }
.np-drawer-fade-enter-from .np-drawer,
.np-drawer-fade-leave-to .np-drawer { transform: translateX(24px); }

</style>
