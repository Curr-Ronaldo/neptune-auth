<script setup lang="ts">
import DataPagination from '../../components/DataPagination.vue'
import { alertDialog, confirmDialog } from '../../composables/useDialog'
import { copyWithToast } from '../../utils/clipboard'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { adminApi } from '../../api/admin'
import FilterSelect from '../../components/FilterSelect.vue'

const router = useRouter()

interface CardBrief {
  code: string
  type_name: string
  duration_days: number
  duration_hours?: number
  expire_time?: string
}

const durationText = (days?: number, hours?: number) => {
  const d = Number(days) || 0
  const h = Number(hours) || 0
  if (d > 0 && h > 0) return `${d} 天 ${h} 小时`
  if (h > 0) return `${h} 小时`
  return `${d} 天`
}

interface UserRow {
  seq: number
  id: number
  username: string
  machine_code: string
  status: 'active' | 'expired' | 'banned' | 'idle'
  card_count: number
  alive_count: number
  total_fee: number
  max_expire?: string
  current_card?: CardBrief | null
  agents: string[]
  last_login_time?: string
  last_login_ip?: string
  last_heartbeat?: string
  remark?: string
  create_time?: string
  online?: boolean
}

interface UserSummary {
  total: number
  online: number
  offline: number
  active: number
  expired: number
  banned: number
  idle: number
}

/* ── 查询状态 ── */
const items = ref<UserRow[]>([])
const summary = ref<UserSummary>({
  total: 0,
  online: 0,
  offline: 0,
  active: 0,
  expired: 0,
  banned: 0,
  idle: 0,
})
const total = ref(0)
const pages = ref(1)
const page = ref(1)
const pageSize = ref(10)
const loading = ref(true)

/* ── 勾选 ── */
const selectedIds = ref<Set<number>>(new Set())
const selectingAll = ref(false)
const pageIds = computed(() => items.value.map((u) => u.id))
const allPageSelected = computed(() => pageIds.value.length > 0 && pageIds.value.every((id) => selectedIds.value.has(id)))
const somePageSelected = computed(() => pageIds.value.some((id) => selectedIds.value.has(id)) && !allPageSelected.value)
const selectedCount = computed(() => selectedIds.value.size)

/* ── 批量卡密操作 ── */
const showCardBan = ref(false)
const cardAction = ref<'ban' | 'extend'>('ban')
const cardBanScope = ref<'selected' | 'filtered'>('selected')
const cardBanLoading = ref(false)
const cardBanPreview = ref<any>(null)
const cardActionReason = ref('')
const cardExtendDays = ref(7)
const cardTypeOptions = ref<any[]>([])
const agentOptions = ref<any[]>([])
const CARD_STATUS_OPTIONS = [
  { label: '未使用', value: 'unused' },
  { label: '已激活', value: 'activated' },
  { label: '已过期', value: 'expired' },
  { label: '已封禁', value: 'disabled' },
  { label: '已作废', value: 'void' },
]
const cardBanFilters = ref({
  reg_from: '',
  reg_to: '',
  card_type_ids: [] as number[],
  agent_ids: [] as number[],
  statuses: ['unused', 'activated', 'expired'] as string[],
  created_from: '',
  created_to: '',
  activated_from: '',
  activated_to: '',
  expire_from: '',
  expire_to: '',
  remain_min: null as number | null,
  remain_max: null as number | null,
  keyword: '',
})

const idQuery = ref('')
const keyword = ref('')
const status = ref('')
const userStatusOptions = [
  { label: '全部状态', value: '' },
  { label: '当前在线', value: 'online' },
  { label: '当前离线', value: 'offline' },
  { label: '会员有效', value: 'active' },
  { label: '会员已过期', value: 'expired' },
  { label: '未充值', value: 'idle' },
  { label: '已封禁', value: 'banned' },
]
const sortBy = ref('id')  // id | username | create_time | max_expire(前端排)
const sortDir = ref<'asc' | 'desc'>('desc')

/* 高级筛选 */
const showAdvanced = ref(false)
const adv = ref({
  name: '',
  card: '',
  bind_ip: '',
  machine: '',
  login_ip: '',
  reg_from: '',
  reg_to: '',
})

/* 列设置 */
const showColumnPicker = ref(false)
const COLUMNS = [
  { key: 'username', label: '用户' },
  { key: 'online', label: '在线状态' },
  { key: 'status', label: '会员状态' },
  { key: 'current_card', label: '当前卡密' },
  { key: 'max_expire', label: '到期时间' },
  { key: 'ip', label: '登录 IP' },
  { key: 'machine_code', label: '绑定设备' },
  { key: 'agents', label: '来源代理' },
  { key: 'create_time', label: '注册时间' },
]
const visibleCols = ref<Set<string>>(
  new Set(COLUMNS.map((c) => c.key).filter((k) => k !== 'agents'))
)

const SUMMARY_CARDS = [
  { key: 'total', label: '总用户', filter: '' },
  { key: 'online', label: '当前在线', filter: 'online' },
  { key: 'offline', label: '离线用户', filter: 'offline' },
  { key: 'active', label: '有效会员', filter: 'active' },
  { key: 'expired', label: '已过期', filter: 'expired' },
  { key: 'banned', label: '已封禁', filter: 'banned' },
] as const

/* 弹窗 */
const showDetail = ref(false)
const detail = ref<any>(null)
const detailLoading = ref(false)

const showAdd = ref(false)
const addForm = ref({ username: '', password: '', machine_code: '', remark: '' })
const submitting = ref(false)

const showEdit = ref(false)
const editTarget = ref<UserRow | null>(null)
const editForm = ref({ password: '', machine_code: '', expire_at: '', status: 'active' })

const showRecords = ref(false)
const recordsTarget = ref<UserRow | null>(null)
const records = ref<any[]>([])
const recordsLoading = ref(false)

const showBenefit = ref(false)
const benefitTarget = ref<UserRow | null>(null)
const benefitCards = ref<any[]>([])

const showExtend = ref(false)
const extendTarget = ref<UserRow | null>(null)
const extendDays = ref(7)
const extendReason = ref('')

const showBan = ref(false)
const banTarget = ref<UserRow | null>(null)
const banReason = ref('')
const banExpire = ref('')

const showPwd = ref(false)
const pwdTarget = ref<UserRow | null>(null)
const newPwd = ref('')

/* ── 派生 ── */
/** 会员状态：已封禁 / 有效 / 已过期 / 未充值 */
function cellStatus(u: any): { label: string; cls: string } {
  if (u?.status === 'banned') return { label: '已封禁', cls: 'is-bad' }
  if (u?.status === 'active') return { label: '有效', cls: 'is-ok' }
  if (u?.status === 'expired') return { label: '已过期', cls: 'is-warn' }
  return { label: '未充值', cls: 'is-idle' }
}

/** 用户表只展示 IPv4；IPv6 和 IPv4-mapped IPv6 不会原样占用表格宽度。 */
function ipv4Text(ip: unknown): string {
  if (ip == null) return '—'
  let s = String(ip).trim().split(',')[0].trim()
  if (!s) return '—'
  if (s.startsWith('[') && s.endsWith(']')) s = s.slice(1, -1)
  const mapped = s.match(/^::ffff:(\d{1,3}(?:\.\d{1,3}){3})$/i)
  if (mapped) s = mapped[1]
  const parts = s.split('.')
  if (parts.length === 4
    && parts.every((p) => /^\d{1,3}$/.test(p) && Number(p) <= 255)) {
    return s
  }
  return '—'
}

const statusLabel: Record<string, string> = {
  active: '正常',
  expired: '已过期',
  banned: '已封停',
  idle: '未充值',
}
const statusClass: Record<string, string> = {
  active: 'is-ok',
  expired: 'is-idle',
  banned: 'is-bad',
  idle: 'is-idle',
}


const hasFilter = computed(() =>
  !!idQuery.value || !!keyword.value || !!status.value ||
  Object.values(adv.value).some((v) => !!v)
)

function colVisible(k: string) { return visibleCols.value.has(k) }
function toggleCol(k: string) {
  if (visibleCols.value.has(k)) visibleCols.value.delete(k)
  else visibleCols.value.add(k)
  visibleCols.value = new Set(visibleCols.value)
}

/* ── 数据 ── */
/**
 * @param showLoading true = 显示「加载中」（首次进入 / 主动查询）
 *                    false = 静默刷新（排序 / 翻页），避免表体整块替换造成闪烁
 */
/** 当前筛选条件拼成的查询串（load 与自动刷新共用） */
function buildQuery() {
  const qs = new URLSearchParams({
    page: String(page.value),
    page_size: String(pageSize.value),
    sort_by: sortBy.value,
    sort_dir: sortDir.value,
  })
  if (idQuery.value.trim()) {
    qs.set('user_id', idQuery.value.trim())
  } else {
    if (keyword.value.trim()) qs.set('keyword', keyword.value.trim())
    if (status.value) qs.set('status', status.value)
    const a = adv.value
    if (a.name.trim()) qs.set('name', a.name.trim())
    if (a.card.trim()) qs.set('card', a.card.trim())
    if (a.bind_ip.trim()) qs.set('bind_ip', a.bind_ip.trim())
    if (a.machine.trim()) qs.set('machine', a.machine.trim())
    if (a.login_ip.trim()) qs.set('login_ip', a.login_ip.trim())
    if (a.reg_from) qs.set('reg_from', a.reg_from)
    if (a.reg_to) qs.set('reg_to', a.reg_to)
  }
  return qs
}

async function load(showLoading = true) {
  if (showLoading) loading.value = true
  try {
    const qs = buildQuery()
    const res = await adminApi.get<any>('/users?' + qs)
    items.value = res.items || []
    if (res.summary) summary.value = { ...summary.value, ...res.summary }
    total.value = res.total || 0
    pages.value = res.pages || 1
  } catch {
    items.value = []
    total.value = 0
    pages.value = 1
  } finally {
    if (showLoading) loading.value = false
  }
}

/* ── 勾选与批量封卡 ────────────────────────────────────────────── */
function clearSelection() {
  selectedIds.value = new Set()
}
function toggleUser(id: number) {
  const next = new Set(selectedIds.value)
  if (next.has(id)) next.delete(id)
  else next.add(id)
  selectedIds.value = next
}
function togglePageSelection() {
  const next = new Set(selectedIds.value)
  if (allPageSelected.value) pageIds.value.forEach((id) => next.delete(id))
  else pageIds.value.forEach((id) => next.add(id))
  selectedIds.value = next
}
async function selectAllFiltered() {
  if (selectingAll.value) return
  selectingAll.value = true
  try {
    const res = await adminApi.get<any>('/users/ids?' + buildQuery())
    selectedIds.value = new Set(res.ids || [])
  } catch (e: any) {
    alertDialog(e?.message || '全选失败')
  } finally {
    selectingAll.value = false
  }
}

function buildUserFilters() {
  if (idQuery.value.trim()) return { user_id: idQuery.value.trim() }
  const f: Record<string, string> = {}
  if (keyword.value.trim()) f.keyword = keyword.value.trim()
  if (status.value) f.status = status.value
  const a = adv.value
  if (a.name.trim()) f.name = a.name.trim()
  if (a.card.trim()) f.card = a.card.trim()
  if (a.bind_ip.trim()) f.bind_ip = a.bind_ip.trim()
  if (a.machine.trim()) f.machine = a.machine.trim()
  if (a.login_ip.trim()) f.login_ip = a.login_ip.trim()
  if (cardBanFilters.value.reg_from) f.reg_from = cardBanFilters.value.reg_from
  if (cardBanFilters.value.reg_to) f.reg_to = cardBanFilters.value.reg_to
  return f
}
function cardActionPayload() {
  const payload: any = {
    scope: cardBanScope.value,
    user_ids: Array.from(selectedIds.value),
    filters: buildUserFilters(),
    card_filters: { ...cardBanFilters.value },
    reason: cardActionReason.value.trim()
      || (cardAction.value === 'extend' ? '管理员批量加时' : '管理员批量封卡'),
  }
  if (cardAction.value === 'extend') {
    payload.days = Number(cardExtendDays.value) || 0
  }
  return payload
}
function cardActionPath(preview: boolean) {
  const base = cardAction.value === 'extend' ? '/users/card-extend' : '/users/card-ban'
  return preview ? base + '/preview' : base
}
function stepExtendDays(delta: number) {
  const current = Number(cardExtendDays.value) || 0
  cardExtendDays.value = Math.min(3650, Math.max(1, current + delta))
}
async function loadCardBanOptions() {
  try {
    const [types, agents] = await Promise.all([
      adminApi.get<any>('/card-types'),
      adminApi.get<any>('/agents?page=1&page_size=500'),
    ])
    cardTypeOptions.value = types.items || []
    agentOptions.value = agents.items || []
  } catch {
    cardTypeOptions.value = []
    agentOptions.value = []
  }
}
async function switchCardAction(action: 'ban' | 'extend') {
  if (cardAction.value === action) return
  cardAction.value = action
  cardActionReason.value = ''
  cardBanPreview.value = null
  await previewCardAction()
}
async function switchCardBanScope(scope: 'selected' | 'filtered') {
  if (cardBanScope.value === scope) return
  cardBanScope.value = scope
  cardBanPreview.value = null
  await previewCardAction()
}
async function openCardAction(scope: 'selected' | 'filtered', action: 'ban' | 'extend' = 'ban') {
  if (scope === 'selected' && selectedCount.value === 0) {
    alertDialog('请先勾选用户')
    return
  }
  cardAction.value = action
  cardBanScope.value = scope
  cardActionReason.value = ''
  cardExtendDays.value = 7
  cardBanPreview.value = null
  cardBanFilters.value = {
    reg_from: adv.value.reg_from || '',
    reg_to: adv.value.reg_to || '',
    card_type_ids: [],
    agent_ids: [],
    statuses: ['unused', 'activated', 'expired'],
    created_from: '',
    created_to: '',
    activated_from: '',
    activated_to: '',
    expire_from: '',
    expire_to: '',
    remain_min: null,
    remain_max: null,
    keyword: '',
  }
  showCardBan.value = true
  await loadCardBanOptions()
  await previewCardAction()
}
async function previewCardAction() {
  if (cardBanScope.value === 'selected' && selectedCount.value === 0) {
    cardBanPreview.value = cardAction.value === 'extend'
      ? { target_users: 0, cards: 0, extendable: 0, skipped: 0, users: 0 }
      : { target_users: 0, cards: 0, banable: 0, skipped: 0, users: 0 }
    return
  }
  cardBanLoading.value = true
  try {
    cardBanPreview.value = await adminApi.post<any>(cardActionPath(true), cardActionPayload())
  } catch (e: any) {
    cardBanPreview.value = null
    alertDialog(e?.message || '预览失败')
  } finally {
    cardBanLoading.value = false
  }
}
async function doCardAction() {
  if (submitting.value) return
  const isExtend = cardAction.value === 'extend'
  if (isExtend) {
    const days = Number(cardExtendDays.value)
    if (!Number.isFinite(days) || days <= 0) {
      alertDialog('加时天数必须大于 0')
      return
    }
  }
  submitting.value = true
  try {
    const p = await adminApi.post<any>(cardActionPath(true), cardActionPayload())
    cardBanPreview.value = p
    if (!p.cards) {
      alertDialog('当前条件下没有匹配的卡密')
      return
    }
    const actionable = isExtend ? (p.extendable || 0) : (p.banable || 0)
    if (!actionable) {
      alertDialog(isExtend
        ? `匹配 ${p.cards} 张卡密，但都不可加时（已封禁、已作废或登录锁定）`
        : `匹配 ${p.cards} 张卡密，但都已被封禁或登录锁定，无需重复操作`)
      return
    }
    const msg = isExtend
      ? `将为 ${actionable} 张卡密各加时 ${cardExtendDays.value} 天，涉及 ${p.users} 位用户`
        + (p.skipped ? `；另有 ${p.skipped} 张不可加时卡密将跳过` : '')
        + '。\n确认执行？'
      : `将封禁 ${actionable} 张卡密，涉及 ${p.users} 位用户`
        + (p.skipped ? `；另有 ${p.skipped} 张已封禁/登录锁定将跳过` : '')
        + '。\n确认执行？'
    if (!(await confirmDialog(msg))) return
    const r = await adminApi.post<any>(cardActionPath(false), cardActionPayload())
    alertDialog(isExtend
      ? `已为 ${r.affected_cards} 张卡密加时 ${r.days} 天，涉及 ${r.affected_users} 位用户`
        + (r.skipped_cards ? `，跳过 ${r.skipped_cards} 张` : '')
      : `已封禁 ${r.affected_cards} 张卡密，涉及 ${r.affected_users} 位用户`
        + (r.skipped_cards ? `，跳过 ${r.skipped_cards} 张` : ''))
    showCardBan.value = false
    clearSelection()
    await load()
  } catch (e: any) {
    alertDialog(e?.message || (isExtend ? '批量加时失败' : '批量封卡失败'))
  } finally {
    submitting.value = false
  }
}

