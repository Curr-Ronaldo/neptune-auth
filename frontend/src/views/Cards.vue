<script setup lang="ts">
import { copyWithToast } from '../utils/clipboard'
import { money } from '../utils/money'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { AgentInfo, CardItem, PageResult } from '../api'
import type { AdminInfo } from '../api/admin'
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

/** 列宽（百分比，随作用域增减「所属代理」列） */
const cols = computed(() =>
  isAdmin.value
    ? { code: '22%', agent: '8%', type: '9%', status: '8%', quota: '17%', price: '11%', valid: '11%', actions: '10%' }
    : { code: '25%', type: '10%', status: '8%', quota: '19%', price: '12%', valid: '12%', actions: '10%' },
)
const total = ref(0)
const page = ref(1)
const pageSize = ref(10)
const types = ref<SharedCardType[]>([])
const filterType = ref<number | ''>('')
const filterStatus = ref('all')
const keyword = ref('')
const batchKeyword = ref('')
const createdFrom = ref('')
const createdTo = ref('')
interface CardSummary {
  unused_count: number
  used_count: number
  active_count: number
  expiring_count: number
  disabled_count: number
  refundable_value: number
}
const summary = ref<CardSummary>({
  unused_count: 0,
  used_count: 0,
  active_count: 0,
  expiring_count: 0,
  disabled_count: 0,
  refundable_value: 0,
})
const route = useRoute()
const router = useRouter()

interface AgentTreeOptionNode {
  id: number
  username: string
  parent_id: number | null
  is_super_admin: boolean
  is_top_agent: boolean
  balance: number
  unit_price: number
  children?: AgentTreeOptionNode[]
}
interface AgentFilterOption extends Omit<AgentTreeOptionNode, 'children'> {
  depth: number
}
/** 平台自有卡密的归属 ID（与后端 CardService.PLATFORM_AGENT_ID 一致） */
const PLATFORM_AGENT_ID = 1
const agentOptions = ref<AgentFilterOption[]>([])
const filterAgentId = ref<number | 'all'>(PLATFORM_AGENT_ID)
const defaultAgentId = ref<number | 'all'>(PLATFORM_AGENT_ID)
const selectedAgent = computed(() => agentOptions.value.find((item) => item.id === filterAgentId.value) || null)
const cardScope = ref<'self' | 'line'>('line')
const ownerAgentId = ref('')
const adminRole = ref<AdminInfo['role'] | ''>('')
const lineOwners = ref<{ id: number; name: string }[]>([])
const ownerLabel = computed(() => isAdmin.value
  ? (filterAgentId.value === 'all'
    ? '全部代理'
    : filterAgentId.value === PLATFORM_AGENT_ID
      ? '我的制卡（平台）'
      : selectedAgent.value?.username || '当前代理')
  : ownerAgentId.value ? `代理 #${ownerAgentId.value}` : cardScope.value === 'self' ? '我的卡密' : '本人及各级下级')

function isOwnCard(c: CardItem): boolean {
  return isAdmin.value || (c.agent_id != null && c.agent_id === props.agent?.id)
}
function isLoginGuardLocked(c: CardItem): boolean {
  return c.status === 'disabled' && (c.login_guard_locked === true || c.disabled_by === 'login-frequency')
}
function isLockedCard(c: CardItem): boolean {
  return c.status === 'disabled' && (isLoginGuardLocked(c) || c.disabled_by === 'admin' || c.disabled_by === 'agent-ban')
}
function canUnlockCard(c: CardItem): boolean {
  if (c.can_unlock !== true || (isAdmin.value && adminRole.value !== 'superadmin')) return false
  if (isLoginGuardLocked(c)) return true
  return isLockedCard(c)
    && (c.disabled_by === 'agent-ban' || (isAdmin.value && c.disabled_by === 'admin'))
}
const selectedCards = computed(() => items.value.filter((c) => selectedIds.value.includes(c.id)))
const financialSelectionAllowed = computed(() => selectedCards.value.length === selectedIds.value.length
  && selectedCards.value.length > 0 && selectedCards.value.every((c) => isOwnCard(c) && !isLockedCard(c)))
const unlockSelectionAllowed = computed(() => selectedCards.value.length === selectedIds.value.length
  && selectedCards.value.length > 0 && selectedCards.value.every(canUnlockCard))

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
function canDeleteCard(c: SharedCard): boolean {
  return isOwnCard(c) && !isLockedCard(c) && !c.activated_at && (c.status === 'unused' || c.status === 'disabled')
}
const deleteSelectionAllowed = computed(() => {
  if (!selectedIds.value.length) return false
  const selected = items.value.filter((card) => selectedIds.value.includes(card.id))
  return selected.length === selectedIds.value.length && selected.every(canDeleteCard)
})
const countText = (v: number) => Number(v || 0).toLocaleString('zh-CN')
function normalizeSummary(raw?: Partial<CardSummary> | null): CardSummary {
  return {
    unused_count: Number(raw?.unused_count) || 0,
    used_count: Number(raw?.used_count) || 0,
    active_count: Number(raw?.active_count) || 0,
    expiring_count: Number(raw?.expiring_count) || 0,
    disabled_count: Number(raw?.disabled_count) || 0,
    refundable_value: Number(raw?.refundable_value) || 0,
  }
}

/** 状态标签组 */
const statusTabs = [
  { key: 'all', label: '全部' },
  { key: 'unused', label: '未使用' },
  { key: 'activated', label: '已使用' },
  { key: 'disabled', label: '已作废' },
]

const statusMeta: Record<string, { label: string; cls: string; dot: string }> = {
  unused: { label: '未使用', cls: 'is-success', dot: 'var(--accent-green)' },
  activated: { label: '已使用', cls: 'is-info', dot: 'var(--accent-blue)' },
  expiring: { label: '已使用', cls: 'is-info', dot: 'var(--accent-blue)' },
  expired: { label: '已使用', cls: 'is-info', dot: 'var(--accent-blue)' },
  disabled: { label: '已作废', cls: 'is-danger', dot: 'var(--danger)' },
}

/** 卡密总时长（小时） */
function totalHours(c: CardItem): number {
  return (Number(c.duration_days) || 0) * 24 + (Number(c.duration_hours) || 0)
}

/** 卡密面值文案：天数 + 小时 */
function durationText(c: CardItem): string {
  const d = Number(c.duration_days) || 0
  const h = Number(c.duration_hours) || 0
  if (d > 0 && h > 0) return `${d} 天 ${h} 小时`
  return h > 0 ? `${h} 小时` : `${d} 天`
}

/** 面值价格 = 单价 × 总时长（小时） */
function faceValue(c: CardItem): number {
  return (Number(c.unit_price) || 0) * totalHours(c)
}

/** 行状态（激活/expired 统一按「已使用」，与导出与筛选项一致） */
function rowStatus(c: CardItem): string {
  if (c.status === 'activated' || c.status === 'expired' || c.activated_at) return 'activated'
  return c.status
}

