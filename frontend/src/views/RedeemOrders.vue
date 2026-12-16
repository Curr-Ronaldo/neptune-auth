<script setup lang="ts">
import { copyWithToast } from '../utils/clipboard'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type { AgentInfo, PageResult } from '../api'
import { useScope, normalizeRedeemOrder, type SharedRedeemOrder } from '../api/scope'
import { useRoute } from 'vue-router'
import { toastError, toastSuccess } from '../composables/useToast'

defineProps<{ agent?: AgentInfo | null }>()

/** 共享组件：作用域由路由 meta.scope 决定（代理端 / 作者端） */
const { api, isAdmin, link } = useScope()

const loading = ref(true)
const items = ref<SharedRedeemOrder[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(10)
const cardCode = ref('')
const orderNo = ref('')
const filterDays = ref<'1' | '7' | '30' | 'all'>('7')
const showPageSize = ref(false)
/** 已点击「获取凭证」的订单 id —— 这些行显示完整账号 */
const revealed = ref<number[]>([])
/** 详情抽屉：当前查看的订单 */
const activeOrder = ref<RedeemOrder | null>(null)
const drawerOpen = ref(false)
/** 抽屉里是否已展开凭证 */
const drawerRevealed = ref(false)

function openDetail(o: RedeemOrder) {
  activeOrder.value = o
  drawerRevealed.value = false
  drawerOpen.value = true
}

function closeDetail() {
  drawerOpen.value = false
  drawerRevealed.value = false
  // 关闭即清除，原版行为
  activeOrder.value = null
}

function revealInDrawer() {
  if (!activeOrder.value) return
  drawerRevealed.value = true
  if (!revealed.value.includes(activeOrder.value.id)) {
    revealed.value.push(activeOrder.value.id)
  }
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

const rangeTabs = [
  { key: '1', label: '今日' },
  { key: '7', label: '近 7 天' },
  { key: '30', label: '近 30 天' },
  { key: 'all', label: '全部' },
] as const

const rangeText = computed(() => {
  const r = rangeTabs.find((x) => x.key === filterDays.value)
  return r ? r.label : '全部'
})

const pageSuccess = computed(() => items.value.filter((o) => o.result === 'ok').length)
const pageFailure = computed(() => items.value.filter((o) => o.result !== 'ok').length)
const pageAgents = computed(() => new Set(items.value.map((o) => o.agent_name).filter(Boolean)).size)

/** 订单类型：ok → 正常领取，其余 → 校验失败 */
function orderType(o: RedeemOrder) {
  return o.result === 'ok'
    ? { label: '正常领取', cls: 'is-success', dot: 'var(--accent-green)' }
    : { label: '校验失败', cls: 'is-danger', dot: 'var(--danger)' }
}

/** 机器码脱敏：前 4 位 + *** + 后 4 位 */
function maskMachine(code: string): string {
  if (!code) return '—'
  if (code.length <= 10) return code.slice(0, 2) + '***'
  return code.slice(0, 4) + '***' + code.slice(-4)
}

function isRevealed(o: RedeemOrder) {
  return revealed.value.includes(o.id)
}

async function load() {
  loading.value = true
  try {
    const qs = new URLSearchParams({
      page: String(page.value),
      page_size: String(pageSize.value),
    })
    if (cardCode.value.trim()) qs.set('cardCode', cardCode.value.trim())
    if (orderNo.value.trim()) qs.set('orderNo', orderNo.value.trim())
    if (filterDays.value !== 'all') qs.set('days', filterDays.value)

    const res = await api.get<PageResult<any>>(`/redeem-orders?${qs}`)
    items.value = (res.items || []).map(normalizeRedeemOrder)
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

function reset() {
  cardCode.value = ''
  orderNo.value = ''
  filterDays.value = '7'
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

function copyText(text: string, label = '已复制') {
  void copyWithToast(text, label)
}

/** 导出当前页为 CSV */
function exportCsv() {
  if (!items.value.length) {
    toastError('当前没有可导出的数据')
    return
  }
  const head = ['订单号', '领取时间', '卡密', '卡种', '订单类型', '绑定机器', '客户端IP', '备注']
  const rows = items.value.map((o) => [
    o.order_no,
    (o.created_at || '').replace('T', ' ').slice(0, 19),
    o.card_code,
    o.card_type_name,
    orderType(o).label,
    o.machine_code,
    o.client_ip,
    o.message || '',
  ])
  const csv = [head, ...rows]
    .map((r) => r.map((v) => `"${String(v).replace(/"/g, '""')}"`).join(','))
    .join('\n')
  const blob = new Blob(['\ufeff' + csv], { type: 'text/csv;charset=utf-8' })
  const a = document.createElement('a')
  a.href = URL.createObjectURL(blob)
  a.download = `redeem-orders-${new Date().toISOString().slice(0, 10)}.csv`
  a.click()
  URL.revokeObjectURL(a.href)
  toastSuccess('已导出 CSV')
}

watch(filterDays, () => {
  page.value = 1
  load()
})

/** Esc 关闭详情抽屉 */
function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape' && drawerOpen.value) {
    closeDetail()
  }
}

const route = useRoute()

onMounted(() => {
  document.addEventListener('keydown', onKeydown)
  // 从卡密详情点「查看领取记录」跳过来：?card=xxx 自动筛选
  const fromQuery = String(route.query.card || '').trim()
  if (fromQuery) cardCode.value = fromQuery
  load()
})

onBeforeUnmount(() => document.removeEventListener('keydown', onKeydown))
</script>

<template>
  <div class="page" :class="{ 'admin-orders': isAdmin }">
    <!-- 管理端页头 -->
    <header v-if="isAdmin" class="ax-hero a-rise">
      <div class="ax-hero-main">
        <div>
          <div class="ax-eyebrow">SUPER ADMIN · REDEMPTION AUDIT</div>
          <h1 class="ax-title">领取记录</h1>
          <p class="ax-desc">检索全平台卡密领取结果、归属代理与机器绑定信息；机器码默认脱敏，凭证按需查看。</p>
          <div class="ax-hero-meta">
            <span class="ax-chip"><i class="is-green"></i>共 {{ total }} 条记录</span>
            <span class="ax-chip"><i></i>时间范围：{{ rangeText }}</span>
            <span class="ax-chip"><i class="is-amber"></i>当前页 {{ items.length }} 条</span>
          </div>
        </div>
      </div>
      <div class="ax-hero-actions">
        <button class="a-btn is-ghost is-sm" @click="exportCsv">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10l5 5 5-5M12 15V3" />
          </svg>
          导出本页
        </button>
        <button class="a-btn is-ghost is-sm" :disabled="loading" @click="load">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 12a9 9 0 1 1-3-6.7M21 3v6h-6" />
          </svg>
          刷新
        </button>
      </div>
    </header>

    <div v-if="isAdmin" class="ax-stats a-rise">
      <div class="ax-stat">
        <div class="ax-stat-label"><span class="ax-stat-dot is-blue"></span>筛选结果</div>
        <div class="ax-stat-value">{{ total }}<small>笔</small></div>
        <div class="ax-stat-foot">符合当前查询条件的全部记录</div>
      </div>
      <div class="ax-stat">
        <div class="ax-stat-label"><span class="ax-stat-dot is-green"></span>本页成功</div>
        <div class="ax-stat-value">{{ pageSuccess }}<small>笔</small></div>
        <div class="ax-stat-foot">当前页正常领取订单</div>
      </div>
      <div class="ax-stat">
        <div class="ax-stat-label"><span class="ax-stat-dot is-red"></span>本页校验失败</div>
        <div class="ax-stat-value">{{ pageFailure }}<small>笔</small></div>
        <div class="ax-stat-foot">当前页校验未通过订单</div>
      </div>
      <div class="ax-stat">
        <div class="ax-stat-label"><span class="ax-stat-dot is-amber"></span>涉及代理</div>
        <div class="ax-stat-value">{{ pageAgents }}<small>个</small></div>
        <div class="ax-stat-foot">当前页不同代理账号数</div>
      </div>
    </div>

    <!-- 代理端页头 -->
    <header v-else class="page-head">
      <div>
        <h1 class="page-title">领取记录</h1>
        <p class="page-desc">
          查询名下卡密的客户领取记录；机器码默认脱敏隐藏，点击「获取凭证」可按需查看完整绑定信息
          <span class="chip chip-plain">共 {{ total }} 条记录</span>
          <span class="chip chip-plain">时间范围：{{ rangeText }}</span>
        </p>
      </div>
      <div class="head-actions">
        <button class="btn btn-outline btn-sm" @click="exportCsv">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10l5 5 5-5M12 15V3" />
          </svg>
          导出本页 CSV
        </button>
        <button class="btn btn-outline btn-icon" title="刷新" @click="load">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 12a9 9 0 1 1-3-6.7M21 3v6h-6" />
          </svg>
        </button>
      </div>
    </header>

    <!-- ── 筛选栏 ────────────────────────────────────────────── -->
    <div class="filter-bar" :class="{ 'admin-filter-bar': isAdmin }">
      <div class="filter-group">
        <svg class="search-icon" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
          <rect x="3" y="4" width="18" height="16" rx="2" />
          <path d="M7 9h10M7 13h6" />
        </svg>
        <input v-model="cardCode" class="filter-input" placeholder="筛选卡密编码…" @keyup.enter="search" />
        <button v-if="cardCode" class="clear-btn" title="清空卡密编码" @click.stop="cardCode = ''">
          <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round">
            <path d="M18 6L6 18M6 6l12 12" />
          </svg>
        </button>
        <span class="filter-sep"></span>
        <svg class="search-icon" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
          <circle cx="11" cy="11" r="7" />
          <path d="m20 20-3.5-3.5" />
        </svg>
        <input v-model="orderNo" class="filter-input" placeholder="筛选订单编号…" @keyup.enter="search" />
        <button v-if="orderNo" class="clear-btn" title="清空订单编号" @click.stop="orderNo = ''">
          <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round">
            <path d="M18 6L6 18M6 6l12 12" />
          </svg>
        </button>
      <button
        v-if="cardCode || orderNo"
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
          v-for="r in rangeTabs"
          :key="r.key"
          class="status-tab"
          :class="{ active: filterDays === r.key }"
          @click="filterDays = r.key"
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
    <div class="table-wrap" :class="{ 'admin-orders-table': isAdmin }">
      <header v-if="isAdmin" class="orders-table-head">
        <div>
          <h2>领取事件</h2>
          <p>订单号、卡密归属、代理与设备凭证</p>
        </div>
        <span class="ax-pill">{{ rangeText }} · {{ total }} 条</span>
      </header>
      <table class="table" :class="{ 'admin-orders-grid': isAdmin }">
        <thead>
          <tr>
            <th style="width: 300px">订单号 / 领取时间</th>
            <th style="width: 340px">关联卡密 / 卡种</th>
            <th v-if="isAdmin" style="width: 130px">所属代理</th>
            <th style="width: 150px">订单类型</th>
            <th style="width: 260px">所绑机器（默认脱敏）</th>
            <th style="width: 150px">机器凭证</th>
          </tr>
        </thead>
        <tbody>
          <tr v-if="loading">
            <td :colspan="isAdmin ? 6 : 5"><div class="skeleton" style="height: 44px; margin: 6px 0"></div></td>
          </tr>
          <tr v-else-if="!items.length">
            <td :colspan="isAdmin ? 6 : 5"><div class="table-empty">还没有领取记录</div></td>
          </tr>

          <tr v-for="o in items" :key="o.id">
            <!-- 订单号 / 时间 -->
            <td>
              <div class="code-row">
                <span class="mono strong">{{ o.order_no }}</span>
                <button class="copy-btn" title="复制订单号" @click="copyText(o.order_no, '已复制订单号')">
                  <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <rect x="9" y="9" width="12" height="12" rx="2" />
                    <path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
                  </svg>
                </button>
              </div>
              <div class="sub-line">{{ (o.created_at || '').replace('T', ' ').slice(0, 19) }}</div>
            </td>

            <!-- 关联卡密 / 卡种 -->
            <td>
              <div class="code-row">
                <span class="mono strong">{{ o.card_code.length > 26 ? o.card_code.slice(0, 26) + '…' : o.card_code }}</span>
                <router-link :to="link(`/cards?code=${o.card_code}`)" class="jump-btn" title="查看该卡密">
                  <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M7 17L17 7M17 7H8M17 7v9" />
                  </svg>
                </router-link>
              </div>
              <div class="sub-line">{{ o.card_type_name }}</div>
            </td>

            <!-- 所属代理（仅作者端返回 agent_name） -->
            <td v-if="isAdmin">
              <div class="mono">{{ o.agent_name || '—' }}</div>
            </td>

            <!-- 订单类型 -->
            <td>
              <span class="status-pill" :class="orderType(o).cls">
                <i class="status-dot" :style="{ background: orderType(o).dot }"></i>
                {{ orderType(o).label }}
              </span>
            </td>

            <!-- 所绑机器 -->
            <td>
              <span v-if="isRevealed(o)" class="mono reveal-text">{{ o.machine_code }}</span>
              <span v-else class="mono muted-text">{{ maskMachine(o.machine_code) }}</span>
              <div v-if="o.message" class="sub-line">{{ o.message }}</div>
            </td>

            <!-- 机器凭证 -->
            <td>
              <button class="cred-btn" @click="openDetail(o)">
                <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <circle cx="8" cy="15" r="4" />
                  <path d="m10.8 12.2 7.2-7.2 2 2-2 2 2 2-2 2-2-2-1.5 1.5" />
                </svg>
                {{ isRevealed(o) ? '查看凭证' : '获取凭证' }}
              </button>
            </td>
          </tr>
        </tbody>
      </table>

      <!-- ── 分页 ──────────────────────────────────────────── -->
      <div class="pager">
        <span class="pager-total">共 {{ total }} 条记录</span>
        <div class="pager-right">
          <button class="pager-arrow" :disabled="page === 1" @click="goPage(page - 1)">
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="m15 18-6-6 6-6" />
            </svg>
          </button>
          <button
            v-for="(p, i) in pageNumbers"
            :key="i"
            class="pager-num"
            :class="{ active: p === page }"
            :disabled="p === '...'"
            @click="typeof p === 'number' && goPage(p)"
          >
            {{ p }}
          </button>
          <button class="pager-arrow" :disabled="page === totalPages" @click="goPage(page + 1)">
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

    <!-- ── 右侧抽屉：订单详情与凭证 ────────────────────────── -->
    <Transition name="drawer">
      <div v-if="drawerOpen && activeOrder" class="drawer-mask">
        <aside class="drawer" role="dialog" aria-modal="true">
          <header class="drawer-head">
            <div>
              <h2 class="drawer-title">订单详情与凭证</h2>
              <div class="drawer-sub mono">{{ activeOrder.order_no }}</div>
            </div>
            <button class="drawer-close" @click="closeDetail">
              <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
                <path d="M18 6L6 18M6 6l12 12" />
              </svg>
            </button>
          </header>

          <div class="drawer-body">
            <!-- 订单信息卡 -->
            <div class="info-card">
              <div class="info-grid">
                <div class="info-field">
                  <span class="info-label">订单编号</span>
                  <div class="info-value-row">
                    <span class="mono info-value">{{ activeOrder.order_no }}</span>
                    <button class="copy-btn" title="复制" @click="copyText(activeOrder.order_no, '已复制订单号')">
                      <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                        <rect x="9" y="9" width="12" height="12" rx="2" />
                        <path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
                      </svg>
                    </button>
                  </div>
                </div>

                <div class="info-field">
                  <span class="info-label">领取时间（北京时间）</span>
                  <span class="info-value">{{ (activeOrder.created_at || '').replace('T', ' ').slice(0, 19) }}</span>
                </div>

                <div class="info-field">
                  <span class="info-label">关联卡密</span>
                  <div class="info-value-row">
                    <span class="mono info-value">{{ activeOrder.card_code }}</span>
                    <router-link :to="link(`/cards?code=${activeOrder.card_code}`)" class="copy-btn" title="查看卡密">
                      <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                        <path d="M7 17L17 7M17 7H8M17 7v9" />
                      </svg>
                    </router-link>
                  </div>
                </div>

                <div class="info-field">
                  <span class="info-label">所属卡种</span>
                  <span class="info-value">{{ activeOrder.card_type_name }}</span>
                </div>

                <div class="info-field info-full">
                  <span class="info-label">所绑机器（脱敏）</span>
                  <span class="mono info-value">
                    {{ drawerRevealed ? activeOrder.machine_code : maskMachine(activeOrder.machine_code) }}
                  </span>
                </div>

                <div class="info-field info-full">
                  <span class="info-label">客户端 IP / 结果</span>
                  <span class="info-value">
                    <span class="mono">{{ activeOrder.client_ip }}</span>
                    <span class="sep">·</span>
                    {{ orderType(activeOrder).label }}
                    <template v-if="activeOrder.message">
                      <span class="sep">·</span>{{ activeOrder.message }}
                    </template>
                  </span>
                </div>
              </div>
            </div>

            <!-- 黄色安全提醒 -->
            <div class="warn-box">
              <svg class="warn-icon" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <path d="M10.3 3.9 1.8 18a2 2 0 0 0 1.7 3h17a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z" />
                <path d="M12 9v4M12 17h.01" />
              </svg>
              <div>
                <b class="warn-title">安全提醒</b>
                <p class="warn-desc">
                  请确认当前未处于屏幕共享、直播或录屏环境。每次查看机器凭证均会记录操作日志，
                  请仅在客户售后核对时按需获取。
                </p>
              </div>
            </div>

            <!-- 凭证保护卡 -->
            <div class="guard-card">
              <div class="guard-head">
                <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <rect x="4" y="10" width="16" height="11" rx="2" />
                  <path d="M8 10V7a4 4 0 0 1 8 0v3" />
                </svg>
                <b>机器凭证默认隐藏保护</b>
              </div>
              <p class="guard-desc">
                点击下方按钮可查看本笔订单对应的完整机器码与客户端信息。关闭窗口或切换订单后，将自动清除已显示的凭证。
              </p>

              <button v-if="!drawerRevealed" class="guard-btn" @click="revealInDrawer">
                <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <circle cx="8" cy="15" r="4" />
                  <path d="m10.8 12.2 7.2-7.2 2 2-2 2 2 2-2 2-2-2-1.5 1.5" />
                </svg>
                获取机器凭证
              </button>
              <button v-else class="guard-btn is-copy" @click="copyText(activeOrder.machine_code, '已复制完整机器码')">
                <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <rect x="9" y="9" width="12" height="12" rx="2" />
                  <path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
                </svg>
                复制完整机器码
              </button>
            </div>
          </div>

          <footer class="drawer-foot">
            <span class="foot-hint">关闭后自动隐藏机器凭证</span>
            <button class="btn btn-outline btn-sm" @click="closeDetail">关闭</button>
          </footer>
        </aside>
      </div>
    </Transition>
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

/* ── 筛选栏 ───────────────────────────────────────────────── */
.filter-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.filter-group {
  display: flex;
  align-items: center;
  flex: 1;
  min-width: 380px;
  height: 38px;
  padding: 0 12px;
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

/* 时间范围标签 */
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

.code-row {
  display: flex;
  align-items: center;
  gap: 6px;
}

.strong {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-primary);
}

.sub-line {
  margin-top: 3px;
  font-size: 11px;
  color: var(--text-tertiary);
}

.copy-btn,
.jump-btn {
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

tr:hover .copy-btn,
tr:hover .jump-btn {
  opacity: 1;
}

.copy-btn:hover,
.jump-btn:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

/* 订单类型胶囊 */
.status-pill {
  display: inline-flex;
  align-items: center;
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
.status-pill.is-danger  { border-color: var(--border-danger); background: var(--surface-tint-danger); color: var(--danger-text); }

/* 机器码：脱敏 vs 完整 */
.muted-text {
  font-size: 12px;
  color: var(--text-tertiary);
  letter-spacing: 0.3px;
}

.reveal-text {
  font-size: 12px;
  color: var(--text-primary);
  font-weight: 500;
  word-break: break-all;
}

/* 获取凭证按钮 */
.cred-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 30px;
  padding: 0 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: var(--fs-caption);
  color: var(--text-secondary);
  white-space: nowrap;
  transition: background 0.12s ease, border-color 0.12s ease, color 0.12s ease;
}

.cred-btn:hover {
  border-color: var(--border-strong);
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

/* ── 右侧详情抽屉 ─────────────────────────────────────────── */
.drawer-mask {
  position: fixed;
  inset: 0;
  z-index: 100;
  background: var(--overlay-soft);
  display: flex;
  justify-content: flex-end;
}

.drawer {
  width: min(620px, 100vw);
  max-width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--bg-container);
  box-shadow: var(--shadow-dialog);
}

.drawer-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: 18px 24px;
  border-bottom: 1px solid var(--border-subtle);
}

.drawer-title {
  margin: 0 0 3px;
  font-size: 16px;
  font-weight: 600;
}

.drawer-sub {
  font-size: 12px;
  color: var(--text-tertiary);
}

.drawer-close {
  width: 28px;
  height: 28px;
  flex: none;
  display: grid;
  place-items: center;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
}

.drawer-close:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

.drawer-body {
  flex: 1;
  overflow-y: auto;
  padding: 20px 24px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

/* 订单信息卡：浅灰底 + 两列栅格 */
.info-card {
  padding: 16px 18px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-card);
  background: var(--surface-soft);
}

.info-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 16px 24px;
}

.info-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.info-full {
  grid-column: 1 / -1;
}

.info-label {
  font-size: 11.5px;
  color: var(--text-tertiary);
}

.info-value-row {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.info-value {
  font-size: 12.5px;
  color: var(--text-primary);
  word-break: break-all;
}

.info-value .sep {
  margin: 0 5px;
  opacity: 0.45;
}

/* 黄色警示 */
.warn-box {
  display: flex;
  gap: 10px;
  padding: 13px 14px;
  border: 1px solid var(--border-warning);
  border-radius: var(--radius-card);
  background: var(--surface-tint-warning);
}

.warn-icon {
  flex: none;
  margin-top: 1px;
  color: var(--warning-text);
}

.warn-title {
  display: block;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--warning-text);
  margin-bottom: 3px;
}

.warn-desc {
  margin: 0;
  font-size: 11.5px;
  line-height: 1.65;
  color: var(--warning-text);
}

/* 凭证保护卡 */
.guard-card {
  padding: 16px 18px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-card);
  background: var(--bg-container);
}

.guard-head {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 13px;
  color: var(--text-primary);
  margin-bottom: 8px;
}

.guard-desc {
  margin: 0 0 14px;
  font-size: 11.5px;
  line-height: 1.7;
  color: var(--text-tertiary);
}

.guard-btn {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  width: 100%;
  height: 40px;
  border-radius: var(--radius-control);
  background: var(--primary);
  color: var(--btn-primary-text);
  font-size: var(--fs-body);
  font-weight: 500;
  cursor: pointer;
  transition: background 0.12s ease;
}

.guard-btn:hover {
  background: var(--primary-hover);
}

/* 已展开后变绿，提示可复制 */
.guard-btn.is-copy {
  background: var(--success-text);
  color: var(--on-dark-strong);
}

.guard-btn.is-copy:hover {
  background: var(--success-text);
  opacity: 0.9;
}

/* 底部 */
.drawer-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 24px;
  border-top: 1px solid var(--border-subtle);
}