/* ── 自动刷新（状态实时）────────────────────────────────────────────
 * 8 秒一轮，只在页面可见、没有弹层、没有请求在飞的时候跑；
 * 拉到数据先算签名，和当前一样就原地不动（避免表格闪烁、hover 被重置）。
 */
const autoMs = 8000
const lastSyncAt = ref('')
let autoTimer: number | null = null

function rowsSignature(rows: any[]) {
  return rows
    .map((r) => [r.id, r.online ? 1 : 0, r.status, r.expire_time, r.balance, r.last_heartbeat].join('|'))
    .join(';')
}

async function silentRefresh() {
  if (document.visibilityState !== 'visible') return
  if (loading.value || detailLoading.value) return
  if (showDetail.value || showAdvanced.value || showAdd.value || showColumnPicker.value || showCardBan.value) return
  if (document.activeElement && (document.activeElement as HTMLElement).closest?.('.fb-field')) return
  const before = rowsSignature(items.value)
  try {
    const res = await adminApi.get<any>('/users?' + buildQuery())
    const next: any[] = res.items || []
    const now = new Date()
    lastSyncAt.value = now.toTimeString().slice(0, 8)
    if (res.summary) summary.value = { ...summary.value, ...res.summary }
    if (rowsSignature(next) === before) return   // 没变化：不碰 DOM
    items.value = next
    total.value = res.total || 0
    pages.value = res.pages || 1
  } catch {
    /* 静默失败：下一轮再试，不打扰操作者 */
  }
}

function startAuto() {
  stopAuto()
  autoTimer = window.setInterval(silentRefresh, autoMs)
}
function stopAuto() {
  if (autoTimer !== null) {
    window.clearInterval(autoTimer)
    autoTimer = null
  }
}
function onVisibility() {
  // 切回标签页立刻同步一次，不用等下一个 8 秒
  if (document.visibilityState === 'visible') silentRefresh()
}

function search() {
  clearSelection()
  page.value = 1
  load()
}

function clearFilter() {
  clearSelection()
  idQuery.value = ''
  keyword.value = ''
  status.value = ''
  adv.value = { name: '', card: '', bind_ip: '', machine: '', login_ip: '', reg_from: '', reg_to: '' }
  page.value = 1
  load()
}

function pickStatus(value: string) {
  clearSelection()
  status.value = value === '' ? '' : (status.value === value ? '' : value)
  page.value = 1
  load()
}

/**
 * 排序图标三态：
 *   未排序 → 双箭头 ⇅
 *   升序   → 单下箭头 ⌄
 *   降序   → 单上箭头 ⌃
 */
function sortIconPaths(field: string): string[] {
  if (sortBy.value !== field) return ['m7 15 5 5 5-5M7 9l5-5 5 5']
  return sortDir.value === 'asc' ? ['m7 10 5 5 5-5'] : ['m7 14 5-5 5 5']
}

function isSorted(field: string): boolean {
  return sortBy.value === field
}

/** 后端不支持的列 → 前端本地排序 */
const LOCAL_SORT = new Set(['max_expire', 'card', 'login_ip', 'machine', 'agents', 'status', 'online'])

/** 状态排序权重 */
const STATUS_WEIGHT: Record<string, number> = { active: 0, idle: 1, expired: 2, banned: 3 }

function sortValue(u: UserRow, field: string): string | number {
  switch (field) {
    case 'max_expire': return u.max_expire ? new Date(u.max_expire).getTime() : 0
    case 'card': return u.current_card?.code || ''
    case 'login_ip': return u.last_login_ip || ''
    case 'machine': return u.machine_code || ''
    case 'agents': return u.agents?.[0] || ''
    case 'status': return STATUS_WEIGHT[u.status] ?? 9
    case 'online': return u.online ? 1 : 0
    default: return ''
  }
}

function sort(field: string) {
  // 本地排序（聚合值 / 后端未支持）
  if (LOCAL_SORT.has(field)) {
    if (sortBy.value === field) {
      sortDir.value = sortDir.value === 'asc' ? 'desc' : 'asc'
    } else {
      sortBy.value = field
      sortDir.value = 'asc'
    }
    const dir = sortDir.value === 'asc' ? 1 : -1
    items.value = [...items.value].sort((a, b) => {
      const av = sortValue(a, field)
      const bv = sortValue(b, field)
      if (typeof av === 'number' && typeof bv === 'number') return (av - bv) * dir
      return String(av).localeCompare(String(bv), 'zh-CN') * dir
    })
    return
  }

  // 后端排序
  const key = field === 'username' ? 'username' : field === 'create_time' ? 'create_time' : 'id'
  if (sortBy.value === key) {
    sortDir.value = sortDir.value === 'asc' ? 'desc' : 'asc'
  } else {
    sortBy.value = key
    sortDir.value = 'desc'
  }
  load(false)
}

function goPage(p: number) {
  if (p < 1 || p > pages.value) return
  page.value = p
  load(false)
}

function setPageSize(n: number) {
  pageSize.value = n
  page.value = 1
  load()
}

/* ── 操作 ── */
async function openDetail(u: UserRow) {
  showDetail.value = true
  detailLoading.value = true
  detail.value = null
  try {
    detail.value = await adminApi.get(`/users/${u.id}`)
  } catch (e: any) {
    detail.value = { error: e?.message || '加载失败' }
  } finally {
    detailLoading.value = false
  }
}

function openAdd() {
  addForm.value = { username: '', password: randomPwd(), machine_code: '', remark: '' }
  showAdd.value = true
}

async function doAdd() {
  if (submitting.value) return
  if (!addForm.value.username.trim()) { alertDialog('请填写用户名'); return }
  if (addForm.value.password.length < 6) { alertDialog('密码至少 6 位'); return }
  submitting.value = true
  try {
    await adminApi.post('/users', addForm.value)
    alertDialog(`用户创建成功\n用户名：${addForm.value.username}\n密码：${addForm.value.password}`)
    showAdd.value = false
    await load()
  } catch (e: any) {
    alertDialog(e?.message || '创建失败')
  } finally {
    submitting.value = false
  }
}

function openEdit(u: UserRow) {
  editTarget.value = u
  editForm.value = {
    password: '',
    machine_code: u.machine_code || '',
    expire_at: u.max_expire ? u.max_expire.slice(0, 16).replace('T', ' ') : '',
    status: u.status === 'banned' ? 'banned' : 'active',
  }
  showEdit.value = true
}

async function doEdit() {
  if (submitting.value || !editTarget.value) return
  submitting.value = true
  try {
    await adminApi.post(`/users/${editTarget.value.id}/update`, {
      password: editForm.value.password || null,
      machine_code: editForm.value.machine_code,
      expire_at: editForm.value.expire_at || null,
      status: editForm.value.status,
    })
    showEdit.value = false
    await load()
  } catch (e: any) {
    alertDialog(e?.message || '保存失败')
  } finally {
    submitting.value = false
  }
}

async function openRecords(u: UserRow) {
  recordsTarget.value = u
  records.value = []
  showRecords.value = true
  recordsLoading.value = true
  try {
    const r = await adminApi.get<any>(`/users/${u.id}/recharge-records`)
    records.value = r.items || []
  } catch {
    records.value = []
  } finally {
    recordsLoading.value = false
  }
}

async function openBenefit(u: UserRow) {
  benefitTarget.value = u
  showBenefit.value = true
  try {
    const r = await adminApi.get<any>(`/users/${u.id}`)
    benefitCards.value = (r.cards || []).filter((c: any) =>
      c.status !== 'disabled' && c.expire_time && new Date(c.expire_time) > new Date())
  } catch {
    benefitCards.value = []
  }
}

function openExtend(u: UserRow) {
  extendTarget.value = u
  extendDays.value = 7
  extendReason.value = ''
  showExtend.value = true
}

async function doExtend() {
  if (submitting.value || !extendTarget.value) return
  if (!extendReason.value.trim()) { alertDialog('请填写加时原因'); return }
  submitting.value = true
  try {
    const r = await adminApi.post<any>(`/users/${extendTarget.value.id}/extend`, {
      days: extendDays.value, reason: extendReason.value.trim(),
    })
    alertDialog(`已为「${r.username}」的 ${r.affected} 张卡各加 ${r.days} 天`)
    showExtend.value = false
    await load()
  } catch (e: any) {
    alertDialog(e?.message || '加时失败')
  } finally {
    submitting.value = false
  }
}

function openBan(u: UserRow) {
  banTarget.value = u
  banReason.value = ''
  banExpire.value = ''
  showBan.value = true
}

async function doBan() {
  if (submitting.value || !banTarget.value) return
  submitting.value = true
  try {
    await adminApi.post<any>(`/users/${banTarget.value.id}/ban`, {
      reason: banReason.value.trim() || '管理员封停',
      expire_at: banExpire.value || null,
    })
    alertDialog(`已封禁账号「${banTarget.value.username}」`)
    showBan.value = false
    await load()
  } catch (e: any) {
    alertDialog(e?.message || '封停失败')
  } finally {
    submitting.value = false
  }
}

async function doUnban(u: UserRow) {
  if (!(await confirmDialog(`确定解封「${u.username}」吗？`))) return
  try {
    await adminApi.post<any>(`/users/${u.id}/unban`)
    alertDialog(`已解封账号「${u.username}」`)
    await load()
  } catch (e: any) {
    alertDialog(e?.message || '解封失败')
  }
}

function openPwd(u: UserRow) {
  pwdTarget.value = u
  newPwd.value = randomPwd()
  showPwd.value = true
}

async function doResetPwd() {
  if (submitting.value || !pwdTarget.value) return
  if (newPwd.value.length < 6) { alertDialog('密码至少 6 位'); return }
  submitting.value = true
  try {
    const r = await adminApi.post<any>(`/users/${pwdTarget.value.id}/reset-pwd`, { password: newPwd.value })
    alertDialog(`已重置「${r.username}」的密码为：\n${r.password}`)
    showPwd.value = false
  } catch (e: any) {
    alertDialog(e?.message || '重置失败')
  } finally {
    submitting.value = false
  }
}

async function doDelete(u: UserRow) {
  if (!(await confirmDialog(`确定删除用户「${u.username}」吗？\n账号会被软删，卡密保留。`))) return
  try {
    await adminApi.post(`/users/${u.id}/delete`)
    await load()
  } catch (e: any) {
    alertDialog(e?.message || '删除失败')
  }
}

/* ── 工具 ── */
function randomPwd() {
  const chars = 'ABCDEFGHJKMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789'
  let out = ''
  for (let i = 0; i < 10; i++) out += chars[Math.floor(Math.random() * chars.length)]
  return out
}
function dt(s?: string) { return s ? s.replace('T', ' ').slice(0, 16) : '—' }
function relTime(s?: string) {
  if (!s) return '从未上线'
  const time = new Date(s).getTime()
  if (Number.isNaN(time)) return '—'
  const seconds = Math.max(0, Math.floor((Date.now() - time) / 1000))
  if (seconds < 60) return '刚刚'
  const minutes = Math.floor(seconds / 60)
  if (minutes < 60) return `${minutes} 分钟前`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return `${hours} 小时前`
  const days = Math.floor(hours / 24)
  if (days < 30) return `${days} 天前`
  return dt(s)
}
function expireHint(s?: string) {
  if (!s) return ''
  const diff = new Date(s).getTime() - Date.now()
  if (Number.isNaN(diff)) return ''
  if (diff <= 0) return '已过期'
  const days = Math.ceil(diff / 86400000)
  if (days >= 1) return `剩余 ${days} 天`
  return `剩余 ${Math.max(1, Math.ceil(diff / 3600000))} 小时`
}
/** 机器码按 8 位分组，长串也能一眼看出结构：411E0DFA F203D2BD … */
function hwidPretty(v?: string) {
  if (!v) return ''
  return v.replace(/(.{8})/g, '$1 ').trim()
}
/** 列表里的短指纹：前 16 位 + 后 8 位（长一点便于人工比对） */
function hwidShort(v?: string) {
  if (!v) return '—'
  if (v.length <= 26) return v
  return v.slice(0, 16) + '…' + v.slice(-8)
}
function mask(v?: string) {
  if (!v) return '—'
  if (v.length <= 12) return v.slice(0, 3) + '***' + v.slice(-2)
  return v.slice(0, 6) + '***' + v.slice(-4)
}
function copyText(t: string) { void copyWithToast(t, '已复制') }

function onKeydown(e: KeyboardEvent) {
  if (e.key !== 'Escape') return
  if (showBenefit.value) { showBenefit.value = false; return }
  if (showRecords.value) { showRecords.value = false; return }
  if (showEdit.value) { showEdit.value = false; return }
  if (showPwd.value) { showPwd.value = false; return }
  if (showBan.value) { showBan.value = false; return }
  if (showExtend.value) { showExtend.value = false; return }
  if (showAdd.value) { showAdd.value = false; return }
  if (showColumnPicker.value) { showColumnPicker.value = false; return }
  if (showAdvanced.value) { showAdvanced.value = false; return }
  if (showDetail.value) { showDetail.value = false }
}
function onDocClick(e: MouseEvent) {
  const t = e.target as HTMLElement
  if (showColumnPicker.value && !t.closest('.col-picker-wrap')) showColumnPicker.value = false
}

