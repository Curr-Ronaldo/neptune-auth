<script setup lang="ts">
import { confirmDialog } from '../composables/useDialog'
import { copyWithToast } from '../utils/clipboard'
import { money } from '../utils/money'
import { cardCodesFileName, downloadTextFile } from '../utils/download'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import type { AgentInfo } from '../api'
import {
  useScope,
  normalizeBatch,
  normalizeCardType,
  type SharedBatch,
  type SharedCardType,
} from '../api/scope'
import { toastError, toastSuccess } from '../composables/useToast'

const props = defineProps<{ agent?: AgentInfo | null }>()

/** 共享组件：作用域由路由 meta.scope 决定（代理端 / 作者端） */
const { api, isAdmin, link } = useScope()

const loading = ref(true)
const items = ref<SharedBatch[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(10)
const keyword = ref('')
const filterType = ref<number | ''>('')
const filterDays = ref<'1' | '7' | '30' | 'all'>('all')
const summary = ref({ total_batches: 0, page_cards: 0, page_unused: 0, page_amount: 0 })
const types = ref<SharedCardType[]>([])
const showTypeMenu = ref(false)
const showPageSize = ref(false)
const typeSelectRef = ref<HTMLElement | null>(null)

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

/** 时间范围标签 */
const rangeTabs = [
  { key: '1', label: '今日' },
  { key: '7', label: '近 7 天' },
  { key: '30', label: '近 30 天' },
  { key: 'all', label: '全部' },
] as const

/** 状态分布条：未用 / 使用中 / 部分剩余 / 已用完 / 作废 */
function distribution(b: SharedBatch) {
  const segs = [
    { key: 'unused', label: '未', count: b.unused || 0, color: 'var(--accent-green)' },
    { key: 'activated', label: '充', count: b.activated || 0, color: 'var(--accent-blue)' },
    { key: 'expiring', label: '部', count: b.expiring || 0, color: 'var(--accent-amber)' },
    { key: 'expired', label: '完', count: b.expired || 0, color: 'var(--border-strong)' },
    { key: 'disabled', label: '废', count: b.disabled || 0, color: 'var(--danger)' },
  ]
  const totalCards = segs.reduce((s, x) => s + x.count, 0) || 1
  return {
    segs: segs.map((s) => ({ ...s, percent: (s.count / totalCards) * 100 })),
    text: segs.map((s) => `${s.label} ${s.count}`).join(' · '),
    refundable: b.disabled || 0,
  }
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
    if (filterDays.value !== 'all') qs.set('days', filterDays.value)
    if (filterType.value !== '') qs.set('card_type_id', String(filterType.value))
    // 批次号：从「我的卡密」点批次跳过来时带上的筛选条件
    if (keyword.value.trim()) qs.set('batch_id', keyword.value.trim())

    // 代理端：按批次聚合视图；作者端：批次表
    const batchPath = isAdmin.value ? '/batches' : '/generate-batches'
    const res = await api.get<{
      items: any[]
      total: number
      summary?: typeof summary.value
    }>(`${batchPath}?${qs}`)
    items.value = (res.items || []).map(normalizeBatch)
    total.value = res.total || 0
    if (res.summary) summary.value = res.summary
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
  keyword.value = ''
  filterType.value = ''
  filterDays.value = 'all'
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

function pickType(id: number | '') {
  filterType.value = id
  showTypeMenu.value = false
  page.value = 1
  load()
}

function copyBatch(id: string) {
  void copyWithToast(id, '已复制批次号')
}

/** 整批作废退回：把该批未使用的卡全部作废 */
async function voidBatch(b: SharedBatch) {
  if (!b.unused) {
    toastError('该批次没有可退回的卡密')
    return
  }
  if (!(await confirmDialog(`确定作废「${b.batch_id}」中 ${b.unused} 张未使用的卡密并退回余额吗？`))) return
  try {
    const list = await api.get<{ items: { id: number }[] }>(
      `/cards?page=1&page_size=500&status=unused&batch_id=${b.batch_id}`,
    )
    const ids = (list.items || []).map((c) => c.id).filter((id) => id)
    if (!ids.length) {
      toastError('没找到可作废的卡密')
      return
    }
    const res = await api.post<{ affected: number; refund: number; resume_cost?: number }>(
      '/cards/batch-action',
      { ids, action: 'disable' },
    )
    toastSuccess(`已作废 ${res.affected} 张，退回 ${money(res.refund)}`)
    await load()
  } catch (e: any) {
    toastError(e?.message || '作废失败')
  }
}

/** 正在导出的批次号（防重复点击） */
const exportingBatch = ref('')

/** 导出该批全部卡密编码为 TXT */
async function exportBatch(b: SharedBatch) {
  if (exportingBatch.value) return
  exportingBatch.value = b.batch_id
  try {
    const codes: string[] = []
    for (let p = 1; p <= 1000; p += 1) {
      const qs = new URLSearchParams({ page: String(p), page_size: '500', batch_id: b.batch_id })
      const res = await api.get<{ items: any[]; total: number }>(`/cards?${qs}`)
      const list = res.items || []
      for (const c of list) {
        if (c.code) codes.push(c.code)
      }
      const totalCards = Number(res.total) || codes.length
      if (!list.length || codes.length >= totalCards) break
    }
    if (!codes.length) {
      toastError('该批次没有可导出的卡密')
      return
    }
    const typeName =
      b.card_type_name || types.value.find((t) => Number(t.id) === Number(b.card_type_id))?.name || '卡密类型'
    downloadTextFile(cardCodesFileName(typeName, b.created_at), codes.join('\r\n'))
    toastSuccess(`已导出 ${codes.length} 条卡密`)
  } catch (e: any) {
    toastError(e?.message || '导出失败')
  } finally {
    exportingBatch.value = ''
  }
}

const onDocClick = (e: MouseEvent) => {  if (!showTypeMenu.value) return
  const el = typeSelectRef.value
  if (el && !el.contains(e.target as Node)) showTypeMenu.value = false
}

watch(filterDays, () => {
  page.value = 1
  load()
})

const route = useRoute()

onMounted(async () => {
  document.addEventListener('click', onDocClick)
  // 从「我的卡密」点批次号跳过来：带上 ?batch=xxx 自动筛选
  const fromQuery = String(route.query.batch || '').trim()
  if (fromQuery) keyword.value = fromQuery
  await loadTypes()
  await load()
})

onBeforeUnmount(() => document.removeEventListener('click', onDocClick))
</script>

<template>
  <div class="page">
    <!-- ── 页头 ──────────────────────────────────────────────── -->
    <header class="page-head">
      <div class="hero-copy">
        <div class="hero-eyebrow"><span class="hero-pulse"></span> CARD GENERATION</div>
        <h1 class="a-title">生成批次</h1>
        <p class="hero-sub">
          按生成批次追踪现存张数、各状态分布与扣款金额；点击任意批次查看该批卡密明细
          <span class="chip chip-plain">共 {{ summary.total_batches }} 个批次</span>
        </p>
      </div>
      <div class="head-actions">
        <router-link :to="link('/ledger')" class="btn btn-outline btn-sm">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M9 11l3 3 8-8" />
            <path d="M20 12v6a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h9" />
          </svg>
          核对制卡流水
        </router-link>
        <router-link :to="link('/generate')" class="btn btn-primary btn-sm">
          <span class="plus-circle">
            <svg width="9" height="9" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round">
              <path d="M12 5v14M5 12h14" />
            </svg>
          </span>
          立即生成卡密
        </router-link>
        <button class="btn btn-outline btn-icon" title="刷新" @click="load">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 12a9 9 0 1 1-3-6.7M21 3v6h-6" />
          </svg>
        </button>
      </div>
    </header>

    <!-- ── 三张统计卡 ─────────────────────────────────────────── -->
    <div class="stat-row">
      <div class="stat-card">
        <div class="stat-label">
          <i class="dot"></i>累计制卡批次数
          <svg class="help" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
            <circle cx="12" cy="12" r="9" />
            <path d="M9.2 9.2a2.9 2.9 0 0 1 5.6 1c0 1.9-2.8 2.9-2.8 2.9M12 17h.01" />
          </svg>
        </div>
        <div class="stat-value">{{ summary.total_batches }} <span class="unit">批</span></div>
        <div class="stat-foot">历史出卡批次总计</div>
      </div>

      <div class="stat-card">
        <div class="stat-label">
          <i class="dot"></i>当前页现存卡密
          <svg class="help" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
            <circle cx="12" cy="12" r="9" />
            <path d="M9.2 9.2a2.9 2.9 0 0 1 5.6 1c0 1.9-2.8 2.9-2.8 2.9M12 17h.01" />
          </svg>
        </div>
        <div class="stat-value">{{ summary.page_cards }} <span class="unit">张</span></div>
        <div class="stat-foot">未用 {{ summary.page_unused }} 张</div>
      </div>

      <div class="stat-card">
        <div class="stat-label">
          <i class="dot"></i>当前页扣款合计
          <svg class="help" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
            <circle cx="12" cy="12" r="9" />
            <path d="M9.2 9.2a2.9 2.9 0 0 1 5.6 1c0 1.9-2.8 2.9-2.8 2.9M12 17h.01" />
          </svg>
        </div>
        <div class="stat-value">{{ money(summary.page_amount) }}</div>
        <div class="stat-foot">点击前往余额流水核对账单</div>
      </div>
    </div>

    <!-- ── 筛选栏 ────────────────────────────────────────────── -->
    <div class="filter-bar">
      <div class="filter-group">
        <div class="filter-field">
          <svg class="search-icon" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
            <circle cx="11" cy="11" r="7" />
            <path d="m20 20-3.5-3.5" />
          </svg>
          <input v-model="keyword" class="filter-input" placeholder="搜索批次号（精确或前缀匹配）…" @keyup.enter="search" />
          <button v-if="keyword" class="clear-btn" title="清空搜索批次号" @click.stop="keyword = ''">
            <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round">
              <path d="M18 6L6 18M6 6l12 12" />
            </svg>
          </button>
        </div>
        <span class="filter-sep"></span>

        <div class="type-select filter-field" ref="typeSelectRef">
          <button class="type-trigger" @click.stop="showTypeMenu = !showTypeMenu">
            <span class="type-trigger-text">{{ filterType === '' ? '全部卡密类型' : (types.find(t => t.id === filterType)?.name || '全部卡密类型') }}</span>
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
              <button class="type-item" :class="{ active: filterType === '' }" @click="pickType('')">
                全部卡密类型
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
    <div class="table-wrap">
      <table class="table">
        <thead>
          <tr>
            <th style="width: 260px">批次号 / 生成时间</th>
            <th style="width: 190px">卡密类型 / 备注</th>
            <th style="width: 110px">现存 / 可退</th>
            <th v-if="!isAdmin" style="width: 210px">状态分布</th>
            <th v-if="isAdmin" style="width: 130px">所属代理</th>
            <th style="width: 150px">批次扣款 / 单号价</th>
            <th style="width: 200px"></th>
          </tr>
        </thead>
        <tbody>
          <tr v-if="loading">
            <td colspan="6"><div class="skeleton" style="height: 44px; margin: 6px 0"></div></td>
          </tr>
          <tr v-else-if="!items.length">
            <td colspan="6"><div class="table-empty">还没有生成过批次</div></td>
          </tr>

          <tr v-for="b in items" :key="b.batch_id">
            <!-- 批次号 / 时间 -->
            <td>
              <div class="code-row">
                <span class="code mono">{{ b.batch_id.length > 22 ? b.batch_id.slice(0, 22) + '…' : b.batch_id }}</span>
                <button class="copy-btn" title="复制批次号" @click="copyBatch(b.batch_id)">
                  <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <rect x="9" y="9" width="12" height="12" rx="2" />
                    <path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
                  </svg>
                </button>
              </div>
              <div class="sub-line">{{ (b.created_at || '').replace('T', ' ').slice(0, 19) }}</div>
            </td>

            <!-- 卡密类型 / 备注 -->
            <td>
              <div class="strong">{{ b.card_type_name }}</div>
              <div class="sub-line">{{ b.remark || '无批次备注' }}</div>
            </td>

            <!-- 现存 / 可退 -->
            <td>
              <div class="strong">{{ b.cards }} 张</div>
              <div class="sub-line">可退 {{ isAdmin ? '—' : (b.unused || 0) }} · 已废 {{ isAdmin ? '—' : (b.disabled || 0) }}</div>
            </td>

            <!-- 所属代理（仅作者端返回 agent_name） -->
            <td v-if="isAdmin">
              <div class="strong">{{ b.agent_name || '—' }}</div>
              <div class="sub-line">{{ b.days_each }} 天 / 张</div>
            </td>

            <!-- 状态分布 -->
            <td v-if="!isAdmin">
              <div class="dist-bar">
                <div
                  v-for="s in distribution(b).segs"
                  :key="s.key"
                  v-show="s.count > 0"
                  class="dist-seg"
                  :style="{ flexGrow: s.count, background: s.color }"
                ></div>
              </div>
              <div class="sub-line">{{ distribution(b).text }}</div>
            </td>

            <!-- 批次扣款 / 单号价 -->
            <td>
              <div class="strong">{{ money(b.amount) }}</div>
              <div class="sub-line">单价 {{ money(b.unit_price) }}/小时</div>
            </td>

            <!-- 操作 -->
            <td>
              <div class="row-actions">
                <button v-if="b.unused" class="row-btn is-danger" @click="voidBatch(b)">
                  <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <circle cx="12" cy="12" r="9" />
                    <path d="m6 6 12 12" />
                  </svg>
                  整批作废退回
                </button>
                <router-link :to="link(`/cards?batch=${b.batch_id}`)" class="row-btn">查看明细</router-link>
                <button class="row-icon-btn" title="展开">
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                    <circle cx="12" cy="12" r="9" />
                    <path d="M12 8v8M8 12h8" />
                  </svg>
                </button>
                <button class="row-icon-btn" :title="exportingBatch === b.batch_id ? '导出中…' : '导出该批'"
                        :disabled="exportingBatch === b.batch_id" @click="exportBatch(b)">
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10l5 5 5-5M12 15V3" />
                  </svg>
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

/* ── 三张统计卡 ───────────────────────────────────────────── */
.stat-row {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 12px;
}

.stat-card {
  padding: 16px 18px 18px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-card);
  background: var(--bg-container);
}

.stat-label {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-small);
  color: var(--text-tertiary);
  margin-bottom: 10px;
}

