<script setup lang="ts">
import DataPagination from '../../components/DataPagination.vue'
import { alertDialog, confirmDialog } from '../../composables/useDialog'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { adminApi } from '../../api/admin'
import { validateAdminPassword } from '../../utils/passwordPolicy'
import AgentPermDrawer from './AgentPermDrawer.vue'

interface AgentRow {
  id: number
  username: string
  balance: number
  discount: number
  unit_price: number
  enabled: number
  max_batch?: number
  can_create_type?: number
  must_change_pwd?: number
  total_recharge?: number
  manual_tier?: number
  cards_total?: number
  last_login_time?: string
  last_login_ip?: string
  create_time?: string
}

interface TierRow {
  id: number
  level: number
  name: string
  code: string
  discount: number
  threshold: number
}

const items = ref<AgentRow[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(10)
const keyword = ref('')
const statusFilter = ref<'all' | 'enabled' | 'disabled'>('all')
const loading = ref(true)
const error = ref('')

const basePrice = ref(0)
const tiers = ref<TierRow[]>([])
const submitting = ref(false)

/* 权限抽屉 */
const showPerm = ref(false)
const permAgent = ref<AgentRow | null>(null)

function openPerm(a: AgentRow) {
  permAgent.value = a
  showPerm.value = true
}

/* 代理详情 */
const showDetail = ref(false)
const detailTarget = ref<AgentRow | null>(null)
const detail = ref<any>(null)
const detailLoading = ref(false)
const detailError = ref('')

/* 新增 */
const showCreate = ref(false)
const created = ref<any>(null)
const createForm = ref({ username: '', password: '', tierLevel: 0 })
const createPasswordVisible = ref(false)
const createUsernameValid = computed(() => /^[a-zA-Z0-9_]{6,32}$/.test(createForm.value.username.trim()))
const createCanSubmit = computed(() => createUsernameValid.value && createForm.value.password.length >= 6)

/* 档位列表（按等级升序） */
const sortedTiers = computed(() => [...tiers.value].sort((a, b) => a.level - b.level))

/* ══ 档位下拉（Teleport 到 body，fixed 定位，不受弹窗 overflow 裁剪）══
   两种使用场景：create=新增代理选初始档位，discount=改折扣选档位 */
type DropMode = '' | 'create' | 'discount'
const ddMode = ref<DropMode>('')
const ddTriggerEl = ref<HTMLElement | null>(null)
const panelPos = ref({ top: 0, left: 0, width: 0, up: false })

const PANEL_MAX_H = 280
const ITEM_H = 36

function calcPanelPos(el: HTMLElement) {
  const r = el.getBoundingClientRect()
  const panelH = Math.min(sortedTiers.value.length * ITEM_H + 8, PANEL_MAX_H)
  const below = window.innerHeight - r.bottom
  const up = below < panelH + 12 && r.top > panelH + 12
  panelPos.value = {
    left: r.left,
    width: r.width,
    top: up ? r.top - panelH - 4 : r.bottom + 4,
    up,
  }
}

function toggleDrop(mode: Exclude<DropMode, ''>, e: MouseEvent) {
  if (ddMode.value === mode) {
    ddMode.value = ''
    return
  }
  const el = e.currentTarget as HTMLElement
  ddTriggerEl.value = el
  calcPanelPos(el)
  ddMode.value = mode
}

/** 下拉列表：新增用低→高（折扣从高到低），改折扣用高→低（最高档在最上面，折扣从低到高） */
const sortedTiersAdvanced = computed(() =>
  ddMode.value === 'discount'
    ? [...tiers.value].sort((a, b) => Number(a.discount) - Number(b.discount))
    : [...tiers.value].sort((a, b) => Number(b.discount) - Number(a.discount))
)

/** 下拉面板里某一项是否当前选中 */
function isTierSelected(t: TierRow): boolean {
  if (ddMode.value === 'create') return t.level === createForm.value.tierLevel
  if (ddMode.value === 'discount') {
    return Math.abs(Number(t.discount) - discountValue.value) < 0.0001
  }
  return false
}

/** 改折扣弹窗触发器上显示的档位（按折扣反查） */
const ddSelectedForDiscount = computed<TierRow | null>(() =>
  tiers.value.find((t) => Math.abs(Number(t.discount) - discountValue.value) < 0.0001) || null
)

function pickTierFor(mode: DropMode, t: TierRow) {
  if (mode === 'create') createForm.value.tierLevel = t.level
  else if (mode === 'discount') discountValue.value = Number(t.discount)
  ddMode.value = ''
}

function onDocPointerDown(e: MouseEvent | TouchEvent) {
  if (!ddMode.value) return
  const t = e.target as Node
  if (ddTriggerEl.value?.contains(t)) return
  const panel = document.querySelector('.agent-tier-panel')
  if (panel?.contains(t)) return
  ddMode.value = ''
}

function onWindowChange() {
  if (ddMode.value) ddMode.value = ''
}

/* 改折扣 */
const showDiscount = ref(false)
const discountTarget = ref<AgentRow | null>(null)
const discountValue = ref(0.7)

/* 调余额 */
const showBalance = ref(false)
const balanceTarget = ref<AgentRow | null>(null)
const balanceMode = ref<'delta' | 'set'>('delta')
const balanceAmount = ref('')
const balanceNote = ref('')

/* 重置密码 */
const showPwd = ref(false)
const pwdTarget = ref<AgentRow | null>(null)
const pwdValue = ref('')

/* ══ 计算属性 ══ */
/** 到手单价 = 基准价 × 折扣 */
function payPrice(discount: number) {
  return basePrice.value * Number(discount || 0)
}

/** 按折扣匹配等级档位 */
function tierOf(a: AgentRow): TierRow | null {
  const d = Number(a.discount)
  const hit = tiers.value.find((t) => Math.abs(Number(t.discount) - d) < 0.0001)
  return hit || null
}

/** 下一档（累计充值还差多少能升）：档位高低以折扣为准，折扣越低等级越高（L1 最高） */
function nextTier(a: AgentRow): { level: number; name: string; need: number } | null {
  const cur = tierOf(a)
  if (!cur) return null
  // 比当前档更高级的档位中，选折扣最接近的下一档（折扣降序取第一个低于当前折扣的）
  const next = [...tiers.value]
    .filter((t) => Number(t.discount) < Number(cur.discount) - 0.0001)
    .sort((x, y) => Number(y.discount) - Number(x.discount))[0]
  if (!next) return null
  const have = Number(a.total_recharge || 0)
  const need = Math.max(0, Number(next.threshold) - have)
  return { level: next.level, name: next.name, need }
}

/** 当前档位到下一档的累计充值进度 */
function tierProgress(a: AgentRow) {
  const next = nextTier(a)
  if (!next) return 100
  const cur = tierOf(a)
  const from = Number(cur?.threshold || 0)
  const to = Number(next.threshold || 0)
  const have = Number(a.total_recharge || 0)
  if (to <= from) return 100
  return Math.max(0, Math.min(100, ((have - from) / (to - from)) * 100))
}

const pageBalance = computed(() =>
  items.value.reduce((sum, a) => sum + Number(a.balance || 0), 0)
)
const enabledOnPage = computed(() => items.value.filter((a) => a.enabled === 1).length)
const disabledOnPage = computed(() => items.value.filter((a) => a.enabled !== 1).length)

const filtered = computed(() => {
  if (statusFilter.value === 'all') return items.value
  return items.value.filter((a) =>
    statusFilter.value === 'enabled' ? a.enabled === 1 : a.enabled !== 1
  )
})

async function load(showLoading = true) {
  if (showLoading) loading.value = true
  error.value = ''
  try {
    const qs = new URLSearchParams({ page: String(page.value), page_size: String(pageSize.value) })
    if (keyword.value.trim()) qs.set('keyword', keyword.value.trim())
    const r = await adminApi.get<any>('/agents?' + qs)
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

function goPage(p: number) {
  if (p < 1 || p > Math.max(1, Math.ceil(total.value / pageSize.value))) return
  page.value = p
  load(false)
}

function setPageSize(n: number) {
  pageSize.value = n
  page.value = 1
  load()
}

async function loadMeta() {
  try {
    const p = await adminApi.get<any>('/pricing')
    basePrice.value = Number(p.base_price || 0)
  } catch { /* 忽略 */ }
  try {
    const t = await adminApi.get<any>('/agent-tiers')
    tiers.value = t.items || []
  } catch { /* 忽略 */ }
}

async function openDetail(a: AgentRow) {
  detailTarget.value = a
  detail.value = null
  detailError.value = ''
  detailLoading.value = true
  showDetail.value = true
  try {
    const [currentDetail, pricing] = await Promise.all([
      adminApi.get<any>(`/agents/${a.id}/detail`),
      adminApi.get<any>('/pricing'),
    ])
    if (!showDetail.value || detailTarget.value?.id !== a.id) return
    basePrice.value = Number(pricing.base_price || 0)
    const row = items.value.find((item) => item.id === a.id)
    if (row) row.discount = Number(currentDetail.account.discount)
    detail.value = currentDetail
  } catch (e: any) {
    detailError.value = e?.message || '读取详情失败'
  } finally {
    detailLoading.value = false
  }
}

function closeDetail() {
  showDetail.value = false
  detailTarget.value = null
  detail.value = null
  detailError.value = ''
}

function search() {
  page.value = 1
  load()
}

/* ══ 新增 ══ */
function openCreate() {
  const lowest = [...tiers.value].sort((a, b) => Number(b.discount) - Number(a.discount))[0]
  createForm.value = {
    username: '',
    password: randomPwd(),
    tierLevel: lowest?.level ?? 0,
  }
  created.value = null
  createPasswordVisible.value = false
  ddMode.value = ''
  showCreate.value = true
}

/** 选中的档位 */
const selectedTier = computed(() =>
  tiers.value.find((t) => t.level === createForm.value.tierLevel) || null
)
const createUnitPrice = computed(() => basePrice.value * Number(selectedTier.value?.discount ?? 1))
const createDayPrice = computed(() => createUnitPrice.value * 24)
const createMonthPrice = computed(() => createUnitPrice.value * 24 * 30)

async function doCreate() {
  if (submitting.value) return
  if (!/^[a-zA-Z0-9_]{6,32}$/.test(createForm.value.username.trim())) {
    alertDialog('账号需为 6–32 位字母、数字或下划线')
    return
  }
  if (createForm.value.password.length < 6) { alertDialog('密码至少 6 位'); return }

  const username = createForm.value.username.trim()
  const password = createForm.value.password
  const weak = validateAdminPassword(password, username)
  if (weak) { alertDialog('初始密码：' + weak); return }
  const discount = Number(selectedTier.value?.discount ?? 1)
  const estimatedUnitPrice = createUnitPrice.value
  submitting.value = true
  try {
    const r = await adminApi.post<any>('/agents', {
      username,
      password,
      discount,
    })
    created.value = { id: r.id, username, password, discount, unit_price: estimatedUnitPrice }
    await load()
  } catch (e: any) {
    alertDialog(e?.message || '创建失败')
  } finally {
    submitting.value = false
  }
}

/* ══ 改折扣（按档位选）══ */
function openDiscount(a: AgentRow) {
  discountTarget.value = a
  discountValue.value = Number(a.discount)
  ddMode.value = ''
  showDiscount.value = true
}
async function doDiscount() {
  if (submitting.value || !discountTarget.value) return
  const d = Number(discountValue.value)
  if (!(d > 0 && d <= 1)) { alertDialog('折扣范围 0.01 ~ 1.00'); return }
  submitting.value = true
  try {
    await adminApi.post(`/agents/${discountTarget.value.id}/discount`, { discount: d })
    showDiscount.value = false
    await load(false)
  } catch (e: any) {
    alertDialog(e?.message || '修改失败')
  } finally {
    submitting.value = false
  }
}

/* ══ 调余额 ══ */
function openBalance(a: AgentRow) {
  balanceTarget.value = a
  balanceMode.value = 'delta'
  balanceAmount.value = ''
  balanceNote.value = ''
  showBalance.value = true
}
async function doBalance() {
  if (submitting.value || !balanceTarget.value) return
  const n = Number(balanceAmount.value)
  if (!Number.isFinite(n) || n === 0) { alertDialog('请输入非零金额'); return }
  if (!balanceNote.value.trim()) { alertDialog('请填写调整原因（会记入流水）'); return }
  submitting.value = true
  try {
    await adminApi.post(`/agents/${balanceTarget.value.id}/balance`, {
      mode: balanceMode.value,
      amount: n,
      note: balanceNote.value.trim(),
    })
    showBalance.value = false
    await load(false)
  } catch (e: any) {
    alertDialog(e?.message || '调整失败')
  } finally {
    submitting.value = false
  }
}

/* ══ 重置密码 ══ */
function openPwd(a: AgentRow) {
  pwdTarget.value = a
  pwdValue.value = randomPwd()
  showPwd.value = true
}
async function doPwd() {
  if (submitting.value || !pwdTarget.value) return
  if (pwdValue.value.length < 6) { alertDialog('密码至少 6 位'); return }
  const weak = validateAdminPassword(pwdValue.value, pwdTarget.value.username)
  if (weak) { alertDialog('新密码：' + weak); return }
  submitting.value = true
  try {
    await adminApi.post(`/agents/${pwdTarget.value.id}/reset-pwd`, { password: pwdValue.value })
    alertDialog(`已重置为：${pwdValue.value}`)
    showPwd.value = false
  } catch (e: any) {
    alertDialog(e?.message || '重置失败')
  } finally {
    submitting.value = false
  }
}

/* ══ 封禁 / 删除 ══ */
async function toggle(a: AgentRow) {
  const act = a.enabled === 1 ? '封禁' : '启用'
  if (!(await confirmDialog(`确定${act}「${a.username}」吗？`))) return
  try {
    await adminApi.post(`/agents/${a.id}/toggle`, { enabled: a.enabled === 1 ? 0 : 1 })
    await load(false)
  } catch (e: any) {
    alertDialog(e?.message || '操作失败')
  }
}
async function remove(a: AgentRow) {
  if (!(await confirmDialog(`确定删除代理「${a.username}」吗？\n该操作不可撤销。`))) return
  try {
    await adminApi.post(`/agents/${a.id}/delete`)
    await load()
  } catch (e: any) {
    alertDialog(e?.message || '删除失败')
  }
}

/* ══ 工具 ══ */
function randomPwd() {
  const c = 'ABCDEFGHJKMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789'
  let s = ''
  for (let i = 0; i < 10; i++) s += c[Math.floor(Math.random() * c.length)]
  return s
}
function money(n?: number) {
  return n === undefined || n === null ? '—' : '¥' + Number(n).toFixed(2)
}
function price(n?: number) {
  return n === undefined || n === null ? '—' : '¥' + Number(n).toFixed(4)
}
function discountText(d?: number) {
  return d === undefined || d === null ? '—' : (Number(d) * 10).toFixed(1) + ' 折'
}
function dt(s?: string) {
  return s ? s.replace('T', ' ').slice(5, 16) : '—'
}
function fullTime(s?: string) {
  return s ? s.replace('T', ' ').slice(0, 19) : '—'
}
function bizLabel(type?: string) {
  const labels: Record<string, string> = {
    recharge: '充值入账',
    generate: '制卡扣款',
    refund: '作废退回',
    resume: '恢复卡密',
    subagent_transfer_in: '上级划拨',
    subagent_transfer_out: '划拨下级',
    subagent_share: '下级分润',
    adjust: '人工调账',
  }
  return labels[type || ''] || type || '—'
}
function operatorLabel(value?: string) {
  if (!value) return '—'
  if (value.startsWith('agent:')) return value.slice(6) || '代理'
  if (value === 'admin') return '平台管理员'
  if (value === 'system') return '系统'
  return value
}
function signedMoney(value?: number) {
  const n = Number(value) || 0
  return `${n >= 0 ? '+' : '-'}${money(Math.abs(n))}`
}

function onKeydown(e: KeyboardEvent) {
  if (e.key !== 'Escape') return
  if (ddMode.value) { ddMode.value = ''; return }
  if (showDetail.value) { closeDetail(); return }
  if (showPwd.value) { showPwd.value = false; return }
  if (showBalance.value) { showBalance.value = false; return }
  if (showDiscount.value) { showDiscount.value = false; return }
  if (showCreate.value) { showCreate.value = false }
}

onMounted(async () => {
  await loadMeta()
  await load()
  document.addEventListener('keydown', onKeydown)
  document.addEventListener('mousedown', onDocPointerDown)
  window.addEventListener('resize', onWindowChange)
  window.addEventListener('scroll', onWindowChange, true)
})
onBeforeUnmount(() => {
  document.removeEventListener('keydown', onKeydown)
  document.removeEventListener('mousedown', onDocPointerDown)
  window.removeEventListener('resize', onWindowChange)
  window.removeEventListener('scroll', onWindowChange, true)
})
</script>

<template>
  <div class="admin-page agent-page ax-page">
    <!-- 页头 -->
    <header class="ax-hero a-rise">
      <div class="ax-hero-main">
        <div class="hero-copy">
          <div class="hero-eyebrow"><span class="hero-pulse"></span> SUPER ADMIN · AGENT NETWORK</div>
          <h1 class="a-title">代理列表</h1>
          <p class="hero-sub">管理总代理账号、等级折扣、余额与权限；所有总代理直接归属超级管理员。</p>
          <div class="ax-hero-meta">
            <span class="ax-chip"><i class="is-green"></i>共 {{ total }} 个总代理</span>
            <span class="ax-chip"><i></i>基准单价 {{ price(basePrice) }}/小时</span>
            <span class="ax-chip"><i class="is-amber"></i>本页余额 {{ money(pageBalance) }}</span>
          </div>
        </div>
      </div>
      <div class="ax-hero-actions">
        <button class="a-btn is-ghost" :disabled="loading" @click="load()">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 12a9 9 0 1 1-3-6.7M21 3v6h-6" />
          </svg>
          刷新
        </button>
        <button class="a-btn is-primary" @click="openCreate">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round">
            <path d="M12 5v14M5 12h14" />
          </svg>
          新增总代理
        </button>
      </div>
    </header>

    <div v-if="error" class="ax-error a-rise">{{ error }}</div>

    <div class="ax-stats a-rise">
      <div class="ax-stat">
        <div class="ax-stat-label"><span class="ax-stat-dot is-blue"></span>总代理数</div>
        <div class="ax-stat-value">{{ total }}<small>个</small></div>
        <div class="ax-stat-foot">当前筛选条件下的账号总数</div>
      </div>
      <div class="ax-stat">
        <div class="ax-stat-label"><span class="ax-stat-dot is-green"></span>当前页启用</div>
        <div class="ax-stat-value">{{ enabledOnPage }}<small>个</small></div>
        <div class="ax-stat-foot">本页 {{ items.length }} 条中的启用账号</div>
      </div>
      <div class="ax-stat">
        <div class="ax-stat-label"><span class="ax-stat-dot is-red"></span>当前页封禁</div>
        <div class="ax-stat-value">{{ disabledOnPage }}<small>个</small></div>
        <div class="ax-stat-foot">本页 {{ items.length }} 条中的停用账号</div>
      </div>
      <div class="ax-stat">
        <div class="ax-stat-label"><span class="ax-stat-dot is-amber"></span>本页余额</div>
        <div class="ax-stat-value">{{ money(pageBalance) }}</div>
        <div class="ax-stat-foot">仅统计当前页代理余额</div>
      </div>
    </div>

    <!-- 工具栏 -->
    <div class="ax-toolbar a-rise">
      <div class="ax-search">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none"
             stroke="currentColor" stroke-width="2" stroke-linecap="round">
          <circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5" />
        </svg>
        <input v-model="keyword" placeholder="搜索总代理账号…" @keyup.enter="search" />
        <button v-if="keyword" class="tb-clear" title="清空" @click="keyword = ''; search()">
          <svg width="10" height="10" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="2.4" stroke-linecap="round"><path d="M18 6L6 18M6 6l12 12" /></svg>
        </button>
      </div>

      <div class="ax-seg">
        <button
          v-for="f in [
            { k: 'all', label: '全部' },
            { k: 'enabled', label: '启用中' },
            { k: 'disabled', label: '已封禁' },
          ]"
          :key="f.k"
          :class="{ 'is-active': statusFilter === f.k }"
          @click="statusFilter = f.k as any"
        >
          {{ f.label }}
        </button>
      </div>

      <button class="a-btn is-primary is-sm" @click="search">
        <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
          <circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5" />
        </svg>
        查询
      </button>
      <span class="ax-toolbar-note">当前页 {{ items.length }} / {{ total }}</span>
    </div>

    <!-- 表格 -->
    <section class="ax-table-card a-rise">
      <header class="ax-table-head">
        <div>
          <h2 class="ax-panel-title">总代理账号</h2>
          <p class="ax-panel-sub">按账号、等级、折扣与资金状态快速定位</p>
        </div>
        <div class="ax-panel-tools">
          <span class="ax-pill"><i class="ax-stat-dot is-blue"></i>共 {{ total }} 条</span>
        </div>
      </header>
      <div class="a-table-wrap">
        <table class="a-table agent-table">
          <thead>
            <tr>
              <th style="width:270px">总代理账号</th>
              <th style="width:150px">等级</th>
              <th style="width:150px">折扣 / 到手价</th>
              <th style="width:190px">累计充值</th>
              <th style="width:120px">余额</th>
              <th style="width:80px">制卡</th>
              <th style="width:170px">状态 / 最近登录</th>
              <th style="width:170px" class="th-op">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading"><td colspan="8" class="td-center">加载中…</td></tr>
            <tr v-else-if="!filtered.length"><td colspan="8" class="td-center">暂无总代理</td></tr>

            <tr v-for="a in filtered" v-else :key="a.id">
              <!-- 账号 -->
              <td>
                <div class="agent-cell">
                  <span class="ax-avatar" :class="a.enabled === 1 ? 'is-green' : 'is-amber'">
                    {{ (a.username || '?').slice(0, 1).toUpperCase() }}
                  </span>
                  <div class="agent-cell-main">
                    <div class="cell-acc">
                      <span class="acc-name">{{ a.username }}</span>
                      <span v-if="a.must_change_pwd" class="tag is-warn">待改密</span>
                      <span v-if="a.manual_tier" class="tag is-info">手动档位</span>
                    </div>
                    <div class="acc-sub">
                      上限 {{ a.max_batch ?? '—' }} · {{ a.can_create_type ? '可建类型' : '仅用已有' }}
                    </div>
                  </div>
                </div>
              </td>

              <!-- 等级 -->
              <td>
                <template v-if="tierOf(a)">
                  <span class="tier-badge">L{{ tierOf(a)!.level }}</span>
                  <span class="tier-name">{{ tierOf(a)!.name }}</span>
                </template>
                <span v-else class="muted">未匹配档位</span>
              </td>

              <!-- 折扣 / 到手价 -->
              <td>
                <div class="price-cell">
                  <span class="pill">{{ discountText(a.discount) }}</span>
                  <span class="price-main">{{ price(payPrice(a.discount)) }}<small>/小时</small></span>
                </div>
              </td>

              <!-- 累计充值 -->
              <td>
                <div class="num strong">{{ money(a.total_recharge) }}</div>
                <div class="recharge-hint">
                  <template v-if="nextTier(a)">
                    <template v-if="nextTier(a)!.need > 0">再充 {{ money(nextTier(a)!.need) }} 升 L{{ nextTier(a)!.level }}</template>
                    <template v-else>已满足 L{{ nextTier(a)!.level }} 门槛</template>
                  </template>
                  <template v-else>已达最高档</template>
                </div>
                <div class="ax-progress"><i :style="{ width: tierProgress(a) + '%' }"></i></div>
              </td>

              <!-- 余额 -->
              <td><span class="num strong">{{ money(a.balance) }}</span></td>

              <!-- 制卡 -->
              <td><span class="num muted">{{ a.cards_total ?? 0 }}</span></td>

              <!-- 状态 -->
              <td>
                <span class="badge" :class="a.enabled === 1 ? 'is-ok' : 'is-off'">
                  {{ a.enabled === 1 ? '启用中' : '已封禁' }}
                </span>
                <div class="acc-sub">{{ dt(a.last_login_time) }} · {{ a.last_login_ip || '—' }}</div>
              </td>

              <!-- 操作 -->
              <td class="td-op">
                <div class="op-group">
                  <button class="op-btn" title="详情" @click="openDetail(a)">
                    <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M2 12s3.5-6 10-6 10 6 10 6-3.5 6-10 6S2 12 2 12z" /><circle cx="12" cy="12" r="2.5" />
                    </svg>
                  </button>
                  <button class="op-btn" title="改折扣" @click="openDiscount(a)">
                    <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M19 5 5 19M6.5 9a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5zM17.5 20a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5z" />
                    </svg>
                  </button>
                  <button class="op-btn" title="调余额" @click="openBalance(a)">
                    <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                      <rect x="2" y="6" width="20" height="13" rx="2" /><path d="M2 10h20" />
                    </svg>
                  </button>
                  <button class="op-btn" title="重置密码" @click="openPwd(a)">
                    <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M3 12a9 9 0 1 0 3-6.7L3 8" /><path d="M3 3v5h5" />
                    </svg>
                  </button>
                  <button class="op-btn" :title="a.enabled === 1 ? '封禁' : '启用'" @click="toggle(a)">
                    <svg v-if="a.enabled === 1" width="13" height="13" viewBox="0 0 24 24" fill="none"
                         stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                      <circle cx="12" cy="12" r="9" /><path d="m5.6 5.6 12.8 12.8" />
                    </svg>
                    <svg v-else width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                      <circle cx="12" cy="12" r="9" /><path d="m8.5 12 2.5 2.5 4.5-4.5" />
                    </svg>
                  </button>
                  <button class="op-btn" title="修改权限" @click="openPerm(a)">
                    <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M12 2 4 6v6c0 5 3.5 8.5 8 10 4.5-1.5 8-5 8-10V6l-8-4z" />
                      <path d="m9 12 2 2 4-4" />
                    </svg>
                  </button>
                  <button class="op-btn is-danger" title="删除" @click="remove(a)">
                    <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M3 6h18M8 6V4h8v2M19 6l-1 14H6L5 6" />
                    </svg>
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <DataPagination
        :total="total"
        :page="page"
        :page-size="pageSize"
        @update:page="goPage"
        @update:page-size="setPageSize"
      />

    </section>

    <!-- ══ 新增总代理 ══ -->
    <Transition name="fade">
      <div v-if="showCreate" class="modal-mask create-agent-mask">
        <section class="modal create-agent-modal" role="dialog" aria-modal="true" aria-labelledby="create-agent-title">
          <header class="create-agent-head">
            <div class="create-agent-mark" aria-hidden="true">
              <svg width="21" height="21" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/><path d="M19 8v6M22 11h-6"/>
              </svg>
            </div>
            <div class="create-agent-heading">
              <span class="create-agent-eyebrow">SUPER ADMIN · AGENT NETWORK</span>
              <h3 id="create-agent-title">{{ created ? '总代理已创建' : '新增总代理' }}</h3>
              <p>{{ created ? '请安全交付初始凭证，并提醒代理首次登录修改密码' : '创建后总代理将直接归属超级管理员' }}</p>
            </div>
            <button class="create-agent-close" type="button" aria-label="关闭" @click="showCreate = false">×</button>
          </header>

          <div v-if="created" class="create-agent-success">
            <section class="create-success-credentials">
              <div class="section-heading"><span class="section-index">✓</span><div><h4>登录凭证</h4><p>初始密码仅在此处显示</p></div></div>
              <div class="success-credential-row"><span>总代理账号</span><strong class="mono">{{ created.username }}</strong></div>
              <div class="success-credential-row"><span>初始密码</span><strong class="mono">{{ created.password }}</strong></div>
              <div class="success-credential-row"><span>初始档位</span><strong>L{{ selectedTier?.level ?? '—' }} · {{ selectedTier?.name || '默认档位' }}</strong></div>
            </section>
            <section class="create-success-price">
              <span class="success-kicker">PRICE SUMMARY</span>
              <h4>总代理折后单价</h4>
              <div class="success-price-main">{{ price(created.unit_price) }}<small>/小时</small></div>
              <p>{{ discountText(created.discount) }} · {{ price(Number(created.unit_price) * 24) }}/天</p>
              <p>{{ price(Number(created.unit_price) * 720) }}/30 天</p>
            </section>
          </div>

          <div v-else class="create-agent-grid">
            <section class="create-agent-section">
              <div class="section-heading">
                <span class="section-index">01</span>
                <div><h4>账号信息</h4><p>新总代理首次登录后需要修改密码</p></div>
              </div>
              <label class="field create-agent-field">
                <span class="field-label">总代理账号 <i class="req">*</i></span>
                <input v-model="createForm.username" class="input create-agent-input" autocomplete="off" placeholder="6–32 位字母、数字或下划线" />
                <span class="field-hint" :class="{ 'create-hint-ok': createUsernameValid, 'create-hint-error': createForm.username && !createUsernameValid }">
                  {{ !createForm.username ? '账号全局唯一，创建后用于登录' : createUsernameValid ? '账号格式正确' : '账号需为 6–32 位字母、数字或下划线' }}
                </span>
              </label>
              <label class="field create-agent-field">
                <span class="field-label">初始密码 <i class="req">*</i></span>
                <div class="input-line create-password-line">
                  <input v-model="createForm.password" class="input" :type="createPasswordVisible ? 'text' : 'password'" autocomplete="new-password" />
                  <button type="button" class="create-utility-btn" @click="createPasswordVisible = !createPasswordVisible">{{ createPasswordVisible ? '隐藏' : '显示' }}</button>
                  <button type="button" class="create-utility-btn is-accent" @click="createForm.password = randomPwd()">重新生成</button>
                </div>
                <span class="field-hint">至少 6 位；创建成功后请把凭证交给总代理</span>
              </label>
              <div class="create-agent-facts">
                <div><span class="fact-symbol">¥</span><span><small>初始余额</small><strong>¥0.00</strong></span></div>
                <div><span class="fact-symbol">▦</span><span><small>单批上限</small><strong>500 张</strong></span></div>
                <div><span class="fact-symbol">↗</span><span><small>卡种管理</small><strong>开放</strong></span></div>
              </div>
            </section>

            <section class="create-agent-section create-tier-section">
              <div class="section-heading">
                <span class="section-index">02</span>
                <div><h4>初始档位与价格</h4><p>档位折扣会决定总代理的提卡单价</p></div>
              </div>
              <div class="field create-agent-field">
                <span class="field-label">选择初始档位</span>
                <button type="button" class="dd-trigger create-tier-trigger" :class="{ 'is-open': ddMode === 'create' }" @click="toggleDrop('create', $event)">
                  <span class="dd-badge">L{{ selectedTier?.level ?? '—' }}</span>
                  <span class="dd-name">{{ selectedTier?.name || '请选择档位' }}</span>
                  <span class="dd-disc">{{ discountText(selectedTier?.discount) }}</span>
                  <svg class="dd-chev" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m6 9 6 6 6-6"/></svg>
                </button>
                <span class="field-hint">累计充值满 {{ money(selectedTier?.threshold ?? 0) }} 可自动升档</span>
              </div>
              <div class="tier-price-card">
                <div class="tier-price-top"><span>平台基准价</span><strong>{{ price(basePrice) }}<small>/小时</small></strong></div>
                <div class="tier-price-formula"><span>{{ discountText(selectedTier?.discount) }}</span><span>×</span><span>基准价</span><span>=</span><strong>折后单价</strong></div>
              </div>
              <div class="create-price-estimates">
                <div><small>每小时</small><strong>{{ price(createUnitPrice) }}</strong></div>
                <div><small>每天 · 24 小时</small><strong>{{ price(createDayPrice) }}</strong></div>
                <div><small>每月 · 30 天</small><strong>{{ price(createMonthPrice) }}</strong></div>
              </div>
              <p class="create-price-note">月价按 30 天（720 小时）折算；升档后提卡价会随档位折扣更新。</p>
            </section>
          </div>

          <div class="create-agent-note">
            <span class="note-mark">i</span>
            <p>总代理创建后直接归属超级管理员，初始余额为 ¥0.00；后续可在代理列表调整余额、折扣与权限。</p>
          </div>
          <footer class="modal-foot create-agent-foot">
            <button v-if="created" class="btn-dark" type="button" @click="showCreate = false">完成</button>
            <template v-else>
              <button class="btn-ghost" type="button" @click="showCreate = false">取消</button>
              <button class="btn-dark create-agent-submit" type="button" :disabled="submitting || !createCanSubmit" @click="doCreate">
                <svg v-if="!submitting" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M12 5v14M5 12h14"/></svg>
                {{ submitting ? '创建中…' : '创建总代理' }}
              </button>
            </template>
          </footer>
        </section>
      </div>
    </Transition>

    <!-- ══ 改折扣 ══ -->
    <Transition name="fade">
      <div v-if="showDiscount" class="modal-mask operation-mask">
        <section class="modal operation-modal" role="dialog" aria-modal="true" aria-labelledby="discount-modal-title">
          <header class="create-agent-head operation-head">
            <div class="create-agent-heading">
              <span class="create-agent-eyebrow">SUPER ADMIN · PRICING CONTROL</span>
              <h3 id="discount-modal-title">修改折扣</h3>
              <p>调整 {{ discountTarget?.username }} 的代理等级与提卡价格</p>
            </div>
            <button class="create-agent-close" type="button" aria-label="关闭" @click="showDiscount = false">×</button>
          </header>
          <div class="modal-body operation-body">
            <section class="operation-section">
              <div class="section-heading"><span class="section-index">01</span><div><h4>选择等级</h4><p>选择预设档位，或在下方直接输入折扣</p></div></div>
              <button
                type="button"
                class="dd-trigger operation-tier-trigger"
                :class="{ 'is-open': ddMode === 'discount' }"
                @click="toggleDrop('discount', $event)"
              >
                <span class="dd-badge">{{ ddSelectedForDiscount ? 'L' + ddSelectedForDiscount.level : '—' }}</span>
                <span class="dd-name">{{ ddSelectedForDiscount?.name || '自定义折扣' }}</span>
                <span class="dd-disc">{{ discountText(discountValue) }}</span>
                <svg class="dd-chev" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m6 9 6 6 6-6" /></svg>
              </button>
            </section>
            <section class="operation-section">
              <div class="section-heading"><span class="section-index">02</span><div><h4>折扣参数</h4><p>取值范围 0.01–1.00，数值越低优惠越大</p></div></div>
              <label class="field">
                <span class="field-label">自定义折扣</span>
                <div class="input-line operation-input-line">
                  <input v-model.number="discountValue" class="input" type="number" step="0.01" min="0.01" max="1" />
                  <span class="input-suffix">{{ discountText(discountValue) }}</span>
                </div>
                <span class="field-hint">按平台基准价折算：{{ price(basePrice) }} × {{ Number(discountValue || 0).toFixed(2) }} = {{ price(basePrice * discountValue) }}/小时</span>
              </label>
            </section>
          </div>
          <footer class="modal-foot create-agent-foot operation-foot">
            <button class="btn-ghost" type="button" @click="showDiscount = false">取消</button>
            <button class="btn-dark create-agent-submit" :disabled="submitting" @click="doDiscount">{{ submitting ? '保存中…' : '保存折扣' }}</button>
          </footer>
        </section>
      </div>
    </Transition>

    <!-- ══ 调余额 ══ -->
    <Transition name="fade">
      <div v-if="showBalance" class="modal-mask operation-mask">
        <section class="modal operation-modal" role="dialog" aria-modal="true" aria-labelledby="balance-modal-title">
          <header class="create-agent-head operation-head">
            <div class="create-agent-heading">
              <span class="create-agent-eyebrow">SUPER ADMIN · BALANCE LEDGER</span>
              <h3 id="balance-modal-title">调整余额</h3>
              <p>{{ balanceTarget?.username }} · 资金变更将记录到代理流水</p>
            </div>
            <button class="create-agent-close" type="button" aria-label="关闭" @click="showBalance = false">×</button>
          </header>
          <div class="modal-body operation-body">
            <section class="balance-current-card">
              <div><span>当前可用余额</span><strong>{{ money(balanceTarget?.balance) }}</strong></div>
              <span class="balance-account">{{ balanceTarget?.username }}</span>
            </section>
            <section class="operation-section">
              <div class="section-heading"><span class="section-index">01</span><div><h4>变更方式</h4><p>选择增减金额或直接设定余额</p></div></div>
              <div class="seg operation-seg">
                <button class="seg-btn" :class="{ 'is-active': balanceMode === 'delta' }" @click="balanceMode = 'delta'">增减余额</button>
                <button class="seg-btn" :class="{ 'is-active': balanceMode === 'set' }" @click="balanceMode = 'set'">设定余额</button>
              </div>
            </section>
            <section class="operation-section">
              <div class="section-heading"><span class="section-index">02</span><div><h4>变更明细</h4><p>填写变动金额与可追溯的原因</p></div></div>
              <label class="field">
                <span class="field-label">{{ balanceMode === 'delta' ? '增减金额（负数为扣减）' : '目标余额' }}</span>
                <div class="input-line operation-input-line">
                  <span class="input-prefix">¥</span>
                  <input v-model="balanceAmount" class="input" type="number" step="0.01" placeholder="0.00" />
                </div>
                <span v-if="balanceMode === 'delta'" class="field-hint">正数会计入累计充值，达到门槛时可能自动升档</span>
              </label>
              <label class="field">
                <span class="field-label">调整原因 <i class="req">*</i></span>
                <input v-model="balanceNote" class="input operation-input" placeholder="例如：线下充值 / 补偿 / 账务更正" />
              </label>
            </section>
          </div>
          <footer class="modal-foot create-agent-foot operation-foot">
            <button class="btn-ghost" type="button" @click="showBalance = false">取消</button>
            <button class="btn-dark create-agent-submit" :disabled="submitting" @click="doBalance">{{ submitting ? '处理中…' : '确认调整' }}</button>
          </footer>
        </section>
      </div>
    </Transition>

    <!-- ══ 重置密码 ══ -->
    <Transition name="fade">
      <div v-if="showPwd" class="modal-mask operation-mask">
        <section class="modal operation-modal" role="dialog" aria-modal="true" aria-labelledby="password-modal-title">
          <header class="create-agent-head operation-head">
            <div class="create-agent-heading">
              <span class="create-agent-eyebrow">SUPER ADMIN · CREDENTIAL CONTROL</span>
              <h3 id="password-modal-title">重置密码</h3>
              <p>为 {{ pwdTarget?.username }} 设置新的登录凭证</p>
            </div>
            <button class="create-agent-close" type="button" aria-label="关闭" @click="showPwd = false">×</button>
          </header>
          <div class="modal-body operation-body">
            <section class="operation-section">
              <div class="section-heading"><span class="section-index">01</span><div><h4>新登录密码</h4><p>设置后立即生效，请通过安全渠道告知代理</p></div></div>
              <label class="field">
                <span class="field-label">密码内容</span>
                <div class="input-line operation-input-line">
                  <input v-model="pwdValue" class="input" type="text" autocomplete="new-password" />
                  <button class="create-utility-btn is-accent" type="button" @click="pwdValue = randomPwd()">重新生成</button>
                </div>
                <span class="field-hint">至少 6 位</span>
              </label>
            </section>
            <div class="operation-note"><span class="note-mark">i</span><p>重置完成后，代理需使用新密码登录。当前密码不会再次展示。</p></div>
          </div>
          <footer class="modal-foot create-agent-foot operation-foot">
            <button class="btn-ghost" type="button" @click="showPwd = false">取消</button>
            <button class="btn-dark create-agent-submit" :disabled="submitting" @click="doPwd">{{ submitting ? '处理中…' : '确认重置密码' }}</button>
          </footer>
        </section>
      </div>
    </Transition>

    <!-- ══ 代理详情 ══ -->
    <Transition name="fade">
      <div v-if="showDetail" class="modal-mask create-agent-mask detail-mask">
        <section class="modal detail-modal" role="dialog" aria-modal="true" aria-labelledby="detail-modal-title">
          <header class="create-agent-head operation-head">
            <div class="create-agent-heading">
              <span class="create-agent-eyebrow">SUPER ADMIN · AGENT DETAIL</span>
              <h3 id="detail-modal-title">代理详情</h3>
              <p>账号：{{ detailTarget?.username }} #{{ detailTarget?.id }}</p>
            </div>
            <button class="create-agent-close" type="button" aria-label="关闭" @click="closeDetail">×</button>
          </header>
          <div class="detail-body">
            <div v-if="detailLoading" class="detail-state">正在加载代理详情…</div>
            <div v-else-if="detailError" class="detail-state is-error">{{ detailError }}</div>
            <template v-else-if="detail">
              <section class="detail-summary">
                <div><span>提卡价</span><strong>{{ price(payPrice(detail.account.discount)) }}<small>/小时</small></strong></div>
                <div><span>日卡（24 小时）</span><strong>{{ price(payPrice(detail.account.discount) * 24) }}</strong></div>
                <div><span>月卡（30 天）</span><strong>{{ money(payPrice(detail.account.discount) * 720) }}</strong></div>
                <div><span>账户余额</span><strong>{{ money(detail.account.balance) }}</strong></div>
                <div><span>单批上限</span><strong>{{ detail.account.max_batch || 500 }}<small>张</small></strong></div>
                <div><span>直接下级</span><strong>{{ detail.account.direct_children }}<small>位</small></strong></div>
                <div><span>制卡总数</span><strong>{{ detail.cards.total }}<small>张</small></strong></div>
                <div><span>可退金额</span><strong>{{ money(detail.cards.refundable_value) }}</strong></div>
              </section>

              <div class="detail-chips">
                <span class="chip chip-neutral">{{ discountText(detail.account.discount) }}</span>
                <span v-if="detail.account.enabled === 1" class="chip chip-success">启用中</span>
                <span v-else class="chip chip-neutral">已停用</span>
                <span v-if="detail.account.login_frozen" class="chip chip-danger">登录冻结</span>
                <span v-if="detail.account.must_change_pwd" class="chip chip-warning">需改密</span>
                <span v-if="detail.account.min_child_price != null" class="detail-chip-note">下级最低价 {{ money(detail.account.min_child_price) }}/小时</span>
              </div>

              <section class="detail-grid">
                <div class="detail-panel">
                  <div class="detail-panel-head"><h3>卡密状态</h3><span>{{ detail.cards.total }} 张</span></div>
                  <div class="card-stats">
                    <div><small>未使用</small><strong>{{ detail.cards.unused }}</strong></div>
                    <div><small>使用中</small><strong>{{ detail.cards.active }}</strong></div>
                    <div><small>即将到期</small><strong>{{ detail.cards.expiring }}</strong></div>
                    <div><small>已作废</small><strong>{{ detail.cards.disabled }}</strong></div>
                  </div>
                </div>
                <div class="detail-panel">
                  <div class="detail-panel-head"><h3>账号信息</h3></div>
                  <dl class="detail-facts">
                    <div><dt>创建时间</dt><dd>{{ fullTime(detail.account.create_time) }}</dd></div>
                    <div><dt>最近登录</dt><dd>{{ fullTime(detail.account.last_login_time) }}</dd></div>
                    <div><dt>最近更新人</dt><dd>{{ operatorLabel(detail.account.update_by) }}</dd></div>
                    <div><dt>最近更新</dt><dd>{{ fullTime(detail.account.update_time) }}</dd></div>
                  </dl>
                </div>
              </section>

              <section class="detail-panel">
                <div class="detail-panel-head"><h3>最近生成批次</h3><span>共 {{ detail.batch_count }} 批</span></div>
                <div class="detail-table-wrap">
                  <table class="detail-table">
                    <thead><tr><th>批次号</th><th>类型</th><th>张数</th><th>金额</th><th>时间</th></tr></thead>
                    <tbody>
                      <tr v-if="!detail.recent_batches.length"><td colspan="5" class="detail-empty">暂无生成批次</td></tr>
                      <tr v-for="b in detail.recent_batches" :key="b.batch_id">
                        <td class="detail-code">{{ b.batch_id }}</td>
                        <td>{{ b.card_type_name || '—' }}</td>
                        <td>{{ b.cards ?? 0 }} 张</td>
                        <td>{{ money(b.amount ?? 0) }}</td>
                        <td>{{ fullTime(b.created_at) }}</td>
                      </tr>
                    </tbody>
                  </table>
                </div>
              </section>

              <section class="detail-panel">
                <div class="detail-panel-head"><h3>最近余额流水</h3><span>共 {{ detail.ledger_count }} 笔</span></div>
                <div class="detail-table-wrap">
                  <table class="detail-table">
                    <thead><tr><th>时间</th><th>业务类型</th><th>变动金额</th><th>变动后余额</th><th>操作人</th><th>备注</th></tr></thead>
                    <tbody>
                      <tr v-if="!detail.recent_ledgers.length"><td colspan="6" class="detail-empty">暂无余额流水</td></tr>
                      <tr v-for="(l, idx) in detail.recent_ledgers" :key="idx">
                        <td>{{ fullTime(l.created_at) }}</td>
                        <td>{{ bizLabel(l.biz_type) }}</td>
                        <td :class="Number(l.amount) >= 0 ? 'detail-up' : 'detail-down'">{{ signedMoney(l.amount) }}</td>
                        <td>{{ money(l.balance_after ?? 0) }}</td>
                        <td>{{ operatorLabel(l.operator) }}</td>
                        <td class="detail-remark">{{ l.remark || '—' }}</td>
                      </tr>
                    </tbody>
                  </table>
                </div>
              </section>
            </template>
          </div>
          <footer class="modal-foot create-agent-foot operation-foot">
            <button class="btn-ghost" type="button" @click="closeDetail">关闭</button>
          </footer>
        </section>
      </div>
    </Transition>
  </div>

  <!-- 档位下拉面板（渲染到 body，不受弹窗 overflow 裁剪） -->
  <Teleport to="body">
    <Transition name="dd">
      <div
        v-if="ddMode"
        class="agent-tier-panel"
        :class="{ 'is-up': panelPos.up }"
        :style="{
          top: panelPos.top + 'px',
          left: panelPos.left + 'px',
          width: panelPos.width + 'px',
          maxHeight: PANEL_MAX_H + 'px',
        }"
      >
        <button
          v-for="t in sortedTiersAdvanced"
          :key="t.id"
          type="button"
          class="agent-tier-item"
          :class="{ 'is-active': isTierSelected(t) }"
          @click="pickTierFor(ddMode, t)"
        >
          <span class="dd-badge">{{ 'L' + t.level }}</span>
          <span class="dd-name">{{ t.name }}</span>
          <span class="dd-disc">{{ discountText(t.discount) }}</span>
          <svg v-if="isTierSelected(t)" class="dd-check" width="12" height="12"
               viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4"
               stroke-linecap="round" stroke-linejoin="round">
            <path d="m5 12 5 5L20 7" />
          </svg>
        </button>
      </div>
    </Transition>
  </Teleport>

    <!-- ══ 权限抽屉 ══ -->
    <AgentPermDrawer :open="showPerm" :agent="permAgent" @close="showPerm = false" @saved="load(false)" />
</template>

<style scoped>
.agent-page { max-width: 1500px; margin: 0 auto; }

/* ── 页头 ── */
.page-bar {
  display: flex; align-items: flex-start; justify-content: space-between;
  gap: 16px; margin-bottom: 14px;
}
.page-title {
  margin: 0; font-size: var(--fs-title); font-weight: 600;
  letter-spacing: -0.2px; color: var(--text-primary);
}
.page-desc { margin: 4px 0 0; font-size: var(--fs-caption); color: var(--text-tertiary); }

.btn-dark:hover:not(:disabled) { background: var(--primary-hover); }
.btn-dark:disabled { opacity: 0.4; cursor: not-allowed; }

.btn-ghost {
  height: 32px; padding: 0 12px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border);
  background: var(--bg-container); color: var(--text-secondary);
  font-size: var(--fs-sm); cursor: pointer;
}
.btn-ghost:hover { background: var(--bg-muted); color: var(--text-primary); }