onMounted(() => {
  load()
  startAuto()
  document.addEventListener('keydown', onKeydown)
  document.addEventListener('click', onDocClick)
  document.addEventListener('visibilitychange', onVisibility)
})
onBeforeUnmount(() => {
  stopAuto()
  document.removeEventListener('keydown', onKeydown)
  document.removeEventListener('click', onDocClick)
  document.removeEventListener('visibilitychange', onVisibility)
})
</script>

<template>
  <div class="admin-page users-page">
    <!-- 页头 -->
    <header class="users-hero a-rise">
      <div class="hero-copy">
        <div class="hero-eyebrow"><span class="hero-pulse"></span> USER OPERATIONS</div>
        <h1 class="a-title">用户管理</h1>
        <p class="hero-sub">实时查看 Neptune 用户在线状态、会员权益、卡密与设备绑定。</p>
      </div>
      <div class="hero-actions">
        <button class="hero-ghost" title="立即刷新" @click="load()">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 12a9 9 0 1 1-2.64-6.36" />
            <path d="M21 3v6h-6" />
          </svg>
          刷新
        </button>
        <button class="a-btn is-primary" @click="openAdd">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="2.2" stroke-linecap="round"><path d="M12 5v14M5 12h14" /></svg>
          添加用户
        </button>
      </div>
    </header>

    <!-- 状态概览 -->
    <section class="stat-grid a-rise" aria-label="用户状态概览">
      <button
        v-for="card in SUMMARY_CARDS"
        :key="card.key"
        class="stat-card"
        :class="[{ 'is-selected': status === card.filter }, `is-${card.key}`]"
        :aria-pressed="status === card.filter"
        @click="pickStatus(card.filter)"
      >
        <span class="stat-label">{{ card.label }}</span>
        <strong class="stat-value">{{ summary[card.key] }}</strong>
      </button>
    </section>

    <!-- 筛选条 -->
    <section class="filter-bar users-filter a-rise">
      <div class="filter-head">
        <div class="filter-title">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
            <path d="M4 6h16M7 12h10M10 18h4" />
          </svg>
          筛选用户
        </div>
        <button class="fb-link" :class="{ 'is-dim': !hasFilter }" @click="clearFilter">清空筛选</button>
      </div>

      <div class="fb-row">
        <div class="fb-field is-id">
          <input
            v-model="idQuery"
            class="fb-input"
            placeholder="门户用户 ID（精确查询）"
            @keyup.enter="search"
          />
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"
               style="flex:none;color:var(--a-ink-4)">
            <path d="M4 7h16M4 12h10M4 17h6" />
          </svg>
        </div>

        <div class="fb-field is-grow">
          <svg class="fb-icon" width="14" height="14" viewBox="0 0 24 24" fill="none"
               stroke="currentColor" stroke-width="2" stroke-linecap="round">
            <circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5" />
          </svg>
          <input
            v-model="keyword"
            class="fb-input"
            placeholder="搜索用户名、卡号、IP 或机器码"
            @keyup.enter="search"
          />
          <button v-if="keyword" class="fb-clear" @click="keyword = ''">
            <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round">
              <path d="M18 6L6 18M6 6l12 12" />
            </svg>
          </button>
        </div>

        <FilterSelect v-model="status" class="fb-status-select" :options="userStatusOptions" aria-label="用户状态" @change="search" />

        <button class="fb-btn" :class="{ 'is-on': showAdvanced }" @click="showAdvanced = !showAdvanced">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="2" stroke-linecap="round">
            <path d="M4 6h16M7 12h10M10 18h4" />
          </svg>
          高级筛选
        </button>
      </div>

      <!-- 第二行：高级筛选展开 -->
      <Transition name="adv-slide">
        <div v-if="showAdvanced" class="fb-row is-adv">
          <div class="fb-date">
            <input v-model="adv.name" class="fb-input" placeholder="用户名" @keyup.enter="search" />
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2" />
              <circle cx="12" cy="7" r="4" />
            </svg>
          </div>

          <div class="fb-date">
            <input v-model="adv.card" class="fb-input" placeholder="卡密名称或卡号" @keyup.enter="search" />
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M3 8a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2 2 2 0 0 0 0 4 2 2 0 0 0 0 4 2 2 0 0 1-2 2H5a2 2 0 0 1-2-2 2 2 0 0 0 0-4 2 2 0 0 0 0-4z" />
              <path d="M13 6v2M13 11v2M13 16v2" />
            </svg>
          </div>

          <div class="fb-date">
            <input v-model="adv.bind_ip" class="fb-input" placeholder="绑定 IP" @keyup.enter="search" />
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <circle cx="12" cy="12" r="9" />
              <path d="M3 12h18M12 3a15 15 0 0 1 0 18 15 15 0 0 1 0-18z" />
            </svg>
          </div>

          <div class="fb-date">
            <input v-model="adv.machine" class="fb-input" placeholder="绑定机器码" @keyup.enter="search" />
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <rect x="2" y="4" width="20" height="13" rx="2" />
              <path d="M8 21h8M12 17v4" />
            </svg>
          </div>

          <div class="fb-date">
            <input v-model="adv.login_ip" class="fb-input" placeholder="最近登录 IP" @keyup.enter="search" />
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <circle cx="12" cy="12" r="9" />
              <path d="M12 7v5l3 2" />
            </svg>
          </div>

          <div class="fb-date">
            <input v-model="adv.reg_from" class="fb-input" type="date" />
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <rect x="3" y="5" width="18" height="16" rx="2" />
              <path d="M8 3v4M16 3v4M3 11h18" />
            </svg>
          </div>

          <div class="fb-date">
            <input v-model="adv.reg_to" class="fb-input" type="date" />
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <rect x="3" y="5" width="18" height="16" rx="2" />
              <path d="M8 3v4M16 3v4M3 11h18" />
            </svg>
          </div>

          <button class="a-btn is-primary is-sm" style="height:36px" @click="search">查询</button>
        </div>
      </Transition>
    </section>

    <!-- 用户列表 -->
    <section class="users-table-card a-rise">
      <div class="table-toolbar">
        <div class="table-heading">
          <div>
            <h2 class="table-title">用户列表</h2>
            <p class="table-sub">{{ hasFilter ? '当前筛选结果' : '全部注册用户' }} · 共 {{ total }} 位</p>
          </div>
          <div class="table-legend">
            <span class="legend-item"><i class="legend-dot is-online"></i>在线</span>
            <span class="legend-item"><i class="legend-dot is-offline"></i>离线</span>
          </div>
        </div>

        <div class="table-tools">
          <button class="fb-btn is-danger" title="按当前筛选条件批量封禁或加时" @click="openCardAction('filtered', 'ban')">
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 2 4 6v6c0 5 3.5 8.5 8 10 4.5-1.5 8-5 8-10V6l-8-4z" />
              <path d="m9 12 2 2 4-4" />
            </svg>
            按条件操作
          </button>

          <div class="live-indicator" title="每 8 秒静默同步一次列表；切回标签页会立刻同步">
            <span class="auto-dot is-live"></span>
            实时同步
            <em v-if="lastSyncAt">{{ lastSyncAt }}</em>
          </div>

          <div class="col-picker-wrap">
            <button class="fb-btn" :class="{ 'is-on': showColumnPicker }" @click.stop="showColumnPicker = !showColumnPicker">
              <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                   stroke-width="2" stroke-linecap="round">
                <path d="M4 6h16M4 12h16M4 18h16" />
                <circle cx="8" cy="6" r="1.6" fill="currentColor" />
                <circle cx="16" cy="12" r="1.6" fill="currentColor" />
                <circle cx="10" cy="18" r="1.6" fill="currentColor" />
              </svg>
              列
            </button>
            <Transition name="pop">
              <div v-if="showColumnPicker" class="col-panel">
                <div class="col-title">显示列</div>
                <button
                  v-for="c in COLUMNS"
                  :key="c.key"
                  class="col-item"
                  :class="{ 'is-off': !colVisible(c.key) }"
                  @click="toggleCol(c.key)"
                >
                  <span>{{ c.label }}</span>
                  <svg
                    v-if="colVisible(c.key)"
                    class="col-check"
                    width="13"
                    height="13"
                    viewBox="0 0 24 24"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="2.6"
                    stroke-linecap="round"
                    stroke-linejoin="round"
                  >
                    <path d="M20 6 9 17l-5-5" />
                  </svg>
                </button>
              </div>
            </Transition>
          </div>
        </div>
      </div>

      <div class="table-scroll">
        <table class="a-table users-table">
          <thead>
            <tr>
              <th class="sel-col">
                <input
                  type="checkbox"
                  class="row-check"
                  :checked="allPageSelected"
                  :indeterminate="somePageSelected"
                  aria-label="全选当前页"
                  @change="togglePageSelection"
                />
              </th>
              <th v-if="colVisible('username')" class="th-sort" @click="sort('username')">
                <span>用户</span>
                <svg class="sort-icon" :class="{ 'is-on': isSorted('username') }" width="10" height="10"
                     viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                  <path :d="sortIconPaths('username')[0]" />
                </svg>
              </th>
              <th v-if="colVisible('online')" class="th-sort" @click="sort('online')">
                <span>在线状态</span>
                <svg class="sort-icon" :class="{ 'is-on': isSorted('online') }" width="10" height="10"
                     viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                  <path :d="sortIconPaths('online')[0]" />
                </svg>
              </th>
              <th v-if="colVisible('status')" class="th-sort" @click="sort('status')">
                <span>会员状态</span>
                <svg class="sort-icon" :class="{ 'is-on': isSorted('status') }" width="10" height="10"
                     viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                  <path :d="sortIconPaths('status')[0]" />
                </svg>
              </th>
              <th v-if="colVisible('current_card')" class="th-sort col-card" @click="sort('card')">
                <span>当前卡密</span>
                <svg class="sort-icon" :class="{ 'is-on': isSorted('card') }" width="10" height="10"
                     viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                  <path :d="sortIconPaths('card')[0]" />
                </svg>
              </th>
              <th v-if="colVisible('max_expire')" class="th-sort" @click="sort('max_expire')">
                <span>到期时间</span>
                <svg class="sort-icon" :class="{ 'is-on': isSorted('max_expire') }" width="10" height="10"
                     viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                  <path :d="sortIconPaths('max_expire')[0]" />
                </svg>
              </th>
              <th v-if="colVisible('ip')" class="th-sort" @click="sort('login_ip')">
                <span>登录 IP</span>
                <svg class="sort-icon" :class="{ 'is-on': isSorted('login_ip') }" width="10" height="10"
                     viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                  <path :d="sortIconPaths('login_ip')[0]" />
                </svg>
              </th>
              <th v-if="colVisible('machine_code')" class="th-sort col-machine" @click="sort('machine')">
                <span>绑定设备</span>
                <svg class="sort-icon" :class="{ 'is-on': isSorted('machine') }" width="10" height="10"
                     viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                  <path :d="sortIconPaths('machine')[0]" />
                </svg>
              </th>
              <th v-if="colVisible('agents')" class="th-sort" @click="sort('agents')">
                <span>来源代理</span>
                <svg class="sort-icon" :class="{ 'is-on': isSorted('agents') }" width="10" height="10"
                     viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                  <path :d="sortIconPaths('agents')[0]" />
                </svg>
              </th>
              <th v-if="colVisible('create_time')" class="th-sort" @click="sort('create_time')">
                <span>注册时间</span>
                <svg class="sort-icon" :class="{ 'is-on': isSorted('create_time') }" width="10" height="10"
                     viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                  <path :d="sortIconPaths('create_time')[0]" />
                </svg>
              </th>
              <th class="a-col-actions">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading">
              <td :colspan="visibleCols.size + 2" class="a-td-center">加载中…</td>
            </tr>
            <tr v-else-if="!items.length">
              <td :colspan="visibleCols.size + 2">
                <div class="a-empty" style="padding: 52px 20px">
                  <div class="a-empty-art">
                    <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2" />
                      <circle cx="12" cy="7" r="4" />
                    </svg>
                  </div>
                  <p class="a-empty-title">{{ hasFilter ? '没有匹配的用户' : '还没有注册用户' }}</p>
                  <p class="a-empty-desc">
                    {{ hasFilter ? '换个条件试试，或点「清空筛选」' : '用户在 Neptune 客户端注册后会自动出现在这里' }}
                  </p>
                </div>
              </td>
            </tr>
            <tr v-for="u in items" v-else :key="u.id">
              <td class="sel-col">
                <input
                  type="checkbox"
                  class="row-check"
                  :checked="selectedIds.has(u.id)"
                  :aria-label="`选择用户 ${u.username}`"
                  @change="toggleUser(u.id)"
                />
              </td>
              <td v-if="colVisible('username')">
                <div class="user-cell" @click="openDetail(u)">
                  <span class="user-avatar" :class="{ 'is-online': u.online }">{{ (u.username || '?').slice(0, 1).toUpperCase() }}</span>
                  <div class="user-meta">
                    <span class="u-name">{{ u.username }}</span>
                    <span class="user-id">ID {{ u.id }}</span>
                  </div>
                </div>
              </td>
              <td v-if="colVisible('online')">
                <div class="online-cell" :class="{ 'is-online': u.online }">
                  <span class="online-dot"></span>
                  <div class="online-meta">
                    <span class="online-label">{{ u.online ? '在线' : '离线' }}</span>
                    <span class="online-sub">
                      {{ u.last_heartbeat ? (u.online ? '心跳 ' + relTime(u.last_heartbeat) : '最后在线 ' + relTime(u.last_heartbeat)) : '从未上线' }}
                    </span>
                  </div>
                </div>
              </td>
              <td v-if="colVisible('status')">
                <span class="a-badge" :class="cellStatus(u).cls">{{ cellStatus(u).label }}</span>
              </td>
              <td v-if="colVisible('current_card')" class="col-card">
                <div v-if="u.current_card" class="card-stack">
                  <div class="card-cell">
                    <span class="a-code-sm a-truncate" :title="u.current_card.code">{{ u.current_card.code }}</span>
                    <button class="a-copy-ico" title="复制卡号" @click.stop="copyText(u.current_card!.code)">
                      <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                           stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                        <rect x="9" y="9" width="12" height="12" rx="2" />
                        <path d="M5 15V5a2 2 0 0 1 2-2h10" />
                      </svg>
                    </button>
                  </div>
                  <span class="cell-sub">{{ u.current_card.type_name }}</span>
                </div>
                <span v-else class="a-text-xs">未充值</span>
              </td>
              <td v-if="colVisible('max_expire')">
                <div v-if="u.max_expire" class="expire-cell">
                  <span class="a-text-sm">{{ dt(u.max_expire) }}</span>
                  <span class="cell-sub" :class="{ 'is-expired': expireHint(u.max_expire) === '已过期' }">{{ expireHint(u.max_expire) }}</span>
                </div>
                <span v-else class="a-text-xs">—</span>
              </td>
              <td v-if="colVisible('ip')" class="ip-cell">
                <span class="a-code-sm">{{ ipv4Text(u.last_login_ip) }}</span>
              </td>
              <td v-if="colVisible('machine_code')" class="col-machine">
                <span v-if="u.machine_code" class="a-code-sm" :title="hwidPretty(u.machine_code)">{{ hwidShort(u.machine_code) }}</span>
                <span v-else class="a-text-xs">—</span>
              </td>
              <td v-if="colVisible('agents')">
                <div v-if="u.agents && u.agents.length" class="agent-cell">
                  <span v-for="a in u.agents" :key="a" class="a-tag is-soft">{{ a }}</span>
                </div>
                <span v-else class="a-tag is-soft">超级管理员</span>
              </td>
              <td v-if="colVisible('create_time')">
                <span class="a-text-sm">{{ dt(u.create_time) }}</span>
              </td>
              <td class="a-col-actions">
                <div class="a-row action-group">
                  <button class="a-icon-btn" title="用户权益" @click="openBenefit(u)">
                    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M12 2 4 6v6c0 5 3.5 8.5 8 10 4.5-1.5 8-5 8-10V6l-8-4z" />
                      <path d="m9 12 2 2 4-4" />
                    </svg>
                  </button>
                  <button class="a-icon-btn" title="编辑用户" @click="openEdit(u)">
                    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M12 20h9M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4 12.5-12.5z" />
                    </svg>
                  </button>
                  <button class="a-icon-btn" title="充值记录" @click="openRecords(u)">
                    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M3 12a9 9 0 1 0 2.6-6.4" />
                      <path d="M3 3v5h5" />
                      <path d="M12 8v4l3 2" />
                    </svg>
                  </button>
                  <button class="a-icon-btn" title="登录日志" @click="router.push(`/admin_panel/card-logs?user_id=${u.id}&name=${encodeURIComponent(u.username)}`)">
                    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
                      <path d="M14 2v6h6M8 13h8M8 17h5" />
                    </svg>
                  </button>
                  <button
                    v-if="u.status !== 'banned'"
                    class="a-icon-btn is-danger"
                    title="封禁账号"
                    @click="openBan(u)"
                  >
                    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <circle cx="12" cy="12" r="9" />
                      <path d="m5.6 5.6 12.8 12.8" />
                    </svg>
                  </button>
                  <button v-else class="a-icon-btn" title="解封" @click="doUnban(u)">
                    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <circle cx="12" cy="12" r="9" />
                      <path d="m8.5 12 2.5 2.5 4.5-4.5" />
                    </svg>
                  </button>
                  <button class="a-icon-btn is-danger" title="删除用户" @click="doDelete(u)">
                    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M3 6h18M8 6V4h8v2M19 6l-1 14H6L5 6" />
                    </svg>
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <!-- 底部：条数 + 翻页 -->
      <DataPagination
        :total="total"
        :page="page"
        :page-size="pageSize"
        @update:page="goPage"
        @update:page-size="setPageSize"
      />
    </section>

    <!-- ══ 底部浮动批量操作区 ══ -->
    <Transition name="float-up">
      <div v-if="selectedCount && !showCardBan && !showBan" class="float-bar">
        <span class="float-count">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
            <circle cx="12" cy="12" r="9" />
            <path d="M8 12l3 3 5-6" />
          </svg>
          已选 {{ selectedCount }} 位用户
        </span>

        <span class="float-sep"></span>

        <button class="float-btn" :disabled="selectingAll" title="选择当前筛选条件下的全部用户" @click="selectAllFiltered">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M9 11l3 3L22 4" />
            <path d="M21 12v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11" />
          </svg>
          {{ selectingAll ? '选择中…' : '全选筛选结果' }}
          <i class="float-badge">{{ total }}</i>
        </button>

        <button class="float-btn is-danger" title="按所选用户和卡密条件批量封禁" @click="openCardAction('selected', 'ban')">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <circle cx="12" cy="12" r="9" />
            <path d="m6 6 12 12" />
          </svg>
          批量封卡
          <i class="float-badge">{{ selectedCount }}</i>
        </button>

        <button class="float-btn is-accent" title="按所选用户和卡密条件批量加时" @click="openCardAction('selected', 'extend')">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <circle cx="12" cy="12" r="9" />
            <path d="M12 7v5l3 2M12 3v2M21 12h-2" />
          </svg>
          批量加时
          <i class="float-badge">{{ selectedCount }}</i>
        </button>

        <span class="float-sep"></span>

        <button class="float-clear" @click="clearSelection">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="2" stroke-linecap="round">
            <path d="M18 6L6 18M6 6l12 12" />
          </svg>
          清空
        </button>
      </div>
    </Transition>

    <!-- ══ 详情抽屉 ══ -->
    <Transition name="mask-fade">
      <div v-if="showDetail" class="a-drawer-mask">
        <aside class="a-drawer" role="dialog" aria-modal="true">
          <header class="a-drawer-head">
            <div>
              <h2 class="a-title" style="font-size:16px">{{ detail?.username || '用户详情' }}</h2>
              <p class="a-sub" style="margin-top:3px">ID {{ detail?.id }} · Neptune 注册账号</p>
            </div>
            <button class="a-icon-btn" aria-label="关闭" @click="showDetail = false">
              <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
                <path d="M18 6L6 18M6 6l12 12" />
              </svg>
            </button>
          </header>
          <div class="a-drawer-body">
            <div v-if="detailLoading" class="a-td-center">加载中…</div>
            <div v-else-if="detail?.error" class="a-note is-bad">{{ detail.error }}</div>
            <template v-else-if="detail">
              <div class="info-grid">
                <div class="info-item">
                  <span class="info-label">绑定机器码</span>
                  <span class="info-value a-code-sm hwid-cell">
                    <template v-if="detail.machine_code">
                      <span class="hwid-text" :title="detail.machine_code">{{ hwidPretty(detail.machine_code) }}</span>
                      <button class="hwid-copy" title="复制完整机器码" @click="copyText(detail.machine_code)">复制</button>
                    </template>
                    <template v-else>未绑定</template>
                  </span>
                </div>
                <div class="info-item">
                  <span class="info-label">会员状态</span>
                  <span class="info-value">
                    <span class="a-badge" :class="cellStatus(detail).cls">{{ cellStatus(detail).label }}</span>
                  </span>
                </div>
                <div class="info-item">
                  <span class="info-label">在线状态</span>
                  <span class="info-value">
                    <span class="online-pill" :class="{ 'is-online': detail.online }">
                      <i class="online-dot"></i>{{ detail.online ? '当前在线' : '当前离线' }}
                    </span>
                  </span>
                </div>
                <div class="info-item">
                  <span class="info-label">最后心跳</span>
                  <span class="info-value">{{ detail.last_heartbeat ? relTime(detail.last_heartbeat) + ' · ' + dt(detail.last_heartbeat) : '—' }}</span>
                </div>
                <div class="info-item">
                  <span class="info-label">注册时间</span>
                  <span class="info-value">{{ dt(detail.create_time) }}</span>
                </div>
                <div class="info-item">
                  <span class="info-label">注册 IP</span>
                  <span class="info-value a-code-sm">{{ ipv4Text(detail.register_ip) }}</span>
                </div>
                <div class="info-item">
                  <span class="info-label">最后登录</span>
                  <span class="info-value">{{ dt(detail.last_login_time) }}</span>
                </div>
                <div class="info-item">
                  <span class="info-label">最后登录 IP</span>
                  <span class="info-value a-code-sm">{{ ipv4Text(detail.last_login_ip) }}</span>
                </div>
              </div>

              <div>
                <h3 class="sec-title">绑卡历史（{{ detail.cards?.length || 0 }} 张）</h3>
                <div v-if="!detail.cards?.length" class="a-td-center">暂无卡密</div>
                <div v-else class="card-list">
                  <div v-for="c in detail.cards" :key="c.id" class="card-item">
                    <div class="ci-head">
                      <span class="a-code">{{ c.code }}</span>
                      <span class="a-badge" :class="c.status === 'disabled' ? 'is-bad' : (c.expire_time && new Date(c.expire_time) > new Date() ? 'is-ok' : 'is-idle')">
                        {{ c.status === 'disabled' ? '已封停' : (c.expire_time && new Date(c.expire_time) > new Date() ? '生效中' : '已过期') }}
                      </span>
                    </div>
                    <div class="ci-meta">
                      <span>{{ c.type_name }}</span>
                      <span>{{ durationText(c.duration_days, c.duration_hours) }}</span>
                      <span>代理：{{ c.agent_name }}</span>
                    </div>
                    <div class="ci-meta">
                      <span>激活 {{ dt(c.activated_time) }}</span>
                      <span>到期 {{ dt(c.expire_time) }}</span>
                    </div>
                  </div>
                </div>
              </div>
            </template>
          </div>
        </aside>
      </div>
    </Transition>

    <!-- ══ 添加用户 ══ -->
    <Transition name="mask-fade">
      <div v-if="showAdd" class="a-modal-mask">
        <div class="a-modal" role="dialog" aria-modal="true">
          <h3 class="a-modal-title">添加用户</h3>
          <label class="a-field">
            <span class="a-field-label">用户名 <i class="a-req">*</i></span>
            <input v-model="addForm.username" class="a-input" placeholder="字母、数字、下划线，3-32 位" />
          </label>
          <label class="a-field">
            <span class="a-field-label">密码 <i class="a-req">*</i></span>
            <div class="pwd-row">
              <input v-model="addForm.password" class="a-input" />
              <button class="a-btn is-ghost is-sm" @click="addForm.password = randomPwd()">随机</button>
            </div>
          </label>
          <div class="a-field">
                <span class="a-field-label">机器码</span>
                <div class="a-note">由客户端首次登录自动绑定，不需要也不能手动填写</div>
              </div>
          <label class="a-field">
            <span class="a-field-label">备注</span>
            <input v-model="addForm.remark" class="a-input" placeholder="可选" />
          </label>
          <footer class="a-modal-foot">
            <button class="a-btn is-ghost" @click="showAdd = false">取消</button>
            <button class="a-btn is-primary" :disabled="submitting" @click="doAdd">
              {{ submitting ? '创建中…' : '创建' }}
            </button>
          </footer>
        </div>
      </div>
    </Transition>

    <!-- ══ 用户权益 ══ -->
    <Transition name="mask-fade">
      <div v-if="showBenefit" class="uc-mask">
        <section class="uc-modal" role="dialog" aria-modal="true" aria-labelledby="uc-benefit-title">
          <header class="uc-head">
            <div class="uc-mark" aria-hidden="true">
              <svg width="21" height="21" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <path d="M20 12v10H4V12" /><path d="M2 7h20v5H2z" /><path d="M12 22V7" />
                <path d="M12 7H7.5a2.5 2.5 0 0 1 0-5C11 2 12 7 12 7z" />
                <path d="M12 7h4.5a2.5 2.5 0 0 0 0-5C13 2 12 7 12 7z" />
              </svg>
            </div>
            <div class="uc-heading">
              <span class="uc-eyebrow">SUPER ADMIN · USER BENEFITS</span>
              <h3 id="uc-benefit-title">用户权益 · {{ benefitTarget?.username }}</h3>
              <p>权限和软件会员各自独立到期；重复发放会从当前到期时间继续累加。</p>
            </div>
            <button class="uc-close" type="button" aria-label="关闭" @click="showBenefit = false">×</button>
          </header>

          <div class="uc-body">
            <div class="uc-grid-2">
              <section class="uc-section">
                <div class="uc-sec-head">
                  <span class="uc-sec-idx">01</span>
                  <div><h4>有效权限（包含会员继承）</h4><p>当前账号下未到期的卡密</p></div>
                </div>
                <div v-if="benefitCards.length" class="uc-list">
                  <div v-for="c in benefitCards" :key="c.id" class="uc-row">
                    <span class="a-code">{{ c.code }}</span>
                    <span class="uc-row-sub">{{ c.type_name }} · 到期 {{ dt(c.expire_time) }}</span>
                  </div>
                </div>
                <div v-else class="uc-empty">暂无有效权限</div>
              </section>
              <section class="uc-section">
                <div class="uc-sec-head">
                  <span class="uc-sec-idx">02</span>
                  <div><h4>有效软件会员</h4><p>当前账号的会员时长</p></div>
                </div>
                <div v-if="benefitCards.length" class="uc-list">
                  <div v-for="c in benefitCards" :key="'m' + c.id" class="uc-row">
                    <span class="uc-row-strong">{{ durationText(c.duration_days, c.duration_hours) }}</span>
                    <span class="uc-row-sub">到期 {{ dt(c.expire_time) }}</span>
                  </div>
                </div>
                <div v-else class="uc-empty">暂无有效会员</div>
              </section>
            </div>

            <section class="uc-section">
              <div class="uc-sec-head">
                <span class="uc-sec-idx">03</span>
                <div><h4>发放 / 续期</h4><p>选择权益类型与时长后进入加时确认</p></div>
              </div>
              <div class="uc-form-row">
                <label class="uc-field" style="flex:1">
                  <span class="uc-label">权益类型</span>
                  <select class="uc-input">
                    <option>软件会员</option>
                  </select>
                </label>
                <label class="uc-field" style="flex:1">
                  <span class="uc-label">时长（天）</span>
                  <input v-model.number="extendDays" class="uc-input" type="number" min="1" />
                </label>
                <button class="uc-btn is-primary" @click="showBenefit = false; openExtend(benefitTarget!)">
                  发放 / 续期
                </button>
              </div>
            </section>

            <div class="uc-note">
              <span class="uc-note-mark">i</span>
              <p>重复发放会从当前到期时间继续累加；权限与会员各自独立到期，当前可发放权益仅软件会员。</p>
            </div>
          </div>
        </section>
      </div>
    </Transition>

    <!-- ══ 编辑用户 ══ -->
    <Transition name="mask-fade">
      <div v-if="showEdit" class="uc-mask">
        <section class="uc-modal is-narrow" role="dialog" aria-modal="true" aria-labelledby="uc-edit-title">
          <header class="uc-head">
            <div class="uc-mark" aria-hidden="true">
              <svg width="21" height="21" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <path d="M12 20h9" /><path d="M16.5 3.5a2.12 2.12 0 0 1 3 3L7 19l-4 1 1-4Z" />
              </svg>
            </div>
            <div class="uc-heading">
              <span class="uc-eyebrow">SUPER ADMIN · USER PROFILE</span>
              <h3 id="uc-edit-title">编辑用户: {{ editTarget?.username }}</h3>
              <p>修改密码、到期时间与账号状态；机器码由客户端首次登录自动绑定。</p>
            </div>
            <button class="uc-close" type="button" aria-label="关闭" @click="showEdit = false">×</button>
          </header>

          <div class="uc-body">
            <section class="uc-section">
              <div class="uc-sec-head">
                <span class="uc-sec-idx">01</span>
                <div><h4>登录凭据</h4><p>留空表示不修改密码</p></div>
              </div>
              <label class="uc-field">
                <span class="uc-label">新密码</span>
                <input v-model="editForm.password" class="uc-input" placeholder="留空则不修改密码" autocomplete="new-password" />
              </label>
              <div class="uc-field" style="margin-top: 12px">
                <span class="uc-label">机器码</span>
                <div class="uc-note is-inline">
                  <span class="uc-note-mark">i</span>
                  <p>由客户端首次登录自动绑定。要换机器请到列表点「解绑」，不要手填。</p>
                </div>
              </div>
            </section>

            <section class="uc-section">
              <div class="uc-sec-head">
                <span class="uc-sec-idx">02</span>
                <div><h4>会员与状态</h4><p>到期时间与账号状态</p></div>
              </div>
              <div class="uc-form-row">
                <label class="uc-field" style="flex:1">
                  <span class="uc-label">到期时间</span>
                  <div class="dt-wrap">
                    <input v-model="editForm.expire_at" class="uc-input" type="datetime-local" />
                  </div>
                </label>
                <label class="uc-field" style="flex:1">
                  <span class="uc-label">状态</span>
                  <select v-model="editForm.status" class="uc-input">
                    <option value="active">正常</option>
                    <option value="banned">禁用</option>
                  </select>
                </label>
              </div>
            </section>
          </div>

          <footer class="uc-foot">
            <button class="uc-btn" type="button" @click="showEdit = false">取消</button>
            <button class="uc-btn is-primary" type="button" :disabled="submitting" @click="doEdit">
              {{ submitting ? '保存中…' : '保存修改' }}
            </button>
          </footer>
        </section>
      </div>
    </Transition>

    <!-- ══ 充值记录 ══ -->
    <Transition name="mask-fade">
      <div v-if="showRecords" class="uc-mask">
        <section class="uc-modal" role="dialog" aria-modal="true" aria-labelledby="uc-records-title">
          <header class="uc-head">
            <div class="uc-mark" aria-hidden="true">
              <svg width="21" height="21" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <path d="M4 2v20l2-1 2 1 2-1 2 1 2-1 2 1 2-1 2 1V2l-2 1-2-1-2 1-2-1-2 1-2-1-2 1-2-1z" />
                <path d="M8 8h8M8 12h8M8 16h5" />
              </svg>
            </div>
            <div class="uc-heading">
              <span class="uc-eyebrow">SUPER ADMIN · RECHARGE LEDGER</span>
              <h3 id="uc-records-title">充值记录 · {{ recordsTarget?.username }}</h3>
              <p>已消费卡密会永久失效，此处保留充值前后的账户到期时间用于追溯。</p>
            </div>
            <button class="uc-close" type="button" aria-label="关闭" @click="showRecords = false">×</button>
          </header>

          <div class="uc-body">
            <section class="uc-section">
              <div class="uc-sec-head">
                <span class="uc-sec-idx">01</span>
                <div><h4>充值流水</h4><p>共 {{ records.length }} 条</p></div>
              </div>
              <div v-if="recordsLoading" class="uc-empty">加载中…</div>
              <div v-else-if="!records.length" class="uc-empty">暂无充值记录</div>
              <div v-else class="uc-rec-list">
                <div v-for="r in records" :key="r.id" class="uc-rec">
                  <div class="uc-rec-main">
                    <span class="a-code">{{ r.code }}</span>
                    <span class="uc-pill">{{ r.type_name }}</span>
                    <span class="uc-rec-days">{{ durationText(r.duration_days, r.duration_hours) }}</span>
                  </div>
                  <div class="uc-rec-meta">
                    <span>代理 {{ r.agent_name }}</span>
                    <span>激活 {{ dt(r.activated_time) }}</span>
                    <span>到期 {{ dt(r.expire_time) }}</span>
                  </div>
                </div>
              </div>
            </section>
          </div>

          <footer class="uc-foot">
            <button class="uc-btn is-primary" type="button" @click="showRecords = false">关闭</button>
          </footer>
        </section>
      </div>
    </Transition>

    <!-- ══ 加时 ══ -->
    <Transition name="mask-fade">
      <div v-if="showExtend" class="a-modal-mask">
        <div class="a-modal" role="dialog" aria-modal="true">
          <h3 class="a-modal-title">账号加时</h3>
          <p class="a-modal-sub">{{ extendTarget?.username }}</p>
          <label class="a-field">
            <span class="a-field-label">加时天数</span>
            <input v-model.number="extendDays" class="a-input" type="number" min="1" />
            <div class="quick-row">
              <button v-for="d in [1, 3, 7, 15, 30, 90, 365]" :key="d" class="quick" @click="extendDays = d">{{ d }}</button>
            </div>
          </label>
          <label class="a-field">
            <span class="a-field-label">加时原因 <i class="a-req">*</i></span>
            <input v-model="extendReason" class="a-input" placeholder="例如：平台故障补偿" />
          </label>
          <footer class="a-modal-foot">
            <button class="a-btn is-ghost" @click="showExtend = false">取消</button>
            <button class="a-btn is-primary" :disabled="submitting" @click="doExtend">
              {{ submitting ? '处理中…' : '确认加时' }}
            </button>
          </footer>
        </div>
      </div>
    </Transition>

    <!-- ══ 封禁 ══ -->
    <Transition name="mask-fade">
      <div v-if="showBan" class="a-modal-mask">
        <div class="a-modal" role="dialog" aria-modal="true">
          <h3 class="a-modal-title">封禁账号</h3>
          <p class="a-modal-sub">{{ banTarget?.username }}</p>
          <p class="a-modal-desc">
            封禁后账号立即无法登录，客户端会提示封禁原因；卡密状态不受影响；到期后自动解封。
          </p>
          <label class="a-field">
            <span class="a-field-label">封禁原因（选填，展示给用户）</span>
            <textarea v-model="banReason" class="a-input a-textarea" rows="3"
                      placeholder="例如：违规使用 / 共享卡密"></textarea>
          </label>
          <label class="a-field">
            <span class="a-field-label">到期时间（不填为永久封禁）</span>
            <input v-model="banExpire" class="a-input" type="datetime-local" />
          </label>
          <footer class="a-modal-foot">
            <button class="a-btn is-ghost" @click="showBan = false">取消</button>
            <button class="a-btn is-danger" :disabled="submitting" @click="doBan">
              {{ submitting ? '处理中…' : '确认封禁' }}
            </button>
          </footer>
        </div>
      </div>
    </Transition>

    <!-- ══ 批量封卡 ══ -->
    <Transition name="mask-fade">
      <div v-if="showCardBan" class="card-op-mask">
        <section class="card-op-modal" role="dialog" aria-modal="true" aria-labelledby="card-op-title">
          <header class="card-op-head">
            <div class="card-op-mark" aria-hidden="true">
              <svg v-if="cardAction === 'ban'" width="21" height="21" viewBox="0 0 24 24" fill="none"
                   stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <circle cx="12" cy="12" r="9" />
                <path d="m6 6 12 12" />
              </svg>
              <svg v-else width="21" height="21" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                   stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <circle cx="12" cy="12" r="9" />
                <path d="M12 7v5l3 2M12 3v2M21 12h-2" />
              </svg>
            </div>
            <div class="card-op-heading">
              <span class="card-op-eyebrow">USER OPERATIONS · CARD BATCH</span>
              <h3 id="card-op-title">{{ cardAction === 'extend' ? '批量卡密加时' : '批量封禁卡密' }}</h3>
              <p>{{ cardAction === 'extend'
                ? '按用户范围和卡密条件筛选，预览确认后统一增加有效期'
                : '按用户范围和卡密条件筛选，预览确认后统一封禁' }}</p>
            </div>
            <button class="card-op-close" type="button" aria-label="关闭" @click="showCardBan = false">×</button>
          </header>

          <div class="card-op-body">
            <section class="card-op-section">
              <div class="card-op-section-head">
                <span class="card-op-index">01</span>
                <div><h4>操作类型</h4><p>封禁与加时共用同一套用户和卡密筛选条件</p></div>
              </div>
              <div class="card-op-mode-grid">
                <button type="button" class="card-op-mode" :class="{ 'is-on': cardAction === 'ban' }" @click="switchCardAction('ban')">
                  <span class="card-op-mode-icon is-danger">
                    <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <circle cx="12" cy="12" r="9" />
                      <path d="m6 6 12 12" />
                    </svg>
                  </span>
                  <span><strong>封禁卡密</strong><small>禁用匹配卡密并记录封禁原因</small></span>
                </button>
                <button type="button" class="card-op-mode" :class="{ 'is-on': cardAction === 'extend' }" @click="switchCardAction('extend')">
                  <span class="card-op-mode-icon is-accent">
                    <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <circle cx="12" cy="12" r="9" />
                      <path d="M12 7v5l3 2M12 3v2M21 12h-2" />
                    </svg>
                  </span>
                  <span><strong>批量加时</strong><small>为匹配卡密统一增加有效期</small></span>
                </button>
              </div>
            </section>

            <section class="card-op-section">
              <div class="card-op-section-head">
                <span class="card-op-index">02</span>
                <div><h4>作用范围</h4><p>选择本次操作覆盖的用户</p></div>
              </div>
              <div class="card-op-scope-grid">
                <button type="button" class="card-op-scope" :class="{ 'is-on': cardBanScope === 'selected' }"
                        :disabled="selectedCount === 0" @click="switchCardBanScope('selected')">
                  <span class="card-op-scope-icon">
                    <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2" />
                      <circle cx="9" cy="7" r="4" />
                      <path d="M22 21v-2a4 4 0 0 0-3-3.87M16 3.13a4 4 0 0 1 0 7.75" />
                    </svg>
                  </span>
                  <span><strong>已选用户</strong><small>当前勾选 {{ selectedCount }} 位</small></span>
                  <b>{{ selectedCount }}</b>
                </button>
                <button type="button" class="card-op-scope" :class="{ 'is-on': cardBanScope === 'filtered' }"
                        @click="switchCardBanScope('filtered')">
                  <span class="card-op-scope-icon">
                    <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M4 6h16M7 12h10M10 18h4" />
                    </svg>
                  </span>
                  <span><strong>当前筛选结果</strong><small>列表筛选共 {{ total }} 位</small></span>
                  <b>{{ total }}</b>
                </button>
              </div>
              <div v-if="cardBanScope === 'filtered'" class="card-op-reg">
                <div class="card-op-label">注册时间范围 <small>用于进一步限定目标用户</small></div>
                <div class="card-op-date-row">
                  <input v-model="cardBanFilters.reg_from" class="card-op-input" type="date" aria-label="注册开始日期" />
                  <span>至</span>
                  <input v-model="cardBanFilters.reg_to" class="card-op-input" type="date" aria-label="注册结束日期" />
                </div>
              </div>
            </section>

            <section class="card-op-section">
              <div class="card-op-section-head">
                <span class="card-op-index">03</span>
                <div><h4>卡密筛选</h4><p>不选即不限制，多个条件同时生效</p></div>
              </div>

              <div class="card-op-filter-grid">
                <div class="card-op-field">
                  <div class="card-op-label">卡密类型 <small>不选 = 全部</small></div>
                  <div class="card-op-chip-grid">
                    <label v-for="t in cardTypeOptions" :key="t.id" class="card-op-check">
                      <input type="checkbox" :value="t.id" v-model="cardBanFilters.card_type_ids" />
                      <span>{{ t.name }}</span>
                    </label>
                    <span v-if="!cardTypeOptions.length" class="card-op-empty">暂无卡密类型</span>
                  </div>
                </div>

                <div class="card-op-field">
                  <div class="card-op-label">卡密状态 <small>不选 = 全部</small></div>
                  <div class="card-op-chip-grid">
                    <label v-for="s in CARD_STATUS_OPTIONS" :key="s.value" class="card-op-check">
                      <input type="checkbox" :value="s.value" v-model="cardBanFilters.statuses" />
                      <span>{{ s.label }}</span>
                    </label>
                  </div>
                </div>

                <div class="card-op-field">
                  <div class="card-op-label">来源代理 <small>不选 = 全部</small></div>
                  <div class="card-op-chip-grid">
                    <label v-for="a in agentOptions" :key="a.id" class="card-op-check">
                      <input type="checkbox" :value="a.id" v-model="cardBanFilters.agent_ids" />
                      <span>{{ a.username }}</span>
                    </label>
                    <span v-if="!agentOptions.length" class="card-op-empty">暂无代理</span>
                  </div>
                </div>
              </div>

              <div class="card-op-divider"></div>

              <div class="card-op-date-grid">
                <label class="card-op-field">
                  <span class="card-op-label">创建从</span>
                  <input v-model="cardBanFilters.created_from" class="card-op-input" type="date" />
                </label>
                <label class="card-op-field">
                  <span class="card-op-label">创建到</span>
                  <input v-model="cardBanFilters.created_to" class="card-op-input" type="date" />
                </label>
                <label class="card-op-field">
                  <span class="card-op-label">激活从</span>
                  <input v-model="cardBanFilters.activated_from" class="card-op-input" type="date" />
                </label>
                <label class="card-op-field">
                  <span class="card-op-label">激活到</span>
                  <input v-model="cardBanFilters.activated_to" class="card-op-input" type="date" />
                </label>
                <label class="card-op-field">
                  <span class="card-op-label">到期从</span>
                  <input v-model="cardBanFilters.expire_from" class="card-op-input" type="date" />
                </label>
                <label class="card-op-field">
                  <span class="card-op-label">到期到</span>
                  <input v-model="cardBanFilters.expire_to" class="card-op-input" type="date" />
                </label>
              </div>

              <div class="card-op-inline-grid">
                <label class="card-op-field">
                  <span class="card-op-label">剩余天数</span>
                  <div class="card-op-date-row">
                    <input v-model.number="cardBanFilters.remain_min" class="card-op-input" type="number" min="0" placeholder="最少" />
                    <span>至</span>
                    <input v-model.number="cardBanFilters.remain_max" class="card-op-input" type="number" min="0" placeholder="最多" />
                  </div>
                </label>
                <label class="card-op-field">
                  <span class="card-op-label">卡号 / 机器码关键词</span>
                  <input v-model="cardBanFilters.keyword" class="card-op-input" placeholder="卡号或机器码包含…" />
                </label>
              </div>
            </section>

            <section class="card-op-section">
              <div class="card-op-section-head">
                <span class="card-op-index">04</span>
                <div><h4>{{ cardAction === 'extend' ? '加时参数' : '封禁参数' }}</h4>
                  <p>{{ cardAction === 'extend' ? '每个匹配卡密分别增加时长' : '记录本次批量封禁原因' }}</p></div>
              </div>

              <div v-if="cardAction === 'extend'" class="card-op-extend-row">
                <label class="card-op-field">
                  <span class="card-op-label">增加天数 <i class="card-op-req">*</i></span>
                  <div class="card-op-number">
                    <button type="button" aria-label="减少一天" @click="stepExtendDays(-1)">−</button>
                    <input v-model.number="cardExtendDays" type="number" min="1" max="3650" aria-label="增加天数" />
                    <button type="button" aria-label="增加一天" @click="stepExtendDays(1)">+</button>
                  </div>
                </label>
                <div class="card-op-extend-hint">
                  <strong>每个匹配卡密各增加 {{ cardExtendDays || 0 }} 天</strong>
                  <span>已过期卡从当前时间起算，未激活卡会同时激活。</span>
                </div>
              </div>

              <label class="card-op-field">
                <span class="card-op-label">{{ cardAction === 'extend' ? '加时原因' : '封禁原因' }}</span>
                <textarea v-model="cardActionReason" class="card-op-textarea" rows="2" maxlength="255"
                          :placeholder="cardAction === 'extend'
                            ? '例如：批量补偿、活动赠送、故障补时'
                            : '例如：批量风控封禁、异常注册、违规卡密'"></textarea>
                <span class="card-op-hint">{{ cardAction === 'extend'
                  ? '留空默认记录为「管理员批量加时」'
                  : '留空默认记录为「管理员批量封卡」' }}</span>
              </label>
            </section>

            <section class="card-op-preview-card" :class="cardAction === 'extend' ? 'is-extend' : 'is-ban'">
              <div class="card-op-preview-head">
                <span>PREVIEW</span>
                <strong>{{ cardAction === 'extend' ? '加时预览' : '封禁预览' }}</strong>
              </div>
              <template v-if="cardBanPreview">
                <div class="card-op-preview-grid">
                  <div><b>{{ cardBanPreview.target_users }}</b><span>目标用户</span></div>
                  <div><b>{{ cardBanPreview.cards }}</b><span>匹配卡密</span></div>
                  <div><b>{{ cardAction === 'extend' ? cardBanPreview.extendable : cardBanPreview.banable }}</b>
                    <span>{{ cardAction === 'extend' ? '可加时' : '可封禁' }}</span></div>
                  <div><b>{{ cardBanPreview.users }}</b><span>涉及用户</span></div>
                  <div v-if="cardBanPreview.skipped" class="is-warn"><b>{{ cardBanPreview.skipped }}</b><span>跳过</span></div>
                </div>
              </template>
              <p v-else class="card-op-preview-empty">调整条件后点击「预览匹配」查看影响范围</p>
            </section>
          </div>

          <div class="card-op-note">
            <span class="card-op-note-mark">i</span>
            <p v-if="cardAction === 'extend'">加时只作用于未封禁、未作废且未登录锁定的卡密；已过期卡从当前时间起算，未激活卡会同时激活。</p>
            <p v-else>封禁会跳过已封禁、已作废及登录锁定的卡密；单次最多处理 5000 张。</p>
          </div>

          <footer class="card-op-foot">
            <button class="card-op-btn is-ghost" type="button" @click="showCardBan = false">取消</button>
            <button class="card-op-btn is-ghost" type="button" :disabled="cardBanLoading" @click="previewCardAction">
              {{ cardBanLoading ? '匹配中…' : '预览匹配' }}
            </button>
            <button class="card-op-btn" :class="cardAction === 'extend' ? 'is-primary' : 'is-danger'"
                    type="button" :disabled="submitting || cardBanLoading" @click="doCardAction">
              {{ submitting ? '处理中…' : cardAction === 'extend' ? '确认加时' : '确认封禁' }}
            </button>
          </footer>
        </section>
      </div>
    </Transition>

    <!-- ══ 重置密码 ══ -->
    <Transition name="mask-fade">
      <div v-if="showPwd" class="a-modal-mask">
        <div class="a-modal" role="dialog" aria-modal="true">
          <h3 class="a-modal-title">重置用户密码</h3>
          <p class="a-modal-sub">{{ pwdTarget?.username }}</p>
          <label class="a-field">
            <span class="a-field-label">新密码 <i class="a-req">*</i></span>
            <div class="pwd-row">
              <input v-model="newPwd" class="a-input" />
              <button class="a-btn is-ghost is-sm" @click="newPwd = randomPwd()">随机</button>
            </div>
          </label>
          <p class="a-note is-info">重置后该用户所有会话会被踢下线。</p>
          <footer class="a-modal-foot">
            <button class="a-btn is-ghost" @click="showPwd = false">取消</button>
            <button class="a-btn is-primary" :disabled="submitting" @click="doResetPwd">
              {{ submitting ? '处理中…' : '确认重置' }}
            </button>
          </footer>
        </div>
      </div>
    </Transition>
  </div>