.stat-label .dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--border-strong);
  flex: none;
}

.stat-label .help {
  opacity: 0.5;
}

.stat-value {
  font-size: 26px;
  font-weight: 700;
  letter-spacing: -0.7px;
  line-height: 1.15;
}

.stat-value .unit {
  font-size: 14px;
  font-weight: 500;
  color: var(--text-tertiary);
  margin-left: 2px;
}

.stat-foot {
  margin-top: 6px;
  font-size: var(--fs-small);
  color: var(--text-tertiary);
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

.type-select.filter-field { flex: 0 0 auto; display: flex; }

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

/* 卡种下拉 */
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

.menu-drop-enter-active,
.menu-drop-leave-active {
  transition: opacity 0.14s ease, transform 0.14s ease;
}

.menu-drop-enter-from,
.menu-drop-leave-to {
  opacity: 0;
  transform: translateY(-6px);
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
  padding: 0 14px;
  text-align: left;
  font-size: var(--fs-small);
  font-weight: 500;
  color: var(--text-tertiary);
  background: var(--surface-soft);
  border-bottom: 1px solid var(--border-subtle);
  white-space: nowrap;
}

.table tbody td {
  padding: 10px 14px;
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

.code-row {
  display: flex;
  align-items: center;
  gap: 6px;
}

.code {
  font-size: 12px;
  font-weight: 600;
  color: var(--text-primary);
}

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

.strong {
  font-size: 13px;
  font-weight: 600;
}

.sub-line {
  margin-top: 2px;
  font-size: 11px;
  color: var(--text-tertiary);
}

/* 状态分布条 */
.dist-bar {
  display: flex;
  gap: 2px;
  height: 5px;
  margin-bottom: 6px;
  border-radius: 999px;
  overflow: hidden;
  background: var(--surface-sunken);
}

.dist-seg {
  flex-basis: 0;
  min-width: 3px;
  border-radius: 999px;
  transition: all var(--dur) var(--ease-standard);
}

/* 行操作 */
.row-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  white-space: nowrap;
}

.row-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: var(--fs-caption);
  color: var(--text-secondary);
  transition: color 0.12s ease;
}