function statusLabel(c: CardItem): string {
  if (isLoginGuardLocked(c)) return '频繁登录封禁'
  if (isLockedCard(c)) return '已封禁'
  return statusMeta[rowStatus(c)]?.label || c.status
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

async function loadAdminRole() {
  if (!isAdmin.value) return
  try {
    adminRole.value = (await api.get<AdminInfo>('/auth/me')).role
  } catch {
    adminRole.value = ''
  }
}

async function loadAgentOptions() {
  try {
    const res = await api.get<{ roots: AgentTreeOptionNode[] }>('/agents/tree')
    const options: AgentFilterOption[] = []
    const visit = (nodes: AgentTreeOptionNode[], depth: number) => {
      for (const node of nodes) {
        if (!node.is_super_admin) {
          options.push({ ...node, depth })
        }
        visit(node.children || [], depth + (node.is_super_admin ? 0 : 1))
      }
    }
    visit(res.roots || [], 0)
    agentOptions.value = options
    defaultAgentId.value = PLATFORM_AGENT_ID
    filterAgentId.value = PLATFORM_AGENT_ID
  } catch (e: any) {
    toastError(e?.message || '代理列表加载失败')
    agentOptions.value = []
    defaultAgentId.value = PLATFORM_AGENT_ID
    filterAgentId.value = PLATFORM_AGENT_ID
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
    if (filterStatus.value !== 'all') qs.set('status', filterStatus.value)
    if (keyword.value.trim()) qs.set('keyword', keyword.value.trim())
    if (batchKeyword.value.trim()) qs.set('batch_id', batchKeyword.value.trim())
    if (createdFrom.value) qs.set('created_from', createdFrom.value)
    if (createdTo.value) qs.set('created_to', createdTo.value)
    if (!isAdmin.value) {
      qs.set('scope', cardScope.value)
      if (ownerAgentId.value) {
        const ownerId = Number(ownerAgentId.value)
        if (!Number.isInteger(ownerId) || ownerId < 1) {
          toastError('代理 ID 需为正整数')
          return
        }
        qs.set('agent_id', String(ownerId))
      }
    }
    if (isAdmin.value && filterAgentId.value !== 'all') {
      qs.set('agent_id', String(filterAgentId.value))
    }
    const res = await api.get<PageResult<any> & { summary?: Partial<CardSummary> }>(`/cards?${qs}`)
    items.value = (res.items || []).map(normalizeCard)
    if (!isAdmin.value) {
      const owners = new Map(lineOwners.value.map((owner) => [owner.id, owner]))
      for (const card of items.value) {
        if (card.agent_id != null) owners.set(card.agent_id, { id: card.agent_id, name: card.agent_name || `代理 #${card.agent_id}` })
      }
      lineOwners.value = [...owners.values()]
    }
    total.value = res.total || 0
    summary.value = normalizeSummary(res.summary)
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
  createdFrom.value = ''
  createdTo.value = ''
  if (isAdmin.value) filterAgentId.value = defaultAgentId.value
  cardScope.value = 'line'
  ownerAgentId.value = ''
  page.value = 1
  load()
}

function changeAgent() {
  selectedIds.value = []
  page.value = 1
  load()
}

function changeScope() {
  ownerAgentId.value = ''
  changeAgent()
}

function applyDateRange() {
  if (createdFrom.value && createdTo.value && createdFrom.value > createdTo.value) {
    toastError('开始日期不能晚于结束日期')
    return
  }
  page.value = 1
  load()
}

function clearDateRange() {
  createdFrom.value = ''
  createdTo.value = ''
  applyDateRange()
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
const confirmAction = ref<{ label: string; action: 'disable' | 'enable' | 'delete' | 'void' } | null>(null)

function showCardLog(c: CardItem) {
  detailCard.value = c
}

async function batchAction(action: 'disable' | 'enable' | 'delete' | 'void') {
  if (action === 'void' && !isAdmin.value) return
  if (!selectedIds.value.length) {
    toastError('请先勾选卡密')
    return
  }
  if (!financialSelectionAllowed.value) {
    toastError('锁定卡请使用专用解封；下级卡仅支持封禁与解封，请分开勾选')
    return
  }
  if (action === 'delete' && !deleteSelectionAllowed.value) {
    toastError('已激活卡密不可删除，请先取消勾选')
    return
  }
  const label = action === 'disable' ? (isAdmin.value ? '封停' : '作废') : action === 'enable' ? '恢复' : action === 'void' ? '永久作废' : '删除'
  confirmAction.value = { label, action }
}

async function doBatchAction(action: 'disable' | 'enable' | 'delete' | 'void') {
  if (!financialSelectionAllowed.value) {
    toastError('选中卡密权限已变化，请重新选择后操作')
    return
  }
  const label = action === 'disable' ? (isAdmin.value ? '封停' : '作废') : action === 'enable' ? '恢复' : action === 'void' ? '永久作废' : '删除'
  const ids = [...selectedIds.value]
  try {
    const res = await api.post<{ affected: number; refund?: number; resume_cost?: number }>(
      isAdmin.value ? '/cards/batch' : '/cards/batch-action',
      { ids, action },
    )
    toastSuccess(`已${label} ${res.affected} 张${res.refund && res.refund > 0 ? `，退回 ${money(res.refund)}` : ''}${res.resume_cost ? `，按当前价扣费 ${money(res.resume_cost)}` : ''}`)
    if ((action === 'delete' || action === 'void') && detailCard.value && ids.includes(detailCard.value.id)) {
      detailCard.value = null
    }
    emit('refresh-agent')
    await load()
  } catch (e: any) {
    toastError(e?.message || `${label}失败`)
  }
}

type LockAction = 'unlock' | 'ban'
const lockAction = ref<{ action: LockAction; cards: SharedCard[] } | null>(null)
const lockReason = ref('')
const lockBusy = ref(false)

function showLockAction(action: LockAction, cards: SharedCard[]) {
  if (lockBusy.value || !cards.length) return
  const allowed = cards.every((c) => action === 'unlock' ? canUnlockCard(c)
    : !isAdmin.value && !isOwnCard(c) && c.status !== 'disabled' && c.can_disable === true)
  if (!allowed) {
    toastError('选中卡密包含无权操作的卡片，请逐条检查')
    return
  }
  lockReason.value = ''
  lockAction.value = { action, cards: [...cards] }
}

async function doLockAction() {
  if (lockBusy.value || !lockAction.value) return
  const { action, cards } = lockAction.value
  if (!cards.every((c) => action === 'unlock' ? canUnlockCard(c)
    : !isAdmin.value && !isOwnCard(c) && c.status !== 'disabled' && c.can_disable === true)) return
  lockBusy.value = true
  let affected = 0
  let failure = ''
  try {
    for (const card of cards) {
      const endpoint = action === 'ban' ? 'ban' : isLoginGuardLocked(card) ? 'unlock-login-guard' : 'unban'
      try {
        await api.post(`/cards/${card.id}/${endpoint}`, action === 'ban' ? { reason: lockReason.value.trim() || undefined } : undefined)
        affected++
      } catch (e: any) {
        failure = e?.message || '操作失败'
      }
    }
    if (affected) toastSuccess(`已${action === 'ban' ? '封禁' : '免费解封'} ${affected} 张卡密`)
    if (failure) toastError(`${cards.length - affected} 张操作失败：${failure}`)
    lockAction.value = null
    detailCard.value = null
    await load()
    emit('refresh-agent')
  } finally {
    lockBusy.value = false
  }
}

/** 导出当前列表为 CSV */
function exportCsv() {
  if (!items.value.length) {
    toastError('当前没有可导出的数据')
    return
  }
  const head = ['所属代理', '卡密', '卡种', '状态', '面值', '单价', '批次号', '绑定机器', '充值时间', '创建时间']
  const rows = items.value.map((c) => [
    c.agent_name || (c.agent_id == null ? '—' : `代理 #${c.agent_id}`),
    c.code,
    c.type_name,
    statusLabel(c),
    durationText(c),
    c.unit_price,
    c.batch_id,
    c.machine_code || '',
    c.activated_at || '',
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
  if (isAdmin.value) await Promise.all([loadAgentOptions(), loadAdminRole()])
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
      <div class="hero-copy">
        <div class="hero-eyebrow"><span class="hero-pulse"></span> CARD INVENTORY</div>
        <h1 class="a-title">{{ isAdmin ? '全部卡密' : '我的卡密' }}</h1>
        <p class="hero-sub">
          <template v-if="isAdmin">
            {{ filterAgentId === 'all'
              ? '查看平台与全体代理生成的卡密，可按代理、批次和状态追溯。'
              : filterAgentId === PLATFORM_AGENT_ID
                ? '查看平台自己生成的卡密，可按批次和状态追溯。'
                : `当前查看 ${selectedAgent?.username || '代理'} 的卡密，可切换归属筛选。` }}
          </template>
          <template v-else>查看本人及各级下级卡密；本人卡支持作废退款，下级卡按权限封禁或解封。</template>
          <span class="chip chip-plain">共 {{ total }} 张</span>
          <span v-if="isAdmin && selectedAgent" class="chip chip-success">代理余额 {{ money(selectedAgent.balance) }}</span>
          <span v-if="!isAdmin" class="chip chip-success">可用余额 {{ money(agent?.balance) }}</span>
          <span v-if="!isAdmin" class="chip chip-plain">折后单价 {{ money(agent?.agent_unit_price) }}/小时</span>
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

    <div class="summary-context">
      <strong>库存概览</strong>
      <span>{{ ownerLabel }}</span>
      <span>{{ createdFrom || '不限开始日期' }} 至 {{ createdTo || '不限结束日期' }}</span>
      <small>统计不受状态、卡种、批次和关键词筛选影响；充值后未作废的卡密统一计为已使用。</small>
    </div>
    <section class="card-summary-grid" aria-label="卡密状态汇总">
      <article class="card-summary-card is-green">
        <span class="summary-label">未使用</span>
        <div class="summary-value">{{ countText(summary.unused_count) }}<small>张</small></div>
      </article>
      <article class="card-summary-card is-blue">
        <span class="summary-label">已使用</span>
        <div class="summary-value">{{ countText(summary.used_count) }}<small>张</small></div>
      </article>
      <article class="card-summary-card is-danger">
        <span class="summary-label">已作废</span>
        <div class="summary-value">{{ countText(summary.disabled_count) }}<small>张</small></div>
      </article>
    </section>

    <!-- ── 筛选栏（搜索+批次+卡种 同一个容器，竖线分隔）── -->
    <div class="filter-bar">
      <div class="filter-group">
        <div class="filter-field">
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
        </div>
        <span class="filter-sep"></span>
        <div class="filter-field is-batch-field">
          <input v-model="batchKeyword" class="filter-input is-batch" placeholder="筛选批次号…" @keyup.enter="search" />
          <button v-if="batchKeyword" class="clear-btn" title="清空批次号" @click.stop="batchKeyword = ''">
            <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round">
              <path d="M18 6L6 18M6 6l12 12" />
            </svg>
          </button>
        </div>
        <span class="filter-sep"></span>
        <!-- 自定义卡种下拉（原生 select 的 option 无法美化） -->
        <div class="type-select filter-field" ref="typeSelectRef">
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

      <label v-if="!isAdmin" class="agent-filter">
        <span class="agent-filter-label">查看范围</span>
        <span class="agent-filter-control">
          <select v-model="cardScope" aria-label="卡密范围" @change="changeScope">
            <option value="line">本人及各级下级</option>
            <option value="self">仅本人</option>
          </select>
        </span>
      </label>
      <label v-if="!isAdmin && cardScope === 'line'" class="agent-filter">
        <span class="agent-filter-label">卡密归属</span>
        <input v-model="ownerAgentId" class="filter-input" type="number" min="1" list="card-line-owners" placeholder="代理 ID（留空全部）" aria-label="按代理 ID 精确筛选卡密" @change="changeAgent" @keyup.enter="changeAgent" />
        <datalist id="card-line-owners">
          <option v-for="owner in lineOwners" :key="owner.id" :value="owner.id">{{ owner.name }}</option>
        </datalist>
      </label>
      <label v-if="isAdmin" class="agent-filter">
        <span class="agent-filter-label">卡密归属</span>
        <span class="agent-filter-control">
          <select v-model="filterAgentId" aria-label="按代理筛选卡密" @change="changeAgent">
            <option :value="PLATFORM_AGENT_ID">我的制卡（平台）</option>
            <option value="all">全部代理</option>
            <option v-for="item in agentOptions" :key="item.id" :value="item.id">
              {{ '　'.repeat(item.depth) }}{{ item.username }}{{ item.is_top_agent ? ' · 总代理' : '' }}
            </option>
          </select>
          <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="m6 9 6 6 6-6" />
          </svg>
        </span>
      </label>

    </div>

    <div class="date-range-filter">
      <span class="date-range-title">创建时间</span>
      <div class="date-range-fields">
        <input v-model="createdFrom" :max="createdTo || undefined" type="date" aria-label="开始创建日期" @change="applyDateRange" />
        <span class="date-range-separator">至</span>
        <input v-model="createdTo" :min="createdFrom || undefined" type="date" aria-label="结束创建日期" @change="applyDateRange" />
      </div>
      <button v-if="createdFrom || createdTo" class="date-range-clear" @click="clearDateRange">清除</button>
    </div>

    <!-- ── 提示条（Vento 只有提示 + 全选，操作用底部浮动条）── -->
    <div class="hint-bar">
      <span class="hint-text">
        {{ isAdmin ? '管理端可勾选卡密批量封停、永久作废或删除；未激活卡删除按快照单价退回所属代理余额。' : '本人卡支持作废 / 恢复 / 未激活删除退款；下级卡仅按权限封禁或解封。锁定卡请使用专用解封，与普通卡分开勾选。' }}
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
            <th :style="{ width: cols.code }">卡密编码 / 批次</th>
            <th v-if="isAdmin" :style="{ width: cols.agent }">所属代理</th>
            <th :style="{ width: cols.type }">卡密类型</th>
            <th :style="{ width: cols.status }">状态</th>
            <th :style="{ width: cols.quota }">面值</th>
            <th :style="{ width: cols.price }">单价 / 面值价格</th>
            <th :style="{ width: cols.valid }">创建时间</th>
            <th :style="{ width: cols.actions }" class="col-actions">操作</th>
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
                <span v-if="!isAdmin && c.agent_id != null" class="hash">{{ isOwnCard(c) ? '本人' : '下级' }} · {{ c.agent_name || `代理 #${c.agent_id}` }}</span>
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
              <span class="status-pill" :class="statusMeta[rowStatus(c)]?.cls" :title="c.disabled_reason || c.disabled_by">
                <i class="status-dot" :style="{ background: statusMeta[rowStatus(c)]?.dot }"></i>
                {{ statusLabel(c) }}
              </span>
            </td>

            <!-- 面值 -->
            <td>
              <div class="type-name">{{ durationText(c) }}</div>
            </td>

            <!-- 单价 / 面值价格 -->
            <td>
              <div class="price-cell">{{ money(c.unit_price) }}/小时</div>
              <div class="price-sub">面值 {{ money(faceValue(c)) }}</div>
            </td>

            <!-- 创建时间 -->
            <td>
              <div class="valid-cell">{{ (c.created_at || '').slice(0, 10) }}</div>
              <div class="valid-sub">{{ (c.created_at || '').slice(11, 16) }}</div>
            </td>

            <!-- 操作：横排，日志图标 + 作废/恢复（对齐 Vento 单行样式） -->
            <td class="col-actions">
              <div class="row-actions">
                <button class="row-icon-btn" title="查看日志" @click="showCardLog(c)">
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                    <rect x="8" y="2" width="8" height="4" rx="1" />
                    <path d="M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2" />
                    <path d="M9 12h6M9 16h4" />
                  </svg>
                </button>
                <button v-if="canUnlockCard(c)" class="row-btn is-success" :disabled="lockBusy" @click="showLockAction('unlock', [c])">免费解封</button>
                <button v-if="!isAdmin && !isOwnCard(c) && c.status !== 'disabled' && c.can_disable === true" class="row-btn" :disabled="lockBusy" @click="showLockAction('ban', [c])">封禁</button>
                <template v-if="!isAdmin && isOwnCard(c) && !isLockedCard(c)">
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
                    v-else-if="c.status === 'disabled'"
                    class="row-btn is-success"
                    @click="selectedIds = [c.id]; batchAction('enable')"
                  >
                    <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M3 12a9 9 0 1 0 3-6.7M3 3v6h6" />
                    </svg>
                    恢复
                  </button>
                </template>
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

        <button v-if="!isAdmin && financialSelectionAllowed" class="float-btn" @click="batchAction('disable')">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <circle cx="12" cy="12" r="9" />
            <path d="m6 6 12 12" />
          </svg>
          批量作废
          <i class="float-badge">{{ selectedIds.length }}</i>
        </button>

        <button v-if="isAdmin && financialSelectionAllowed" class="float-btn" @click="batchAction('disable')">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <circle cx="12" cy="12" r="9" /><path d="m6 6 12 12" />
          </svg>
          批量封停
          <i class="float-badge">{{ selectedIds.length }}</i>
        </button>

        <button v-if="isAdmin && financialSelectionAllowed" class="float-btn is-danger" @click="batchAction('void')">
          永久作废
          <i class="float-badge">{{ selectedIds.length }}</i>
        </button>

        <button v-if="unlockSelectionAllowed" class="float-btn" :disabled="lockBusy" @click="showLockAction('unlock', selectedCards)">批量免费解封</button>
        <span v-if="!financialSelectionAllowed && !unlockSelectionAllowed" class="hint-count">请将锁定卡、普通卡及下级卡分开操作</span>
        <button v-if="financialSelectionAllowed" class="float-btn" @click="batchAction('enable')">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M3 12a9 9 0 1 0 3-6.7M3 3v6h6" />
          </svg>
          批量恢复
          <i class="float-badge">{{ selectedIds.length }}</i>
        </button>

        <button
          class="float-btn is-danger"
          :disabled="!deleteSelectionAllowed"
          :title="deleteSelectionAllowed ? '删除未激活卡密并退回余额' : '选择内容包含已激活卡密，无法删除'"
          @click="batchAction('delete')"
        >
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
        <div v-if="detailCard" class="np-drawer-mask">
          <aside
            class="np-drawer"
            :class="{ 'is-collapsed': detailCollapsed }"
            role="dialog"
            aria-modal="true"
            aria-labelledby="card-detail-title"
          >
            <!-- 头部 -->
            <header class="np-drawer-head">
              <div class="np-head-mark" aria-hidden="true">
                <svg width="21" height="21" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                  <rect x="3" y="5" width="18" height="14" rx="3" />
                  <path d="M3 10h18M7 15h4" />
                </svg>
              </div>
              <div class="np-head-main">
                <span class="np-eyebrow">CARD RECORD · DETAIL</span>
                <h3 id="card-detail-title" class="np-drawer-title">卡密详情</h3>
                <p class="np-drawer-sub">#{{ detailCard.id }} · {{ detailCard.type_name || '—' }}</p>
              </div>
              <div class="np-drawer-actions">
                <button
                  class="np-icon-btn"
                  type="button"
                  :title="detailCollapsed ? '展开详情' : '收起详情'"
                  :aria-label="detailCollapsed ? '展开详情' : '收起详情'"
                  @click="detailCollapsed = !detailCollapsed"
                >
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                       stroke-width="2" stroke-linecap="round" stroke-linejoin="round"
                       :style="{ transform: detailCollapsed ? 'rotate(180deg)' : 'none', transition: 'transform .15s ease' }">
                    <path d="m6 9 6 6 6-6" />
                  </svg>
                </button>
                <button class="np-icon-btn" type="button" title="关闭" aria-label="关闭" @click="detailCard = null">
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                       stroke-width="2" stroke-linecap="round"><path d="M18 6L6 18M6 6l12 12" /></svg>
                </button>
              </div>
            </header>

            <!-- 内容 -->
            <div v-show="!detailCollapsed" class="np-drawer-body">
              <!-- 卡密本体 -->
              <section class="np-key-card">
                <div class="np-key-head">
                  <div class="np-key-heading">
                    <span class="np-card-icon" aria-hidden="true">
                      <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                        <circle cx="7.5" cy="15.5" r="4.5" />
                        <path d="m10.7 12.3 8.8-8.8M17 6l2.5 2.5M14 9l2 2" />
                      </svg>
                    </span>
                    <div>
                      <h4>卡密本体</h4>
                      <p>复制编码，用于制卡与领取核验</p>
                    </div>
                  </div>
                  <span class="np-status" :class="statusMeta[rowStatus(detailCard)]?.cls">
                    <i :style="{ background: statusMeta[rowStatus(detailCard)]?.dot }"></i>
                    {{ statusLabel(detailCard) }}
                  </span>
                </div>
                <div class="np-key-field">
                  <span class="np-code mono">{{ detailCard.code }}</span>
                  <button
                    class="np-copy-btn"
                    :class="{ 'is-copied': copiedCode === detailCard.code }"
                    type="button"
                    @click="copyCode(detailCard!.code)"
                  >
                    <svg v-if="copiedCode !== detailCard.code" width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <rect width="14" height="14" x="8" y="8" rx="2" ry="2" />
                      <path d="M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2" />
                    </svg>
                    <svg v-else width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                      <path d="m5 12 4.2 4.2L19 6.5" />
                    </svg>
                    {{ copiedCode === detailCard.code ? '已复制' : '复制卡密' }}
                  </button>
                </div>
              </section>

              <!-- 01 卡密面值 -->
              <section class="np-section">
                <div class="np-section-head">
                  <span class="np-section-index">01</span>
                  <div>
                    <h4>卡密面值</h4>
                    <p>卡密是时间充值凭证，充值后时长进入账号</p>
                  </div>
                </div>
                <div class="np-tiles">
                  <div class="np-tile">
                    <span>面值</span>
                    <b>{{ durationText(detailCard) }}</b>
                  </div>
                  <div class="np-tile">
                    <span>状态</span>
                    <b>{{ statusLabel(detailCard) }}</b>
                  </div>
                  <div class="np-tile">
                    <span>单价</span>
                    <b>{{ money(detailCard.unit_price) }} / 小时</b>
                  </div>
                  <div class="np-tile">
                    <span>面值价格</span>
                    <b>{{ money(faceValue(detailCard)) }}</b>
                  </div>
                  <div class="np-tile is-wide">
                    <span>卡密类型</span>
                    <b>{{ detailCard.type_name || '—' }}</b>
                  </div>
                  <div class="np-tile is-wide">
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

              <!-- 02 时间记录与备注 -->
              <section class="np-section">
                <div class="np-section-head">
                  <span class="np-section-index">02</span>
                  <div>
                    <h4>时间记录与备注</h4>
                    <p>充值、归属及设备绑定信息</p>
                  </div>
                </div>
                <div class="np-info-card">
                  <div class="np-pairs">
                    <div class="np-pair">
                      <span>充值时间</span>
                      <div>{{ detailCard.activated_at || '未充值' }}</div>
                    </div>
                    <div class="np-pair">
                      <span>激活账号</span>
                      <div v-if="detailCard.user_id != null">
                        <strong>{{ detailCard.user_name || `用户 #${detailCard.user_id}` }}</strong>
                        <span class="np-muted"> #{{ detailCard.user_id }}</span>
                      </div>
                      <div v-else>未激活</div>
                    </div>
                    <div class="np-pair">
                      <span>创建时间</span>
                      <div>{{ detailCard.created_at || '—' }}</div>
                    </div>
                    <div class="np-pair">
                      <span>所属代理</span>
                      <div>{{ detailCard.agent_name || '—' }}<template v-if="detailCard.agent_id != null">（#{{ detailCard.agent_id }}）</template></div>
                    </div>
                    <div v-if="isLockedCard(detailCard)" class="np-pair">
                      <span>封禁原因</span>
                      <div>{{ detailCard.disabled_reason || (isLoginGuardLocked(detailCard) ? '登录过于频繁' : '手动封禁') }}</div>
                    </div>
                    <div v-if="detailCard.disabled_by" class="np-pair">
                      <span>封禁来源</span>
                      <div>{{ detailCard.disabled_by }}<template v-if="detailCard.disabled_by_agent_id != null"> · 代理 #{{ detailCard.disabled_by_agent_id }}</template><template v-if="detailCard.disabled_by_admin_id != null"> · 管理员 #{{ detailCard.disabled_by_admin_id }}</template></div>
                    </div>
                    <div class="np-pair">
                      <span>绑定机器</span>
                      <div class="mono">{{ detailCard.machine_code || '未绑定' }}</div>
                    </div>
                  </div>
                </div>
              </section>
            </div>

            <!-- 底部 -->
            <footer class="np-drawer-foot">
              <a class="np-foot-link" href="#" @click.prevent="goRedeem(detailCard.code)">
                <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                     stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <rect width="8" height="4" x="8" y="2" rx="1" ry="1" />
                  <path d="M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2" />
                  <path d="M12 11h4M12 16h4M8 11h.01M8 16h.01" />
                </svg>
                <span>查看领取记录</span>
                <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                     stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M7 7h10v10" /><path d="M7 17 17 7" />
                </svg>
              </a>
            </footer>
          </aside>
        </div>
      </Transition>
    </Teleport>

    <Teleport to="body">
      <div v-if="lockAction" class="np-mask">
        <div class="np-modal" role="dialog" aria-modal="true" aria-labelledby="lock-action-title">
          <h3 id="lock-action-title" class="np-modal-title">确认{{ lockAction.action === 'ban' ? '封禁' : '免费解封' }}</h3>
          <p class="np-modal-text">将{{ lockAction.action === 'ban' ? '封禁' : '解封' }}选中的 {{ lockAction.cards.length }} 张卡密。此操作不涉及余额退款或恢复扣费。</p>
          <input v-if="lockAction.action === 'ban'" v-model="lockReason" class="filter-input" placeholder="封禁原因（可选）" aria-label="封禁原因" :disabled="lockBusy" />
          <div class="np-modal-foot">
            <button class="btn btn-ghost btn-sm" :disabled="lockBusy" @click="lockAction = null">取消</button>
            <button class="btn btn-primary btn-sm" :disabled="lockBusy" @click="doLockAction">{{ lockBusy ? '处理中…' : '确认' }}</button>
          </div>
        </div>
      </div>
    </Teleport>

    <!-- 二次确认 -->
    <Teleport to="body">
      <div v-if="confirmAction" class="np-mask">
        <div class="np-modal">
          <h3 class="np-modal-title">确认{{ confirmAction.label }}</h3>
          <p class="np-modal-text">
            将{{ confirmAction.label }}选中的 {{ selectedIds.length }} 张卡密。
            <template v-if="confirmAction.action === 'disable'">{{ isAdmin ? '封停会暂时禁止卡密使用，之后可以恢复。' : '作废会按卡密生成时的快照单价退回剩余价值。' }}</template>
            <template v-else-if="confirmAction.action === 'enable'">恢复会按当前平台价重新计费。</template>
            <template v-else-if="confirmAction.action === 'void'">永久作废后卡密不可恢复；此操作不会改变卡密归属代理的余额。</template>
            <template v-else>仅未激活卡密可删除；未退款的卡按快照单价退回余额，已作废退款的卡不会重复退款。</template>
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

.card-summary-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 10px;
}
.summary-context { display: flex; align-items: baseline; flex-wrap: wrap; gap: 8px 12px; color: var(--text-tertiary); font-size: var(--fs-small); }
.summary-context strong { color: var(--text-secondary); font-size: var(--fs-caption); font-weight: 600; }
.summary-context small { margin-left: auto; color: var(--text-tertiary); font-size: var(--fs-small); }
.card-summary-card {
  display: flex;
  min-width: 0;
  min-height: 78px;
  flex-direction: column;
  justify-content: space-between;
  padding: 11px 14px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-card);
  background: var(--bg-container);
}
.summary-label { color: var(--text-tertiary); font-size: var(--fs-caption); }
.summary-label small { margin-left: 4px; color: var(--text-tertiary); font-size: var(--fs-small); }
.summary-value { margin-top: 9px; color: var(--text-primary); font-size: 22px; font-weight: 650; line-height: 1.1; letter-spacing: -.3px; }
.summary-value small { margin-left: 4px; color: var(--text-tertiary); font-size: var(--fs-caption); font-weight: 400; letter-spacing: 0; }
.card-summary-card.is-green .summary-value { color: var(--accent-green); }
.card-summary-card.is-blue .summary-value { color: var(--accent-blue); }
.card-summary-card.is-amber .summary-value { color: var(--accent-amber); }
.card-summary-card.is-danger .summary-value { color: var(--danger); }
.card-summary-card.is-value .summary-value { color: var(--text-primary); font-size: 20px; }
.summary-note { margin-top: 6px; color: var(--text-tertiary); font-size: var(--fs-small); }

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

.date-range-filter {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  width: max-content;
  max-width: 100%;
  min-height: 38px;
  padding: 3px 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
}
.date-range-title { color: var(--text-tertiary); font-size: var(--fs-caption); white-space: nowrap; }
.date-range-fields { display: inline-flex; align-items: center; gap: 8px; }
.date-range-filter input[type="date"] {
  width: 142px;
  height: 29px;
  padding: 0 5px;
  border: 0;
  outline: 0;
  background: transparent;
  color: var(--text-primary);
  font: inherit;
  font-size: var(--fs-caption);
}
.date-range-separator { color: var(--text-tertiary); font-size: var(--fs-caption); }
.date-range-clear { padding: 4px 6px; border-radius: var(--radius-small); color: var(--text-tertiary); font-size: var(--fs-small); }
.date-range-clear:hover { background: var(--fill-hover); color: var(--text-primary); }
.date-range-filter:focus-within { border-color: var(--border-strong); }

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

/* 每个筛选项各自成块，桌面横排、窄屏纵排都不再互相挤压 */
.filter-field {
  display: flex;
  align-items: center;
  flex: 1 1 0;
  min-width: 0;
}

.type-select.filter-field { flex: 0 0 auto; display: flex; }
.filter-field.is-batch-field { flex: 0 1 38%; }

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

/* 批次输入宽度由外层 .filter-field.is-batch-field 控制 */
.filter-input.is-batch {
  flex: 1;
  min-width: 0;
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
  align-items: center;
  gap: 1px;
  height: 30px;
  min-height: 30px;
  margin-left: auto;
  padding: 3px;
  box-sizing: border-box;
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  flex: none;
}

.status-tab {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  box-sizing: border-box;
  height: 22px;
  min-height: 22px;
  padding: 0 11px;
  border-radius: var(--radius-small);
  background: transparent;
  font-size: var(--fs-caption);
  line-height: 1;
  color: var(--text-tertiary);
  white-space: nowrap;
  flex: none;
  transition: background 0.12s ease, color 0.12s ease, box-shadow 0.12s ease;
}

.status-tab:hover:not(.active) {
  background: var(--fill-hover);
  color: var(--text-secondary);
}

.status-tab.active {
  background: var(--accent-green);
  color: #fff;
  font-weight: 500;
  box-shadow: 0 2px 8px rgba(22, 163, 74, 0.24);
}
.status-tab.active:hover { background: var(--success); color: #fff; }

/* 代理归属筛选：与筛选栏保持同一层级 */
.agent-filter {
  display: inline-flex;
  align-items: center;
  gap: 9px;
  flex: none;
  min-height: 38px;
  padding: 0 11px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
}
.agent-filter-label { color: var(--text-tertiary); font-size: var(--fs-caption); white-space: nowrap; }
.agent-filter-control { position: relative; display: inline-flex; align-items: center; }
.agent-filter-control select {
  max-width: 210px;
  height: 30px;
  padding: 0 22px 0 7px;
  appearance: none;
  border: 0;
  outline: 0;
  background: transparent;
  color: var(--text-primary);
  font: inherit;
  font-size: var(--fs-caption);
  cursor: pointer;
}
.agent-filter-control svg { position: absolute; right: 4px; color: var(--text-tertiary); pointer-events: none; }
.agent-filter:focus-within { border-color: var(--border-strong); }

/* ── 提示条 ─────────────────────────────────────────────────── */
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
.float-btn:disabled,
.float-btn:disabled:hover {
  background: transparent;
  color: var(--text-tertiary);
  cursor: not-allowed;
  opacity: .48;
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

/* ── 移动端批量操作条：铺满屏宽、按钮两列换行，不再横向撑开 ── */
@media (max-width: 768px) {
  .float-bar {
    left: 10px;
    right: 10px;
    bottom: calc(10px + env(safe-area-inset-bottom, 0px));
    transform: none;
    flex-wrap: wrap;
    gap: 8px;
    max-width: none;
    width: auto;
    padding: 10px 12px;
    white-space: normal;
    border-radius: 14px;
  }

  .float-count {
    order: 1;
    flex: 1 1 auto;
    min-width: 0;
    padding: 0 2px;
  }

  .float-clear {
    order: 2;
    flex: 0 0 auto;
    height: 36px;
  }

  .float-sep {
    display: none;
  }

  .float-btn {
    order: 3;
    flex: 1 1 calc(50% - 4px);
    min-width: 0;
    height: 40px;
    justify-content: center;
    padding: 0 8px;
  }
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
  /* 所有状态列表统一使用紧凑行距 */
  padding: 6px 14px;
  font-size: var(--fs-small);
  color: var(--text-secondary);
  border-bottom: 1px solid var(--a-line-faint);
  vertical-align: middle;
}

.table-wrap .quota-row { margin-bottom: 2px; }
.table-wrap .quota-details { display: flex; align-items: center; gap: 8px; }
.table-wrap .quota-bar { flex: 1; min-width: 0; height: 4px; }
.table-wrap .quota-sub { margin-top: 0; white-space: nowrap; }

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
  width: 4%;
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
  color: var(--text-primary);                 /* 近黑：比 --text-secondary 实，跟灰批次号区分开 */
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
  color: var(--text-primary);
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
  color: var(--text-primary);              /* 「剩余 X 天 / 未激活」当正文显示 */
}
/* 未激活：与正文同色同粗细，只是不再突出 */
.quota-hint.is-idle { color: var(--text-primary); }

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
  color: var(--text-primary);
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
.col-actions { text-align: center; }
.col-actions .row-actions { justify-content: center; }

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
  .agent-filter {
    align-self: flex-start;
  }
}

/* ── 窄屏表格适配：列宽不再锁死，靠容器横滚保证可读 ─────────── */
@media (max-width: 1024px) {
  .card-summary-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); }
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
  /* 页头：标题独占一行，操作按钮与其并排铺满，不再把标题挤成竖排三行 */
  .page-head { flex-wrap: wrap; gap: 12px; }
  .hero-copy { flex: 1 1 100%; min-width: 0; }
  .head-actions { flex: 1 1 100%; flex-wrap: wrap; }
  .head-actions > .btn { flex: 1 1 auto; justify-content: center; }
  .head-actions > .btn-icon { flex: none; }

  .summary-context small { margin-left: 0; }
  .card-summary-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
  .card-summary-card { min-height: 62px; padding: 8px 10px; }
  .summary-value { font-size: 20px; }

  /* 移动端：筛选项各自成块，搜索 / 批次号 / 卡种均为整行宽度 */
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
  .filter-field.is-batch-field { flex: 1 1 100%; }
  .type-select.filter-field { flex: 1 1 100%; }
  .filter-field .type-trigger { flex: 1; justify-content: space-between; }
  .filter-field .search-icon { margin-right: 8px; }
  .filter-field .filter-input { font-size: 16px; }
  .filter-input.is-batch { flex: 1; }
  .filter-group > .search-submit-btn { flex: 1 1 100%; height: 38px; margin-left: 0; justify-content: center; }

  .status-tabs { width: 100%; margin-left: 0; height: 36px; }
  .status-tab { flex: 1; height: 28px; }

  /* 触控目标放大：行内小图标按钮在手机上不再只有 20px */
  .copy-btn,
  .row-icon-btn { width: 34px; height: 34px; }
  .copy-btn { opacity: 1; }
  .row-btn { min-height: 34px; padding: 0 4px; }

  .agent-filter { max-width: 100%; align-self: stretch; }
  .agent-filter-control { min-width: 0; flex: 1 1 auto; }
  .agent-filter-control select { width: 100%; min-width: 0; max-width: 100%; font-size: 16px; }
  .date-range-filter { width: 100%; flex-wrap: nowrap; gap: 6px; padding: 0 10px; }
  .date-range-title { flex: none; }
  .date-range-fields { flex: 1; min-width: 0; gap: 4px; }
  .date-range-filter input[type="date"] { flex: 1 1 0; width: auto; min-width: 0; font-size: 16px; }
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
  color: var(--text-primary);                             /* 与卡密编码同一档黑 */
  text-decoration: underline;
  text-decoration-thickness: 1px;
  text-underline-offset: 1px;              /* 1px 即可，紧贴基线 */
}
.batch-link:active { color: var(--text-primary); }
/* 详情里的跳转链接（批次 / 领取记录） */
.np-modal-links {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  padding: 4px 2px 10px;
  font-size: 12.5px;
}
.np-modal-links .batch-link { color: var(--text-secondary); }
.np-modal-links .batch-link:hover { color: var(--text-primary); text-decoration: underline; text-decoration-thickness: 1px; text-underline-offset: 1px; }

/* ══ 卡密详情抽屉（浮层面板，与「发展下级代理」弹窗同一套视觉语言） ══ */
.np-drawer-mask {
  position: fixed;
  inset: 0;
  z-index: 900;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  padding: 14px;
  background: rgba(15, 23, 42, 0.48);
  backdrop-filter: blur(5px);
}
.np-drawer {
  width: min(580px, calc(100vw - 28px));
  height: calc(100vh - 28px);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--bg-container);
  border: 1px solid color-mix(in srgb, var(--border) 72%, transparent);
  border-radius: 18px;
  box-shadow: 0 28px 90px rgba(15, 23, 42, 0.25);
}
.np-drawer.is-collapsed { height: auto; }

/* 头部：图标 + eyebrow + 标题，与创建代理弹窗一致 */
.np-drawer-head {
  display: flex;
  flex: none;
  align-items: center;
  gap: 14px;
  padding: 21px 25px;
  border-bottom: 1px solid var(--border-subtle);
  background: linear-gradient(115deg, var(--bg-container), color-mix(in srgb, var(--primary) 5%, var(--bg-container)));
}
.np-head-mark {
  display: grid;
  flex: none;
  width: 46px;
  height: 46px;
  place-items: center;
  border: 1px solid color-mix(in srgb, var(--primary) 18%, var(--border));
  border-radius: 14px;
  background: color-mix(in srgb, var(--primary) 9%, var(--bg-container));
  color: var(--primary);
}
.np-head-main { flex: 1; min-width: 0; }
.np-eyebrow {
  display: block;
  color: var(--text-tertiary);
  font: 650 9px/1.4 var(--font-mono, monospace);
  letter-spacing: 0.12em;
}
.np-drawer-title {
  margin: 3px 0 2px;
  color: var(--text-primary);
  font-size: 19px;
  font-weight: 650;
  letter-spacing: -0.25px;
}
.np-drawer-sub {
  margin: 0;
  color: var(--text-tertiary);
  font-size: 11.5px;
  line-height: 1.4;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.np-drawer-actions { display: flex; flex: none; align-items: center; gap: 4px; margin-left: auto; }
.np-icon-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  padding: 0;
  border: 1px solid var(--border-subtle);
  border-radius: 9px;
  background: var(--bg-container);
  color: var(--text-tertiary);
  cursor: pointer;
  transition: background 0.15s ease, color 0.15s ease, border-color 0.15s ease;
}
.np-icon-btn:hover { background: var(--bg-layout); border-color: var(--border); color: var(--text-primary); }
.np-icon-btn:focus-visible,
.np-copy-btn:focus-visible,
.np-foot-link:focus-visible,
.np-refund-btn:focus-visible,
.np-tile .batch-link:focus-visible {
  outline: 1.5px solid var(--focus-ring);
  outline-offset: 1px;
}

/* 内容区 */
.np-drawer-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 15px;
  padding: 16px 25px;
  background: var(--bg-container);
}

