<script setup lang="ts">
import { alertDialog, confirmDialog } from '../../composables/useDialog'
import { copyWithToast } from '../../utils/clipboard'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { adminApi } from '../../api/admin'

const router = useRouter()

interface CardBrief {
  code: string
  type_name: string
  duration_days: number
  expire_time?: string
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
}

/* ── 查询状态 ── */
const items = ref<UserRow[]>([])
const total = ref(0)
const pages = ref(1)
const page = ref(1)
const pageSize = ref(20)
const loading = ref(true)

const idQuery = ref('')
const keyword = ref('')
const status = ref('')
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
  { key: 'seq', label: '#' },
  { key: 'username', label: '用户名' },
  { key: 'current_card', label: '当前卡密' },
  { key: 'ip', label: '绑定IP' },
  { key: 'machine_code', label: '绑定机器码' },
  { key: 'agents', label: '来源代理' },
  { key: 'max_expire', label: '到期时间' },
  { key: 'online', label: '在线' },
  { key: 'status', label: '状态' },
  { key: 'create_time', label: '注册时间' },
]
const visibleCols = ref<Set<string>>(
  new Set(COLUMNS.map((c) => c.key).filter((k) => k !== 'agents'))
)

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
/** 状态列只显示一个：已封停 / 在线 / 离线（不再有"正常"） */
function cellStatus(u: any): { label: string; cls: string } {
  if (u?.status === 'banned') return { label: '已封停', cls: 'is-bad' }
  return u?.online ? { label: '在线', cls: 'is-ok' } : { label: '离线', cls: 'is-idle' }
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

const pageNumbers = computed(() => {
  const tp = pages.value
  const cur = page.value
  if (tp <= 5) return Array.from({ length: tp }, (_, i) => i + 1)
  const out: number[] = []
  let start = Math.max(1, cur - 2)
  const end = Math.min(tp, start + 4)
  start = Math.max(1, end - 4)
  for (let i = start; i <= end; i++) out.push(i)
  return out
})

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

/* ── 自动刷新（状态实时）────────────────────────────────────────────
 * 8 秒一轮，只在页面可见、没有弹层、没有请求在飞的时候跑；
 * 拉到数据先算签名，和当前一样就原地不动（避免表格闪烁、hover 被重置）。
 */
const autoRefresh = ref(true)
const autoMs = 8000
const lastSyncAt = ref('')
let autoTimer: number | null = null

function rowsSignature(rows: any[]) {
  return rows
    .map((r) => [r.id, r.online ? 1 : 0, r.status, r.expire_time, r.balance, r.last_heartbeat].join('|'))
    .join(';')
}

async function silentRefresh() {
  if (!autoRefresh.value) return
  if (document.visibilityState !== 'visible') return
  if (loading.value || detailLoading.value) return
  if (showDetail.value || showAdvanced.value || showAdd.value || showColumnPicker.value) return
  if (document.activeElement && (document.activeElement as HTMLElement).closest?.('.fb-field')) return
  const before = rowsSignature(items.value)
  try {
    const res = await adminApi.get<any>('/users?' + buildQuery())
    const next: any[] = res.items || []
    const now = new Date()
    lastSyncAt.value = now.toTimeString().slice(0, 8)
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
  page.value = 1
  load()
}

function clearFilter() {
  idQuery.value = ''
  keyword.value = ''
  status.value = ''
  adv.value = { name: '', card: '', bind_ip: '', machine: '', login_ip: '', reg_from: '', reg_to: '' }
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
const LOCAL_SORT = new Set(['max_expire', 'card', 'login_ip', 'machine', 'agents', 'status'])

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
    const r = await adminApi.post<any>(`/users/${banTarget.value.id}/ban`, {
      reason: banReason.value.trim() || '管理员封停',
      expire_at: banExpire.value || null,
    })
    alertDialog(`已封停，同时失效 ${r.affected_cards} 张卡`)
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
    const r = await adminApi.post<any>(`/users/${u.id}/unban`)
    alertDialog(`已解封，恢复 ${r.affected_cards} 张卡`)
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
  <div class="admin-page">
    <!-- 页头 -->
    <header class="a-head a-rise">
      <div class="a-head-main">
        <h1 class="a-title">用户管理</h1>
      </div>
      <div class="a-head-actions">
        <button class="a-btn is-primary" @click="openAdd">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="2.2" stroke-linecap="round"><path d="M12 5v14M5 12h14" /></svg>
          添加用户
        </button>
      </div>
    </header>

    <!-- 筛选条 -->
    <div class="filter-bar a-rise">
      <!-- 第一行 -->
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

        <div class="fb-field is-select">
          <select v-model="status" class="fb-select" @change="search">
            <option value="">全部状态</option>
            <option value="active">正常</option>
            <option value="expired">已过期</option>
            <option value="banned">禁用</option>
          </select>
          <svg class="fb-chevron" width="11" height="11" viewBox="0 0 24 24" fill="none"
               stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
            <path d="m6 9 6 6 6-6" />
          </svg>
        </div>

        <button class="fb-btn" :class="{ 'is-on': showAdvanced }" @click="showAdvanced = !showAdvanced">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="2" stroke-linecap="round">
            <path d="M4 6h16M7 12h10M10 18h4" />
          </svg>
          高级筛选
        </button>

        <button class="fb-link" :class="{ 'is-dim': !hasFilter }" @click="clearFilter">清空筛选</button>
      </div>

      <!-- 第二行：高级筛选展开 -->
      <Transition name="adv-slide">
        <div v-if="showAdvanced" class="fb-row is-adv">
          <!-- 用户名 -->
          <div class="fb-date">
            <input v-model="adv.name" class="fb-input" placeholder="用户名" @keyup.enter="search" />
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2" />
              <circle cx="12" cy="7" r="4" />
            </svg>
          </div>

          <!-- 卡密名称或卡号 -->
          <div class="fb-date">
            <input v-model="adv.card" class="fb-input" placeholder="卡密名称或卡号" @keyup.enter="search" />
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M3 8a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2 2 2 0 0 0 0 4 2 2 0 0 0 0 4 2 2 0 0 1-2 2H5a2 2 0 0 1-2-2 2 2 0 0 0 0-4 2 2 0 0 0 0-4z" />
              <path d="M13 6v2M13 11v2M13 16v2" />
            </svg>
          </div>

          <!-- 绑定 IP -->
          <div class="fb-date">
            <input v-model="adv.bind_ip" class="fb-input" placeholder="绑定 IP" @keyup.enter="search" />
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <circle cx="12" cy="12" r="9" />
              <path d="M3 12h18M12 3a15 15 0 0 1 0 18 15 15 0 0 1 0-18z" />
            </svg>
          </div>

          <!-- 绑定机器码 -->
          <div class="fb-date">
            <input v-model="adv.machine" class="fb-input" placeholder="绑定机器码" @keyup.enter="search" />
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <rect x="2" y="4" width="20" height="13" rx="2" />
              <path d="M8 21h8M12 17v4" />
            </svg>
          </div>

          <!-- 最近登录 IP -->
          <div class="fb-date">
            <input v-model="adv.login_ip" class="fb-input" placeholder="最近登录 IP" @keyup.enter="search" />
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <circle cx="12" cy="12" r="9" />
              <path d="M12 7v5l3 2" />
            </svg>
          </div>

          <!-- 注册时间起 -->
          <div class="fb-date">
            <input v-model="adv.reg_from" class="fb-input" type="date" />
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <rect x="3" y="5" width="18" height="16" rx="2" />
              <path d="M8 3v4M16 3v4M3 11h18" />
            </svg>
          </div>

          <!-- 注册时间止 -->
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
    </div>

    <!-- 工具行 -->
    <div class="tool-row a-rise">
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

      <button
        class="fb-btn auto-btn"
        :class="{ 'is-on': autoRefresh }"
        :title="autoRefresh ? '每 8 秒静默同步一次列表；切回标签页会立刻同步' : '已暂停自动刷新'"
        @click="autoRefresh = !autoRefresh; autoRefresh ? startAuto() : stopAuto()"
      >
        <span class="auto-dot" :class="{ 'is-live': autoRefresh }"></span>
        实时
        <em v-if="autoRefresh && lastSyncAt">{{ lastSyncAt }}</em>
        <em v-else-if="!autoRefresh">已暂停</em>
      </button>
    </div>

    <!-- 表格 -->
    <div class="a-table-wrap a-rise">
      <table class="a-table">
        <thead>
          <tr>
            <th v-if="colVisible('seq')" class="th-sort" style="width:52px" @click="sort('id')">
              <span>#</span>
              <svg class="sort-icon" :class="{ 'is-on': isSorted('id') }" width="10" height="10"
                   viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                <path :d="sortIconPaths('id')[0]" />
              </svg>
            </th>
            <th v-if="colVisible('username')" class="th-sort" @click="sort('username')">
              <span>用户名</span>
              <svg class="sort-icon" :class="{ 'is-on': isSorted('username') }" width="10" height="10"
                   viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                <path :d="sortIconPaths('username')[0]" />
              </svg>
            </th>
            <th v-if="colVisible('current_card')" class="th-sort" @click="sort('card')">
              <span>当前卡密</span>
              <svg class="sort-icon" :class="{ 'is-on': isSorted('card') }" width="10" height="10"
                   viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                <path :d="sortIconPaths('card')[0]" />
              </svg>
            </th>
            <th v-if="colVisible('ip')" class="th-sort" @click="sort('login_ip')">
              <span>绑定IP</span>
              <svg class="sort-icon" :class="{ 'is-on': isSorted('login_ip') }" width="10" height="10"
                   viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                <path :d="sortIconPaths('login_ip')[0]" />
              </svg>
            </th>
            <th v-if="colVisible('machine_code')" class="th-sort" @click="sort('machine')">
              <span>绑定机器码</span>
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
            <th v-if="colVisible('max_expire')" class="th-sort" @click="sort('max_expire')">
              <span>到期时间</span>
              <svg class="sort-icon" :class="{ 'is-on': isSorted('max_expire') }" width="10" height="10"
                   viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                <path :d="sortIconPaths('max_expire')[0]" />
              </svg>
            </th>
            <th v-if="colVisible('status')" class="th-sort" @click="sort('status')">
              <span>状态</span>
              <svg class="sort-icon" :class="{ 'is-on': isSorted('status') }" width="10" height="10"
                   viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                <path :d="sortIconPaths('status')[0]" />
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
            <td :colspan="10" class="a-td-center">加载中…</td>
          </tr>
          <tr v-else-if="!items.length && !loading">
            <td :colspan="10">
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
            <td v-if="colVisible('seq')" class="a-num a-faint">{{ u.seq }}</td>
            <td v-if="colVisible('username')">
              <span class="u-name">{{ u.username }}</span>
            </td>
            <td v-if="colVisible('current_card')">
              <div v-if="u.current_card" class="card-cell">
                <span class="a-code-sm a-truncate" :title="u.current_card.code">{{ u.current_card.code }}</span>
                <button class="a-copy-ico" title="复制卡号" @click.stop="copyText(u.current_card!.code)">
                  <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                       stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                    <rect x="9" y="9" width="12" height="12" rx="2" />
                    <path d="M5 15V5a2 2 0 0 1 2-2h10" />
                  </svg>
                </button>
              </div>
              <span v-else class="a-text-xs">未充值</span>
            </td>
            <td v-if="colVisible('ip')">
              <span class="a-code-sm">{{ u.last_login_ip || '—' }}</span>
            </td>
            <td v-if="colVisible('machine_code')">
              <span v-if="u.machine_code" class="a-code-sm" :title="hwidPretty(u.machine_code)">{{ hwidShort(u.machine_code) }}</span>
              <span v-else class="a-text-xs">—</span>
            </td>
            <td v-if="colVisible('agents')">
              <div v-if="u.agents && u.agents.length" class="agent-cell">
                <span v-for="a in u.agents" :key="a" class="a-tag is-soft">{{ a }}</span>
              </div>
              <span v-else class="a-tag is-soft">超级管理员</span>
            </td>
            <td v-if="colVisible('max_expire')">
              <span class="a-text-sm">{{ dt(u.max_expire) }}</span>
            </td>
            <td v-if="colVisible('status')">
              <span class="a-badge" :class="cellStatus(u).cls">{{ cellStatus(u).label }}</span>
            </td>
            <td v-if="colVisible('create_time')">
              <span class="a-text-sm">{{ dt(u.create_time) }}</span>
            </td>
            <td class="a-col-actions">
              <div class="a-row">
                <!-- 盾牌：用户权益 -->
                <button class="a-icon-btn" title="用户权益" @click="openBenefit(u)">
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                       stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M12 2 4 6v6c0 5 3.5 8.5 8 10 4.5-1.5 8-5 8-10V6l-8-4z" />
                    <path d="m9 12 2 2 4-4" />
                  </svg>
                </button>

                <!-- 铅笔：编辑用户 -->
                <button class="a-icon-btn" title="编辑用户" @click="openEdit(u)">
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                       stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M12 20h9M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4 12.5-12.5z" />
                  </svg>
                </button>

                <!-- 时钟+箭头：充值记录 -->
                <button class="a-icon-btn" title="充值记录" @click="openRecords(u)">
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                       stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M3 12a9 9 0 1 0 2.6-6.4" />
                    <path d="M3 3v5h5" />
                    <path d="M12 8v4l3 2" />
                  </svg>
                </button>

                <!-- 文件：卡密日志 -->
                <button class="a-icon-btn" title="卡密日志" @click="router.push(`/admin_panel/card-logs?user_id=${u.id}&name=${encodeURIComponent(u.username)}`)">
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                       stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
                    <path d="M14 2v6h6M8 13h8M8 17h5" />
                  </svg>
                </button>

                <!-- 禁止：封禁 / 解封 -->
                <button
                  v-if="u.status !== 'banned'"
                  class="a-icon-btn is-danger"
                  title="封禁用户"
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

                <!-- 垃圾桶：删除 -->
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

      <!-- 底部：条数 + 翻页 -->
      <div class="table-foot">
        <span class="tf-info">共 {{ total }} 条，第 {{ page }}/{{ pages }} 页</span>
        <div class="tf-pager">
          <button class="tf-btn" :disabled="page === 1" title="首页" @click="goPage(1)">
            <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
              <path d="m11 17-5-5 5-5M18 17l-5-5 5-5" />
            </svg>
          </button>
          <button class="tf-btn" :disabled="page === 1" title="上一页" @click="goPage(page - 1)">
            <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
              <path d="m15 18-6-6 6-6" />
            </svg>
          </button>

          <button
            v-for="p in pageNumbers"
            :key="p"
            class="tf-num"
            :class="{ 'is-active': p === page }"
            @click="goPage(p)"
          >
            {{ p }}
          </button>

          <button class="tf-btn" :disabled="page === pages" title="下一页" @click="goPage(page + 1)">
            <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
              <path d="m9 6 6 6-6 6" />
            </svg>
          </button>
          <button class="tf-btn" :disabled="page === pages" title="末页" @click="goPage(pages)">
            <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
              <path d="m13 7 5 5-5 5M6 7l5 5-5 5" />
            </svg>
          </button>
        </div>
      </div>
    </div>

    <!-- ══ 详情抽屉 ══ -->
    <Transition name="mask-fade">
      <div v-if="showDetail" class="a-drawer-mask" @click.self="showDetail = false">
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
                  <span class="info-label">状态</span>
                  <span class="info-value">
                    <span class="a-badge" :class="cellStatus(detail).cls">{{ cellStatus(detail).label }}</span>
                  </span>
                </div>
                <div class="info-item">
                  <span class="info-label">注册时间</span>
                  <span class="info-value">{{ dt(detail.create_time) }}</span>
                </div>
                <div class="info-item">
                  <span class="info-label">注册 IP</span>
                  <span class="info-value a-code-sm">{{ detail.register_ip || '—' }}</span>
                </div>
                <div class="info-item">
                  <span class="info-label">最后登录</span>
                  <span class="info-value">{{ dt(detail.last_login_time) }}</span>
                </div>
                <div class="info-item">
                  <span class="info-label">最后登录 IP</span>
                  <span class="info-value a-code-sm">{{ detail.last_login_ip || '—' }}</span>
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
                      <span>{{ c.duration_days }} 天</span>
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
      <div v-if="showAdd" class="a-modal-mask" @click.self="showAdd = false">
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
      <div v-if="showBenefit" class="a-modal-mask" @click.self="showBenefit = false">
        <div class="a-modal is-wide" role="dialog" aria-modal="true">
          <div class="dlg-head">
            <div>
              <h3 class="a-modal-title">用户权益 · {{ benefitTarget?.username }}</h3>
              <p class="a-modal-sub" style="margin-top:4px">
                权限和软件会员各自独立到期；重复发放会从当前到期时间继续累加。
              </p>
            </div>
            <button class="a-icon-btn" aria-label="关闭" @click="showBenefit = false">
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
                <path d="M18 6L6 18M6 6l12 12" />
              </svg>
            </button>
          </div>

          <div class="two-col">
            <div class="col-box">
              <div class="col-box-title">有效权限（包含会员继承）</div>
              <div class="col-box-body">
                <template v-if="benefitCards.length">
                  <div v-for="c in benefitCards" :key="c.id" class="bc-item">
                    <span class="a-code">{{ c.code }}</span>
                    <span class="a-text-xs">{{ c.type_name }} · 到期 {{ dt(c.expire_time) }}</span>
                  </div>
                </template>
                <span v-else class="col-empty">暂无有效权限</span>
              </div>
            </div>
            <div class="col-box">
              <div class="col-box-title">有效软件会员</div>
              <div class="col-box-body">
                <template v-if="benefitCards.length">
                  <div v-for="c in benefitCards" :key="'m' + c.id" class="bc-item">
                    <span class="a-strong">{{ c.duration_days }} 天</span>
                    <span class="a-text-xs">到期 {{ dt(c.expire_time) }}</span>
                  </div>
                </template>
                <span v-else class="col-empty">暂无有效会员</span>
              </div>
            </div>
          </div>

          <div class="dlg-sec">
            <div class="dlg-sec-title">选择权益</div>
            <div class="col-box" style="min-height:56px">
              <span class="col-empty">暂无可发放权益</span>
            </div>
          </div>

          <div class="dlg-row">
            <label class="a-field" style="flex:1">
              <span class="a-field-label">权益类型</span>
              <select class="a-input">
                <option>软件会员</option>
              </select>
            </label>
            <label class="a-field" style="flex:1">
              <span class="a-field-label">时长（天）</span>
              <input v-model.number="extendDays" class="a-input" type="number" min="1" />
            </label>
            <button class="a-btn is-primary" style="height:36px;align-self:flex-end"
                    @click="showBenefit = false; openExtend(benefitTarget!)">
              发放 / 续期
            </button>
          </div>
        </div>
      </div>
    </Transition>

    <!-- ══ 编辑用户 ══ -->
    <Transition name="mask-fade">
      <div v-if="showEdit" class="a-modal-mask" @click.self="showEdit = false">
        <div class="a-modal" role="dialog" aria-modal="true" style="width:min(480px,100%)">
          <div class="dlg-head">
            <h3 class="a-modal-title">编辑用户: {{ editTarget?.username }}</h3>
            <button class="a-icon-btn" aria-label="关闭" @click="showEdit = false">
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
                <path d="M18 6L6 18M6 6l12 12" />
              </svg>
            </button>
          </div>

          <label class="a-field">
            <span class="a-field-label">新密码</span>
            <input v-model="editForm.password" class="a-input" placeholder="留空则不修改密码" />
          </label>
          <div class="a-field">
                <span class="a-field-label">机器码</span>
                <div class="a-note">由客户端首次登录自动绑定。要换机器请到列表点「解绑」，不要手填。</div>
              </div>
          <label class="a-field">
            <span class="a-field-label">到期时间</span>
            <div class="dt-wrap">
              <input v-model="editForm.expire_at" class="a-input" type="datetime-local" />
            </div>
          </label>
          <label class="a-field">
            <span class="a-field-label">状态</span>
            <select v-model="editForm.status" class="a-input">
              <option value="active">正常</option>
              <option value="banned">禁用</option>
            </select>
          </label>

          <footer class="a-modal-foot">
            <button class="a-btn is-ghost" @click="showEdit = false">取消</button>
            <button class="a-btn is-primary" :disabled="submitting" @click="doEdit">
              {{ submitting ? '保存中…' : '确定' }}
            </button>
          </footer>
        </div>
      </div>
    </Transition>

    <!-- ══ 充值记录 ══ -->
    <Transition name="mask-fade">
      <div v-if="showRecords" class="a-modal-mask" @click.self="showRecords = false">
        <div class="a-modal" role="dialog" aria-modal="true" style="width:min(560px,100%)">
          <div class="dlg-head">
            <div>
              <h3 class="a-modal-title">充值记录 · {{ recordsTarget?.username }}</h3>
              <p class="a-modal-sub" style="margin-top:4px">
                已消费卡密会永久失效，此处保留充值前后的账户到期时间用于追溯。
              </p>
            </div>
            <button class="a-icon-btn" aria-label="关闭" @click="showRecords = false">
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
                <path d="M18 6L6 18M6 6l12 12" />
              </svg>
            </button>
          </div>

          <div v-if="recordsLoading" class="a-td-center">加载中…</div>
          <div v-else-if="!records.length" class="a-empty" style="padding: 40px 20px">
            <div class="a-empty-art">
              <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                   stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round">
                <rect x="2" y="5" width="20" height="14" rx="2" />
                <path d="m2 8 10 6 10-6" />
              </svg>
            </div>
            <p class="a-empty-title">暂无充值记录</p>
          </div>
          <div v-else class="rec-list">
            <div v-for="r in records" :key="r.id" class="rec-item">
              <div class="rec-main">
                <span class="a-code">{{ r.code }}</span>
                <span class="a-badge is-ok">{{ r.type_name }}</span>
              </div>
              <div class="rec-meta">
                <span>{{ r.duration_days }} 天</span>
                <span>{{ r.agent_name }}</span>
                <span>激活 {{ dt(r.activated_time) }}</span>
                <span>到期 {{ dt(r.expire_time) }}</span>
              </div>
            </div>
          </div>
        </div>
      </div>
    </Transition>

    <!-- ══ 加时 ══ -->
    <Transition name="mask-fade">
      <div v-if="showExtend" class="a-modal-mask" @click.self="showExtend = false">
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
      <div v-if="showBan" class="a-modal-mask" @click.self="showBan = false">
        <div class="a-modal" role="dialog" aria-modal="true">
          <h3 class="a-modal-title">封禁用户</h3>
          <p class="a-modal-sub">{{ banTarget?.username }}</p>
          <p class="a-modal-desc">
            将封禁选中的 1 项。封禁后立即无法登录和使用，客户端会提示封禁原因；到期后自动解封。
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

    <!-- ══ 重置密码 ══ -->
    <Transition name="mask-fade">
      <div v-if="showPwd" class="a-modal-mask" @click.self="showPwd = false">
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
.auto-btn {
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.auto-btn em {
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
.fb-field.is-select { width: 128px; flex: none; position: relative; }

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

.fb-select {
  flex: 1;
  border: none;
  outline: none;
  background: transparent;
  font-size: 12.5px;
  color: var(--a-ink);
  cursor: pointer;
  appearance: none;
  padding-right: 14px;
}
.fb-chevron {
  position: absolute;
  right: 10px;
  color: var(--a-ink-4);
  pointer-events: none;
}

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

/* ══ 宽弹窗 ══ */
.a-modal.is-wide { width: min(760px, 100%); }
.dlg-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 14px;
}
.dlg-head .a-modal-title { flex: 1; }
.a-modal-desc {
  margin: 0;
  font-size: 12px;
  line-height: 1.7;
  color: var(--a-ink-3);
}

/* 两栏盒子 */
.two-col {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 14px;
}
.col-box {
  border: 1px solid var(--a-line);
  border-radius: var(--radius-control);
  overflow: hidden;
}
.col-box-title {
  padding: 9px 13px;
  font-size: 12px;
  font-weight: 500;
  color: var(--a-ink-2);
  background: var(--a-bg-subtle);
  border-bottom: 1px solid var(--a-line-faint);
}
.col-box-body {
  padding: 13px;
  min-height: 72px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.col-empty {
  font-size: 12px;
  color: var(--a-ink-4);
}
.bc-item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding-bottom: 8px;
  border-bottom: 1px solid var(--a-line-faint);
}
.bc-item:last-child { border-bottom: none; padding-bottom: 0; }

.dlg-sec { display: flex; flex-direction: column; gap: 8px; }
.dlg-sec-title { font-size: 12.5px; font-weight: 500; color: var(--a-ink); }
.dlg-row { display: flex; gap: 10px; align-items: flex-start; }

.dt-wrap { position: relative; }
.dt-wrap input::-webkit-calendar-picker-indicator { opacity: .45; cursor: pointer; }

/* 充值记录列表 */
.rec-list {
  display: flex;
  flex-direction: column;
  gap: 9px;
  max-height: 340px;
  overflow-y: auto;
}
.rec-item {
  padding: 11px 13px;
  border-radius: var(--radius-control);
  background: var(--a-bg-subtle);
  box-shadow: inset 0 0 0 1px var(--a-line-faint);
}
.rec-main {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
  flex-wrap: wrap;
}
.rec-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  font-size: 11px;
  color: var(--a-ink-4);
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
  .two-col { grid-template-columns: 1fr; }
  .dlg-row { flex-direction: column; }
  .fb-field.is-select { width: 100%; }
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