.row-btn:hover {
  color: var(--text-primary);
}

.row-btn.is-danger {
  color: var(--danger-text-bright);
}

.row-btn.is-danger:hover {
  color: var(--danger-text);
}

.row-icon-btn {
  width: 24px;
  height: 24px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-tiny);
  color: var(--text-tertiary);
}

.row-icon-btn:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

.row-icon-btn:disabled {
  opacity: 0.45;
  cursor: wait;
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
  .stat-row {
    grid-template-columns: 1fr;
  }
  .filter-bar {
    flex-direction: column;
    align-items: stretch;
  }
  .filter-group {
    max-width: none;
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
  /* 页头：标题独占一行，操作按钮铺满，不再把标题挤成竖排三行 */
  .page-head { flex-wrap: wrap; gap: 12px; }
  .hero-copy { flex: 1 1 100%; min-width: 0; }
  .head-actions { flex: 1 1 100%; flex-wrap: wrap; }
  .head-actions > .btn { flex: 1 1 auto; justify-content: center; }
  .head-actions > .btn-icon { flex: none; }

  /* 移动端：筛选项各自成块，搜索 / 卡密类型均为整行宽度 */
  .stat-row { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
  .stat-card { padding: 12px 12px 14px; }
  .stat-card:last-child:nth-child(odd) { grid-column: 1 / -1; }
  .stat-value { font-size: 22px; }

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
  .filter-field {
    flex: 1 1 100%;
    height: 38px;
    padding: 0 10px;
    border: 1px solid var(--border);
    border-radius: var(--radius-control);
    background: var(--bg-container);
  }
  .filter-field:focus-within { border-color: var(--border-strong); }
  .type-select.filter-field { flex: 1 1 100%; }
  .filter-field .type-trigger { flex: 1; justify-content: space-between; }
  .filter-field .search-icon { margin-right: 8px; }
  .filter-field .filter-input { font-size: 13px; }
  .filter-group > .search-submit-btn { flex: 1 1 100%; height: 38px; margin-left: 0; justify-content: center; }

  .status-tabs { width: 100%; margin-left: 0; height: 36px; }
  .status-tab { flex: 1; height: 28px; }
  .more-btn { width: 100%; justify-content: center; }

  /* 触控目标放大：行内小图标按钮在手机上不再只有 20–24px */
  .copy-btn,
  .row-icon-btn { width: 34px; height: 34px; }
  .copy-btn { opacity: 1; }
  .row-btn { min-height: 34px; padding: 0 4px; }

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