/* 卡密本体：主色浅底 + 内嵌编码条 */
.np-key-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 13px 15px;
  border: 1px solid color-mix(in srgb, var(--primary) 17%, var(--border));
  border-radius: 13px;
  background: color-mix(in srgb, var(--primary) 4%, var(--bg-container));
}
.np-key-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.np-key-heading { display: flex; align-items: center; gap: 9px; min-width: 0; }
.np-card-icon {
  display: grid;
  flex: none;
  width: 32px;
  height: 32px;
  place-items: center;
  border: 1px solid color-mix(in srgb, var(--primary) 15%, var(--border));
  border-radius: 9px;
  background: color-mix(in srgb, var(--primary) 8%, var(--bg-container));
  color: var(--primary);
}
.np-key-heading h4 { margin: 0; color: var(--text-primary); font-size: 12px; font-weight: 650; line-height: 1.3; }
.np-key-heading p { margin: 2px 0 0; color: var(--text-tertiary); font-size: 10px; line-height: 1.4; }

/* 状态药丸：与表格状态色共用 tokens */
.np-status {
  display: inline-flex;
  flex: none;
  align-items: center;
  gap: 5px;
  height: 24px;
  padding: 0 9px;
  border: 1px solid var(--border-subtle);
  border-radius: 999px;
  background: var(--surface-soft);
  color: var(--text-secondary);
  font-size: 10px;
  font-weight: 600;
  white-space: nowrap;
}
.np-status i { flex: none; width: 5px; height: 5px; border-radius: 50%; }
.np-status.is-success { border-color: var(--border-success); background: var(--surface-tint-success); color: var(--success-text); }
.np-status.is-info { border-color: var(--border-info); background: var(--surface-tint-info); color: var(--info-text); }
.np-status.is-warn { border-color: var(--border-warning); background: var(--surface-tint-warning); color: var(--warning-text); }
.np-status.is-neutral { border-color: var(--border-subtle); background: var(--surface-soft); color: var(--neutral-text); }
.np-status.is-danger { border-color: var(--border-danger); background: var(--surface-tint-danger); color: var(--danger-text); }