.err-note {
  padding: 10px 14px; margin-bottom: 14px;
  border-radius: var(--radius-control);
  background: var(--surface-tint-danger);
  box-shadow: inset 0 0 0 1px var(--border-danger);
  font-size: var(--fs-sm); color: var(--danger-text);
}

/* ── 工具栏 ── */
.toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
  flex-wrap: wrap;
}
.tb-search {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 34px;
  padding: 0 10px;
  width: 280px;
  max-width: 100%;
  background: var(--bg-container);
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  transition: border-color var(--dur) var(--ease-standard);
}
.tb-search:focus-within { border-color: var(--text-tertiary); }
.tb-icon { flex: none; color: var(--text-tertiary); }
.tb-input {
  flex: 1; min-width: 0;
  border: none; outline: none; background: transparent;
  font-size: var(--fs-sm); color: var(--text-primary);
}
.tb-input::placeholder { color: var(--text-tertiary); }
.tb-clear {
  flex: none; width: 16px; height: 16px;
  display: grid; place-items: center;
  border-radius: var(--radius-pill);
  color: var(--text-tertiary); background: var(--bg-muted); cursor: pointer;
}
.tb-clear:hover { color: var(--text-primary); }

.tb-filter { display: flex; gap: 2px; }
.tb-chip {
  height: 28px; padding: 0 10px;
  border-radius: var(--radius-small);
  font-size: var(--fs-sm); color: var(--text-tertiary);
  cursor: pointer;
  transition: background var(--dur) var(--ease-standard), color var(--dur) var(--ease-standard);
}
.tb-chip:hover { background: var(--bg-muted); color: var(--text-secondary); }
.tb-chip.is-active { background: var(--bg-muted); color: var(--text-primary); font-weight: 500; }