.foot-hint {
  font-size: 11.5px;
  color: var(--text-tertiary);
}

/* 抽屉滑入 */
.drawer-enter-active,
.drawer-leave-active {
  transition: all var(--dur) var(--ease-standard);
}

.drawer-enter-active .drawer,
.drawer-leave-active .drawer {
  transition: all var(--dur) var(--ease-standard);
}

.drawer-enter-from,
.drawer-leave-to {
  opacity: 0;
}

.drawer-enter-from .drawer,
.drawer-leave-to .drawer {
  transform: translateX(100%);
}

@media (max-width: 1300px) {
  .filter-bar {
    flex-direction: column;
    align-items: stretch;
  }
}

/* ── 窄屏适配 ─────────────────────────────────────────────── */
@media (max-width: 768px) {
  .filter-bar {
    flex-direction: column;
    align-items: stretch;
  }

  .filter-group {
    min-width: 0;
  }

  .cat-tabs,
  .range-tabs,
  .status-tabs {
    margin-left: 0;
    flex-wrap: wrap;
  }
}

@media (max-width: 480px) {
  .drawer-head {
    padding: 14px 16px;
  }

  .drawer-body {
    padding: 14px 16px;
  }

  .drawer-foot {
    padding: 12px 16px;
    flex-wrap: wrap;
  }

  .pager {
    flex-wrap: wrap;
    padding: 12px;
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

/* ══ 管理端领取记录 ══ */
.admin-orders {
  gap: 14px;
}

.admin-orders .admin-filter-bar {
  width: 100%;
  min-width: 0;
  box-sizing: border-box;
  padding: 10px 12px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-card);
  background: var(--bg-container);
}

.admin-orders .admin-filter-bar .filter-group {
  width: 100%;
  max-width: 100%;
  min-width: 0;
  max-width: 520px;
  box-sizing: border-box;
  flex: none;
  height: 36px;
  border-color: var(--border-subtle);
  background: var(--bg-layout);
}

.admin-orders .admin-filter-bar .status-tabs {
  align-self: flex-start;
  margin-left: 0;
}

.admin-orders .admin-filter-bar .more-btn {
  align-self: flex-start;
}

.admin-orders .admin-orders-table {
  max-width: 100%;
  min-width: 0;
  overflow-x: auto;
  border-color: var(--border-subtle);
  box-shadow: 0 2px 10px color-mix(in srgb, var(--text-primary) 3%, transparent);
}

.orders-table-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 18px;
  border-bottom: 1px solid var(--border-subtle);
}

.orders-table-head h2 {
  margin: 0;
  font-size: var(--fs-md);
  font-weight: 600;
  color: var(--text-primary);
}

.orders-table-head p {
  margin: 3px 0 0;
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
}

.admin-orders-grid {
  table-layout: auto;
}

.admin-orders-grid thead th {
  height: 42px;
  background: var(--bg-layout);
  color: var(--text-secondary);
}

.admin-orders-grid tbody td {
  height: 60px;
}

.admin-orders-grid tbody tr:hover {
  background: var(--bg-layout);
}

@media (max-width: 1300px) {
  .admin-orders .admin-filter-bar {
    align-items: stretch;
  }

  .admin-orders .admin-filter-bar .filter-group {
    max-width: none;
  }
}

@media (max-width: 720px) {
  .orders-table-head {
    align-items: flex-start;
    padding: 12px 14px;
  }

  .orders-table-head .ax-pill {
    display: none;
  }
}

</style>