.np-key-field {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 11px 10px 13px;
  border: 1px solid var(--border-subtle);
  border-radius: 10px;
  background: var(--bg-container);
}
.np-code {
  flex: 1;
  min-width: 0;
  color: var(--text-primary);
  font-size: 13.5px;
  font-weight: 650;
  line-height: 1.45;
  letter-spacing: 0;
  word-break: break-all;
  font-variant-numeric: tabular-nums;
}
.np-copy-btn {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 32px;
  padding: 0 11px;
  border: 1px solid color-mix(in srgb, var(--primary) 22%, var(--border));
  border-radius: 8px;
  background: color-mix(in srgb, var(--primary) 6%, var(--bg-container));
  color: var(--primary);
  font-size: 10.5px;
  font-weight: 650;
  cursor: pointer;
  transition: background 0.15s ease, border-color 0.15s ease, color 0.15s ease;
}
.np-copy-btn:hover {
  border-color: color-mix(in srgb, var(--primary) 32%, var(--border));
  background: color-mix(in srgb, var(--primary) 10%, var(--bg-container));
}
.np-copy-btn.is-copied {
  border-color: var(--border-success);
  background: var(--surface-tint-success);
  color: var(--success-text);
}

/* 分区标题：编号 + 标题 + 说明 */
.np-section { display: flex; flex-direction: column; gap: 9px; min-width: 0; }
.np-section-head { display: flex; align-items: center; gap: 10px; }
.np-section-index {
  display: grid;
  flex: none;
  width: 27px;
  height: 27px;
  place-items: center;
  border-radius: 8px;
  background: var(--bg-layout);
  color: var(--text-secondary);
  font: 650 10px var(--font-mono, monospace);
}
.np-section-head h4 { margin: 0; color: var(--text-primary); font-size: 13px; font-weight: 650; letter-spacing: -0.05px; }
.np-section-head p { margin: 3px 0 0; color: var(--text-tertiary); font-size: 10.5px; line-height: 1.35; }