</template>

<style scoped>
.live-indicator {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 36px;
  padding: 0 11px;
  border: 1px solid var(--a-line-faint);
  border-radius: var(--radius-control);
  background: var(--a-bg-subtle);
  color: var(--a-ink-2);
  font-size: 12px;
  white-space: nowrap;
  cursor: default;
}
.live-indicator em {
  font-style: normal;
  font-size: 11px;
  color: var(--a-ink-4, #b0b0b0);
  font-variant-numeric: tabular-nums;
}
.auto-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #d4d4d8;
  flex: none;
}
.auto-dot.is-live {
  background: #22c55e;
  box-shadow: 0 0 0 3px rgba(34, 197, 94, 0.15);
}
/* ══ 筛选条 ══ */
.filter-bar {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px 14px;
  margin-bottom: 14px;
  background: var(--a-surface);
  border: 1px solid var(--a-line);
  border-radius: var(--radius-card);
  box-shadow: none;
}
.fb-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.fb-row.is-adv {
  padding-top: 10px;
  border-top: 1px solid var(--a-line-faint);
}
.fb-row.is-adv .fb-field { flex: 1 1 150px; }
.fb-date {
  position: relative;
  display: flex;
  align-items: center;
  gap: 7px;
  height: 36px;
  padding: 0 11px;
  flex: 1 1 150px;
  min-width: 132px;
  border: 1px solid var(--a-line);
  border-radius: var(--radius-control);
  background: var(--a-surface);
  transition: border-color var(--a-dur-1) var(--a-ease),
              box-shadow var(--a-dur-1) var(--a-ease);
}
.fb-date:focus-within {
  border-color: var(--a-ink-4);
  box-shadow: 0 0 0 3px rgba(24, 24, 27, 0.05);
}
.fb-date:focus-within { border-color: var(--a-ink-4); }
.fb-date input {
  flex: 1;
  min-width: 0;
  border: none;
  outline: none;
  background: transparent;
  font-size: 12.5px;
  color: var(--a-ink);
  font-family: inherit;
}
.fb-date input::-webkit-calendar-picker-indicator {
  opacity: 0.4;
  cursor: pointer;
}
.fb-date > svg {
  flex: none;
  color: var(--a-ink-4);
  pointer-events: none;
}
.fb-date .fb-input { flex: 1; min-width: 0; border: none; outline: none; background: transparent; }
.fb-field {
  display: flex;
  align-items: center;
  gap: 7px;
  height: 36px;
  padding: 0 11px;
  border: 1px solid var(--a-line);
  border-radius: var(--radius-control);
  background: var(--a-surface);
  transition: border-color var(--a-dur-1) var(--a-ease),
              box-shadow var(--a-dur-1) var(--a-ease);
}
.fb-field:focus-within {
  border-color: var(--a-ink-4);
  box-shadow: 0 0 0 3px rgba(24, 24, 27, 0.05);
}
.fb-field.is-id { width: 200px; flex: none; }
.fb-field.is-grow { flex: 1; min-width: 180px; }
.fb-status-select { width: 128px; flex: none; }

