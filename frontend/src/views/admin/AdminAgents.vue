<script setup lang="ts">
import { alertDialog, confirmDialog } from '../../composables/useDialog'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { adminApi } from '../../api/admin'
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
  parent_id?: number | null
  parent_name?: string | null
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
const pageSize = ref(20)
const keyword = ref('')
const statusFilter = ref<'all' | 'enabled' | 'disabled'>('all')
const loading = ref(true)
const error = ref('')

const basePrice = ref(0)
const tiers = ref<TierRow[]>([])
const submitting = ref(false)

/* 新增代理：上级下拉数据 */
const parentOptions = ref<AgentRow[]>([])
async function loadParentOptions() {
  try {
    const res = await adminApi.get<{ items: AgentRow[] }>('/agents?page=1&page_size=200')
    parentOptions.value = res.items || []
  } catch {
    parentOptions.value = []
  }
}

/* 权限抽屉 */
const showPerm = ref(false)
const permAgent = ref<AgentRow | null>(null)

function openPerm(a: AgentRow) {
  permAgent.value = a
  showPerm.value = true
}

/* 新增 */
const showCreate = ref(false)
const created = ref<any>(null)
const createForm = ref({ username: '', password: '', tierLevel: 0, parentId: 0 as number })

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

/** 下拉列表：新增用升序（低→高），改折扣用降序（高→低，最高档在最上面） */
const sortedTiersAdvanced = computed(() =>
  ddMode.value === 'discount'
    ? [...tiers.value].sort((a, b) => b.level - a.level)
    : [...tiers.value].sort((a, b) => a.level - b.level)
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

/** 下一档（累计充值还差多少能升） */
function nextTier(a: AgentRow): { level: number; name: string; need: number } | null {
  const cur = tierOf(a)
  const curLevel = cur?.level ?? 0
  const sorted = [...tiers.value].sort((x, y) => x.level - y.level)
  const next = sorted.find((t) => t.level > curLevel)
  if (!next) return null
  const have = Number(a.total_recharge || 0)
  const need = Number(next.threshold) - have
  if (need <= 0) return null
  return { level: next.level, name: next.name, need }
}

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

function search() {
  page.value = 1
  load()
}

/* ══ 新增 ══ */
function openCreate() {
  const lowest = [...tiers.value].sort((a, b) => a.level - b.level)[0]
  createForm.value = {
    username: '',
    password: randomPwd(),
    tierLevel: lowest?.level ?? 0,
    parentId: 0,
  }
  loadParentOptions()
  created.value = null
  ddMode.value = ''
  showCreate.value = true
}

/** 选中的档位 */
const selectedTier = computed(() =>
  tiers.value.find((t) => t.level === createForm.value.tierLevel) || null
)

async function doCreate() {
  if (submitting.value) return
  if (!createForm.value.username.trim()) { alertDialog('请填写代理账号'); return }
  if (createForm.value.password.length < 6) { alertDialog('密码至少 6 位'); return }

  submitting.value = true
  try {
    const r = await adminApi.post<any>('/agents', {
      username: createForm.value.username.trim(),
      password: createForm.value.password,
      discount: selectedTier.value?.discount ?? 1,
    })
    created.value = r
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

function onKeydown(e: KeyboardEvent) {
  if (e.key !== 'Escape') return
  if (ddMode.value) { ddMode.value = ''; return }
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
  <div class="admin-page agent-page">
    <!-- 页头 -->
    <div class="page-bar a-rise">
      <div>
        <h1 class="page-title">代理列表</h1>
        <p class="page-desc">
          共 {{ total }} 个代理 · 基准单价 {{ price(basePrice) }}/小时
        </p>
      </div>
      <button class="btn btn-primary btn-sm" @click="openCreate">
        <span class="plus-circle">
          <svg width="9" height="9" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round">
            <path d="M12 5v14M5 12h14" />
          </svg>
        </span>
        新增代理
      </button>
    </div>

    <div v-if="error" class="err-note a-rise">{{ error }}</div>

    <!-- 工具栏 -->
    <div class="toolbar a-rise">
      <div class="tb-search">
        <svg class="tb-icon" width="14" height="14" viewBox="0 0 24 24" fill="none"
             stroke="currentColor" stroke-width="2" stroke-linecap="round">
          <circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5" />
        </svg>
        <input v-model="keyword" class="tb-input" placeholder="搜索代理账号…" @keyup.enter="search" />
        <button v-if="keyword" class="tb-clear" title="清空" @click="keyword = ''; search()">
          <svg width="10" height="10" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="2.4" stroke-linecap="round"><path d="M18 6L6 18M6 6l12 12" /></svg>
        </button>
      </div>

      <div class="tb-filter">
        <button
          v-for="f in [
            { k: 'all', label: '全部' },
            { k: 'enabled', label: '启用中' },
            { k: 'disabled', label: '已封禁' },
          ]"
          :key="f.k"
          class="tb-chip"
          :class="{ 'is-active': statusFilter === f.k }"
          @click="statusFilter = f.k as any"
        >
          {{ f.label }}
        </button>
      </div>
    </div>

    <!-- 表格 -->
    <section class="panel a-rise">
      <div class="table-wrap">
        <table class="table">
          <thead>
            <tr>
              <th>代理账号</th>
                <th style="width: 132px">上级代理</th>
              <th style="width:118px">等级</th>
              <th style="width:92px">折扣</th>
              <th style="width:112px">到手单价</th>
              <th style="width:118px">累计充值</th>
              <th style="width:110px">余额</th>
              <th style="width:76px">制卡</th>
              <th style="width:124px">状态</th>
              <th style="width:148px" class="th-op">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading"><td colspan="10" class="td-center">加载中…</td></tr>
            <tr v-else-if="!filtered.length"><td colspan="10" class="td-center">暂无代理</td></tr>

            <tr v-for="a in filtered" v-else :key="a.id">
              <!-- 账号 -->
              <td>
                <div class="cell-acc">
                  <span class="acc-name">{{ a.username }}</span>
                  <span v-if="a.must_change_pwd" class="tag is-warn">待改密</span>
                  <span v-if="a.manual_tier" class="tag is-info">手动档位</span>
                </div>
                <div class="acc-sub">
                  上限 {{ a.max_batch ?? '—' }} · {{ a.can_create_type ? '可建类型' : '仅用已有' }}
                </div>
              </td>

              <!-- 上级代理 -->
              <td>
                <span v-if="a.parent_name" class="parent-pill">{{ a.parent_name }}</span>
                <span v-else class="muted">—（超级管理员）</span>
              </td>

              <!-- 等级 -->
              <td>
                <template v-if="tierOf(a)">
                  <span class="tier-badge">L{{ tierOf(a)!.level }}</span>
                  <span class="tier-name">{{ tierOf(a)!.name }}</span>

                </template>
                <span v-else class="muted">未匹配档位</span>
              </td>

              <!-- 折扣 -->
              <td><span class="pill">{{ discountText(a.discount) }}</span></td>

              <!-- 到手单价 -->
              <td class="num strong">{{ price(payPrice(a.discount)) }}</td>

              <!-- 累计充值 -->
              <td>
                <div class="num">{{ money(a.total_recharge) }}</div>
                <div v-if="nextTier(a)" class="acc-sub">
                  再充 {{ money(nextTier(a)!.need) }} 升 L{{ nextTier(a)!.level }}
                </div>
              </td>

              <!-- 余额 -->
              <td class="num">{{ money(a.balance) }}</td>

              <!-- 制卡 -->
              <td class="num muted">{{ a.cards_total ?? 0 }}</td>

              <!-- 状态 -->
              <td>
                <span class="badge" :class="a.enabled === 1 ? 'is-ok' : 'is-off'">
                  {{ a.enabled === 1 ? '启用中' : '已封禁' }}
                </span>
                <div class="acc-sub">{{ dt(a.last_login_time) }} · {{ a.last_login_ip || '—' }}</div>
              </td>

              <!-- 操作 -->
              <td class="td-op">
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
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <div v-if="total > pageSize" class="pager">
        <span class="pager-info">共 {{ total }} 条</span>
        <div class="pager-btns">
          <button class="pager-btn" :disabled="page === 1" @click="page--; load(false)">‹</button>
          <span class="pager-current">{{ page }}</span>
          <button class="pager-btn" :disabled="page * pageSize >= total" @click="page++; load(false)">›</button>
        </div>
      </div>
    </section>

    <!-- ══ 新增代理 ══ -->
    <Transition name="fade">
      <div v-if="showCreate" class="modal-mask" @click.self="showCreate = false">
        <div class="modal" role="dialog" aria-modal="true">
          <header class="modal-head">
            <div>
              <h3 class="modal-title">{{ created ? '代理已创建' : '新增代理' }}</h3>
              <p class="modal-sub">{{ created ? '请把账号密码发给代理' : '选择初始档位，折扣与权限按档位套用' }}</p>
            </div>
            <button class="op-btn" aria-label="关闭" @click="showCreate = false">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                   stroke-width="2" stroke-linecap="round"><path d="M18 6L6 18M6 6l12 12" /></svg>
            </button>
          </header>

          <div v-if="created" class="modal-body">
            <div class="cred-box">
              <div class="cred-row">
                <span class="cred-label">代理账号</span>
                <span class="cred-value mono">{{ created.username }}</span>
              </div>
              <div class="cred-row">
                <span class="cred-label">初始密码</span>
                <span class="cred-value mono">{{ created.password }}</span>
              </div>
              <div class="cred-row">
                <span class="cred-label">折扣</span>
                <span class="cred-value">{{ discountText(created.discount) }}</span>
              </div>
            </div>
            <p class="modal-note">首次登录后建议立即改密。</p>
          </div>

          <div v-else class="modal-body">
            <label class="field">
              <span class="field-label">代理账号 <i class="req">*</i></span>
              <input v-model="createForm.username" class="input" placeholder="字母、数字、下划线，3-32 位" />
            </label>

            <label class="field">
              <span class="field-label">初始密码 <i class="req">*</i></span>
              <div class="input-line">
                <input v-model="createForm.password" class="input" />
                <button class="inline-btn" @click="createForm.password = randomPwd()">随机</button>
              </div>
            </label>

            <div class="field">
              <span class="field-label">初始档位</span>

              <button
                type="button"
                class="dd-trigger"
                :class="{ 'is-open': ddMode === 'create' }"
                @click="toggleDrop('create', $event)"
              >
                <span class="dd-badge">L{{ selectedTier?.level ?? '—' }}</span>
                <span class="dd-name">{{ selectedTier?.name || '请选择档位' }}</span>
                <span class="dd-disc">{{ discountText(selectedTier?.discount) }}</span>
                <svg class="dd-chev" width="12" height="12" viewBox="0 0 24 24" fill="none"
                     stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="m6 9 6 6 6-6" />
                </svg>
              </button>

              <span class="field-hint">
                到手 {{ price(basePrice * (selectedTier?.discount ?? 1)) }}/小时
                · 累计充值满 {{ money(selectedTier?.threshold ?? 0) }} 自动升档
              </span>
            </div>

          </div>

          <footer class="modal-foot">
            <button v-if="created" class="btn-dark" @click="showCreate = false">完成</button>
            <template v-else>
              <button class="btn-ghost" @click="showCreate = false">取消</button>
              <button class="btn-dark" :disabled="submitting" @click="doCreate">
                {{ submitting ? '创建中…' : '创建代理' }}
              </button>
            </template>
          </footer>
        </div>
      </div>
    </Transition>

    <!-- ══ 改折扣 ══ -->
    <Transition name="fade">
      <div v-if="showDiscount" class="modal-mask" @click.self="showDiscount = false">
        <div class="modal is-sm" role="dialog" aria-modal="true">
          <header class="modal-head">
            <div>
              <h3 class="modal-title">修改折扣</h3>
              <p class="modal-sub">{{ discountTarget?.username }}</p>
            </div>
            <button class="op-btn" aria-label="关闭" @click="showDiscount = false">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                   stroke-width="2" stroke-linecap="round"><path d="M18 6L6 18M6 6l12 12" /></svg>
            </button>
          </header>
          <div class="modal-body">
            <div class="field">
              <span class="field-label">选择档位</span>
              <button
                type="button"
                class="dd-trigger"
                :class="{ 'is-open': ddMode === 'discount' }"
                @click="toggleDrop('discount', $event)"
              >
                <span class="dd-badge">{{ ddSelectedForDiscount ? 'L' + ddSelectedForDiscount.level : '—' }}</span>
                <span class="dd-name">{{ ddSelectedForDiscount?.name || '自定义折扣' }}</span>
                <span class="dd-disc">{{ discountText(discountValue) }}</span>
                <svg class="dd-chev" width="12" height="12" viewBox="0 0 24 24" fill="none"
                     stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="m6 9 6 6 6-6" />
                </svg>
              </button>
            </div>

            <label class="field">
              <span class="field-label">自定义折扣</span>
              <div class="input-line">
                <input
                  v-model.number="discountValue"
                  class="input"
                  type="number" step="0.01" min="0.01" max="1"
                />
                <span class="input-suffix">{{ discountText(discountValue) }}</span>
              </div>
              <span class="field-hint">到手 {{ price(basePrice * discountValue) }}/小时</span>
            </label>
          </div>
          <footer class="modal-foot">
            <button class="btn-ghost" @click="showDiscount = false">取消</button>
            <button class="btn-dark" :disabled="submitting" @click="doDiscount">
              {{ submitting ? '保存中…' : '确认' }}
            </button>
          </footer>
        </div>
      </div>
    </Transition>

    <!-- ══ 调余额 ══ -->
    <Transition name="fade">
      <div v-if="showBalance" class="modal-mask" @click.self="showBalance = false">
        <div class="modal is-sm" role="dialog" aria-modal="true">
          <header class="modal-head">
            <div>
              <h3 class="modal-title">调整余额</h3>
              <p class="modal-sub">
                {{ balanceTarget?.username }} · 当前 {{ money(balanceTarget?.balance) }}
              </p>
            </div>
            <button class="op-btn" aria-label="关闭" @click="showBalance = false">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                   stroke-width="2" stroke-linecap="round"><path d="M18 6L6 18M6 6l12 12" /></svg>
            </button>
          </header>
          <div class="modal-body">
            <div class="seg">
              <button class="seg-btn" :class="{ 'is-active': balanceMode === 'delta' }" @click="balanceMode = 'delta'">
                增减
              </button>
              <button class="seg-btn" :class="{ 'is-active': balanceMode === 'set' }" @click="balanceMode = 'set'">
                设为
              </button>
            </div>

            <label class="field">
              <span class="field-label">
                {{ balanceMode === 'delta' ? '金额（负数表示扣减）' : '设置为' }}
              </span>
              <div class="input-line">
                <span class="input-prefix">¥</span>
                <input v-model="balanceAmount" class="input" type="number" step="0.01" placeholder="0.00" />
              </div>
              <span v-if="balanceMode === 'delta'" class="field-hint">
                正数会累加到「累计充值」，可能触发自动升档
              </span>
            </label>

            <label class="field">
              <span class="field-label">调整原因 <i class="req">*</i></span>
              <input v-model="balanceNote" class="input" placeholder="例如：线下充值 / 补偿" />
            </label>
          </div>
          <footer class="modal-foot">
            <button class="btn-ghost" @click="showBalance = false">取消</button>
            <button class="btn-dark" :disabled="submitting" @click="doBalance">
              {{ submitting ? '处理中…' : '确认' }}
            </button>
          </footer>
        </div>
      </div>
    </Transition>

    <!-- ══ 重置密码 ══ -->
    <Transition name="fade">
      <div v-if="showPwd" class="modal-mask" @click.self="showPwd = false">
        <div class="modal is-sm" role="dialog" aria-modal="true">
          <header class="modal-head">
            <div>
              <h3 class="modal-title">重置密码</h3>
              <p class="modal-sub">{{ pwdTarget?.username }}</p>
            </div>
            <button class="op-btn" aria-label="关闭" @click="showPwd = false">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                   stroke-width="2" stroke-linecap="round"><path d="M18 6L6 18M6 6l12 12" /></svg>
            </button>
          </header>
          <div class="modal-body">
            <label class="field">
              <span class="field-label">新密码</span>
              <div class="input-line">
                <input v-model="pwdValue" class="input" />
                <button class="inline-btn" @click="pwdValue = randomPwd()">随机</button>
              </div>
              <span class="field-hint">至少 6 位</span>
            </label>
          </div>
          <footer class="modal-foot">
            <button class="btn-ghost" @click="showPwd = false">取消</button>
            <button class="btn-dark" :disabled="submitting" @click="doPwd">
              {{ submitting ? '处理中…' : '确认重置' }}
            </button>
          </footer>
        </div>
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
  background: #eef4ff;
  color: #1d4ed8;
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