/* 额度卡 */
.np-quota-card {
  padding: 11px 14px 10px;
  border: 1px solid color-mix(in srgb, var(--primary) 17%, var(--border));
  border-radius: 12px;
  background: color-mix(in srgb, var(--primary) 5%, var(--bg-container));
}
.np-quota-top { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; margin-bottom: 9px; }
.np-quota-main { display: grid; gap: 4px; }
.np-quota-main > span { color: var(--text-secondary); font-size: 10px; font-weight: 600; }
.np-quota-main strong {
  color: var(--primary);
  font-size: 22px;
  font-weight: 700;
  line-height: 1.1;
  letter-spacing: -0.3px;
  font-variant-numeric: tabular-nums;
}
.np-quota-main small { margin-left: 4px; color: var(--text-tertiary); font-size: 10.5px; font-weight: 450; letter-spacing: 0; }
.np-quota-state {
  display: inline-flex;
  flex: none;
  align-items: center;
  height: 22px;
  padding: 0 8px;
  border: 1px solid var(--border-subtle);
  border-radius: 999px;
  background: var(--bg-container);
  color: var(--text-secondary);
  font-size: 9.5px;
  font-weight: 600;
  white-space: nowrap;
}
.np-bar { height: 6px; overflow: hidden; border-radius: 999px; background: var(--surface-sunken); }
.np-bar-fill { height: 100%; border-radius: 999px; background: var(--primary); opacity: 0.82; transition: width 0.3s ease; }
.np-bar-foot {
  display: flex;
  justify-content: space-between;
  gap: 10px;
  margin-top: 7px;
  color: var(--text-tertiary);
  font-size: 9px;
  font-variant-numeric: tabular-nums;
}