.fb-input {
  flex: 1;
  min-width: 0;
  border: none;
  outline: none;
  background: transparent;
  font-size: 12.5px;
  color: var(--a-ink);
}
.fb-input::placeholder { color: var(--a-ink-4); }

.fb-icon { flex: none; color: var(--a-ink-4); }
.fb-clear {
  flex: none;
  width: 16px;
  height: 16px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  color: var(--a-ink-4);
  background: var(--a-bg-subtle);
  cursor: pointer;
}
.fb-clear:hover { background: var(--a-line); color: var(--a-ink); }


.fb-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 36px;
  padding: 0 12px;
  border: 1px solid var(--a-line);
  border-radius: var(--radius-control);
  background: var(--a-surface);
  color: var(--a-ink-2);
  font-size: 12.5px;
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
  transition: border-color var(--a-dur-1) var(--a-ease),
              background var(--a-dur-1) var(--a-ease),
              color var(--a-dur-1) var(--a-ease);
}
.fb-btn:hover { border-color: var(--a-line-strong); background: var(--a-bg-subtle); color: var(--a-ink); }
.fb-btn.is-on { border-color: var(--a-ink-4); background: var(--a-bg-subtle); color: var(--a-ink); }

.fb-link {
  flex: none;
  padding: 0 4px;
  font-size: 12.5px;
  color: var(--a-ink-2);
  cursor: pointer;
  white-space: nowrap;
  text-underline-offset: 3px;
}
.fb-link:hover { text-decoration: underline; color: var(--a-ink); }
.fb-link.is-dim { color: var(--a-ink-4); }


