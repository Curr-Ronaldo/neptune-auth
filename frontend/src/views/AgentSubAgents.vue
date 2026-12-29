<script setup lang="ts">
/**
 * 下级代理（代理端）
 *
 * 规则：作者端建的 = 总代理；总代理建的 = 分代理；逐级往下。
 * 提卡价必须一级比一级高，差价就是上级的利润（生成卡密时自动回流）。
 */
import { computed, onMounted, ref } from 'vue'
import { api, type AgentInfo } from '../api'
import { toastError, toastSuccess } from '../composables/useToast'
import { money } from '../utils/money'

// 通知外层布局刷新右上角余额
const emit = defineEmits<{ (e: 'refresh-agent'): void }>()

interface SubAgent {
  id: number
  username: string
  unit_price: number
  balance: number
  enabled: number
  login_frozen?: boolean
  must_change_pwd?: boolean
  max_batch: number
  cards: number
  children?: number
  min_child_price?: number | null
  create_time?: string
}

interface DetailAccount {
  id: number
  username: string
  unit_price: number
  balance: number
  enabled: number
  login_frozen: boolean
  must_change_pwd: boolean
  max_batch: number
  create_time?: string
  last_login_time?: string
  last_login_ip?: string
  update_by?: string
  update_time?: string
  direct_children: number
  min_child_price?: number | null
}

interface DetailCards {
  total: number
  unused: number
  active: number
  expiring: number
  disabled: number
  refundable_value: number
}

interface DetailBatch {
  batch_id: string
  card_type_name?: string
  cards?: number
  days_each?: number
  hours_each?: number
  unit_price?: number
  amount?: number
  remark?: string
  created_at?: string
}

interface DetailLedger {
  created_at?: string
  biz_type?: string
  amount?: number
  balance_after?: number
  unit_price?: number
  operator?: string
  remark?: string
  ref?: string
}

interface SubAgentDetail {
  account: DetailAccount
  cards: DetailCards
  batch_count: number
  recent_batches: DetailBatch[]
  ledger_count: number
  recent_ledgers: DetailLedger[]
}

const me = ref<AgentInfo | null>(null)
const items = ref<SubAgent[]>([])
const loading = ref(false)
const error = ref('')

/* 新建下级 */
const showCreate = ref(false)
const creating = ref(false)
const form = ref({ username: '', password: '', unitPrice: '' })

/* 划拨 */
const transferTarget = ref<SubAgent | null>(null)
const transferAmount = ref('')
const transferNote = ref('')
const transferring = ref(false)
const statusTarget = ref<SubAgent | null>(null)
const toggling = ref(false)

/* 列表搜索 / 状态筛选 */
const keyword = ref('')
const statusFilter = ref<'all' | 'enabled' | 'disabled' | 'frozen'>('all')

/* 调价 */
const priceTarget = ref<SubAgent | null>(null)
const priceValue = ref('')
const priceSaving = ref(false)

/* 单批上限 */
const limitsTarget = ref<SubAgent | null>(null)
const maxBatchValue = ref('')
const limitsSaving = ref(false)

/* 重置密码 */
const passwordTarget = ref<SubAgent | null>(null)
const tempPassword = ref('')
const showResetPassword = ref(false)
const passwordResetting = ref(false)

/* 详情 */
const detailTarget = ref<SubAgent | null>(null)
const detail = ref<SubAgentDetail | null>(null)
const detailLoading = ref(false)
const detailError = ref('')

const myPrice = computed(() => Number(me.value?.agent_unit_price ?? me.value?.unit_price ?? 0))
const childPrice = computed(() => {
  const value = Number(form.value.unitPrice)
  return Number.isFinite(value) && value > 0 ? value : 0
})
const priceNum = computed(() => {
  const value = Number(priceValue.value)
  return Number.isFinite(value) ? value : 0
})
const minChildPrice = computed(() => {
  const value = priceTarget.value?.min_child_price
  return value == null ? null : Number(value)
})
const priceEditValid = computed(() => {
  if (!priceTarget.value) return false
  if (priceNum.value < myPrice.value) return false
  if (minChildPrice.value != null && priceNum.value > minChildPrice.value) return false
  return priceNum.value > 0
})
const priceEditHint = computed(() => {
  if (!priceTarget.value) return ''
  if (priceNum.value < myPrice.value) return `不能低于你的 ${money(myPrice.value)}/小时`
  if (minChildPrice.value != null && priceNum.value > minChildPrice.value) {
    return `不能高于其下级最低价 ${money(minChildPrice.value)}/小时`
  }
  return `每小时价差 ${money(priceNum.value - myPrice.value)}`
})
const filteredItems = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return items.value.filter((item) => {
    const keywordMatch = !kw || item.username.toLowerCase().includes(kw) || String(item.id).includes(kw)
    const statusMatch = statusFilter.value === 'all'
      || (statusFilter.value === 'enabled' && item.enabled === 1 && !item.login_frozen)
      || (statusFilter.value === 'disabled' && item.enabled !== 1)
      || (statusFilter.value === 'frozen' && !!item.login_frozen)
    return keywordMatch && statusMatch
  })
})
const pricePreview = computed(() => ({
  hour: childPrice.value,
  day: childPrice.value * 24,
  month: childPrice.value * 24 * 30,
  marginHour: childPrice.value - myPrice.value,
  marginDay: (childPrice.value - myPrice.value) * 24,
  marginMonth: (childPrice.value - myPrice.value) * 24 * 30,
}))
const accountValid = computed(() => /^[a-zA-Z0-9_]{6,32}$/.test(form.value.username.trim()))
const priceValid = computed(() => childPrice.value > 0 && childPrice.value >= myPrice.value)
const canCreate = computed(() => accountValid.value && form.value.password.length >= 6 && priceValid.value)
const showPassword = ref(false)