/* 数值小卡：首行四项，次行类型 / 批次各占两格 */
.np-tiles { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; }
.np-tile {
  display: flex;
  flex-direction: column;
  gap: 5px;
  min-width: 0;
  padding: 9px 11px;
  border: 1px solid var(--border-subtle);
  border-radius: 10px;
  background: var(--bg-layout);
}
.np-tile.is-wide { grid-column: span 2; }
.np-tile > span { color: var(--text-tertiary); font-size: 9.5px; font-weight: 500; line-height: 1.2; white-space: nowrap; }
.np-tile > b {
  color: var(--text-primary);
  font-size: 11.5px;
  font-weight: 650;
  line-height: 1.35;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.np-tile .batch-link {
  align-self: flex-start;
  max-width: 100%;
  color: var(--text-primary);
  font-size: 10px;
  font-weight: 500;
  line-height: 1.4;
  text-align: left;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  transition: color 0.15s ease;
}
.np-tile .batch-link:hover { color: var(--primary); text-decoration: underline; text-decoration-thickness: 1px; text-underline-offset: 2px; }

/* 时间记录 */
.np-info-card { padding: 12px 15px; border: 1px solid var(--border-subtle); border-radius: 12px; background: var(--bg-layout); }
.np-pairs { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 11px 22px; }
.np-pair { display: flex; flex-direction: column; gap: 4px; min-width: 0; }
.np-pair > span { color: var(--text-tertiary); font-size: 9.5px; font-weight: 500; line-height: 1.2; }
.np-pair > div {
  color: var(--text-primary);
  font-size: 11.5px;
  font-weight: 550;
  line-height: 1.45;
  word-break: break-all;
  font-variant-numeric: tabular-nums;
}
.np-pair > div.mono { font-size: 10.5px; font-weight: 500; }
.np-muted { color: var(--text-tertiary); font-weight: 500; }

/* 底部提示条 */
.np-drawer-note {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  padding: 8px 12px;
  border: 1px solid var(--border-subtle);
  border-radius: 10px;
  background: var(--bg-layout);
}
.np-note-icon {
  display: grid;
  flex: none;
  width: 17px;
  height: 17px;
  place-items: center;
  border: 1px solid var(--border);
  border-radius: 50%;
  color: var(--text-tertiary);
  font: 650 10px Georgia, serif;
}
.np-drawer-note p { margin: 0; color: var(--text-secondary); font-size: 10px; line-height: 1.55; }

/* 底部操作 */
.np-drawer-foot {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 13px 25px 17px;
  border-top: 1px solid var(--border-subtle);
  background: var(--bg-container);
}
.np-foot-link {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  min-height: 34px;
  padding: 0 11px;
  border: 1px solid var(--border-subtle);
  border-radius: 9px;
  background: var(--bg-container);
  color: var(--text-secondary);
  font-size: 10.5px;
  font-weight: 600;
  text-decoration: none;
  transition: background 0.15s ease, color 0.15s ease, border-color 0.15s ease;
}
.np-foot-link:hover { border-color: var(--border); background: var(--bg-layout); color: var(--text-primary); }
.np-foot-link svg:last-child { margin-left: 1px; opacity: 0.75; }
.np-refund-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 34px;
  padding: 0 12px;
  border: 1px solid color-mix(in srgb, var(--primary) 20%, var(--border));
  border-radius: 9px;
  background: color-mix(in srgb, var(--primary) 6%, var(--bg-container));
  color: var(--primary);
  font-size: 10.5px;
  font-weight: 650;
  cursor: pointer;
  font-variant-numeric: tabular-nums;
  transition: background 0.15s ease, border-color 0.15s ease, color 0.15s ease;
}
.np-refund-btn:hover:not(:disabled) {
  border-color: color-mix(in srgb, var(--primary) 30%, var(--border));
  background: color-mix(in srgb, var(--primary) 10%, var(--bg-container));
}
.np-refund-btn:disabled {
  border-color: var(--border-subtle);
  background: var(--bg-layout);
  color: var(--text-tertiary);
  cursor: not-allowed;
}