/* ══ 工具行 ══ */
.tool-row {
  position: relative;
  z-index: 60;              /* 必须高于 .a-table-wrap（sticky 表头 z-index:1）*/
  display: flex;
  justify-content: flex-end;
  margin-bottom: 10px;
}
.col-picker-wrap { position: relative; }
.col-panel {
  position: absolute;
  top: calc(100% + 8px);
  right: 0;
  z-index: 120;
  width: 188px;
  padding: 9px;
  border-radius: var(--radius-card);
  background: var(--a-surface);
  border: 1px solid var(--a-line);
  box-shadow: var(--a-shadow-pop);
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.col-title {
  padding: 2px 6px 9px;
  margin-bottom: 4px;
  font-size: 11.5px;
  font-weight: 500;
  color: var(--a-ink-3);
  border-bottom: 1px solid var(--a-line-faint);
}
.col-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  width: 100%;
  height: 32px;
  padding: 0 8px;
  border-radius: var(--radius-small);
  font-size: 12.5px;
  color: var(--a-ink);
  text-align: left;
  cursor: pointer;
  transition: background var(--a-dur-1) var(--a-ease);
}
.col-item:hover { background: var(--a-bg-subtle); }
.col-item.is-off { color: var(--a-ink-4); }
.col-check {
  flex: none;
  color: var(--a-ink);
}

/* ══ 表头排序 ══ */
.th-sort {
  cursor: pointer;
  user-select: none;
}
.th-sort > span { display: inline-block; }
.th-sort:hover { color: var(--a-ink-2); }
.sort-icon {
  margin-left: 4px;
  opacity: 0.55;
  vertical-align: 1px;
  color: var(--a-ink-3);
  transition: opacity var(--a-dur-1) var(--a-ease), color var(--a-dur-1) var(--a-ease);
}
.th-sort:hover .sort-icon { opacity: 0.85; color: var(--a-ink-2); }
.sort-icon.is-on { opacity: 1; color: var(--a-ink); }

/* ══ 单元格 ══ */


/* ══ 来源代理 ══ */
.agent-cell {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}
.a-tag.is-soft {
  display: inline-flex;
  align-items: center;
  padding: 2px 7px;
  border-radius: var(--radius-tiny);
  font-size: 10.5px;
  font-weight: 500;
  line-height: 1.6;
  white-space: nowrap;
  background: var(--a-bg-subtle);
  box-shadow: inset 0 0 0 1px var(--a-line);
  color: var(--a-ink-2);
}

/* ══ 表格底部 ══ */
.table-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 12px 18px;
  border-top: 1px solid var(--a-line-faint);
}
.tf-info { font-size: 12px; color: var(--a-ink-3); }
.tf-pager { display: flex; align-items: center; gap: 4px; }
.tf-btn {
  width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-control);
  border: none;
  background: transparent;
  color: var(--text-tertiary);
  cursor: pointer;
  transition: background 0.12s ease, color 0.12s ease;
}
.tf-btn:hover:not(:disabled) {
  background: var(--a-bg-subtle);
  border-color: var(--a-line-strong);
  color: var(--a-ink);
}
.tf-btn:disabled { opacity: 0.35; cursor: not-allowed; }
.tf-num {
  min-width: 30px;
  height: 30px;
  padding: 0 7px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-control);
  border: 1px solid transparent;
  background: transparent;
  font-size: var(--fs-caption);
  font-weight: 500;
  color: var(--text-tertiary);
  cursor: pointer;
  transition: background 0.12s ease, color 0.12s ease;
}
.tf-num:hover { background: var(--surface-subtle); }
.tf-num.is-active {
  background: var(--surface-sunken);
  color: var(--text-primary);
  border-color: transparent;
}

/* ══ 抽屉内 ══ */
.info-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px 18px;
  padding: 14px 16px;
  border-radius: var(--radius-card);
  background: var(--a-bg-subtle);
  box-shadow: inset 0 0 0 1px var(--a-line-faint);
}
.info-item { display: flex; flex-direction: column; gap: 4px; min-width: 0; }
.info-label { font-size: 10.5px; color: var(--a-ink-4); }
.info-value { font-size: 12px; color: var(--a-ink); word-break: break-all; }

.sec-title {
  margin: 0 0 10px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--a-ink);
  padding-bottom: 7px;
  border-bottom: 1px solid var(--a-line-faint);
}
.card-list { display: flex; flex-direction: column; gap: 8px; }
.card-item {
  padding: 11px 13px;
  border-radius: var(--radius-control);
  background: var(--a-bg-subtle);
  box-shadow: inset 0 0 0 1px var(--a-line-faint);
}
.ci-head { display: flex; align-items: center; gap: 7px; margin-bottom: 7px; flex-wrap: wrap; }
.ci-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  font-size: 11px;
  color: var(--a-ink-4);
  margin-bottom: 3px;
}

.pwd-row { display: flex; gap: 6px; }
.pwd-row .a-input { flex: 1; }
.pwd-row .a-btn { flex: none; height: 36px; }

.quick-row { display: flex; gap: 5px; margin-top: 7px; flex-wrap: wrap; }
.quick {
  flex: 1;
  min-width: 38px;
  height: 26px;
  border-radius: var(--radius-small);
  background: var(--a-bg-subtle);
  color: var(--a-ink-3);
  font-size: 11px;
  cursor: pointer;
  transition: background var(--a-dur-1) var(--a-ease), color var(--a-dur-1) var(--a-ease);
}
.quick:hover { background: var(--a-line); color: var(--a-ink); }