function randomPwd(): string {
  const chars = 'abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789'
  let s = ''
  for (let i = 0; i < 10; i++) s += chars[Math.floor(Math.random() * chars.length)]
  return s
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    me.value = await api.get<AgentInfo>('/api/v1/agent/me')
    const res = await api.get<{ items: SubAgent[] }>('/api/v1/agent/sub-agents')
    items.value = res.items || []
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

function openCreate() {
  const suggestedPrice = myPrice.value
  form.value = { username: '', password: randomPwd(), unitPrice: String(Number(suggestedPrice.toFixed(4))) }
  showPassword.value = false
  showCreate.value = true
}

async function doCreate() {
  if (creating.value) return
  const price = Number(form.value.unitPrice)
  if (!/^[a-zA-Z0-9_]{6,32}$/.test(form.value.username.trim())) {
    return toastError('账号需为 6–32 位字母、数字或下划线')
  }
  if (form.value.password.length < 6) return toastError('密码至少 6 位')
  if (!Number.isFinite(price) || price < myPrice.value) return toastError(`提卡价不能低于你的 ${money(myPrice.value)}/小时`)

  creating.value = true
  try {
    await api.post('/api/v1/agent/sub-agents', {
      username: form.value.username.trim(),
      password: form.value.password,
      unit_price: price,
    })
    toastSuccess(`已创建下级「${form.value.username.trim()}」，初始密码 ${form.value.password}`)
    showCreate.value = false
    await load()
    emit('refresh-agent')
  } catch (e: any) {
    toastError(e?.message || '创建失败')
  } finally {
    creating.value = false
  }
}

function openTransfer(s: SubAgent) {
  transferTarget.value = s
  transferAmount.value = ''
  transferNote.value = ''
}

async function doTransfer() {
  if (!transferTarget.value || transferring.value) return
  const amount = Number(transferAmount.value)
  if (!(amount > 0)) return toastError('请输入划拨金额')
  transferring.value = true
  try {
    const res = await api.post<{ balance: number; sub_balance: number }>(
      `/api/v1/agent/sub-agents/${transferTarget.value.id}/transfer`,
      { amount, note: transferNote.value.trim() || null },
    )
    toastSuccess(`已划拨 ${money(amount)}，你的余额 ${money(res.balance)}`)
    transferTarget.value = null
    await load()
    emit('refresh-agent')
  } catch (e: any) {
    toastError(e?.message || '划拨失败')
  } finally {
    transferring.value = false
  }
}

async function toggleEnabled(s: SubAgent) {
  if (toggling.value) return
  const enabled = s.enabled !== 1
  toggling.value = true
  try {
    await api.post(`/api/v1/agent/sub-agents/${s.id}/toggle`, { enabled })
    toastSuccess(enabled ? `已启用「${s.username}」` : `已停用「${s.username}」`)
    statusTarget.value = null
    await load()
  } catch (e: any) {
    toastError(e?.message || '状态更新失败')
  } finally {
    toggling.value = false
  }
}

function openStatus(s: SubAgent) {
  statusTarget.value = s
}

async function unlockLogin(s: SubAgent) {
  try {
    await api.post(`/api/v1/agent/sub-agents/${s.id}/unlock-login`, {})
    toastSuccess(`已解除「${s.username}」的登录冻结`)
    await load()
  } catch (e: any) {
    toastError(e?.message || '解除冻结失败')
  }
}

function clearFilters() {
  keyword.value = ''
  statusFilter.value = 'all'
}

function openPrice(s: SubAgent) {
  priceTarget.value = s
  priceValue.value = String(s.unit_price ?? '')
}

async function doUpdatePrice() {
  if (!priceTarget.value || priceSaving.value) return
  const price = Number(priceValue.value)
  if (!priceEditValid.value) return toastError(priceEditHint.value)
  priceSaving.value = true
  try {
    await api.post(`/api/v1/agent/sub-agents/${priceTarget.value.id}/price`, { unit_price: price })
    toastSuccess(`已将「${priceTarget.value.username}」的提卡价调整为 ${money(price)}/小时`)
    priceTarget.value = null
    await load()
  } catch (e: any) {
    toastError(e?.message || '调价失败')
  } finally {
    priceSaving.value = false
  }
}

function openLimits(s: SubAgent) {
  limitsTarget.value = s
  maxBatchValue.value = String(s.max_batch ?? 500)
}

async function doUpdateLimits() {
  if (!limitsTarget.value || limitsSaving.value) return
  const value = Number(maxBatchValue.value)
  if (!Number.isInteger(value) || value < 1 || value > 100000) {
    return toastError('单批制卡上限需在 1–100000 之间')
  }
  limitsSaving.value = true
  try {
    await api.post(`/api/v1/agent/sub-agents/${limitsTarget.value.id}/limits`, { max_batch: value })
    toastSuccess(`已将「${limitsTarget.value.username}」的单批上限调整为 ${value} 张`)
    limitsTarget.value = null
    await load()
  } catch (e: any) {
    toastError(e?.message || '上限修改失败')
  } finally {
    limitsSaving.value = false
  }
}

function openResetPassword(s: SubAgent) {
  passwordTarget.value = s
  tempPassword.value = randomPwd()
  showResetPassword.value = false
}

async function doResetPassword() {
  if (!passwordTarget.value || passwordResetting.value) return
  if (tempPassword.value.length < 6) return toastError('临时密码至少 6 位')
  passwordResetting.value = true
  try {
    await api.post(`/api/v1/agent/sub-agents/${passwordTarget.value.id}/reset-password`, {
      password: tempPassword.value,
    })
    toastSuccess(`已重置「${passwordTarget.value.username}」的密码，请转交临时密码`)
    passwordTarget.value = null
    await load()
  } catch (e: any) {
    toastError(e?.message || '密码重置失败')
  } finally {
    passwordResetting.value = false
  }
}

function openDetail(s: SubAgent) {
  detailTarget.value = s
  detail.value = null
  detailError.value = ''
  detailLoading.value = true
  void loadDetail(s.id)
}

async function loadDetail(id: number) {
  try {
    detail.value = await api.get<SubAgentDetail>(`/api/v1/agent/sub-agents/${id}/detail`)
  } catch (e: any) {
    detailError.value = e?.message || '加载详情失败'
  } finally {
    detailLoading.value = false
  }
}

function closeDetail() {
  detailTarget.value = null
  detail.value = null
  detailError.value = ''
}

function formatTime(value?: string) {
  return value ? value.replace('T', ' ').slice(0, 19) : '—'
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

onMounted(load)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="hero-copy">
        <div class="hero-eyebrow"><span class="hero-pulse"></span> AGENT · SUB AGENTS</div>
        <h1 class="a-title">下级代理</h1>
        <p class="hero-sub">
          你的提卡价 {{ money(myPrice) }}/小时 · 下级价格不能低于此价，差价在对方制卡时自动进你的余额；一小时内输错密码 5 次将冻结，需上级解除
        </p>
      </div>
      <button class="btn btn-primary btn-sm" @click="openCreate">
        <span class="plus-circle">
          <svg width="9" height="9" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="3" stroke-linecap="round"><path d="M12 5v14M5 12h14" /></svg>
        </span>
        发展下级
      </button>
    </header>

    <div v-if="error" class="err-note">{{ error }}</div>

    <div class="list-tools">
      <div class="search-box">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
          <circle cx="11" cy="11" r="7" />
          <path d="m20 20-3.5-3.5" />
        </svg>
        <input v-model="keyword" class="search-input" placeholder="搜索下级账号或 ID" />
      </div>
      <select v-model="statusFilter" class="filter-select" aria-label="筛选下级状态">
        <option value="all">全部状态</option>
        <option value="enabled">启用中</option>
        <option value="disabled">已停用</option>
        <option value="frozen">登录冻结</option>
      </select>
      <button v-if="keyword || statusFilter !== 'all'" class="btn btn-ghost btn-sm" @click="clearFilters">重置筛选</button>
      <span class="list-count">显示 {{ filteredItems.length }} / {{ items.length }} 位</span>
    </div>

    <section class="card">
      <div class="table-wrap">
        <table class="tbl">
          <thead>
            <tr>
              <th>账号</th>
              <th>提卡价</th>
              <th>你的差价</th>
              <th>余额</th>
              <th>制卡数</th>
              <th>状态</th>
              <th style="width: 390px">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading"><td colspan="7" class="empty">加载中…</td></tr>
            <tr v-else-if="!items.length"><td colspan="7" class="empty">还没有下级代理</td></tr>
            <tr v-else-if="!filteredItems.length"><td colspan="7" class="empty">没有符合条件的下级代理</td></tr>
            <tr v-for="s in filteredItems" :key="s.id">
              <td class="strong">{{ s.username }}<span class="dim">#{{ s.id }}</span></td>
              <td>{{ money(s.unit_price) }}/h</td>
              <td class="green">+{{ (Number(s.unit_price) - myPrice).toFixed(4) }}/h</td>
              <td>{{ money(s.balance) }}</td>
              <td>{{ s.cards }}</td>
              <td>
                <div class="status-chips">
                  <span v-if="s.login_frozen" class="chip chip-danger">登录冻结</span>
                  <span v-else class="chip" :class="s.enabled === 1 ? 'chip-success' : 'chip-neutral'">
                    {{ s.enabled === 1 ? '启用中' : '已停用' }}
                  </span>
                  <span v-if="s.must_change_pwd" class="chip chip-warning">需改密</span>
                </div>
              </td>
              <td>
                <div class="agent-actions">
                  <button class="btn btn-ghost btn-sm" @click="openDetail(s)">详情</button>
                  <button class="btn btn-ghost btn-sm" @click="openPrice(s)">调价</button>
                  <button class="btn btn-ghost btn-sm" @click="openTransfer(s)">划拨</button>
                  <button class="btn btn-ghost btn-sm" @click="openLimits(s)">改上限</button>
                  <button class="btn btn-ghost btn-sm" @click="openResetPassword(s)">重置密码</button>
                  <button class="btn btn-outline btn-sm" :class="s.enabled === 1 ? 'is-disable' : 'is-enable'" @click="openStatus(s)">
                    {{ s.enabled === 1 ? '停用' : '启用' }}
                  </button>
                  <button v-if="s.login_frozen" class="btn btn-outline btn-sm" @click="unlockLogin(s)">解除冻结</button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <!-- 新建下级 -->
    <Teleport to="body">
      <div v-if="showCreate" class="mask create-mask">
        <section class="modal create-modal" role="dialog" aria-modal="true" aria-labelledby="create-title">
          <header class="create-head">
            <div class="create-mark" aria-hidden="true">
              <svg width="21" height="21" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/><path d="M19 8v6M22 11h-6"/>
              </svg>
            </div>
            <div class="create-heading">
              <span class="create-eyebrow">AGENT NETWORK · NEW MEMBER</span>
              <h2 id="create-title">发展下级代理</h2>
              <p>设置账号与提卡价格，创建后可随时调整余额划拨。</p>
            </div>
            <button class="close-btn" type="button" aria-label="关闭弹窗" @click="showCreate = false">×</button>
          </header>

          <div class="create-grid">
            <section class="create-section account-section">
              <div class="section-heading">
                <span class="section-index">01</span>
                <div><h3>账号信息</h3><p>新代理首次登录后需要修改密码</p></div>
              </div>
              <label class="field">
                <span class="field-label">下级账号</span>
                <input v-model="form.username" class="input" autocomplete="off" placeholder="6–32 位字母、数字或下划线" />
                <span class="field-hint" :class="{ 'hint-ok': accountValid, 'hint-error': form.username && !accountValid }">
                  {{ !form.username ? '账号全局唯一，创建后用于登录' : accountValid ? '账号格式正确' : '请输入 6–32 位字母、数字或下划线' }}
                </span>
              </label>
              <label class="field">
                <span class="field-label">初始密码</span>
                <div class="input-line password-line">
                  <input v-model="form.password" class="input" :type="showPassword ? 'text' : 'password'" autocomplete="new-password" />
                  <button class="utility-btn" type="button" @click="showPassword = !showPassword">{{ showPassword ? '隐藏' : '显示' }}</button>
                  <button class="utility-btn is-accent" type="button" @click="form.password = randomPwd()">重新生成</button>
                </div>
                <span class="field-hint">至少 6 位；随机密码创建后请及时交给代理</span>
              </label>
              <div class="account-facts">
                <div><span class="fact-icon">¥</span><span><small>初始余额</small><strong>¥0.00</strong></span></div>
                <div><span class="fact-icon">▦</span><span><small>单批制卡上限</small><strong>500 张</strong></span></div>
                <div><span class="fact-icon">↗</span><span><small>首次登录</small><strong>修改密码</strong></span></div>
              </div>
            </section>

            <section class="create-section pricing-section">
              <div class="section-heading">
                <span class="section-index">02</span>
                <div><h3>下级提卡价格</h3><p>价格不低于你的提卡价，差额按实际制卡产生</p></div>
              </div>
              <div class="my-price-card">
                <div><span class="price-caption">你的当前提卡价</span><small>作为本级成本基准</small></div>
                <strong>{{ money(myPrice) }}<small>/小时</small></strong>
              </div>
              <label class="field price-field">
                <span class="field-label">下级提卡价 <i>必填</i></span>
                <div class="price-input-wrap">
                  <span class="currency">¥</span>
                  <input v-model="form.unitPrice" class="price-input" type="number" :min="myPrice" step="0.0001" inputmode="decimal" />
                  <span class="price-unit">元 / 小时</span>
                </div>
                <span class="field-hint" :class="priceValid ? 'hint-ok' : 'hint-error'">
                  {{ priceValid ? `每小时价差 ${money(pricePreview.marginHour)}，下级价格不低于你的价格` : `不能低于你的 ${money(myPrice)} / 小时` }}
                </span>
              </label>
              <div class="estimate-card">
                <div class="estimate-head"><span>下级提卡价折算</span><span>实时预估</span></div>
                <div class="estimate-row is-primary"><span>每小时</span><strong>{{ money(pricePreview.hour) }}<small>/小时</small></strong></div>
                <div class="estimate-row"><span>每天 <i>24 小时</i></span><strong>{{ money(pricePreview.day) }}<small>/天</small></strong></div>
                <div class="estimate-row"><span>每月 <i>30 天</i></span><strong>{{ money(pricePreview.month) }}<small>/30 天</small></strong></div>
              </div>
              <div class="margin-card" :class="{ 'is-invalid': !priceValid }">
                <div class="margin-title"><span class="margin-icon">↗</span><span><strong>你的价差收益估算</strong><small>下级按对应周期制卡时的价差</small></span></div>
                <div class="margin-values">
                  <div><small>每小时</small><strong>{{ money(pricePreview.marginHour) }}</strong></div>
                  <div><small>每天</small><strong>{{ money(pricePreview.marginDay) }}</strong></div>
                  <div><small>每月</small><strong>{{ money(pricePreview.marginMonth) }}</strong></div>
                </div>
              </div>
              <p class="estimate-footnote">月价按 30 天（720 小时）折算；实际收益按下级实际制卡时长计算。</p>
            </section>
          </div>

          <div class="create-note">
            <span class="note-icon">i</span>
            <p>新代理初始余额为 ¥0.00。创建后可在下级列表点击“划拨”，转入可用额度；下级制卡时按上方提卡价扣款。</p>
          </div>
          <footer class="create-foot">
            <button class="btn btn-ghost" type="button" @click="showCreate = false">取消</button>
            <button class="btn btn-primary create-submit" type="button" :disabled="creating || !canCreate" @click="doCreate">
              <svg v-if="!creating" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M12 5v14M5 12h14"/></svg>
              {{ creating ? '正在创建…' : '创建下级代理' }}
            </button>
          </footer>
        </section>
      </div>
    </Teleport>

    <!-- 划拨 -->
    <Teleport to="body">
      <div v-if="transferTarget" class="mask transfer-mask">
        <section class="modal transfer-modal" role="dialog" aria-modal="true" aria-labelledby="transfer-title">
          <header class="transfer-head">
            <div class="transfer-heading">
              <span class="create-eyebrow">AGENT NETWORK · BALANCE TRANSFER</span>
              <h2 id="transfer-title">划拨余额</h2>
              <p>从你的余额转入下级代理，可用于后续制卡</p>
            </div>
            <button class="close-btn" type="button" aria-label="关闭弹窗" @click="transferTarget = null">×</button>
          </header>
          <div class="transfer-body">
            <section class="transfer-parties">
              <div><span>转出账户</span><strong>{{ me?.username || '本人' }}</strong><b>{{ money(me?.balance ?? 0) }}</b></div>
              <i aria-hidden="true">→</i>
              <div><span>转入账户</span><strong>{{ transferTarget.username }}</strong><b>{{ money(transferTarget.balance) }}</b></div>
            </section>
            <section class="transfer-section">
              <div class="section-heading">
                <span class="section-index">01</span>
                <div><h3>划拨金额</h3><p>金额会从你的余额扣除，并等额转入下级账户</p></div>
              </div>
              <label class="field">
                <span class="field-label">转账金额</span>
                <div class="price-input-wrap transfer-amount-wrap">
                  <span class="currency">¥</span>
                  <input v-model="transferAmount" class="price-input" type="number" min="0.01" step="0.01" inputmode="decimal" placeholder="0.00" />
                  <span class="price-unit">元</span>
                </div>
              </label>
            </section>
            <section class="transfer-section">
              <div class="section-heading">
                <span class="section-index">02</span>
                <div><h3>流水备注</h3><p>可选，方便双方之后核对这笔划拨</p></div>
              </div>
              <label class="field">
                <span class="field-label">用途说明</span>
                <input v-model="transferNote" class="input transfer-note-input" maxlength="120" placeholder="例如：本周制卡额度" />
              </label>
            </section>
            <p class="transfer-footnote">划拨完成后会同时记录转出与转入流水。</p>
          </div>
          <footer class="create-foot transfer-foot">
            <button class="btn btn-ghost" type="button" @click="transferTarget = null">取消</button>
            <button class="btn btn-primary create-submit" :disabled="transferring || !(Number(transferAmount) > 0)" @click="doTransfer">
              {{ transferring ? '划拨中…' : '确认划拨' }}
            </button>
          </footer>
        </section>
      </div>

      <div v-if="statusTarget" class="mask transfer-mask">
        <section class="modal status-modal" role="dialog" aria-modal="true" aria-labelledby="status-title">
          <header class="transfer-head">
            <div class="transfer-heading">
              <span class="create-eyebrow">AGENT NETWORK · ACCOUNT ACCESS</span>
              <h2 id="status-title">{{ statusTarget.enabled === 1 ? '停用下级代理' : '启用下级代理' }}</h2>
              <p>账号：{{ statusTarget.username }}</p>
            </div>
            <button class="close-btn" type="button" aria-label="关闭弹窗" @click="statusTarget = null">×</button>
          </header>
          <div class="transfer-body status-body">
            <div class="status-callout" :class="statusTarget.enabled === 1 ? 'is-warning' : 'is-positive'">
              <strong>{{ statusTarget.enabled === 1 ? '停用后，该代理将不能登录' : '启用后，该代理可以重新登录' }}</strong>
              <p>本操作只更改此下级代理的账号状态，不会更改余额或划拨记录。</p>
            </div>
          </div>
          <footer class="create-foot transfer-foot">
            <button class="btn btn-ghost" type="button" @click="statusTarget = null">取消</button>
            <button class="btn btn-primary create-submit" :disabled="toggling" @click="toggleEnabled(statusTarget)">
              {{ toggling ? '处理中…' : statusTarget.enabled === 1 ? '确认停用' : '确认启用' }}
            </button>
          </footer>
        </section>
      </div>

      <!-- 调价 -->
      <div v-if="priceTarget" class="mask transfer-mask">
        <section class="modal transfer-modal" role="dialog" aria-modal="true" aria-labelledby="price-title">
          <header class="transfer-head">
            <div class="transfer-heading">
              <span class="create-eyebrow">AGENT NETWORK · PRICE SETTING</span>
              <h2 id="price-title">调整下级提卡价</h2>
              <p>账号：{{ priceTarget.username }} · 只影响之后生成的卡密</p>
            </div>
            <button class="close-btn" type="button" aria-label="关闭弹窗" @click="priceTarget = null">×</button>
          </header>
          <div class="transfer-body">
            <section class="transfer-parties">
              <div><span>你的提卡价</span><strong>{{ me?.username || '当前代理' }}</strong><b>{{ money(myPrice) }}/小时</b></div>
              <i aria-hidden="true">→</i>
              <div><span>下级当前提卡价</span><strong>{{ priceTarget.username }}</strong><b>{{ money(priceTarget.unit_price) }}/小时</b></div>
            </section>
            <section class="transfer-section">
              <div class="section-heading">
                <span class="section-index">01</span>
                <div><h3>新提卡价</h3><p>新价格不能低于你的提卡价，且不能高于下级的最低提卡价</p></div>
              </div>
              <label class="field">
                <span class="field-label">提卡单价</span>
                <div class="price-input-wrap transfer-amount-wrap">
                  <span class="currency">¥</span>
                  <input v-model="priceValue" class="price-input" type="number" min="0.01" step="0.0001" inputmode="decimal" placeholder="0.00" />
                  <span class="price-unit">元 / 小时</span>
                </div>
                <span class="field-hint" :class="priceEditValid ? 'hint-ok' : 'hint-error'">{{ priceEditHint }}</span>
              </label>
            </section>
            <p class="transfer-footnote">
              调价只影响后续制卡；历史卡密和历史流水保留原价。
              <template v-if="minChildPrice != null">该下级已有下级代理，新价不能高于其最低提卡价 {{ money(minChildPrice) }}/小时。</template>
            </p>
          </div>
          <footer class="create-foot transfer-foot">
            <button class="btn btn-ghost" type="button" @click="priceTarget = null">取消</button>
            <button class="btn btn-primary create-submit" :disabled="priceSaving || !priceEditValid" @click="doUpdatePrice">
              {{ priceSaving ? '保存中…' : '确认调价' }}
            </button>
          </footer>
        </section>
      </div>

      <!-- 单批上限 -->
      <div v-if="limitsTarget" class="mask transfer-mask">
        <section class="modal status-modal" role="dialog" aria-modal="true" aria-labelledby="limits-title">
          <header class="transfer-head">
            <div class="transfer-heading">
              <span class="create-eyebrow">AGENT NETWORK · GENERATE LIMIT</span>
              <h2 id="limits-title">调整单批制卡上限</h2>
              <p>账号：{{ limitsTarget.username }} · 当前上限 {{ limitsTarget.max_batch || 500 }} 张</p>
            </div>
            <button class="close-btn" type="button" aria-label="关闭弹窗" @click="limitsTarget = null">×</button>
          </header>
          <div class="transfer-body">
            <section class="transfer-section">
              <div class="section-heading">
                <span class="section-index">01</span>
                <div><h3>单批次最大张数</h3><p>修改只影响后续生成，不会改变已有批次</p></div>
              </div>
              <label class="field">
                <span class="field-label">上限（张）</span>
                <div class="price-input-wrap">
                  <span class="currency">#</span>
                  <input v-model="maxBatchValue" class="price-input" type="number" min="1" max="100000" step="1" inputmode="numeric" placeholder="500" />
                  <span class="price-unit">张 / 批</span>
                </div>
                <span class="field-hint">允许范围 1–100000 张；下级生成卡密时按此上限校验。</span>
              </label>
            </section>
          </div>
          <footer class="create-foot transfer-foot">
            <button class="btn btn-ghost" type="button" @click="limitsTarget = null">取消</button>
            <button class="btn btn-primary create-submit" :disabled="limitsSaving" @click="doUpdateLimits">
              {{ limitsSaving ? '保存中…' : '确认修改' }}
            </button>
          </footer>
        </section>
      </div>

      <!-- 重置密码 -->
      <div v-if="passwordTarget" class="mask transfer-mask">
        <section class="modal transfer-modal" role="dialog" aria-modal="true" aria-labelledby="password-title">
          <header class="transfer-head">
            <div class="transfer-heading">
              <span class="create-eyebrow">AGENT NETWORK · PASSWORD RESET</span>
              <h2 id="password-title">重置下级密码</h2>
              <p>账号：{{ passwordTarget.username }} · 保存后该代理下次登录必须修改密码</p>
            </div>
            <button class="close-btn" type="button" aria-label="关闭弹窗" @click="passwordTarget = null">×</button>
          </header>
          <div class="transfer-body">
            <section class="transfer-section">
              <div class="section-heading">
                <span class="section-index">01</span>
                <div><h3>临时密码</h3><p>至少 6 位，保存后请及时转交下级代理</p></div>
              </div>
              <label class="field">
                <span class="field-label">新临时密码</span>
                <div class="input-line password-line">
                  <input v-model="tempPassword" class="input" :type="showResetPassword ? 'text' : 'password'" autocomplete="new-password" />
                  <button class="utility-btn" type="button" @click="showResetPassword = !showResetPassword">{{ showResetPassword ? '隐藏' : '显示' }}</button>
                  <button class="utility-btn is-accent" type="button" @click="tempPassword = randomPwd()">重新生成</button>
                </div>
                <span class="field-hint">重置后，该代理现有会话只能修改密码或退出登录。</span>
              </label>
            </section>
          </div>
          <footer class="create-foot transfer-foot">
            <button class="btn btn-ghost" type="button" @click="passwordTarget = null">取消</button>
            <button class="btn btn-primary create-submit" :disabled="passwordResetting || tempPassword.length < 6" @click="doResetPassword">
              {{ passwordResetting ? '重置中…' : '确认重置密码' }}
            </button>
          </footer>
        </section>
      </div>

      <!-- 下级详情 -->
      <div v-if="detailTarget" class="mask transfer-mask">
        <section class="modal detail-modal" role="dialog" aria-modal="true" aria-labelledby="detail-title">
          <header class="transfer-head">
            <div class="transfer-heading">
              <span class="create-eyebrow">AGENT NETWORK · AGENT DETAIL</span>
              <h2 id="detail-title">下级详情</h2>
              <p>账号：{{ detailTarget.username }} #{{ detailTarget.id }}</p>
            </div>
            <button class="close-btn" type="button" aria-label="关闭弹窗" @click="closeDetail">×</button>
          </header>
          <div class="detail-body">
            <div v-if="detailLoading" class="detail-state">正在加载下级详情…</div>
            <div v-else-if="detailError" class="detail-state is-error">{{ detailError }}</div>
            <template v-else-if="detail">
              <section class="detail-summary">
                <div><span>提卡价</span><strong>{{ money(detail.account.unit_price) }}<small>/小时</small></strong></div>
                <div><span>账户余额</span><strong>{{ money(detail.account.balance) }}</strong></div>
                <div><span>单批上限</span><strong>{{ detail.account.max_batch || 500 }}<small>张</small></strong></div>
                <div><span>直接下级</span><strong>{{ detail.account.direct_children }}<small>位</small></strong></div>
                <div><span>制卡总数</span><strong>{{ detail.cards.total }}<small>张</small></strong></div>
                <div><span>可退金额</span><strong>{{ money(detail.cards.refundable_value) }}</strong></div>
              </section>

              <div class="detail-chips">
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
                    <div><dt>创建时间</dt><dd>{{ formatTime(detail.account.create_time) }}</dd></div>
                    <div><dt>最近登录</dt><dd>{{ formatTime(detail.account.last_login_time) }}</dd></div>
                    <div><dt>最近更新人</dt><dd>{{ operatorLabel(detail.account.update_by) }}</dd></div>
                    <div><dt>最近更新</dt><dd>{{ formatTime(detail.account.update_time) }}</dd></div>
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
                        <td>{{ formatTime(b.created_at) }}</td>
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
                        <td>{{ formatTime(l.created_at) }}</td>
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
          <footer class="create-foot transfer-foot">
            <button class="btn btn-ghost" type="button" @click="closeDetail">关闭</button>
          </footer>
        </section>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.page { padding: 4px 0 24px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 12px; }
.page-title { font-size: var(--fs-title); font-weight: 600; color: var(--text-primary); margin: 0; }
.page-sub { margin: 6px 0 0; font-size: var(--fs-caption); color: var(--text-tertiary); }
.err-note { margin: 8px 0; padding: 8px 12px; border-radius: var(--radius-control); background: var(--surface-tint-danger); color: var(--danger-text); font-size: var(--fs-caption); }
.card { background: var(--bg-container); border: 1px solid var(--border); border-radius: var(--radius-card); overflow: hidden; }
.table-wrap { overflow-x: auto; }
.tbl { width: 100%; border-collapse: collapse; font-size: var(--fs-body); }
.tbl th { text-align: left; padding: 10px 14px; font-size: var(--fs-caption); color: var(--text-tertiary); background: var(--bg-layout); border-bottom: 1px solid var(--border); font-weight: 600; }
.tbl td { padding: 10px 14px; border-bottom: 1px solid var(--border-subtle); color: var(--text-primary); }
.tbl tr:last-child td { border-bottom: none; }
.empty { text-align: center; padding: 32px 0; color: var(--text-tertiary); }
.strong { font-weight: 500; }
.dim { color: var(--text-tertiary); font-size: var(--fs-caption); margin-left: 6px; }
.green { color: var(--success-text); }
.mask { position: fixed; inset: 0; z-index: 1200; display: grid; place-items: center; background: #18181b47; }
.modal { width: 420px; max-width: 92vw; max-height: calc(100vh - 24px); max-height: calc(100dvh - 24px); overflow-y: auto; background: var(--bg-container); border-radius: var(--radius-card); border: 1px solid var(--border); box-shadow: 0 18px 48px rgba(24,24,27,0.18); }
.modal.is-sm { width: 360px; }
.modal-head { padding: 16px 18px 10px; }
.modal-head h2 { margin: 0; font-size: var(--fs-subtitle); font-weight: 600; }
.modal-body { padding: 4px 18px 14px; display: flex; flex-direction: column; gap: 12px; }
.modal-foot { display: flex; justify-content: flex-end; gap: 8px; padding: 12px 18px; border-top: 1px solid var(--border-subtle); }
.field { display: flex; flex-direction: column; gap: 6px; }
.field-label { font-size: var(--fs-caption); color: var(--text-secondary); }
.field-hint { font-size: 11.5px; color: var(--text-tertiary); }
.input { height: 32px; padding: 0 10px; border: 1px solid var(--border); border-radius: var(--radius-control); background: var(--bg-container); color: var(--text-primary); font-size: var(--fs-body); }
.input-line { display: flex; gap: 8px; }
.input-line .input { flex: 1; }


/* 发展下级代理：账号与报价拆分，价格随小时价即时折算 */
.create-mask { padding: 20px; overflow-y: auto; background: #0f172a7a; -webkit-backdrop-filter: blur(5px); backdrop-filter: blur(5px); }
.create-modal { width: min(820px, calc(100vw - 32px)); max-width: 820px; max-height: calc(100vh - 40px); overflow: auto; border-radius: 18px; border-color: color-mix(in srgb, var(--border) 72%, transparent); box-shadow: 0 28px 90px rgba(15, 23, 42, .25); }
.create-head { display: flex; align-items: center; gap: 14px; padding: 21px 25px; border-bottom: 1px solid var(--border-subtle); background: linear-gradient(115deg, var(--bg-container), color-mix(in srgb, var(--primary) 5%, var(--bg-container))); }
.create-mark { display: grid; flex: none; width: 46px; height: 46px; place-items: center; border: 1px solid color-mix(in srgb, var(--primary) 18%, var(--border)); border-radius: 14px; background: color-mix(in srgb, var(--primary) 9%, var(--bg-container)); color: var(--primary); }
.create-heading { min-width: 0; }
.create-eyebrow { color: var(--text-tertiary); font: 650 9px/1.4 var(--font-mono, monospace); letter-spacing: .12em; }
.create-heading h2 { margin: 3px 0 2px; color: var(--text-primary); font-size: 19px; font-weight: 650; letter-spacing: -.25px; }
.create-heading p { margin: 0; color: var(--text-tertiary); font-size: 11.5px; }
.close-btn { display: grid; flex: none; width: 30px; height: 30px; margin-left: auto; place-items: center; border: 1px solid var(--border-subtle); border-radius: 9px; color: var(--text-tertiary); font-size: 21px; line-height: 1; }
.close-btn:hover { background: var(--bg-layout); color: var(--text-primary); }
.create-grid { display: grid; grid-template-columns: minmax(0, .94fr) minmax(0, 1.06fr); gap: 25px; padding: 21px 25px 18px; }
.create-section { min-width: 0; }
.section-heading { display: flex; align-items: center; gap: 10px; margin-bottom: 17px; }
.section-index { display: grid; flex: none; width: 27px; height: 27px; place-items: center; border-radius: 8px; background: var(--bg-layout); color: var(--text-secondary); font: 650 10px var(--font-mono, monospace); }
.section-heading h3 { margin: 0; color: var(--text-primary); font-size: 13px; font-weight: 650; }
.section-heading p { margin: 3px 0 0; color: var(--text-tertiary); font-size: 10.5px; }
.create-section .field { gap: 7px; margin-bottom: 15px; }
.create-section .field-label { display: flex; align-items: center; justify-content: space-between; color: var(--text-secondary); font-size: 11px; font-weight: 600; }
.create-section .input { width: 100%; height: 39px; padding: 0 11px; border-color: var(--border); border-radius: 9px; font-size: 12px; transition: border-color .15s, box-shadow .15s; }
.create-section .input:focus, .price-input-wrap:focus-within { border-color: var(--primary); outline: none; box-shadow: 0 0 0 3px color-mix(in srgb, var(--primary) 12%, transparent); }
.create-section .field-hint { min-height: 14px; font-size: 10px; line-height: 1.4; }
.hint-ok { color: var(--success-text); }
.hint-error { color: var(--danger-text); }
.password-line { gap: 6px; }
.password-line .input { min-width: 70px; flex: 1; }
.utility-btn { flex: none; padding: 0 9px; border: 1px solid var(--border); border-radius: 8px; color: var(--text-secondary); font-size: 10px; }
.utility-btn:hover { background: var(--bg-layout); color: var(--text-primary); }
.utility-btn.is-accent { border-color: color-mix(in srgb, var(--primary) 24%, var(--border)); color: var(--primary); }
.account-facts { display: grid; grid-template-columns: repeat(3, minmax(0,1fr)); gap: 7px; margin-top: 18px; padding-top: 15px; border-top: 1px solid var(--border-subtle); }
.account-facts > div { display: flex; align-items: center; gap: 7px; min-width: 0; }
.fact-icon { display: grid; flex: none; width: 25px; height: 25px; place-items: center; border-radius: 8px; background: var(--bg-layout); color: var(--text-secondary); font-size: 11px; font-weight: 700; }
.account-facts > div > span:last-child { display: grid; gap: 2px; min-width: 0; }
.account-facts small { color: var(--text-tertiary); font-size: 9px; white-space: nowrap; }
.account-facts strong { color: var(--text-primary); font-size: 10px; font-weight: 650; white-space: nowrap; }
.pricing-section { padding-left: 24px; border-left: 1px solid var(--border-subtle); }
.my-price-card { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin: -1px 0 15px; padding: 11px 13px; border: 1px solid color-mix(in srgb, var(--primary) 17%, var(--border)); border-radius: 10px; background: color-mix(in srgb, var(--primary) 5%, var(--bg-container)); }
.my-price-card > div { display: grid; gap: 3px; }
.price-caption { color: var(--text-secondary); font-size: 10px; font-weight: 600; }
.my-price-card small { color: var(--text-tertiary); font-size: 9px; font-weight: 450; }
.my-price-card > strong { color: var(--primary); font-size: 18px; font-weight: 700; font-variant-numeric: tabular-nums; }
.my-price-card > strong small { margin-left: 3px; }
.price-field .field-label i { color: var(--text-tertiary); font-size: 9px; font-style: normal; font-weight: 450; }
.price-input-wrap { display: flex; align-items: center; height: 44px; padding: 0 11px; border: 1px solid var(--border); border-radius: 10px; background: var(--bg-container); transition: border-color .15s, box-shadow .15s; }
.price-input-wrap .currency { margin-right: 7px; color: var(--text-tertiary); font-size: 14px; font-weight: 600; }
.price-input { width: 100%; min-width: 0; border: 0; outline: 0; background: transparent; color: var(--text-primary); font-size: 18px; font-weight: 700; font-variant-numeric: tabular-nums; }
.price-input::-webkit-inner-spin-button, .price-input::-webkit-outer-spin-button { margin-left: 7px; }
.price-unit { flex: none; margin-left: 8px; color: var(--text-tertiary); font-size: 10px; }
.estimate-card { overflow: hidden; border: 1px solid var(--border-subtle); border-radius: 11px; background: var(--bg-container); }
.estimate-head { display: flex; justify-content: space-between; padding: 9px 12px; border-bottom: 1px solid var(--border-subtle); background: var(--bg-layout); color: var(--text-secondary); font-size: 10px; font-weight: 600; }
.estimate-head span:last-child { color: var(--text-tertiary); font-size: 9px; font-weight: 450; }
.estimate-row { display: flex; align-items: center; justify-content: space-between; padding: 8px 12px; border-bottom: 1px solid var(--border-subtle); color: var(--text-secondary); font-size: 10px; }
.estimate-row:last-child { border-bottom: 0; }
.estimate-row > span { display: flex; align-items: center; gap: 5px; }
.estimate-row i { color: var(--text-tertiary); font-size: 9px; font-style: normal; }
.estimate-row strong { color: var(--text-primary); font-size: 12px; font-weight: 650; font-variant-numeric: tabular-nums; }
.estimate-row strong small { margin-left: 4px; color: var(--text-tertiary); font-size: 9px; font-weight: 450; }
.estimate-row.is-primary strong { color: var(--primary); }
.margin-card { margin-top: 10px; padding: 11px 12px 10px; border: 1px solid color-mix(in srgb, #16845b 22%, var(--border)); border-radius: 11px; background: color-mix(in srgb, #16845b 5%, var(--bg-container)); }
.margin-card.is-invalid { border-color: color-mix(in srgb, #b54747 20%, var(--border)); background: color-mix(in srgb, #b54747 4%, var(--bg-container)); }
.margin-title { display: flex; align-items: center; gap: 8px; }
.margin-icon { display: grid; width: 24px; height: 24px; place-items: center; border-radius: 8px; background: color-mix(in srgb, var(--success-text) 12%, transparent); color: var(--success-text); font-size: 13px; font-weight: 700; }
.margin-card.is-invalid .margin-icon { background: color-mix(in srgb, var(--danger-text) 12%, transparent); color: var(--danger-text); }
.margin-title > span:last-child { display: grid; gap: 2px; }
.margin-title strong { color: var(--text-primary); font-size: 10px; font-weight: 650; }
.margin-title small { color: var(--text-tertiary); font-size: 9px; }
.margin-values { display: grid; grid-template-columns: repeat(3,1fr); gap: 8px; margin-top: 10px; }
.margin-values > div { display: grid; gap: 3px; }
.margin-values small { color: var(--text-tertiary); font-size: 9px; }
.margin-values strong { color: var(--success-text); font-size: 13px; font-weight: 700; font-variant-numeric: tabular-nums; }
.margin-card.is-invalid .margin-values strong { color: var(--danger-text); }
.estimate-footnote { margin: 7px 0 0; color: var(--text-tertiary); font-size: 9px; line-height: 1.5; }
.create-note { display: flex; align-items: flex-start; gap: 9px; margin: 0 25px 17px; padding: 10px 12px; border: 1px solid var(--border-subtle); border-radius: 10px; background: var(--bg-layout); }
.note-icon { display: grid; flex: none; width: 17px; height: 17px; place-items: center; border: 1px solid var(--border); border-radius: 50%; color: var(--text-tertiary); font: 650 10px Georgia, serif; }
.create-note p { margin: 0; color: var(--text-secondary); font-size: 10px; line-height: 1.55; }
.create-foot { display: flex; justify-content: flex-end; gap: 8px; padding: 13px 25px 17px; border-top: 1px solid var(--border-subtle); }
.create-foot .btn { min-height: 36px; padding: 0 14px; }
.create-submit { display: inline-flex; align-items: center; gap: 7px; }
.create-submit:disabled { cursor: not-allowed; opacity: .48; }
.agent-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 5px; min-width: 360px; }
.agent-actions .btn { white-space: nowrap; }
.agent-actions .is-disable { color: var(--danger-text); }
.agent-actions .is-enable { color: var(--success-text); }
.list-tools { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin: 0 0 12px; }
.search-box { display: flex; align-items: center; gap: 7px; height: 36px; min-width: 220px; padding: 0 10px; border: 1px solid var(--border); border-radius: var(--radius-control); background: var(--bg-container); color: var(--text-tertiary); }
.search-box:focus-within { border-color: var(--primary); box-shadow: 0 0 0 3px color-mix(in srgb, var(--primary) 10%, transparent); }
.search-input { width: 100%; min-width: 0; border: 0; outline: 0; background: transparent; color: var(--text-primary); font-size: var(--fs-body); }
.filter-select { height: 36px; max-width: 100%; padding: 0 28px 0 10px; border: 1px solid var(--border); border-radius: var(--radius-control); background: var(--bg-container); color: var(--text-primary); font-size: var(--fs-body); outline: none; }
.filter-select:focus { border-color: var(--primary); }
.list-count { margin-left: auto; color: var(--text-tertiary); font-size: var(--fs-caption); }
.status-chips { display: flex; flex-wrap: wrap; gap: 5px; }
.detail-modal { width: min(900px, calc(100vw - 32px)); max-width: 900px; max-height: calc(100vh - 40px); overflow: auto; border-radius: 18px; border-color: color-mix(in srgb, var(--border) 72%, transparent); box-shadow: 0 28px 90px rgba(15, 23, 42, .25); }
.detail-body { display: grid; gap: 14px; padding: 18px 25px; }
.detail-state { padding: 34px 0; color: var(--text-tertiary); text-align: center; font-size: var(--fs-caption); }
.detail-state.is-error { color: var(--danger-text); }
.detail-summary { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); gap: 8px; }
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
.transfer-mask { padding: 20px; overflow-y: auto; background: #0f172a7a; -webkit-backdrop-filter: blur(5px); backdrop-filter: blur(5px); }
.transfer-modal { width: min(600px, calc(100vw - 32px)); max-width: 600px; max-height: calc(100vh - 40px); overflow: auto; border-radius: 18px; border-color: color-mix(in srgb, var(--border) 72%, transparent); box-shadow: 0 28px 90px rgba(15, 23, 42, .25); }
.status-modal { width: min(520px, calc(100vw - 32px)); max-width: 520px; }
.transfer-head { display: flex; align-items: center; gap: 14px; padding: 21px 25px; border-bottom: 1px solid var(--border-subtle); background: linear-gradient(115deg, var(--bg-container), color-mix(in srgb, var(--primary) 5%, var(--bg-container))); }
.transfer-heading { min-width: 0; }
.transfer-heading h2 { margin: 3px 0 2px; color: var(--text-primary); font-size: 19px; font-weight: 650; letter-spacing: -.25px; }
.transfer-heading p { margin: 0; color: var(--text-tertiary); font-size: 11.5px; }
.transfer-body { display: grid; gap: 20px; padding: 20px 25px 18px; }
.transfer-parties { display: grid; grid-template-columns: 1fr 28px 1fr; align-items: center; gap: 12px; padding: 14px; border: 1px solid var(--border-subtle); border-radius: 12px; background: var(--bg-layout); }
.transfer-parties > div { display: grid; gap: 5px; min-width: 0; }
.transfer-parties span { color: var(--text-tertiary); font-size: 10px; }
.transfer-parties strong { overflow: hidden; color: var(--text-primary); font-size: 12px; text-overflow: ellipsis; }
.transfer-parties b { color: var(--primary); font-size: 15px; font-variant-numeric: tabular-nums; }
.transfer-parties > i { color: var(--text-tertiary); font-size: 18px; font-style: normal; text-align: center; }
.transfer-section { min-width: 0; }
.transfer-section .section-heading { margin-bottom: 12px; }
.transfer-section .field { gap: 7px; }
.transfer-section .field-label { color: var(--text-secondary); font-size: 11px; font-weight: 600; }
.transfer-amount-wrap { height: 48px; }
.transfer-amount-wrap .price-input { font-size: 20px; }
.transfer-note-input { width: 100%; height: 40px; padding: 0 11px; border-color: var(--border); border-radius: 9px; font-size: 12px; }
.transfer-note-input:focus { border-color: var(--primary); outline: none; box-shadow: 0 0 0 3px color-mix(in srgb, var(--primary) 12%, transparent); }
.transfer-footnote { margin: -8px 0 0; color: var(--text-tertiary); font-size: 10px; }
.transfer-foot { padding: 13px 25px 17px; }
.status-body { padding-top: 18px; }
.status-callout { padding: 14px 15px; border: 1px solid var(--border-subtle); border-radius: 11px; background: var(--bg-layout); }
.status-callout strong { color: var(--text-primary); font-size: 12px; }
.status-callout p { margin: 6px 0 0; color: var(--text-tertiary); font-size: 10.5px; line-height: 1.55; }
.status-callout.is-warning { border-color: color-mix(in srgb, #b54747 24%, var(--border)); background: color-mix(in srgb, #b54747 5%, var(--bg-container)); }
.status-callout.is-positive { border-color: color-mix(in srgb, #16845b 24%, var(--border)); background: color-mix(in srgb, #16845b 5%, var(--bg-container)); }
@media (max-width: 720px) {
  .create-mask, .transfer-mask { place-items: start center; padding: 12px; }
  .create-modal, .transfer-modal, .detail-modal { width: min(560px, calc(100vw - 24px)); max-height: calc(100vh - 24px); max-height: calc(100dvh - 24px); }
  .create-head, .transfer-head { padding: 17px; }
  .transfer-body { gap: 16px; padding: 17px; }
  .detail-body { padding: 15px 17px; }
  .detail-summary { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .detail-grid { grid-template-columns: 1fr; }
  .list-count { width: 100%; margin-left: 0; }
  .search-box { flex: 1; min-width: 180px; }
  .create-grid { grid-template-columns: 1fr; gap: 18px; padding: 18px 17px; }
  .pricing-section { padding: 17px 0 0; border-top: 1px solid var(--border-subtle); border-left: 0; }
  .create-note { margin: 0 17px 14px; }
  .create-foot, .transfer-foot { padding: 12px 17px 15px; }
  .status-modal { width: min(520px, calc(100vw - 24px)); }
}
@media (max-width: 420px) {
  .detail-summary { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .detail-chip-note { width: 100%; margin-left: 0; }
  .create-mark { width: 38px; height: 38px; border-radius: 11px; }
  .create-eyebrow { font-size: 8px; }
  .create-heading h2 { font-size: 16px; }
  .create-heading p { max-width: 220px; font-size: 10px; }
  .account-facts { gap: 4px; }
  .account-facts > div { gap: 4px; }
  .fact-icon { width: 22px; height: 22px; }
  .account-facts small { font-size: 8px; }
  .account-facts strong { font-size: 9px; }
}
</style>
