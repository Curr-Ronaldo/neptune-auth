<script setup lang="ts">
import { copyWithToast } from '../utils/clipboard'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { api, type AgentInfo, type LogItem, type PageResult } from '../api'
import { toastError, toastSuccess } from '../composables/useToast'

defineProps<{ agent?: AgentInfo | null }>()

const loading = ref(true)
const items = ref<LogItem[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(10)
const keyword = ref('')
const filterIp = ref('')
const filterAction = ref('')
const filterCategory = ref<'all' | 'agent' | 'card'>('all')
const filterDays = ref<'1' | '7' | '30' | 'all'>('all')
const showPageSize = ref(false)
const showActionMenu = ref(false)
const actionSelectRef = ref<HTMLElement | null>(null)
/** 详情抽屉：当前查看的日志索引 */
const detailIndex = ref<number | null>(null)
const activeLog = computed(() =>
  detailIndex.value === null ? null : items.value[detailIndex.value] ?? null,
)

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

/** 操作类型：动作 → 文案与配色 */
const ACTIONS: Record<string, { label: string; cls: string }> = {
  login: { label: '账号登录', cls: 'is-info' },
  logout: { label: '退出登录', cls: 'is-neutral' },
  generate: { label: '制卡扣款', cls: 'is-info' },
  'card-disable': { label: '卡密作废', cls: 'is-warn' },
  'card-enable': { label: '卡密恢复', cls: 'is-success' },
  'card-delete': { label: '卡密删除', cls: 'is-danger' },
  recharge: { label: '账户充值', cls: 'is-success' },
  password: { label: '修改密码', cls: 'is-warn' },
}
const actionLabel = (a: string) => ACTIONS[a]?.label || a
const actionCls = (a: string) => ACTIONS[a]?.cls || 'is-neutral'

const actionOptions = computed(() => {
  const keys = Object.keys(ACTIONS)
  return [{ key: '', label: '全部操作类型' }, ...keys.map((k) => ({ key: k, label: ACTIONS[k].label }))]
})

async function load() {
  loading.value = true
  try {
    const qs = new URLSearchParams({
      page: String(page.value),
      page_size: String(pageSize.value),
    })
    if (keyword.value.trim()) qs.set('keyword', keyword.value.trim())
    if (filterIp.value.trim()) qs.set('ip', filterIp.value.trim())
    if (filterAction.value) qs.set('action', filterAction.value)
    if (filterCategory.value !== 'all') qs.set('category', filterCategory.value)
    if (filterDays.value !== 'all') qs.set('days', filterDays.value)

    const res = await api.get<PageResult<LogItem>>(`/api/v1/agent/logs?${qs}`)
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

function reset() {
  keyword.value = ''
  filterIp.value = ''
  filterAction.value = ''
  filterCategory.value = 'all'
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

function pickAction(k: string) {
  filterAction.value = k
  showActionMenu.value = false
  page.value = 1
  load()
}

function openDetail(index: number) {
  detailIndex.value = index
}

function closeDetail() {
  detailIndex.value = null
}

/** 上下切换详情 */
function stepDetail(delta: number) {
  if (detailIndex.value === null) return
  const next = detailIndex.value + delta
  if (next >= 0 && next < items.value.length) {
    detailIndex.value = next
  }
}

/** 键盘：↑ ↓ 切换，Esc 关闭 */
function onKeydown(e: KeyboardEvent) {
  if (detailIndex.value === null) return
  if (e.key === 'Escape') { closeDetail(); return }
  if (e.key === 'ArrowUp') { e.preventDefault(); stepDetail(-1) }
  if (e.key === 'ArrowDown') { e.preventDefault(); stepDetail(1) }
}

/** 级别文案 */
const levelText = (lv: string) => (lv === 'warn' ? '需注意' : lv === 'error' ? '异常' : '常规')
/** 分类文案 */
const categoryText = (c: string) => (c === 'agent' ? '代理账户' : c === 'card' ? '卡密操作' : c)

function copyTrace(t: string) {
  void copyWithToast(t, '已复制请求编号')
}

const onDocClick = (e: MouseEvent) => {
  if (!showActionMenu.value) return
  const el = actionSelectRef.value
  if (el && !el.contains(e.target as Node)) showActionMenu.value = false
}

watch([filterDays, filterCategory], () => {
  page.value = 1
  load()
})

onMounted(async () => {
  document.addEventListener('click', onDocClick)
  document.addEventListener('keydown', onKeydown)
  await load()
})

onBeforeUnmount(() => {
  document.removeEventListener('click', onDocClick)
  document.removeEventListener('keydown', onKeydown)
})
</script>

<template>
  <div class="page">
    <!-- ── 页头 ──────────────────────────────────────────────── -->
    <header class="page-head">
      <div>
        <h1 class="page-title">操作日志</h1>
        <p class="page-desc">
          完整记录本账号登录、制卡、卡密管理、账户充值与客户订单凭证查看记录
          <span class="chip chip-plain">共 {{ total }} 条记录</span>
        </p>
      </div>
      <div class="head-actions">
        <button class="btn btn-outline btn-icon" title="刷新" @click="load">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 12a9 9 0 1 1-3-6.7M21 3v6h-6" />
          </svg>
        </button>
      </div>
    </header>

    <!-- ── 筛选栏 ────────────────────────────────────────────── -->
    <div class="filter-bar">
      <div class="filter-group">
        <svg class="search-icon" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
          <circle cx="11" cy="11" r="7" />
          <path d="m20 20-3.5-3.5" />
        </svg>
        <input v-model="keyword" class="filter-input" placeholder="搜索操作摘要、批次或关键词…" @keyup.enter="search" />
        <button v-if="keyword" class="clear-btn" title="清空搜索关键词" @click.stop="keyword = ''">
          <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round">
            <path d="M18 6L6 18M6 6l12 12" />
          </svg>
        </button>
        <span class="filter-sep"></span>
        <input v-model="filterIp" class="filter-input is-ip" placeholder="筛选客户端 IP…" @keyup.enter="search" />
        <button v-if="filterIp" class="clear-btn" title="清空客户端 IP" @click.stop="filterIp = ''">
          <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round">
            <path d="M18 6L6 18M6 6l12 12" />
          </svg>
        </button>
        <span class="filter-sep"></span>

        <div class="action-select" ref="actionSelectRef">
          <button class="action-trigger" @click.stop="showActionMenu = !showActionMenu">
            <span>{{ actionOptions.find(o => o.key === filterAction)?.label }}</span>
            <svg
              class="action-chevron"
              :class="{ open: showActionMenu }"
              width="12" height="12" viewBox="0 0 24 24"
              fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"
            >
              <path d="m6 9 6 6 6-6" />
            </svg>
          </button>
          <Transition name="menu-drop">
            <div v-if="showActionMenu" class="action-menu">
              <button
                v-for="o in actionOptions"
                :key="o.key"
                class="action-item"
                :class="{ active: filterAction === o.key }"
                @click="pickAction(o.key)"
              >
                {{ o.label }}
                <svg v-if="filterAction === o.key" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M20 6 9 17l-5-5" />
                </svg>
              </button>
            </div>
          </Transition>
        </div>
      <button
        v-if="keyword || filterIp"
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

      <div class="cat-tabs">
        <button
          v-for="c in [{ k: 'all', l: '全部类' }, { k: 'agent', l: '账户' }, { k: 'card', l: '卡密' }]"
          :key="c.k"
          class="cat-tab"
          :class="{ active: filterCategory === c.k }"
          @click="filterCategory = c.k as any"
        >
          {{ c.l }}
        </button>
      </div>

      <div class="range-tabs">
        <button
          v-for="r in rangeTabs"
          :key="r.key"
          class="range-tab"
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
            <th style="width: 200px">操作时间</th>
            <th style="width: 140px">操作类型</th>
            <th>操作摘要</th>
            <th style="width: 220px">客户端 IP</th>
            <th style="width: 200px">请求编号</th>
            <th style="width: 90px">详情</th>
          </tr>
        </thead>
        <tbody>
          <tr v-if="loading">
            <td colspan="6"><div class="skeleton" style="height: 44px; margin: 6px 0"></div></td>
          </tr>
          <tr v-else-if="!items.length">
            <td colspan="6"><div class="table-empty">没有符合条件的日志</div></td>
          </tr>

          <template v-for="(l, idx) in items" :key="l.id">
            <tr :class="{ 'is-open': activeLog?.id === l.id }">
              <td><span class="muted mono">{{ (l.created_at || '').replace('T', ' ').slice(0, 19) }}</span></td>

              <td>
                <span class="act-pill" :class="actionCls(l.action)">{{ actionLabel(l.action) }}</span>
              </td>

              <td><span class="msg">{{ l.message }}</span></td>

              <td><span class="muted mono ip">{{ l.source_ip || '—' }}</span></td>

              <td>
                <button class="trace-text mono" title="点击复制" @click="copyTrace(l.trace_id)">
                  {{ l.trace_id.length > 18 ? l.trace_id.slice(0, 18) + '…' : l.trace_id }}
                </button>
              </td>

              <td>
                <button class="detail-btn" @click="openDetail(idx)">详情</button>
              </td>
            </tr>
          </template>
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

    <!-- ── 右侧抽屉：日志详情 ──────────────────────────────── -->
    <Transition name="drawer">
      <div v-if="activeLog" class="drawer-mask" @click.self="closeDetail">
        <aside class="drawer" role="dialog" aria-modal="true">
          <header class="drawer-head">
            <div>
              <h2 class="drawer-title">{{ actionLabel(activeLog.action) }}</h2>
              <div class="drawer-sub">
                记录 #{{ activeLog.id }} · {{ (activeLog.created_at || '').replace('T', ' ').slice(0, 19) }}
              </div>
            </div>
            <div class="drawer-tools">
              <div class="step-group">
                <button
                  class="step-btn"
                  title="上一条"
                  :disabled="detailIndex === 0"
                  @click="stepDetail(-1)"
                >
                  <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                    <path d="m18 15-6-6-6 6" />
                  </svg>
                </button>
                <button
                  class="step-btn"
                  title="下一条"
                  :disabled="detailIndex === null || detailIndex >= items.length - 1"
                  @click="stepDetail(1)"
                >
                  <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                    <path d="m6 9 6 6 6-6" />
                  </svg>
                </button>
              </div>
              <button class="drawer-close" @click="closeDetail">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
                  <path d="M18 6L6 18M6 6l12 12" />
                </svg>
              </button>
            </div>
          </header>

          <div class="drawer-body">
            <!-- 标签行 -->
            <div class="tag-row">
              <span class="act-pill" :class="actionCls(activeLog.action)">{{ actionLabel(activeLog.action) }}</span>
              <span class="tag-plain">级别：{{ levelText(activeLog.level) }}</span>
              <span class="tag-plain">{{ categoryText(activeLog.category) }}</span>
            </div>

            <!-- 操作摘要 -->
            <div class="section">
              <div class="section-label">操作摘要</div>
              <div class="readonly-box">{{ activeLog.message }}</div>
            </div>

            <!-- 基本信息 -->
            <div class="section">
              <div class="section-label">基本信息</div>
              <div class="info-card">
                <div class="info-grid">
                  <div class="info-field">
                    <span class="info-label">
                      <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                        <circle cx="12" cy="12" r="9" />
                        <path d="M12 7v5l3 2" />
                      </svg>
                      发生时间（北京时间）
                    </span>
                    <span class="info-value">{{ (activeLog.created_at || '').replace('T', ' ').slice(0, 19) }}</span>
                  </div>

                  <div class="info-field">
                    <span class="info-label">
                      <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                        <path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z" />
                      </svg>
                      业务分类
                    </span>
                    <span class="info-value">{{ categoryText(activeLog.category) }}</span>
                  </div>

                  <div class="info-field">
                    <span class="info-label">
                      <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                        <circle cx="12" cy="12" r="9" />
                        <path d="M3 12h18M12 3a15 15 0 0 1 0 18M12 3a15 15 0 0 0 0 18" />
                      </svg>
                      客户端 IP
                    </span>
                    <div class="info-value-row">
                      <span class="info-value mono">{{ activeLog.source_ip || '—' }}</span>
                      <button v-if="activeLog.source_ip" class="mini-copy" title="复制 IP" @click="copyTrace(activeLog.source_ip)">
                        <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                          <rect x="9" y="9" width="12" height="12" rx="2" />
                          <path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
                        </svg>
                      </button>
                    </div>
                  </div>

                  <div class="info-field">
                    <span class="info-label">
                      <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                        <circle cx="12" cy="8" r="4" />
                        <path d="M4 21a8 8 0 0 1 16 0" />
                      </svg>
                      操作身份
                    </span>
                    <span class="info-value mono">{{ (activeLog.operator || '').replace('agent:', '') || '—' }}</span>
                  </div>
                </div>

                <!-- 请求编号（整行框） -->
                <div class="trace-box">
                  <div class="trace-label">
                    <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                      <path d="M4 9h16M4 15h16M10 3 8 21M16 3l-2 18" />
                    </svg>
                    请求编号
                  </div>
                  <div class="trace-row">
                    <span class="mono trace-code">{{ activeLog.trace_id }}</span>
                    <button class="mini-copy" title="复制请求编号" @click="copyTrace(activeLog.trace_id)">
                      <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                        <rect x="9" y="9" width="12" height="12" rx="2" />
                        <path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
                      </svg>
                    </button>
                  </div>
                </div>
              </div>
            </div>

            <!-- 变更明细 -->
            <div class="section">
              <div class="section-label">变更明细</div>
              <div class="empty-detail">本次操作仅记录基础操作信息，无附加变更明细</div>
            </div>
          </div>

          <footer class="drawer-foot">
            <span class="foot-hint">支持方向键 ↑ ↓ 切换，Esc 关闭</span>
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

.filter-input.is-ip {
  flex: 0 1 26%;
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

/* 操作类型下拉 */
.action-select {
  position: relative;
  flex: 0 0 auto;
  height: 100%;
  display: flex;
  align-items: center;
}

.action-trigger {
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

.action-trigger:hover {
  background: var(--fill-hover);
}

.action-chevron {
  color: var(--text-tertiary);
  flex: none;
  transition: all var(--dur) var(--ease-standard);
}

.action-chevron.open {
  transform: rotate(180deg);
}

.action-menu {
  position: absolute;
  top: calc(100% + 8px);
  right: 0;
  z-index: 40;
  min-width: 176px;
  max-height: 300px;
  overflow-y: auto;
  padding: 5px;
  border-radius: var(--radius-card);
  border: 1px solid var(--border);
  background: var(--bg-container);
  box-shadow: var(--shadow-pop);
}

.action-item {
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

.action-item:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

.action-item.active {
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

/* 分类 / 时间标签组 */
.cat-tabs,
.range-tabs {
  display: flex;
  gap: 1px;
  margin-left: auto;
  padding: 3px;
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  flex: none;
}

.range-tabs {
  margin-left: 0;
}

.cat-tab,
.range-tab {
  height: 26px;
  padding: 0 11px;
  border-radius: var(--radius-small);
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  white-space: nowrap;
  transition: background 0.12s ease, color 0.12s ease, box-shadow 0.12s ease;
}

.cat-tab:hover:not(.active),
.range-tab:hover:not(.active) {
  color: var(--text-secondary);
}

.cat-tab.active,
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

.table tbody tr.is-open {
  background: var(--surface-row-hover);
}

.muted {
  color: var(--text-tertiary);
}

.msg {
  font-size: 12.5px;
  color: var(--text-primary);
}

.ip {
  font-size: 11.5px;
}

/* 操作类型胶囊 */
.act-pill {
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 9px;
  border-radius: var(--radius-small);
  font-size: 11.5px;
  white-space: nowrap;
}

.act-pill.is-info {
  background: var(--surface-tint-info);
  color: var(--info-text);
}

.act-pill.is-neutral {
  background: var(--surface-hover);
  color: var(--neutral-text);
}

.act-pill.is-success {
  background: var(--surface-tint-success);
  color: var(--success-text);
}

.act-pill.is-warn {
  background: var(--surface-tint-warning);
  color: var(--warning-text);
}

.act-pill.is-danger {
  background: var(--surface-tint-danger);
  color: var(--danger-text);
}

/* 请求编号 */
.trace-text {
  font-size: 11.5px;
  color: var(--text-tertiary);
  text-align: left;
  transition: color 0.12s ease;
}

.trace-text:hover {
  color: var(--accent-blue);
}

/* 详情按钮 */
.detail-btn {
  font-size: var(--fs-caption);
  color: var(--text-secondary);
  transition: color 0.12s ease;
}

.detail-btn:hover {
  color: var(--accent-blue);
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
  width: min(600px, 100vw);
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

.drawer-tools {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
}

/* 上下切换按钮组 */
.step-group {
  display: flex;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  overflow: hidden;
}

.step-btn {
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
  color: var(--text-tertiary);
  transition: background 0.12s ease, color 0.12s ease;
}

.step-btn + .step-btn {
  border-left: 1px solid var(--border);
}

.step-btn:hover:not(:disabled) {
  background: var(--fill-hover);
  color: var(--text-primary);
}

.step-btn:disabled {
  opacity: 0.3;
  cursor: not-allowed;
}

.drawer-close {
  width: 28px;
  height: 28px;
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
  padding: 18px 24px;
  display: flex;
  flex-direction: column;
  gap: 20px;
}

/* 标签行 */
.tag-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.tag-plain {
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px solid var(--border);
  font-size: 11.5px;
  color: var(--text-secondary);
  white-space: nowrap;
}

/* 区块 */
.section {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.section-label {
  font-size: 12px;
  color: var(--text-tertiary);
}

/* 只读摘要框 */
.readonly-box {
  padding: 11px 14px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: 13px;
  color: var(--text-primary);
  line-height: 1.6;
}

/* 基本信息卡 */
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
  gap: 5px;
  min-width: 0;
}

.info-label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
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

/* 请求编号框 */
.trace-box {
  margin-top: 16px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
}

.trace-label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 11px;
  color: var(--text-tertiary);
  margin-bottom: 6px;
}

.trace-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.trace-code {
  flex: 1;
  min-width: 0;
  font-size: 12px;
  color: var(--text-primary);
  word-break: break-all;
}

.mini-copy {
  flex: none;
  width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-tiny);
  color: var(--text-tertiary);
  transition: background 0.12s ease, color 0.12s ease;
}

.mini-copy:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

/* 无变更明细 */
.empty-detail {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 22px 16px;
  border: 1px dashed var(--border);
  border-radius: var(--radius-card);
  font-size: 12px;
  color: var(--text-tertiary);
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

@media (max-width: 1400px) {
  .filter-bar {
    flex-direction: column;
    align-items: stretch;
  }
  .cat-tabs,
  .range-tabs {
    margin-left: 0;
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
</style>