/* ── 表格 ── */
.panel {
  background: var(--bg-container);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  overflow: hidden;
}
.table-wrap { overflow-x: auto; }
.table { width: 100%; border-collapse: separate; border-spacing: 0; font-size: var(--fs-body); }
.table thead th {
  height: 36px; padding: 0 14px;
  text-align: left;
  font-size: var(--fs-sm); font-weight: 500;
  color: var(--text-secondary);
  background: var(--bg-layout);
  border-bottom: 1px solid var(--border);
  white-space: nowrap;
}
.table thead th.th-op { text-align: right; }
.table tbody td {
  height: 52px; padding: 0 14px;
  border-bottom: 1px solid var(--border-subtle);
  white-space: nowrap;
  vertical-align: middle;
}
.table tbody tr:last-child td { border-bottom: none; }
.table tbody tr:hover { background: var(--bg-layout); }

.td-center { text-align: center; color: var(--text-tertiary); font-size: var(--fs-sm); }
.td-op { text-align: right; }

/* 账号单元格 */
.cell-acc { display: flex; align-items: center; gap: 6px; }
.acc-name { font-weight: 500; color: var(--text-primary); }
.parent-pill {
  display: inline-block;
  max-width: 118px;
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  background: var(--surface-tint-info);
  color: var(--info-text);
  font-size: var(--fs-small);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.acc-sub {
  margin-top: 2px;
  font-size: var(--fs-2xs, 10px);
  color: var(--text-tertiary);
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
}

.tag {
  padding: 1px 6px;
  border-radius: var(--radius-small);
  font-size: var(--fs-2xs, 10px);
  font-weight: 500;
  white-space: nowrap;
}
.tag.is-warn {
  background: var(--surface-tint-warning);
  box-shadow: inset 0 0 0 1px var(--border-warning);
  color: var(--warning-text);
}
.tag.is-info {
  background: var(--surface-tint-info);
  box-shadow: inset 0 0 0 1px var(--border-info);
  color: var(--info-text);
}

/* 等级 */
.tier-badge {
  display: inline-block;
  min-width: 24px;
  padding: 1px 5px;
  border-radius: var(--radius-small);
  background: var(--bg-muted);
  font-family: var(--font-mono);
  font-size: var(--fs-2xs, 10px);
  font-weight: 600;
  color: var(--text-secondary);
  text-align: center;
  vertical-align: middle;
}
.tier-name {
  margin-left: 5px;
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  vertical-align: middle;
}

.pill {
  display: inline-block;
  padding: 2px 7px;
  border-radius: var(--radius-small);
  background: var(--bg-muted);
  font-family: var(--font-mono);
  font-size: var(--fs-sm);
  font-weight: 500;
  color: var(--text-primary);
  font-variant-numeric: tabular-nums;
}

.num { font-family: var(--font-mono); font-variant-numeric: tabular-nums; }
.strong { font-weight: 500; color: var(--text-primary); }
.muted { color: var(--text-tertiary); }

.badge {
  display: inline-flex; align-items: center; gap: 4px;
  height: 20px; padding: 0 7px;
  border-radius: var(--radius-small);
  font-size: var(--fs-caption);
  font-weight: 500;
}
.badge::before {
  content: ''; width: 5px; height: 5px;
  border-radius: var(--radius-pill); background: currentColor;
}
.badge.is-ok {
  background: var(--surface-tint-success);
  box-shadow: inset 0 0 0 1px var(--border-success);
  color: var(--success-text);
}
.badge.is-off {
  background: var(--bg-muted);
  box-shadow: inset 0 0 0 1px var(--border);
  color: var(--text-tertiary);
}

/* 操作按钮 */
.op-btn {
  width: 26px; height: 26px;
  display: inline-grid; place-items: center;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
  cursor: pointer;
  transition: background var(--dur) var(--ease-standard), color var(--dur) var(--ease-standard);
}
.op-btn + .op-btn { margin-left: 1px; }
.op-btn:hover { background: var(--bg-muted); color: var(--text-primary); }
.op-btn.is-danger:hover { background: var(--surface-tint-danger); color: var(--danger-text); }

/* 分页 */
.pager {
  display: flex; align-items: center; justify-content: space-between;
  gap: 12px; padding: 10px 16px;
  border-top: 1px solid var(--border-subtle);
}
.pager-info { font-size: var(--fs-caption); color: var(--text-tertiary); }
.pager-btns { display: flex; align-items: center; gap: 4px; }
.pager-btn {
  width: 30px; height: 30px;
  display: grid; place-items: center;
  border-radius: var(--radius-control);
  border: none;
  background: transparent;
  color: var(--text-tertiary);
  cursor: pointer;
  transition: background 0.12s ease, color 0.12s ease;
}
.pager-btn:hover:not(:disabled) { background: var(--surface-subtle); color: var(--text-primary); }
.pager-btn:disabled { opacity: 0.35; cursor: not-allowed; }
.pager-current {
  min-width: 30px; height: 30px;
  display: grid; place-items: center;
  border-radius: var(--radius-control);
  background: var(--surface-sunken);
  color: var(--text-primary);
  font-size: var(--fs-caption); font-weight: 500;
}

/* ══ 弹窗 ══ */
.modal-mask {
  position: fixed; inset: 0; z-index: 60;
  display: grid; place-items: center; padding: 20px;
  background: var(--overlay);
}
.modal {
  width: min(460px, 100%);
  max-height: 88vh; overflow-y: auto;
  border-radius: var(--radius-card);
  background: var(--bg-container);
  border: 1px solid var(--border);
  box-shadow: var(--shadow-dialog);
}
.modal.is-sm { width: min(380px, 100%); }

.modal-head {
  display: flex; align-items: flex-start; justify-content: space-between;
  gap: 12px; padding: 16px 20px;
  border-bottom: 1px solid var(--border-subtle);
}
.modal-title { margin: 0; font-size: var(--fs-md); font-weight: 600; color: var(--text-primary); }
.modal-sub { margin: 3px 0 0; font-size: var(--fs-caption); color: var(--text-tertiary); }
.modal-body { padding: 20px; display: flex; flex-direction: column; gap: 16px; }
.modal-foot {
  display: flex; justify-content: flex-end; gap: 8px;
  padding: 14px 20px; border-top: 1px solid var(--border-subtle);
}
.modal-note {
  margin: 0; font-size: var(--fs-caption); color: var(--text-tertiary); line-height: 1.6;
}

.field { display: flex; flex-direction: column; gap: 8px; }
.field-label { font-size: var(--fs-sm); font-weight: 500; color: var(--text-secondary); }
.field-hint { font-size: var(--fs-caption); color: var(--text-tertiary); line-height: 1.6; }
.req { color: var(--danger-text); font-style: normal; }

.input {
  width: 100%; height: 38px; padding: 0 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: var(--fs-body); color: var(--text-primary);
  outline: none;
  transition: border-color var(--dur) var(--ease-standard);
}
.input:focus { border-color: var(--text-tertiary); }
select.input { cursor: pointer; }

.input-line {
  display: flex; align-items: center; height: 38px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  transition: border-color var(--dur) var(--ease-standard);
}
.input-line:focus-within { border-color: var(--text-tertiary); }
.input-prefix {
  flex: none; padding: 0 0 0 11px;
  font-size: var(--fs-sm); color: var(--text-tertiary);
}
.input-suffix {
  flex: none; padding: 0 11px 0 0;
  font-size: var(--fs-sm); color: var(--text-tertiary);
  white-space: nowrap;
}
.input-line .input {
  border: none; height: 100%; padding: 0 10px;
  flex: 1; background: transparent;
}
.inline-btn {
  flex: none;
  height: 26px; margin-right: 6px; padding: 0 9px;
  border-radius: var(--radius-small);
  border: 1px solid var(--border);
  background: var(--bg-container);
  font-size: var(--fs-caption);
  color: var(--text-secondary);
  cursor: pointer;
}
.inline-btn:hover { background: var(--bg-muted); color: var(--text-primary); }

/* ── 档位下拉触发器 ── */
.dd-trigger {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 38px;
  padding: 0 11px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  text-align: left;
  cursor: pointer;
  transition: border-color var(--dur) var(--ease-standard), background var(--dur) var(--ease-standard);
}
.dd-trigger:hover { background: var(--bg-layout); }
.dd-trigger.is-open {
  border-color: var(--text-tertiary);
  background: var(--bg-container);
}

.dd-badge {
  flex: none;
  min-width: 26px;
  padding: 1px 5px;
  border-radius: var(--radius-small);
  background: var(--bg-muted);
  font-family: var(--font-mono);
  font-size: var(--fs-2xs, 10px);
  font-weight: 600;
  color: var(--text-secondary);
  text-align: center;
  line-height: 1.5;
}

.dd-name {
  flex: 1;
  min-width: 0;
  font-size: var(--fs-body);
  color: var(--text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.dd-disc {
  flex: none;
  font-family: var(--font-mono);
  font-size: var(--fs-sm);
  color: var(--text-tertiary);
  font-variant-numeric: tabular-nums;
}

.dd-chev {
  flex: none;
  color: var(--text-tertiary);
  transition: transform var(--dur) var(--ease-standard);
}
.dd-trigger.is-open .dd-chev { transform: rotate(180deg); }

/* 凭证 */
.cred-box {
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  overflow: hidden;
}
.cred-row {
  display: flex; align-items: center; justify-content: space-between;
  gap: 12px; padding: 10px 12px;
  border-bottom: 1px solid var(--border-subtle);
}
.cred-row:last-child { border-bottom: none; }
.cred-label { font-size: var(--fs-sm); color: var(--text-tertiary); }
.cred-value { font-size: var(--fs-body); font-weight: 500; color: var(--text-primary); }
.mono { font-family: var(--font-mono); }

/* 分段 */
.seg {
  display: inline-flex; gap: 2px; padding: 2px;
  border-radius: var(--radius-control);
  background: var(--bg-muted);
  align-self: flex-start;
}
.seg-btn {
  height: 26px; padding: 0 12px;
  border-radius: var(--radius-small);
  font-size: var(--fs-sm); color: var(--text-secondary);
  cursor: pointer;
  transition: background var(--dur) var(--ease-standard), color var(--dur) var(--ease-standard);
}
.seg-btn.is-active {
  background: var(--bg-container);
  color: var(--text-primary);
  font-weight: 500;
}

.fade-enter-active, .fade-leave-active { transition: opacity var(--dur) var(--ease-standard); }
.fade-enter-from, .fade-leave-to { opacity: 0; }

@media (max-width: 1080px) {
  .table { min-width: 1020px; }
}
@media (max-width: 720px) {
  .page-bar { flex-wrap: wrap; }
  .tb-search { width: 100%; }
}
/* ── 新增总代理：账号区与档位价格区 ── */
.create-agent-mask { overflow-y: auto; background: rgba(15, 23, 42, .48); backdrop-filter: blur(5px); }
.create-agent-modal { width: min(820px, calc(100vw - 32px)); max-width: 820px; max-height: calc(100vh - 40px); overflow: auto; border-radius: 18px; border-color: color-mix(in srgb, var(--border) 72%, transparent); box-shadow: 0 28px 90px rgba(15, 23, 42, .25); }
.create-agent-head { display: flex; align-items: center; gap: 14px; padding: 21px 25px; border-bottom: 1px solid var(--border-subtle); background: linear-gradient(115deg, var(--bg-container), color-mix(in srgb, var(--primary) 5%, var(--bg-container))); }
.create-agent-mark { display: grid; flex: none; width: 46px; height: 46px; place-items: center; border: 1px solid color-mix(in srgb, var(--primary) 18%, var(--border)); border-radius: 14px; background: color-mix(in srgb, var(--primary) 9%, var(--bg-container)); color: var(--primary); }
.create-agent-heading { min-width: 0; }
.create-agent-eyebrow { color: var(--text-tertiary); font: 650 9px/1.4 var(--font-mono, monospace); letter-spacing: .12em; }
.create-agent-heading h3 { margin: 3px 0 2px; color: var(--text-primary); font-size: 19px; font-weight: 650; letter-spacing: -.25px; }
.create-agent-heading p { margin: 0; color: var(--text-tertiary); font-size: 11.5px; }
.create-agent-close { display: grid; flex: none; width: 30px; height: 30px; margin-left: auto; place-items: center; border: 1px solid var(--border-subtle); border-radius: 9px; color: var(--text-tertiary); font-size: 21px; line-height: 1; }
.create-agent-close:hover { background: var(--bg-layout); color: var(--text-primary); }
.create-agent-grid { display: grid; grid-template-columns: minmax(0, .94fr) minmax(0, 1.06fr); gap: 25px; padding: 21px 25px 18px; }
.create-agent-section { min-width: 0; }
.create-agent-section .section-heading { display: flex; align-items: center; gap: 10px; margin-bottom: 17px; }
.create-agent-section .section-index { display: grid; flex: none; width: 27px; height: 27px; place-items: center; border-radius: 8px; background: var(--bg-layout); color: var(--text-secondary); font: 650 10px var(--font-mono, monospace); }
.create-agent-section .section-heading h4 { margin: 0; color: var(--text-primary); font-size: 13px; font-weight: 650; }
.create-agent-section .section-heading p { margin: 3px 0 0; color: var(--text-tertiary); font-size: 10.5px; }
.create-agent-field { gap: 7px; margin-bottom: 15px; }
.create-agent-field .field-label { display: flex; align-items: center; justify-content: space-between; font-size: 11px; font-weight: 600; }
.create-agent-input { height: 39px; border-radius: 9px; font-size: 12px; }
.create-agent-input:focus { border-color: var(--primary); box-shadow: 0 0 0 3px color-mix(in srgb, var(--primary) 12%, transparent); }
.create-agent-field .field-hint { min-height: 14px; font-size: 10px; line-height: 1.4; }
.create-hint-ok { color: var(--success-text); }
.create-hint-error { color: var(--danger-text); }
.create-password-line { gap: 4px; height: 40px; border-radius: 9px; }
.create-password-line:focus-within { border-color: var(--primary); box-shadow: 0 0 0 3px color-mix(in srgb, var(--primary) 12%, transparent); }
.create-password-line .input { min-width: 50px; font-size: 12px; }
.create-utility-btn { flex: none; height: 27px; padding: 0 8px; border: 1px solid var(--border); border-radius: 7px; background: var(--bg-container); color: var(--text-secondary); font-size: 9px; }
.create-utility-btn:hover { background: var(--bg-layout); color: var(--text-primary); }
.create-utility-btn.is-accent { border-color: color-mix(in srgb, var(--primary) 24%, var(--border)); color: var(--primary); }
.create-agent-facts { display: grid; grid-template-columns: repeat(3,minmax(0,1fr)); gap: 7px; margin-top: 18px; padding-top: 15px; border-top: 1px solid var(--border-subtle); }
.create-agent-facts > div { display: flex; align-items: center; gap: 7px; min-width: 0; }
.fact-symbol { display: grid; flex: none; width: 25px; height: 25px; place-items: center; border-radius: 8px; background: var(--bg-layout); color: var(--text-secondary); font-size: 11px; font-weight: 700; }
.create-agent-facts > div > span:last-child { display: grid; gap: 2px; min-width: 0; }
.create-agent-facts small { color: var(--text-tertiary); font-size: 9px; white-space: nowrap; }
.create-agent-facts strong { color: var(--text-primary); font-size: 10px; font-weight: 650; white-space: nowrap; }
.create-tier-section { padding-left: 24px; border-left: 1px solid var(--border-subtle); }
.create-tier-trigger { height: 42px; border-radius: 9px; }
.create-tier-trigger.is-open { border-color: var(--primary); }
.tier-price-card { margin-top: 5px; padding: 11px 13px; border: 1px solid color-mix(in srgb, var(--primary) 17%, var(--border)); border-radius: 10px; background: color-mix(in srgb, var(--primary) 5%, var(--bg-container)); }
.tier-price-top { display: flex; align-items: center; justify-content: space-between; color: var(--text-secondary); font-size: 10px; }
.tier-price-top strong { color: var(--text-primary); font-size: 13px; font-variant-numeric: tabular-nums; }
.tier-price-top small { margin-left: 3px; color: var(--text-tertiary); font-size: 9px; font-weight: 450; }
.tier-price-formula { display: flex; align-items: center; gap: 7px; margin-top: 9px; padding-top: 8px; border-top: 1px solid color-mix(in srgb, var(--primary) 12%, var(--border)); color: var(--text-tertiary); font-size: 9px; }
.tier-price-formula > span:first-child { padding: 3px 7px; border-radius: 6px; background: color-mix(in srgb, var(--primary) 10%, transparent); color: var(--primary); font-weight: 650; }
.tier-price-formula strong { margin-left: auto; color: var(--text-secondary); font-weight: 600; }
.create-price-estimates { display: grid; grid-template-columns: repeat(3,minmax(0,1fr)); gap: 8px; margin-top: 10px; }
.create-price-estimates > div { display: grid; gap: 5px; padding: 10px 9px; border: 1px solid var(--border-subtle); border-radius: 9px; background: var(--bg-container); }
.create-price-estimates small { color: var(--text-tertiary); font-size: 9px; white-space: nowrap; }
.create-price-estimates strong { color: var(--primary); font-size: 12px; font-weight: 700; font-variant-numeric: tabular-nums; }
.create-price-note { margin: 8px 0 0; color: var(--text-tertiary); font-size: 9px; line-height: 1.5; }
.create-agent-note { display: flex; align-items: flex-start; gap: 9px; margin: 0 25px 17px; padding: 10px 12px; border: 1px solid var(--border-subtle); border-radius: 10px; background: var(--bg-layout); }
.note-mark { display: grid; flex: none; width: 17px; height: 17px; place-items: center; border: 1px solid var(--border); border-radius: 50%; color: var(--text-tertiary); font: 650 10px Georgia,serif; }
.create-agent-note p { margin: 0; color: var(--text-secondary); font-size: 10px; line-height: 1.55; }
.create-agent-foot { padding: 13px 25px 17px; }
.create-agent-foot .btn-ghost, .create-agent-foot .btn-dark { min-height: 36px; padding: 0 14px; }
.create-agent-submit { display: inline-flex; align-items: center; gap: 7px; }
.create-agent-submit:disabled { cursor: not-allowed; opacity: .48; }
.create-agent-success { display: grid; grid-template-columns: minmax(0,1.15fr) minmax(0,.85fr); gap: 14px; padding: 21px 25px 18px; }
.create-success-credentials, .create-success-price { padding: 15px; border: 1px solid var(--border-subtle); border-radius: 12px; background: var(--bg-container); }
.create-success-credentials .section-heading { display: flex; align-items: center; gap: 10px; margin: 0 0 13px; }
.create-success-credentials .section-index { display: grid; width: 27px; height: 27px; place-items: center; border-radius: 8px; background: color-mix(in srgb, var(--success-text) 10%, transparent); color: var(--success-text); font-size: 14px; }
.create-success-credentials h4, .create-success-price h4 { margin: 0; color: var(--text-primary); font-size: 13px; }
.create-success-credentials .section-heading p { margin: 3px 0 0; color: var(--text-tertiary); font-size: 10px; }
.success-credential-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 9px 0; border-top: 1px solid var(--border-subtle); }
.success-credential-row span { color: var(--text-tertiary); font-size: 10px; }
.success-credential-row strong { color: var(--text-primary); font-size: 11px; font-weight: 600; text-align: right; overflow-wrap: anywhere; }
.success-credential-row .mono { font-family: var(--font-mono); }
.create-success-price { background: color-mix(in srgb, var(--primary) 5%, var(--bg-container)); }
.success-kicker { color: var(--text-tertiary); font: 650 9px/1.4 var(--font-mono,monospace); letter-spacing: .1em; }
.create-success-price h4 { margin-top: 5px; }
.success-price-main { margin-top: 15px; color: var(--primary); font-size: 24px; font-weight: 750; font-variant-numeric: tabular-nums; }
.success-price-main small { margin-left: 4px; color: var(--text-tertiary); font-size: 10px; font-weight: 450; }
.create-success-price p { margin: 7px 0 0; color: var(--text-secondary); font-size: 10px; }
@media (max-width: 720px) {
  .create-agent-mask { place-items: start center; padding: 12px; }
  .create-agent-modal { width: min(560px, calc(100vw - 24px)); max-height: calc(100vh - 24px); max-height: calc(100dvh - 24px); }
  .create-agent-head { padding: 17px; }
  .create-agent-grid { grid-template-columns: 1fr; gap: 18px; padding: 18px 17px; }
  .create-tier-section { padding: 17px 0 0; border-top: 1px solid var(--border-subtle); border-left: 0; }
  .create-agent-note { margin: 0 17px 14px; }
  .create-agent-foot { padding: 12px 17px 15px; }
  .create-agent-success { grid-template-columns: 1fr; padding: 18px 17px; }
}
@media (max-width: 420px) {
  .create-agent-mark { width: 38px; height: 38px; border-radius: 11px; }
  .create-agent-eyebrow { font-size: 8px; }
  .create-agent-heading h3 { font-size: 16px; }
  .create-agent-heading p { max-width: 220px; font-size: 10px; }
  .create-agent-facts { gap: 4px; }
  .create-agent-facts > div { gap: 4px; }
  .fact-symbol { width: 22px; height: 22px; }
  .create-agent-facts small { font-size: 8px; }
  .create-agent-facts strong { font-size: 9px; }
}

/* ══ 代理列表 · 新表格 ══ */
.agent-table { min-width: 1180px; }
.agent-table thead th.th-op { text-align: right; }
.agent-cell { display: flex; align-items: center; gap: 10px; }
.agent-cell-main { min-width: 0; }
.price-cell { display: flex; align-items: center; gap: 8px; }
.price-main { font-family: var(--font-mono); font-size: var(--fs-caption); font-weight: 600; color: var(--text-primary); font-variant-numeric: tabular-nums; }
.price-main small { margin-left: 2px; font-size: 10px; font-weight: 400; color: var(--text-tertiary); }
.recharge-hint { margin-top: 2px; font-size: 10px; color: var(--text-tertiary); }
.op-group { display: inline-flex; align-items: center; gap: 2px; }
.op-group .op-btn { background: var(--bg-layout); }
.op-group .op-btn:hover { background: var(--bg-muted); }
.op-group .op-btn.is-danger:hover { background: var(--surface-tint-danger); }

/* 代理操作弹窗：共享新增代理的章节式视觉 */
.operation-mask { overflow-y: auto; background: rgba(15, 23, 42, .48); backdrop-filter: blur(5px); }
.operation-modal { width: min(600px, calc(100vw - 32px)); max-width: 600px; max-height: calc(100vh - 40px); overflow: auto; border-radius: 18px; border-color: color-mix(in srgb, var(--border) 72%, transparent); box-shadow: 0 28px 90px rgba(15, 23, 42, .25); }
.operation-head { padding: 20px 25px; }
.operation-head .create-agent-heading h3 { font-size: 19px; }
.operation-body { gap: 13px; padding: 19px 25px 21px; }
.operation-section { min-width: 0; padding: 14px; border: 1px solid var(--border-subtle); border-radius: 11px; background: var(--bg-container); }
.operation-section .section-heading { display: flex; align-items: center; gap: 10px; margin-bottom: 13px; }
.operation-section .section-index { display: grid; flex: none; width: 27px; height: 27px; place-items: center; border-radius: 8px; background: var(--bg-layout); color: var(--text-secondary); font: 650 10px var(--font-mono, monospace); }
.operation-section .section-heading h4 { margin: 0; color: var(--text-primary); font-size: 12px; font-weight: 650; }
.operation-section .section-heading p { margin: 3px 0 0; color: var(--text-tertiary); font-size: 10px; }
.operation-section .field { gap: 7px; }
.operation-input-line, .operation-input { min-height: 40px; border-radius: 9px; }
.operation-input-line:focus-within, .operation-input:focus { border-color: var(--primary); box-shadow: 0 0 0 3px color-mix(in srgb, var(--primary) 12%, transparent); }
.operation-tier-trigger { height: 42px; border-radius: 9px; }
.operation-foot { padding: 13px 25px 17px; }
.operation-foot .btn-ghost, .operation-foot .btn-dark { min-height: 36px; padding: 0 14px; }
.operation-foot .btn-dark:disabled { cursor: not-allowed; opacity: .48; }
.balance-current-card { display: flex; align-items: center; justify-content: space-between; gap: 16px; padding: 15px 16px; border: 1px solid color-mix(in srgb, var(--primary) 17%, var(--border)); border-radius: 11px; background: color-mix(in srgb, var(--primary) 5%, var(--bg-container)); }
.balance-current-card > div { display: grid; gap: 5px; }
.balance-current-card > div > span { color: var(--text-tertiary); font-size: 10px; }
.balance-current-card strong { color: var(--primary); font: 650 23px/1.15 var(--font-mono); font-variant-numeric: tabular-nums; }
.balance-account { max-width: 45%; overflow: hidden; color: var(--text-secondary); font-size: 11px; text-overflow: ellipsis; white-space: nowrap; }
.operation-seg { padding: 3px; border-radius: 9px; }
.operation-seg .seg-btn { height: 30px; padding: 0 14px; border-radius: 7px; }
.operation-note { display: flex; align-items: flex-start; gap: 9px; padding: 10px 12px; border: 1px solid var(--border-subtle); border-radius: 10px; background: var(--bg-layout); }
.operation-note .note-mark { margin-top: 1px; }
.operation-note p { margin: 0; color: var(--text-secondary); font-size: 10px; line-height: 1.55; }

@media (max-width: 720px) {
  .operation-mask { place-items: start center; padding: 12px; }
  .operation-modal { width: min(560px, calc(100vw - 24px)); max-height: calc(100vh - 24px); max-height: calc(100dvh - 24px); }
  .operation-head { padding: 17px; }
  .operation-body { padding: 15px 17px 17px; }
  .operation-foot { padding: 12px 17px 15px; }
  .operation-section { padding: 12px; }
}

/* ══ 代理详情弹窗 ══ */
.detail-mask { overflow-y: auto; background: rgba(15, 23, 42, .48); backdrop-filter: blur(5px); }
.detail-modal { width: min(900px, calc(100vw - 32px)); max-width: 900px; max-height: calc(100vh - 40px); overflow: auto; border-radius: 18px; border-color: color-mix(in srgb, var(--border) 72%, transparent); box-shadow: 0 28px 90px rgba(15, 23, 42, .25); }
.detail-body { display: grid; gap: 14px; padding: 18px 25px; }
.detail-state { padding: 34px 0; color: var(--text-tertiary); text-align: center; font-size: var(--fs-caption); }
.detail-state.is-error { color: var(--danger-text); }
.detail-summary { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; }
.detail-summary > div { display: grid; gap: 5px; padding: 11px 12px; border: 1px solid var(--border-subtle); border-radius: 11px; background: var(--bg-layout); }
.detail-summary span { color: var(--text-tertiary); font-size: 10px; }
.detail-summary strong { color: var(--text-primary); font-size: 15px; font-weight: 700; font-variant-numeric: tabular-nums; }
.detail-summary small { margin-left: 3px; color: var(--text-tertiary); font-size: 9px; font-weight: 450; }
.detail-chips { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
.detail-chip-note { margin-left: auto; color: var(--text-tertiary); font-size: 10px; }
.detail-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.detail-panel { min-width: 0; padding: 13px 14px; border: 1px solid var(--border-subtle); border-radius: 12px; background: var(--bg-container); }
.detail-panel-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin-bottom: 10px; }
.detail-panel-head h3 { margin: 0; color: var(--text-primary); font-size: 12px; font-weight: 650; }
.detail-panel-head span { color: var(--text-tertiary); font-size: 10px; }
.card-stats { display: grid; grid-template-columns: repeat(4, 1fr); gap: 7px; }
.card-stats > div { display: grid; gap: 3px; padding: 8px 9px; border-radius: 8px; background: var(--bg-layout); }
.card-stats small { color: var(--text-tertiary); font-size: 9px; }
.card-stats strong { color: var(--text-primary); font-size: 15px; font-variant-numeric: tabular-nums; }
.detail-facts { display: grid; gap: 7px; margin: 0; }
.detail-facts > div { display: flex; justify-content: space-between; gap: 12px; font-size: 10.5px; }
.detail-facts dt { color: var(--text-tertiary); }
.detail-facts dd { margin: 0; color: var(--text-primary); text-align: right; overflow-wrap: anywhere; }
.detail-table-wrap { overflow-x: auto; }
.detail-table { width: 100%; min-width: 620px; border-collapse: collapse; font-size: 10.5px; }
.detail-table th { padding: 7px 8px; color: var(--text-tertiary); background: var(--bg-layout); text-align: left; font-weight: 600; white-space: nowrap; }
.detail-table td { padding: 8px; border-bottom: 1px solid var(--border-subtle); color: var(--text-primary); vertical-align: top; }
.detail-table tr:last-child td { border-bottom: 0; }
.detail-code { max-width: 180px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-family: var(--font-mono, monospace); color: var(--accent-blue); }
.detail-empty { padding: 18px 8px; color: var(--text-tertiary); text-align: center; }
.detail-up { color: var(--success-text); font-weight: 600; }
.detail-down { color: var(--text-primary); font-weight: 600; }
.detail-remark { max-width: 220px; color: var(--text-tertiary); overflow-wrap: anywhere; }

@media (max-width: 720px) {
  .detail-mask { place-items: start center; padding: 12px; }
  .detail-modal { width: min(560px, calc(100vw - 24px)); max-height: calc(100vh - 24px); max-height: calc(100dvh - 24px); }
  .detail-body { padding: 15px 17px; }
  .detail-summary { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .detail-grid { grid-template-columns: 1fr; }
}
@media (max-width: 420px) {
  .detail-summary { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .detail-chip-note { width: 100%; margin-left: 0; }
}

</style>

<style>
/* ══ 档位下拉面板（Teleport 到 body，需全局样式）══ */
.agent-tier-panel {
  position: fixed;
  z-index: 90;
  padding: 4px;
  overflow-y: auto;
  border-radius: var(--radius-control);
  background: var(--bg-container);
  border: 1px solid var(--border);
  box-shadow: 0 8px 28px rgba(24, 24, 27, 0.14), 0 2px 6px rgba(24, 24, 27, 0.06);
  animation: agent-tier-in 0.12s ease-out;
}
@keyframes agent-tier-in {
  from { opacity: 0; transform: translateY(-4px); }
  to { opacity: 1; transform: translateY(0); }
}

.agent-tier-item {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 34px;
  padding: 0 8px;
  border-radius: var(--radius-small);
  background: transparent;
  text-align: left;
  cursor: pointer;
  transition: background 0.12s ease;
}
.agent-tier-item:hover { background: var(--bg-layout); }
.agent-tier-item.is-active { background: var(--bg-muted); }
.agent-tier-item.is-active .dd-name { font-weight: 500; }
.agent-tier-item.is-active .dd-badge {
  background: var(--primary);
  color: var(--btn-primary-text);
}
.agent-tier-item .dd-check {
  flex: none;
  color: var(--text-primary);
}
</style>