/* ══ 用户弹窗：新增总代理风格 ══ */
.uc-mask {
  position: fixed;
  inset: 0;
  z-index: 60;
  display: grid;
  place-items: center;
  padding: 20px;
  overflow-y: auto;
  background: rgba(15, 23, 42, .48);
  backdrop-filter: blur(5px);
}
.uc-modal {
  width: min(760px, calc(100vw - 32px));
  max-width: 760px;
  max-height: calc(100vh - 40px);
  overflow: auto;
  border-radius: 18px;
  background: var(--bg-container);
  border: 1px solid color-mix(in srgb, var(--border) 72%, transparent);
  box-shadow: 0 28px 90px rgba(15, 23, 42, .25);
}
.uc-modal.is-narrow { width: min(640px, calc(100vw - 32px)); max-width: 640px; }
.uc-head {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 21px 25px;
  border-bottom: 1px solid var(--border-subtle);
  background: linear-gradient(115deg, var(--bg-container), color-mix(in srgb, var(--primary) 5%, var(--bg-container)));
}
.uc-mark {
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
.uc-heading { min-width: 0; }
.uc-eyebrow { color: var(--text-tertiary); font: 650 9px/1.4 var(--font-mono, monospace); letter-spacing: .12em; }
.uc-heading h3 { margin: 3px 0 2px; color: var(--text-primary); font-size: 19px; font-weight: 650; letter-spacing: -.25px; }
.uc-heading p { margin: 0; color: var(--text-tertiary); font-size: 11.5px; }
.uc-close {
  display: grid;
  flex: none;
  width: 30px;
  height: 30px;
  margin-left: auto;
  place-items: center;
  border: 1px solid var(--border-subtle);
  border-radius: 9px;
  background: transparent;
  color: var(--text-tertiary);
  font-size: 21px;
  line-height: 1;
  cursor: pointer;
}
.uc-close:hover { background: var(--bg-layout); color: var(--text-primary); }
.uc-body { display: flex; flex-direction: column; gap: 14px; padding: 21px 25px 18px; }
.uc-grid-2 { display: grid; grid-template-columns: 1fr 1fr; gap: 14px; }
.uc-section { min-width: 0; padding: 14px 16px; border: 1px solid var(--border-subtle); border-radius: 12px; background: var(--bg-container); }
.uc-sec-head { display: flex; align-items: center; gap: 10px; margin-bottom: 12px; }
.uc-sec-idx {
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
.uc-sec-head h4 { margin: 0; color: var(--text-primary); font-size: 13px; font-weight: 650; }
.uc-sec-head p { margin: 3px 0 0; color: var(--text-tertiary); font-size: 10.5px; }
.uc-list { display: flex; flex-direction: column; gap: 6px; }
.uc-row {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 8px 10px;
  border: 1px solid var(--border-subtle);
  border-radius: 9px;
  background: var(--bg-layout);
}
.uc-row-sub { font-size: 11px; color: var(--text-tertiary); }
.uc-row-strong { font-size: 13px; font-weight: 650; color: var(--text-primary); }
.uc-empty { padding: 12px 0; color: var(--text-tertiary); font-size: 12px; text-align: center; }
.uc-form-row { display: flex; gap: 12px; align-items: flex-end; flex-wrap: wrap; }
.uc-field { display: flex; flex-direction: column; gap: 6px; min-width: 0; }
.uc-label { font-size: 11px; font-weight: 600; color: var(--text-secondary); }
.uc-input {
  width: 100%;
  height: 39px;
  padding: 0 11px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: var(--bg-container);
  color: var(--text-primary);
  font-size: 12px;
}
.uc-input:focus { outline: none; border-color: var(--primary); box-shadow: 0 0 0 3px color-mix(in srgb, var(--primary) 12%, transparent); }
.uc-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-height: 36px;
  padding: 0 14px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: var(--bg-container);
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
}
.uc-btn:hover { background: var(--bg-layout); color: var(--text-primary); }
.uc-btn.is-primary { border-color: transparent; background: var(--primary); color: var(--btn-primary-text, #fff); }
.uc-btn.is-primary:hover { background: var(--primary-hover, var(--primary)); color: var(--btn-primary-text, #fff); }
.uc-btn:disabled { opacity: .48; cursor: not-allowed; }
.uc-note {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  padding: 10px 12px;
  border: 1px solid var(--border-subtle);
  border-radius: 10px;
  background: var(--bg-layout);
}
.uc-note p { margin: 0; color: var(--text-secondary); font-size: 11px; line-height: 1.55; }
.uc-note-mark {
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
.uc-foot { display: flex; justify-content: flex-end; gap: 8px; padding: 13px 25px 17px; border-top: 1px solid var(--border-subtle); }
.uc-rec-list { display: flex; flex-direction: column; gap: 8px; max-height: 360px; overflow-y: auto; }
.uc-rec { padding: 11px 13px; border: 1px solid var(--border-subtle); border-radius: 10px; background: var(--bg-layout); }
.uc-rec-main { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-bottom: 6px; }
.uc-rec-days { margin-left: auto; font-size: 12px; font-weight: 650; color: var(--primary); }
.uc-rec-meta { display: flex; flex-wrap: wrap; gap: 14px; font-size: 11px; color: var(--text-tertiary); }
.uc-pill { padding: 1px 8px; border-radius: 999px; background: color-mix(in srgb, var(--primary) 10%, transparent); color: var(--primary); font-size: 10px; font-weight: 600; }

.dt-wrap { position: relative; }
.dt-wrap input::-webkit-calendar-picker-indicator { opacity: .45; cursor: pointer; }
.a-modal-desc {
  margin: 0;
  font-size: 12px;
  line-height: 1.7;
  color: var(--a-ink-3);
}

/* ══ 高级筛选滑入 ══ */
.adv-slide-enter-active, .adv-slide-leave-active {
  transition: opacity var(--a-dur-2) var(--a-ease), max-height var(--a-dur-2) var(--a-ease);
  overflow: hidden;
  max-height: 90px;
}
.adv-slide-enter-from, .adv-slide-leave-to { opacity: 0; max-height: 0; }

/* ══ 转场 ══ */
.pop-enter-active, .pop-leave-active { transition: opacity var(--a-dur-1) var(--a-ease), transform var(--a-dur-1) var(--a-ease); }
.pop-enter-from, .pop-leave-to { opacity: 0; transform: translateY(-4px); }
.mask-fade-enter-active, .mask-fade-leave-active { transition: opacity .18s ease; }
.mask-fade-enter-from, .mask-fade-leave-to { opacity: 0; }

/* ══ 响应式 ══ */
@media (max-width: 1200px) {
  .filter-bar { flex-wrap: wrap; }
  .fb-field.is-id { width: 100%; }
  .fb-field.is-grow { width: 100%; flex: 1 1 100%; }
}
@media (max-width: 768px) {
  .uc-grid-2 { grid-template-columns: 1fr; }
  .uc-form-row { flex-direction: column; align-items: stretch; }
  .uc-head { padding: 17px; }
  .uc-body { padding: 18px 17px; }
  .uc-foot { padding: 12px 17px 15px; }
  .fb-status-select { width: 128px; max-width: 100%; }
  .table-foot { flex-wrap: wrap; justify-content: center; }
  .info-grid { grid-template-columns: 1fr; }
}
/* ══ 卡密单元格：卡号 + 复制图标 同一行 ══ */
.card-cell {
  display: flex;
  flex-direction: row;
  align-items: center;
  justify-content: flex-start;
  gap: 5px;
  min-width: 0;
}
.card-cell > .a-code-sm {
  display: inline-block;
  /* 0 1 auto：只占内容宽度，不拉伸 → 复制图标紧跟在最后一个字符后面 */
  flex: 0 1 auto;
  min-width: 0;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.a-copy-ico {
  flex: 0 0 auto;
  width: 20px;
  height: 20px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-tiny);
  color: var(--text-tertiary);
  opacity: 0.32;                       /* 常驻淡显示，随时可点 */
  cursor: pointer;
  transition: opacity var(--dur) var(--ease-standard), background var(--dur) var(--ease-standard),
              color var(--dur) var(--ease-standard);
}
.a-table tbody tr:hover .a-copy-ico { opacity: 0.75; }
.a-copy-ico:hover {
  opacity: 1;
  background: var(--bg-muted);
  color: var(--text-primary);
}
/* 用户名：正常字重，靠深色区分 */
.u-name {
  font-weight: 400;
  color: var(--text-primary);
}
/* ══ 重写后的用户管理页 ══ */
.users-page {
  display: flex;
  flex-direction: column;
  gap: 18px;
}
.users-hero {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 18px;
  padding: 4px 2px 0;
}
.hero-copy { min-width: 0; }
.hero-eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  margin-bottom: 8px;
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.14em;
  color: var(--a-ink-4);
}
.hero-pulse {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--a-success);
  box-shadow: 0 0 0 3px var(--a-success-soft);
}
.hero-sub {
  margin: 7px 0 0;
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--a-ink-3);
}
.hero-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
}
.hero-ghost {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 36px;
  padding: 0 13px;
  border: 1px solid var(--a-line);
  border-radius: var(--radius-control);
  background: var(--a-surface);
  color: var(--a-ink-2);
  font: inherit;
  font-size: 12.5px;
  font-weight: 500;
  cursor: pointer;
  transition: border-color var(--a-dur-1) var(--a-ease),
              background var(--a-dur-1) var(--a-ease),
              color var(--a-dur-1) var(--a-ease);
}
.hero-ghost:hover {
  border-color: var(--a-line-strong);
  background: var(--a-bg-subtle);
  color: var(--a-ink);
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  overflow: hidden;
  border: 1px solid var(--a-line);
  border-radius: var(--radius-card);
  background: var(--a-surface);
}
.stat-card {
  --stat-color: var(--a-ink-2);
  display: flex;
  min-width: 0;
  min-height: 72px;
  flex-direction: column;
  align-items: flex-start;
  justify-content: center;
  gap: 7px;
  padding: 12px 16px;
  border: 0;
  border-right: 1px solid var(--a-line-faint);
  background: transparent;
  color: var(--a-ink);
  font: inherit;
  text-align: left;
  cursor: pointer;
  transition: background var(--a-dur-1) var(--a-ease), color var(--a-dur-1) var(--a-ease);
}
.stat-card:last-child { border-right: 0; }
.stat-card:hover { background: var(--a-bg-subtle); }
.stat-card.is-selected { background: var(--a-bg-subtle); box-shadow: inset 0 -2px var(--stat-color); }
.stat-card.is-online { --stat-color: var(--a-success); }
.stat-card.is-active { --stat-color: var(--a-accent); }
.stat-card.is-expired { --stat-color: var(--a-warning); }
.stat-card.is-banned { --stat-color: var(--a-danger); }
.stat-label {
  color: var(--a-ink-3);
  font-size: 11.5px;
  line-height: 1.2;
}
.stat-value {
  color: var(--a-ink);
  font-size: 21px;
  line-height: 1;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.stat-card.is-selected .stat-label,
.stat-card.is-selected .stat-value { color: var(--stat-color); }

.users-filter {
  margin-bottom: 0;
  padding: 14px 16px;
  gap: 12px;
}
.filter-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.filter-title {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--a-ink);
}
.filter-title svg { color: var(--a-ink-4); }
.users-filter .fb-link { font-size: 12px; }

.users-table-card {
  background: var(--a-surface);
  border: 1px solid var(--a-line);
  border-radius: var(--radius-card);
  overflow: hidden;
}
.table-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 16px 18px 14px;
}
.table-heading {
  display: flex;
  align-items: center;
  gap: 18px;
  min-width: 0;
}
.table-title {
  margin: 0;
  font-size: 14px;
  font-weight: 650;
  color: var(--a-ink);
  letter-spacing: -0.01em;
}
.table-sub {
  margin: 4px 0 0;
  font-size: 11.5px;
  color: var(--a-ink-4);
}
.table-legend {
  display: flex;
  align-items: center;
  gap: 12px;
  padding-left: 16px;
  border-left: 1px solid var(--a-line-faint);
}
.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 11px;
  color: var(--a-ink-3);
  white-space: nowrap;
}
.legend-dot { width: 6px; height: 6px; border-radius: 50%; }
.legend-dot.is-online {
  background: var(--a-success);
  box-shadow: 0 0 0 3px var(--a-success-soft);
}
.legend-dot.is-offline { background: var(--a-ink-4); }
.table-tools {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
}
.table-scroll {
  overflow-x: auto;
  border-top: 1px solid var(--a-line-faint);
}
.users-table { min-width: 1080px; }
.users-table thead th { height: 40px; }
.users-table tbody td { height: 58px; }
/* 操作列标题与按钮居中（全局 .a-col-actions 默认右对齐） */
.users-table .a-col-actions { text-align: center; }
.users-table .a-col-actions .a-row { justify-content: center; }
.users-table .sel-col {
  width: 38px;
  max-width: 38px;
  padding-left: 14px;
  padding-right: 4px;
  text-align: center;
}
.users-table .col-card { width: 174px; max-width: 174px; }
.users-table .col-machine { width: 164px; max-width: 164px; }
.users-table .ip-cell { white-space: nowrap; }
.row-check {
  width: 15px;
  height: 15px;
  accent-color: var(--a-danger);
  cursor: pointer;
  vertical-align: middle;
}

/* ── 底部浮动批量操作区 ───────────────────────────────────── */
.float-bar {
  position: fixed;
  left: 50%;
  bottom: 32px;
  transform: translateX(-50%);
  z-index: 60;
  display: flex;
  align-items: center;
  gap: 6px;
  max-width: calc(100vw - 24px);
  padding: 8px 10px;
  overflow-x: auto;
  scrollbar-width: none;
  border-radius: var(--radius-card);
  border: 1px solid var(--border);
  background: color-mix(in srgb, var(--bg-container) 94%, transparent);
  backdrop-filter: none;
  box-shadow: var(--shadow-pop-lg);
  white-space: nowrap;
}
.float-bar::-webkit-scrollbar { display: none; }

.float-count {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 0 8px;
  font-size: var(--fs-caption);
  font-weight: 500;
  color: var(--text-primary);
}
.float-count svg { color: var(--accent-blue); }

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
.float-btn.is-danger { color: var(--danger-text-bright); }
.float-btn.is-danger:hover {
  background: var(--surface-tint-danger);
  color: var(--danger-text);
}
.float-btn.is-accent { color: var(--primary); }
.float-btn.is-accent:hover {
  background: color-mix(in srgb, var(--primary) 10%, transparent);
  color: var(--primary);
}
.float-btn:disabled,
.float-btn:disabled:hover {
  background: transparent;
  color: var(--text-tertiary);
  cursor: not-allowed;
  opacity: .48;
}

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

/* ── 移动端批量操作条：铺满屏宽、按钮两列换行 ────────────── */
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
    overflow-x: visible;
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

.float-up-enter-active,
.float-up-leave-active {
  transition: all var(--dur) var(--ease-standard);
}
.float-up-enter-from,
.float-up-leave-to {
  opacity: 0;
  transform: translate(-50%, 16px);
}

.fb-btn.is-danger {
  color: var(--a-danger);
  border-color: var(--a-danger);
  background: var(--a-danger-soft);
}
.fb-btn.is-danger:hover {
  color: var(--a-danger);
  border-color: var(--a-danger);
  background: var(--a-danger-soft);
}