/* 进出场 */
.np-drawer-fade-enter-active,
.np-drawer-fade-leave-active { transition: opacity 0.2s ease; }
.np-drawer-fade-enter-active .np-drawer,
.np-drawer-fade-leave-active .np-drawer { transition: transform 0.22s cubic-bezier(0.22, 1, 0.36, 1); }
.np-drawer-fade-enter-from,
.np-drawer-fade-leave-to { opacity: 0; }
.np-drawer-fade-enter-from .np-drawer,
.np-drawer-fade-leave-to .np-drawer { transform: translateX(28px); }

@media (max-width: 640px) {
  .np-drawer-mask { padding: 0; }
  .np-drawer { width: 100%; height: 100%; border: 0; border-radius: 0; box-shadow: none; }
  .np-drawer.is-collapsed { border-radius: 0 0 18px 18px; }
  .np-drawer-head { gap: 11px; padding: 17px; }
  .np-head-mark { width: 38px; height: 38px; border-radius: 11px; }
  .np-eyebrow { font-size: 8px; }
  .np-drawer-title { font-size: 17px; }
  .np-drawer-sub { font-size: 10.5px; }
  .np-drawer-body { gap: 16px; padding: 17px; }
  .np-tiles { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .np-pairs { gap: 12px 14px; }
  .np-drawer-foot { padding: 12px 17px 15px; }
}
@media (max-width: 420px) {
  .np-key-field { flex-direction: column; align-items: stretch; }
  .np-copy-btn { justify-content: center; }
  .np-quota-main strong { font-size: 20px; }
  .np-drawer-foot { flex-direction: column-reverse; align-items: stretch; }
  .np-foot-link, .np-refund-btn { justify-content: center; }
}
@media (prefers-reduced-motion: reduce) {
  .np-drawer-fade-enter-active,
  .np-drawer-fade-leave-active,
  .np-drawer-fade-enter-active .np-drawer,
  .np-drawer-fade-leave-active .np-drawer { transition-duration: 0.01ms; }
}

</style>