/* ── 批量卡密操作弹窗 ───────────────────────────────────── */
.card-op-mask {
  position: fixed;
  inset: 0;
  z-index: 60;
  display: grid;
  place-items: center;
  padding: 20px;
  overflow-y: auto;
  background: rgba(15, 23, 42, .48);
  backdrop-filter: blur(5px);
}
.card-op-modal {
  width: min(900px, calc(100vw - 32px));
  max-height: calc(100vh - 40px);
  overflow: auto;
  border-radius: 18px;
  border: 1px solid color-mix(in srgb, var(--border) 72%, transparent);
  background: var(--bg-container);
  box-shadow: 0 28px 90px rgba(15, 23, 42, .25);
}
.card-op-head {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 21px 25px;
  border-bottom: 1px solid var(--border-subtle);
  background: linear-gradient(115deg, var(--bg-container), color-mix(in srgb, var(--primary) 5%, var(--bg-container)));
}
.card-op-mark {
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
.card-op-heading { min-width: 0; }
.card-op-eyebrow {
  color: var(--text-tertiary);
  font: 650 9px/1.4 var(--font-mono, monospace);
  letter-spacing: .12em;
}
.card-op-heading h3 {
  margin: 3px 0 2px;
  color: var(--text-primary);
  font-size: 19px;
  font-weight: 650;
  letter-spacing: -.25px;
}
.card-op-heading p {
  margin: 0;
  color: var(--text-tertiary);
  font-size: 11.5px;
}
.card-op-close {
  display: grid;
  flex: none;
  width: 30px;
  height: 30px;
  margin-left: auto;
  place-items: center;
  border: 1px solid var(--border-subtle);
  border-radius: 9px;
  color: var(--text-tertiary);
  font-size: 21px;
  line-height: 1;
  cursor: pointer;
}
.card-op-close:hover {
  background: var(--bg-layout);
  color: var(--text-primary);
}
.card-op-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 21px 25px 18px;
}
.card-op-section {
  min-width: 0;
  padding: 14px;
  border: 1px solid var(--border-subtle);
  border-radius: 12px;
  background: var(--bg-container);
}
.card-op-section-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 13px;
}
.card-op-index {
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
.card-op-section-head h4 {
  margin: 0;
  color: var(--text-primary);
  font-size: 12px;
  font-weight: 650;
}
.card-op-section-head p {
  margin: 3px 0 0;
  color: var(--text-tertiary);
  font-size: 10px;
}
.card-op-mode-grid,
.card-op-scope-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.card-op-mode,
.card-op-scope {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  padding: 12px;
  border: 1px solid var(--border-subtle);
  border-radius: 11px;
  background: var(--bg-layout);
  text-align: left;
  cursor: pointer;
  transition: border-color .14s ease, background .14s ease, box-shadow .14s ease;
}
.card-op-mode:hover,
.card-op-scope:hover:not(:disabled) {
  border-color: color-mix(in srgb, var(--primary) 32%, var(--border));
}
.card-op-mode.is-on,
.card-op-scope.is-on {
  border-color: var(--primary);
  background: color-mix(in srgb, var(--primary) 6%, var(--bg-container));
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--primary) 18%, transparent);
}
.card-op-mode:disabled,
.card-op-scope:disabled {
  opacity: .45;
  cursor: not-allowed;
}
.card-op-mode-icon,
.card-op-scope-icon {
  display: grid;
  flex: none;
  width: 34px;
  height: 34px;
  place-items: center;
  border: 1px solid var(--border-subtle);
  border-radius: 10px;
  background: var(--bg-container);
  color: var(--text-secondary);
}
.card-op-mode-icon.is-danger {
  border-color: color-mix(in srgb, var(--danger) 18%, var(--border));
  background: var(--surface-tint-danger);
  color: var(--danger-text);
}
.card-op-mode-icon.is-accent {
  border-color: color-mix(in srgb, var(--primary) 18%, var(--border));
  background: color-mix(in srgb, var(--primary) 9%, transparent);
  color: var(--primary);
}
.card-op-mode > span:last-child,
.card-op-scope > span:nth-child(2) {
  display: grid;
  gap: 3px;
  min-width: 0;
}
.card-op-mode strong,
.card-op-scope strong {
  color: var(--text-primary);
  font-size: 12px;
  font-weight: 650;
}
.card-op-mode small,
.card-op-scope small {
  color: var(--text-tertiary);
  font-size: 10px;
  line-height: 1.4;
}
.card-op-scope b {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  min-width: 24px;
  height: 24px;
  margin-left: auto;
  padding: 0 6px;
  border: 1px solid var(--border-subtle);
  border-radius: 999px;
  background: var(--bg-container);
  color: var(--text-secondary);
  font-size: 11px;
  font-weight: 650;
}
.card-op-reg {
  display: grid;
  gap: 7px;
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px solid var(--border-subtle);
}
.card-op-label {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--text-secondary);
  font-size: 11px;
  font-weight: 600;
}
.card-op-label small {
  color: var(--text-tertiary);
  font-size: 10px;
  font-weight: 400;
}
.card-op-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.card-op-input {
  width: 100%;
  height: 38px;
  padding: 0 10px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: var(--bg-container);
  color: var(--text-primary);
  font-size: 12px;
  outline: none;
  transition: border-color .14s ease, box-shadow .14s ease;
}
.card-op-input:focus {
  border-color: var(--primary);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--primary) 12%, transparent);
}
.card-op-date-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.card-op-date-row > span {
  flex: none;
  color: var(--text-tertiary);
  font-size: 11px;
}
.card-op-date-row .card-op-input { flex: 1; min-width: 0; }
.card-op-filter-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px 16px;
}
.card-op-chip-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
  max-height: 104px;
  overflow-y: auto;
  padding: 2px;
}
.card-op-check {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 9px;
  border: 1px solid var(--border-subtle);
  border-radius: 8px;
  background: var(--bg-layout);
  color: var(--text-secondary);
  font-size: 11px;
  cursor: pointer;
  transition: border-color .14s ease, background .14s ease, color .14s ease;
}
.card-op-check:has(input:checked) {
  border-color: var(--primary);
  background: color-mix(in srgb, var(--primary) 7%, var(--bg-container));
  color: var(--primary);
}
.card-op-check input { accent-color: var(--primary); }
.card-op-empty {
  color: var(--text-tertiary);
  font-size: 11px;
}
.card-op-divider {
  height: 1px;
  margin: 14px 0;
  background: var(--border-subtle);
}
.card-op-date-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px 12px;
}
.card-op-inline-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  margin-top: 12px;
}
.card-op-extend-row {
  display: grid;
  grid-template-columns: 200px minmax(0, 1fr);
  gap: 14px;
  align-items: end;
  margin-bottom: 14px;
  padding: 12px;
  border: 1px solid color-mix(in srgb, var(--primary) 15%, var(--border));
  border-radius: 11px;
  background: color-mix(in srgb, var(--primary) 4%, var(--bg-container));
}
.card-op-extend-hint {
  display: grid;
  gap: 4px;
  padding-bottom: 2px;
}
.card-op-extend-hint strong {
  color: var(--primary);
  font-size: 12px;
  font-weight: 650;
}
.card-op-extend-hint span {
  color: var(--text-tertiary);
  font-size: 10px;
  line-height: 1.5;
}
.card-op-number {
  display: flex;
  align-items: center;
  height: 38px;
  overflow: hidden;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: var(--bg-container);
}
.card-op-number:focus-within {
  border-color: var(--primary);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--primary) 12%, transparent);
}
.card-op-number button {
  flex: none;
  width: 34px;
  height: 100%;
  border: 0;
  background: transparent;
  color: var(--text-secondary);
  font-size: 16px;
  cursor: pointer;
}
.card-op-number button:hover {
  background: var(--bg-layout);
  color: var(--text-primary);
}
.card-op-number input {
  flex: 1;
  min-width: 0;
  height: 100%;
  border: 0;
  background: transparent;
  color: var(--text-primary);
  font-size: 13px;
  font-weight: 650;
  text-align: center;
  outline: none;
  appearance: textfield;
}
.card-op-number input::-webkit-outer-spin-button,
.card-op-number input::-webkit-inner-spin-button {
  -webkit-appearance: none;
  margin: 0;
}
.card-op-textarea {
  width: 100%;
  min-height: 68px;
  padding: 9px 10px;
  resize: vertical;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: var(--bg-container);
  color: var(--text-primary);
  font-family: inherit;
  font-size: 12px;
  line-height: 1.6;
  outline: none;
  transition: border-color .14s ease, box-shadow .14s ease;
}
.card-op-textarea:focus {
  border-color: var(--primary);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--primary) 12%, transparent);
}
.card-op-hint {
  color: var(--text-tertiary);
  font-size: 10px;
  line-height: 1.5;
}
.card-op-req {
  color: var(--danger);
  font-style: normal;
}
.card-op-preview-card {
  padding: 14px;
  border: 1px solid var(--border-subtle);
  border-radius: 12px;
}
.card-op-preview-card.is-ban {
  border-color: color-mix(in srgb, var(--danger) 18%, var(--border));
  background: color-mix(in srgb, var(--danger) 4%, var(--bg-container));
}
.card-op-preview-card.is-extend {
  border-color: color-mix(in srgb, var(--primary) 18%, var(--border));
  background: color-mix(in srgb, var(--primary) 5%, var(--bg-container));
}
.card-op-preview-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 11px;
}
.card-op-preview-head span {
  color: var(--text-tertiary);
  font: 650 9px/1.4 var(--font-mono, monospace);
  letter-spacing: .1em;
}
.card-op-preview-head strong {
  color: var(--text-primary);
  font-size: 12px;
  font-weight: 650;
}
.card-op-preview-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(110px, 1fr));
  gap: 8px;
}
.card-op-preview-grid > div {
  display: grid;
  gap: 3px;
  padding: 10px;
  border: 1px solid var(--border-subtle);
  border-radius: 9px;
  background: var(--bg-container);
}
.card-op-preview-grid b {
  color: var(--text-primary);
  font-size: 16px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.card-op-preview-grid span {
  color: var(--text-tertiary);
  font-size: 9.5px;
}
.card-op-preview-grid .is-warn b { color: var(--warning-text); }
.card-op-preview-empty {
  margin: 0;
  color: var(--text-tertiary);
  font-size: 11px;
}
.card-op-note {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  margin: 0 25px 17px;
  padding: 10px 12px;
  border: 1px solid var(--border-subtle);
  border-radius: 10px;
  background: var(--bg-layout);
}
.card-op-note-mark {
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
.card-op-note p {
  margin: 0;
  color: var(--text-secondary);
  font-size: 10px;
  line-height: 1.55;
}
.card-op-foot {
  position: sticky;
  bottom: 0;
  z-index: 2;
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  padding: 13px 25px 17px;
  border-top: 1px solid var(--border-subtle);
  background: var(--bg-container);
}
.card-op-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  min-height: 36px;
  padding: 0 14px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--bg-container);
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition: background .12s ease, color .12s ease, opacity .12s ease;
}
.card-op-btn:hover:not(:disabled) {
  background: var(--bg-layout);
  color: var(--text-primary);
}
.card-op-btn.is-ghost {
  border-color: var(--border-subtle);
  background: transparent;
}
.card-op-btn.is-primary {
  border-color: var(--primary);
  background: var(--primary);
  color: var(--btn-primary-text);
}
.card-op-btn.is-primary:hover:not(:disabled) {
  background: var(--primary-hover);
  color: var(--btn-primary-text);
}
.card-op-btn.is-danger {
  border-color: var(--danger);
  background: var(--danger);
  color: #fff;
}
.card-op-btn.is-danger:hover:not(:disabled) {
  background: color-mix(in srgb, var(--danger) 88%, #000);
  color: #fff;
}
.card-op-btn:disabled {
  opacity: .48;
  cursor: not-allowed;
}

@media (max-width: 760px) {
  .card-op-mask {
    place-items: start center;
    padding: 12px;
  }
  .card-op-modal {
    width: min(600px, calc(100vw - 24px));
    max-height: calc(100vh - 24px);
    max-height: calc(100dvh - 24px);
  }
  .card-op-head { padding: 17px; }
  .card-op-body { padding: 17px; }
  .card-op-mode-grid,
  .card-op-scope-grid { grid-template-columns: 1fr; }
  .card-op-filter-grid { grid-template-columns: 1fr; }
  .card-op-date-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .card-op-inline-grid { grid-template-columns: 1fr; }
  .card-op-extend-row { grid-template-columns: 1fr; }
  .card-op-note { margin: 0 17px 14px; }
  .card-op-foot { padding: 12px 17px 15px; }
}
@media (max-width: 520px) {
  .card-op-mark { width: 38px; height: 38px; border-radius: 11px; }
  .card-op-eyebrow { font-size: 8px; }
  .card-op-heading h3 { font-size: 16px; }
  .card-op-date-grid { grid-template-columns: 1fr; }
  .card-op-preview-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}

.user-cell {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  cursor: pointer;
}
.user-avatar {
  position: relative;
  flex: none;
  width: 32px;
  height: 32px;
  display: grid;
  place-items: center;
  border-radius: 10px;
  border: 1px solid var(--a-line-faint);
  background: var(--a-bg-subtle);
  color: var(--a-ink-2);
  font-size: 12px;
  font-weight: 650;
}
.user-avatar.is-online {
  border-color: var(--a-success-line);
  background: var(--a-success-soft);
  color: var(--a-success);
}
.user-avatar.is-online::after {
  content: '';
  position: absolute;
  right: -2px;
  bottom: -2px;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--a-success);
  border: 2px solid var(--a-surface);
}
.user-meta {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.users-table .u-name { font-weight: 500; }
.user-id {
  font-size: 10.5px;
  color: var(--a-ink-4);
  font-variant-numeric: tabular-nums;
}
.online-cell {
  display: flex;
  align-items: flex-start;
  gap: 8px;
}
.online-dot {
  flex: none;
  width: 7px;
  height: 7px;
  margin-top: 5px;
  border-radius: 50%;
  background: var(--a-ink-4);
}
.online-cell.is-online .online-dot {
  background: var(--a-success);
  box-shadow: 0 0 0 3px var(--a-success-soft);
}
.online-meta {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.online-label {
  font-size: 12px;
  font-weight: 550;
  color: var(--a-ink-2);
}
.online-cell.is-online .online-label { color: var(--a-success); }
.online-pill {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
  color: var(--a-ink-3);
}
.online-pill .online-dot { margin-top: 0; }
.online-pill.is-online { color: var(--a-success); }
.online-pill.is-online .online-dot {
  background: var(--a-success);
  box-shadow: 0 0 0 3px var(--a-success-soft);
}
.online-sub,
.cell-sub {
  font-size: 10.5px;
  color: var(--a-ink-4);
}
.cell-sub.is-expired { color: var(--a-danger); }
.card-stack,
.expire-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.action-group { flex-wrap: nowrap; }

@media (max-width: 900px) {
  .users-hero { align-items: flex-start; flex-direction: column; }
  .table-toolbar { align-items: flex-start; flex-direction: column; }
  .table-heading { flex-wrap: wrap; gap: 10px; }
  .table-legend { padding-left: 0; border-left: none; }
  .table-tools { width: 100%; justify-content: flex-end; }
  .stat-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .stat-card:nth-child(3) { border-right: 0; }
  .stat-card:nth-child(-n+3) { border-bottom: 1px solid var(--a-line-faint); }
  .stat-card:nth-last-child(-n+3) { border-bottom: 0; }
}
@media (max-width: 640px) {
  .hero-actions { width: 100%; }
  .hero-actions > * { flex: 1; justify-content: center; }
  .stat-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .stat-card { min-height: 66px; padding: 10px 12px; }
  .stat-card:nth-child(odd) { border-right: 1px solid var(--a-line-faint); }
  .stat-card:nth-child(even) { border-right: 0; }
  .stat-card:nth-child(-n+4) { border-bottom: 1px solid var(--a-line-faint); }
  .stat-card:nth-last-child(-n+2) { border-bottom: 0; }
  .table-tools { justify-content: space-between; }
}
</style>
/* 机器码：按 8 位分组折行显示，长串也能读 */
.hwid-cell { display: flex; align-items: flex-start; gap: 6px; }
.hwid-text {
  font-family: var(--font-mono, ui-monospace, Consolas, monospace);
  letter-spacing: 0.2px;
  word-break: break-all;
  line-height: 1.6;
  max-width: 220px;
}
.hwid-copy {
  flex: none;
  font-size: 11px;
  padding: 1px 6px;
  border-radius: 4px;
  border: 1px solid var(--border-subtle, #ddd);
  background: transparent;
  cursor: pointer;
  color: var(--text-tertiary, #888);
}
.hwid-copy:hover { border-color: var(--accent, #d71345); color: var(--accent, #d71345); }