<script setup lang="ts">
import { alertDialog } from '../../composables/useDialog'
import { copyText } from '../../utils/clipboard'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { adminApi } from '../../api/admin'

interface RechargeCode {
  id: number
  code: string
  amount: number
  status: 'unused' | 'used' | 'void'
  used_by?: number
  used_by_name?: string
  used_time?: string
  remark?: string
  create_time?: string
}

const items = ref<RechargeCode[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const keyword = ref('')
const statusFilter = ref<'' | 'unused' | 'used' | 'void'>('')
const loading = ref(true)
const error = ref('')
const refreshing = ref(false)
const copiedId = ref<number | null>(null)

/* 更多筛选 */
const showMore = ref(false)
const amountMin = ref<number | ''>('')
const amountMax = ref<number | ''>('')

/* 选择 */
const selectedIds = ref<number[]>([])
const allChecked = computed(() => items.value.length > 0 && selectedIds.value.length === items.value.length)

const submitting = ref(false)

/* 生成弹窗 */
const showGenerate = ref(false)
const genForm = ref({ amount: 100, count: 10, valid_days: 0, note: '' })
const generated = ref<{ codes: string[]; batch?: string } | null>(null)

/* 作废确认 */
const showVoid = ref(false)
const voidTargets = ref<RechargeCode[]>([])

const statusTabs = [
  { key: '' as const, label: '全部' },
  { key: 'unused' as const, label: '未使用' },
  { key: 'used' as const, label: '已使用' },
  { key: 'void' as const, label: '已作废' },
]

/* ══ 统计 ══ */
const stats = computed(() => {
  const list = items.value
  const unused = list.filter((c) => c.status === 'unused')
  return {
    count: total.value || list.length,
    unusedCount: unused.length,
    unusedAmount: unused.reduce((s, c) => s + Number(c.amount || 0), 0),
    amountSum: list.reduce((s, c) => s + Number(c.amount || 0), 0),
  }
})

const genTotal = computed(() => Number(genForm.value.amount || 0) * Number(genForm.value.count || 0))

/** 前端金额过滤（后端不支持区间，按当前页过滤） */
const shown = computed(() => {
  const min = amountMin.value === '' ? null : Number(amountMin.value)
  const max = amountMax.value === '' ? null : Number(amountMax.value)
  if (min === null && max === null) return items.value
  return items.value.filter((c) => {
    const v = Number(c.amount)
    if (min !== null && v < min) return false
    if (max !== null && v > max) return false
    return true
  })
})

async function load(showLoading = true) {
  if (showLoading) loading.value = true
  error.value = ''
  try {
    const qs = new URLSearchParams({ page: String(page.value), page_size: String(pageSize.value) })
    if (statusFilter.value) qs.set('status', statusFilter.value)
    if (keyword.value.trim()) qs.set('keyword', keyword.value.trim())
    const r = await adminApi.get<any>('/recharge-codes?' + qs)
    items.value = r.items || []
    total.value = r.total || 0
    selectedIds.value = []
  } catch (e: any) {
    error.value = e?.message || '读取失败'
    items.value = []
    total.value = 0
  } finally {
    if (showLoading) loading.value = false
  }
}

async function refresh() {
  refreshing.value = true
  await load(false)
  setTimeout(() => { refreshing.value = false }, 400)
}

function search() { page.value = 1; load() }
function setStatus(s: '' | 'unused' | 'used' | 'void') {
  statusFilter.value = s
  page.value = 1
  load()
}

/* ══ 选择 ══ */
function toggleOne(id: number) {
  const i = selectedIds.value.indexOf(id)
  if (i >= 0) selectedIds.value.splice(i, 1)
  else selectedIds.value.push(id)
}
function toggleAll() {
  if (allChecked.value) selectedIds.value = []
  else selectedIds.value = items.value.map((c) => c.id)
}

/* ══ 复制 ══ */
async function copyCode(code: string, id?: number) {
  try {
  await copyText(code)
    if (id) {
      copiedId.value = id
      setTimeout(() => { copiedId.value = null }, 1200)
    }
  } catch { /* 忽略 */ }
}
function shortCode(code: string) {
  return code.length > 26 ? code.slice(0, 24) + '…' : code
}
/** 卡号按首个连字符切成「前缀 / 其余」分别着色 */
function splitCode(code: string) {
  const i = code.indexOf('-')
  if (i <= 0) return { prefix: '', rest: code }
  return { prefix: code.slice(0, i + 1), rest: code.slice(i + 1) }
}

/* ══ 导出 CSV ══ */
function exportCsv() {
  const rows = shown.value
  if (!rows.length) { alertDialog('当前没有可导出的数据'); return }
  const head = ['卡号', '面值', '状态', '使用人', '使用时间', '备注', '生成时间']
  const body = rows.map((c) => [
    c.code,
    Number(c.amount).toFixed(2),
    statusInfo(c.status).label,
    c.used_by_name || '',
    c.used_time ? c.used_time.replace('T', ' ') : '',
    c.remark || '',
    c.create_time ? c.create_time.replace('T', ' ') : '',
  ])
  const csv = [head, ...body].map((r) => r.map((v) => `"${String(v).replace(/"/g, '""')}"`).join(',')).join('\r\n')
  const blob = new Blob(['\uFEFF' + csv], { type: 'text/csv;charset=utf-8' })
  const a = document.createElement('a')
  a.href = URL.createObjectURL(blob)
  a.download = `充值卡密_${new Date().toISOString().slice(0, 10)}.csv`
  a.click()
  URL.revokeObjectURL(a.href)
}

/* ══ 生成 ══ */
function openGenerate() {
  genForm.value = { amount: 100, count: 10, valid_days: 0, note: '' }
  generated.value = null
  showGenerate.value = true
}

async function doGenerate() {
  if (submitting.value) return
  const amt = Number(genForm.value.amount)
  const cnt = Number(genForm.value.count)
  if (!(amt > 0)) { alertDialog('面值需大于 0'); return }
  if (!(cnt >= 1 && cnt <= 500)) { alertDialog('数量需在 1 ~ 500 之间'); return }
  if (Number(genForm.value.valid_days) < 0) { alertDialog('有效期不能为负'); return }

  submitting.value = true
  try {
    const r = await adminApi.post<any>('/recharge-codes/generate', {
      amount: amt,
      count: cnt,
      valid_days: Number(genForm.value.valid_days) || 0,
      note: genForm.value.note.trim() || null,
    })
    generated.value = { codes: r.codes || [], batch: r.batch }
    await load(false)
  } catch (e: any) {
    alertDialog(e?.message || '生成失败')
  } finally {
    submitting.value = false
  }
}

async function copyAll() {
  const codes = generated.value?.codes || []
  if (!codes.length) return
  try {
  await copyText(codes.join('\n'))
    alertDialog(`已复制 ${codes.length} 个卡号`)
  } catch {
    alertDialog('复制失败，请手动选中')
  }
}

/* ══ 作废（单个/批量）══ */
function askVoidOne(c: RechargeCode) {
  voidTargets.value = [c]
  showVoid.value = true
}
function askVoidSelected() {
  const list = items.value.filter((c) => selectedIds.value.includes(c.id) && c.status === 'unused')
  if (!list.length) { alertDialog('选中的卡密里没有「未使用」的，无法作废'); return }
  voidTargets.value = list
  showVoid.value = true
}
async function doVoid() {
  if (!voidTargets.value.length || submitting.value) return
  submitting.value = true
  try {
    for (const c of voidTargets.value) {
      await adminApi.post(`/recharge-codes/${c.id}/void`)
    }
    showVoid.value = false
    voidTargets.value = []
    await load(false)
  } catch (e: any) {
    alertDialog(e?.message || '作废失败')
  } finally {
    submitting.value = false
  }
}

/* ══ 工具 ══ */
function money(n?: number) {
  return n === undefined || n === null ? '—' : '¥' + Number(n).toFixed(2)
}
function dt(s?: string) {
  return s ? s.replace('T', ' ').slice(0, 16) : '—'
}

const STATUS_MAP = {
  unused: { label: '未使用', cls: 'is-ok' },
  used: { label: '已使用', cls: 'is-blue' },
  void: { label: '已作废', cls: 'is-off' },
} as const
function statusInfo(s: string) {
  return STATUS_MAP[s as keyof typeof STATUS_MAP] || { label: s, cls: 'is-idle' }
}

function onKeydown(e: KeyboardEvent) {
  if (e.key !== 'Escape') return
  if (showVoid.value) { showVoid.value = false; return }
  if (showGenerate.value) { showGenerate.value = false }
}

onMounted(() => {
  load()
  document.addEventListener('keydown', onKeydown)
})
onBeforeUnmount(() => document.removeEventListener('keydown', onKeydown))
</script>

<template>
  <div class="admin-page rc-page">
    <header class="rc-masthead a-rise">
      <div class="rc-masthead-copy">
        <div class="rc-kicker"><span></span> 资金工具 / 充值卡密</div>
        <h1 class="page-title">充值卡密 <small>发行工作台</small></h1>
        <p class="page-desc">按批次发行固定面值凭证，代理兑换后余额即时到账。</p>
      </div>

      <div class="head-actions">
        <button class="btn-line" @click="exportCsv">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
            <path d="M7 10l5 5 5-5M12 15V3" />
          </svg>
          导出 CSV
        </button>
        <button class="btn btn-primary btn-sm" @click="openGenerate">
          <span class="plus-circle">
            <svg width="9" height="9" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3">
              <path d="M12 5v14M5 12h14" />
            </svg>
          </span>
          新建发行批次
        </button>
        <button class="btn-icon" :class="{ 'is-spinning': refreshing }" title="刷新" @click="refresh">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M3 12a9 9 0 1 0 3-6.7L3 8" /><path d="M3 3v5h5" />
          </svg>
        </button>
      </div>
    </header>

    <section class="rc-ledger-summary a-rise" aria-label="充值卡密库存总览">
      <div class="rc-ledger-primary">
        <span class="rc-ledger-label">本页待兑换面值</span>
        <strong>{{ money(stats.unusedAmount) }}</strong>
        <span class="rc-ledger-caption">当前页库存 · 未使用卡密可兑换总额</span>
      </div>
      <div class="rc-ledger-metrics">
        <div><span>累计发行</span><b>{{ stats.count }}<small>张</small></b></div>
        <div><span>本页待兑</span><b>{{ stats.unusedCount }}<small>张</small></b></div>
        <div><span>本页面值</span><b>{{ money(stats.amountSum) }}</b></div>
      </div>
      <div class="rc-ledger-index" aria-hidden="true"><span>RC</span><i></i><b>ISSUE<br>LEDGER</b></div>
    </section>

    <div v-if="error" class="err-note a-rise">{{ error }}</div>

    <!-- ══ 筛选栏（3 个独立容器）══ -->
    <div class="filter-row a-rise">
      <!-- 1. 搜索 -->
      <div class="fb-search">
        <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor"
             stroke-width="2" stroke-linecap="round">
          <circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5" />
        </svg>
        <input v-model="keyword" placeholder="搜索卡号或备注…" @keyup.enter="search" />
        <button v-if="keyword" class="fb-clear" @click="keyword = ''; search()">
          <svg width="10" height="10" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="2.4" stroke-linecap="round"><path d="M18 6L6 18M6 6l12 12" /></svg>
        </button>
      </div>

      <!-- 2. 状态胶囊 -->
      <div class="status-tabs">
        <button
          v-for="s in statusTabs"
          :key="s.key"
          class="status-tab"
          :class="{ active: statusFilter === s.key }"
          @click="setStatus(s.key)"
        >
          {{ s.label }}
        </button>
      </div>

      <!-- 3. 更多筛选 -->
      <button class="more-btn" :class="{ 'is-open': showMore }" @click="showMore = !showMore">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
             stroke-width="1.8" stroke-linecap="round">
          <path d="M4 6h16M7 12h10M10 18h4" />
        </svg>
        更多筛选
      </button>
    </div>

    <!-- 更多筛选（展开区） -->
    <div v-if="showMore" class="more-panel a-rise">
      <label class="mp-field">
        <span>面值下限</span>
        <div class="mp-input">
          <span class="mp-prefix">¥</span>
          <input v-model.number="amountMin" type="number" min="0" placeholder="不限" />
        </div>
      </label>
      <label class="mp-field">
        <span>面值上限</span>
        <div class="mp-input">
          <span class="mp-prefix">¥</span>
          <input v-model.number="amountMax" type="number" min="0" placeholder="不限" />
        </div>
      </label>
      <button class="btn-line" @click="amountMin = ''; amountMax = ''">重置</button>
      <span class="mp-hint">金额筛选作用于当前页</span>
    </div>

    <!-- ══ 提示条 ══ -->
    <div class="hint-bar a-rise">
      <span class="hint-text">
        勾选下方卡密可批量作废；点击任意卡号可复制
      </span>
      <div class="hint-actions">
        <template v-if="selectedIds.length">
          <span class="hint-count">已选 {{ selectedIds.length }} 张</span>
          <button class="btn-line is-danger" @click="askVoidSelected">批量作废</button>
          <button class="btn-line" @click="selectedIds = []">取消</button>
        </template>
        <button v-else class="btn-line" @click="toggleAll">
          {{ allChecked ? '取消本页全选' : '本页全选' }}
        </button>
      </div>
    </div>

    <section class="rc-register a-rise">
      <div class="rc-register-head">
        <div>
          <div class="rc-register-kicker">REGISTER / {{ String(page).padStart(2, '0') }}</div>
          <h2>卡密名册</h2>
        </div>
        <span>{{ shown.length }} 条当前结果 · 共 {{ total }} 条</span>
      </div>
      <div class="table-wrap">
        <table class="table rc-table">
          <colgroup>
            <col style="width: 42px" />
            <col style="width: 268px" />
            <col style="width: 118px" />
            <col style="width: 112px" />
            <col style="width: 132px" />
            <col style="width: 168px" />
            <col />
            <col style="width: 110px" />
          </colgroup>
          <thead>
            <tr>
              <th class="col-check">
                <input type="checkbox" :checked="allChecked" @change="toggleAll" />
              </th>
              <th>卡号</th>
              <th>面值</th>
              <th>状态</th>
              <th>使用人</th>
              <th>使用时间</th>
              <th>备注</th>
              <th class="col-op">操作</th>
            </tr>
          </thead>
          <tbody>
            <template v-if="loading">
              <tr v-for="i in 5" :key="'sk' + i" class="sk-row">
                <td><div class="sk" style="width:14px;height:14px;border-radius:4px"></div></td>
                <td>
                  <div class="sk" :style="{ width: (200 - i * 16) + 'px', height: '12px' }"></div>
                </td>
                <td><div class="sk" style="width:64px;height:13px"></div></td>
                <td><div class="sk" style="width:52px;height:20px;border-radius:6px"></div></td>
                <td><div class="sk" style="width:44px;height:11px"></div></td>
                <td><div class="sk" style="width:76px;height:11px"></div></td>
                <td></td>
              </tr>
            </template>
            <tr v-else-if="!shown.length">
              <td colspan="7">
                <div class="empty-state">
                  <div class="es-icon">
                    <svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round">
                      <rect x="2" y="5" width="20" height="14" rx="2" />
                      <path d="M2 10h20M7 15h4" />
                    </svg>
                  </div>
                  <p class="es-title">
                    {{ keyword || statusFilter ? '没有符合条件的卡密' : '还没有充值卡密' }}
                  </p>
                  <p class="es-desc">
                    {{ keyword || statusFilter
                      ? '换个关键字或状态再试试'
                      : '生成一批面值卡密，发给代理用于账户充值' }}
                  </p>
                  <button
                    v-if="!keyword && !statusFilter"
                    class="btn-dark"
                    style="margin-top:14px"
                    @click="openGenerate"
                  >
                    <span class="plus-circle">
                      <svg width="9" height="9" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3">
                        <path d="M12 5v14M5 12h14" />
                      </svg>
                    </span>
                    生成卡密
                  </button>
                  <button
                    v-else
                    class="btn-line"
                    style="margin-top:14px"
                    @click="keyword = ''; statusFilter = ''; search()"
                  >
                    清除筛选
                  </button>
                </div>
              </td>
            </tr>

            <tr v-for="c in shown" :key="c.id" :class="{ 'is-selected': selectedIds.includes(c.id) }">
              <td class="col-check">
                <input
                  type="checkbox"
                  :checked="selectedIds.includes(c.id)"
                  @change="toggleOne(c.id)"
                />
              </td>

              <!-- 卡号（单行） -->
              <td>
                <div class="code-row" :title="'生成于 ' + (c.create_time ? c.create_time.replace('T', ' ') : '—')">
                  <span class="code mono">
                    <span v-if="splitCode(c.code).prefix" class="code-prefix">{{ splitCode(c.code).prefix }}</span>{{ splitCode(c.code).rest }}
                  </span>
                  <button class="copy-btn" title="复制完整卡号" @click="copyCode(c.code, c.id)">
                    <svg v-if="copiedId !== c.id" width="11" height="11" viewBox="0 0 24 24" fill="none"
                         stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                      <rect x="9" y="9" width="12" height="12" rx="2" />
                      <path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
                    </svg>
                    <svg v-else width="11" height="11" viewBox="0 0 24 24" fill="none"
                         stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                      <path d="m5 12 5 5L20 7" />
                    </svg>
                  </button>
                </div>
              </td>

              <!-- 面值 -->
              <td class="amount-cell">
                <span class="amt-num">{{ money(c.amount) }}</span>
              </td>

              <!-- 状态 -->
              <td>
                <span class="badge" :class="statusInfo(c.status).cls">
                  {{ statusInfo(c.status).label }}
                </span>
              </td>

              <!-- 使用人 -->
              <td>
                <span v-if="c.used_by_name" class="agent-name">{{ c.used_by_name }}</span>
                <span v-else class="muted">—</span>
              </td>

              <!-- 使用时间（单行） -->
              <td>
                <span class="date-line" :class="{ 'is-empty': !c.used_time }">
                  {{ c.used_time ? dt(c.used_time) : '未使用' }}
                </span>
              </td>

              <!-- 备注（独立列） -->
              <td>
                <span v-if="c.remark" class="remark-text" :title="c.remark">{{ c.remark }}</span>
                <span v-else class="muted">—</span>
              </td>

              <!-- 操作 -->
              <td class="col-op">
                <button
                  v-if="c.status === 'unused'"
                  class="op-text is-danger"
                  @click="askVoidOne(c)"
                >
                  <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                       stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                    <circle cx="12" cy="12" r="9" /><path d="m5.6 5.6 12.8 12.8" />
                  </svg>
                  作废
                </button>
                <span v-else class="op-text is-muted">—</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <!-- 分页 -->
      <div class="table-foot">
        <span class="tf-info">共 {{ total }} 条记录</span>
        <div class="tf-right">
          <div class="pager">
            <button class="pg-btn" :disabled="page === 1" @click="page--; load(false)">‹</button>
            <span class="pg-current">{{ page }}</span>
            <button class="pg-btn" :disabled="page * pageSize >= total" @click="page++; load(false)">›</button>
          </div>
          <select v-model.number="pageSize" class="pg-size" @change="page = 1; load()">
            <option :value="10">10 / 页</option>
            <option :value="20">20 / 页</option>
            <option :value="50">50 / 页</option>
          </select>
        </div>
      </div>
    </section>

    <!-- ══ 生成弹窗 ══ -->
    <Transition name="fade">
      <div v-if="showGenerate" class="modal-mask">
        <div class="modal" role="dialog" aria-modal="true">
          <header class="modal-head">
            <div>
              <h3 class="modal-title">{{ generated ? '生成完成' : '生成充值卡密' }}</h3>
              <p class="modal-sub">
                {{ generated ? `共 ${generated.codes.length} 个卡号` : '按面值批量生成，任何代理都能兑换' }}
              </p>
            </div>
            <button class="op-btn" aria-label="关闭" @click="showGenerate = false">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                   stroke-width="2" stroke-linecap="round"><path d="M18 6L6 18M6 6l12 12" /></svg>
            </button>
          </header>

          <div v-if="generated" class="modal-body">
            <div class="result-summary">
              <span>{{ money(genForm.amount) }} × {{ generated.codes.length }} 张</span>
              <span class="rs-total">{{ money(Number(genForm.amount) * generated.codes.length) }}</span>
            </div>
            <div class="code-list">
              <div v-for="(code, i) in generated.codes" :key="i" class="cl-row">
                <span class="cl-idx">{{ String(i + 1).padStart(2, '0') }}</span>
                <span class="cl-code">{{ code }}</span>
              </div>
            </div>
          </div>

          <div v-else class="modal-body">
            <div class="row-2">
              <label class="field">
                <span class="field-label">面值（元）</span>
                <div class="input-line">
                  <span class="input-prefix">¥</span>
                  <input v-model.number="genForm.amount" class="input" type="number" min="1" step="10" />
                </div>
              </label>
              <label class="field">
                <span class="field-label">数量（张）</span>
                <input v-model.number="genForm.count" class="input" type="number" min="1" max="500" />
              </label>
            </div>

            <label class="field">
              <span class="field-label">有效期（天）</span>
              <div class="input-line">
                <input v-model.number="genForm.valid_days" class="input" type="number" min="0" />
                <span class="input-suffix">天</span>
              </div>
              <span class="field-hint">0 表示永久有效</span>
            </label>

            <label class="field">
              <span class="field-label">备注</span>
              <input v-model="genForm.note" class="input" placeholder="例如：2026-12 月进货" />
            </label>

            <div class="sum-box">
              <span>合计面值</span>
              <b>{{ money(genTotal) }}</b>
            </div>
          </div>

          <footer class="modal-foot">
            <template v-if="generated">
              <button class="btn-line" @click="copyAll">复制全部卡号</button>
              <button class="btn-dark" @click="showGenerate = false">完成</button>
            </template>
            <template v-else>
              <button class="btn-line" @click="showGenerate = false">取消</button>
              <button class="btn-dark" :disabled="submitting" @click="doGenerate">
                {{ submitting ? '生成中…' : '生成' }}
              </button>
            </template>
          </footer>
        </div>
      </div>
    </Transition>

    <!-- ══ 作废确认 ══ -->
    <Transition name="fade">
      <div v-if="showVoid" class="modal-mask">
        <div class="modal is-sm" role="dialog" aria-modal="true">
          <header class="modal-head">
            <h3 class="modal-title">
              作废{{ voidTargets.length > 1 ? ` ${voidTargets.length} 张` : '' }}卡密
            </h3>
            <button class="op-btn" aria-label="关闭" @click="showVoid = false">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                   stroke-width="2" stroke-linecap="round"><path d="M18 6L6 18M6 6l12 12" /></svg>
            </button>
          </header>
          <div class="modal-body">
            <template v-if="voidTargets.length === 1">
              <p class="del-text">确定作废「<b>{{ voidTargets[0].code }}</b>」吗？</p>
              <p class="del-note">
                面值 {{ money(voidTargets[0].amount) }} · 作废后无法再兑换，且不可恢复。
              </p>
            </template>
            <template v-else>
              <p class="del-text">确定作废选中的 <b>{{ voidTargets.length }}</b> 张卡密吗？</p>
              <p class="del-note">
                合计面值 {{ money(voidTargets.reduce((s, c) => s + Number(c.amount), 0)) }}
                · 作废后无法再兑换，且不可恢复。
              </p>
            </template>
          </div>
          <footer class="modal-foot">
            <button class="btn-line" @click="showVoid = false">取消</button>
            <button class="btn-danger" :disabled="submitting" @click="doVoid">
              {{ submitting ? '作废中…' : '确认作废' }}
            </button>
          </footer>
        </div>
      </div>
    </Transition>
  </div>
</template>

<style scoped>
.rc-page {
  max-width: 1500px;

  /* ── LobeChat 字体/排版规格 ── */
  --fs-body: 14px;
  --fs-caption: 12px;
  --fs-sm: 12px;
  --fs-2xs: 11px;

  --lb-text: var(--text-primary);
  --lb-text-2: var(--text-secondary);
  --lb-text-3: var(--text-tertiary);
  --lb-text-4: var(--text-tertiary);
  --lb-border: var(--border);
  --lb-border-2: var(--border-subtle);
  --lb-fill: var(--fill-active);
  --lb-fill-2: var(--fill-hover);
  --lb-fill-3: var(--bg-hover);
  --lb-fill-4: var(--bg-hover);
  --lb-bg: var(--bg-container);
  --lb-bg-layout: var(--bg-layout);

  --lb-radius: 8px;
  --lb-radius-sm: 6px;
  --lb-radius-xs: 4px;

  --lb-table-row-h: 47px;
  --lb-table-pad-y: 12px;
  --lb-table-pad-x: 16px;

  font-family: "HarmonyOS Sans", -apple-system, BlinkMacSystemFont,
    "Segoe UI Variable Display", "Segoe UI", Roboto, "Helvetica Neue", Arial,
    "HarmonyOS Sans SC", "PingFang SC", "Hiragino Sans GB",
    "Microsoft YaHei UI", "Microsoft YaHei", "Source Han Sans SC",
    "Noto Sans CJK SC", ui-sans-serif, system-ui, sans-serif;
  font-feature-settings: "cv01", "tnum", "kern";
  font-variation-settings: "opsz" auto, tabular-nums;
  text-autospace: normal;
  -webkit-font-smoothing: antialiased;
  text-wrap: pretty;
  font-synthesis: style;
  color: var(--lb-text);
}

/* ══ 页头 ══ */
.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 20px;
  margin-bottom: 16px;
  flex-wrap: wrap;
}
.head-main { min-width: 0; }
.page-title {
  margin: 0;
  font-size: 24px;
  font-weight: 600;
  letter-spacing: -0.3px;
  line-height: 1.33;
  color: var(--lb-text);
}
.page-desc {
  margin: 6px 0 0;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: var(--fs-body);
  line-height: 22px;
  color: var(--lb-text-2);
}

.chip {
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 8px;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-fill-4);
  box-shadow: inset 0 0 0 1px var(--lb-fill-2);
  font-size: var(--fs-caption);
  color: var(--lb-text-2);
  font-family: "Geist Mono", ui-monospace, Menlo, Consolas, monospace;
  font-variant-numeric: tabular-nums;
  font-feature-settings: "tnum";
}
.chip-info {
  background: var(--surface-tint-warning);
  box-shadow: inset 0 0 0 1px var(--border-warning);
  color: var(--warning-text);
}

.head-actions { display: flex; align-items: center; gap: 8px; flex: none; }

.btn-dark:hover:not(:disabled) { background: var(--primary-hover); }
.btn-dark:disabled { opacity: 0.4; cursor: not-allowed; }

.btn-line {
  display: inline-flex; align-items: center; gap: 6px;
  height: 32px; padding: 0 11px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border);
  background: var(--bg-container);
  color: var(--text-secondary);
  font-size: var(--fs-sm);
  cursor: pointer;
  transition: background var(--dur) var(--ease-standard), color var(--dur) var(--ease-standard),
              border-color var(--dur) var(--ease-standard);
}
.btn-line:hover { background: var(--bg-muted); color: var(--text-primary); }
.btn-line.is-danger { color: var(--danger-text); border-color: var(--border-danger); }
.btn-line.is-danger:hover { background: var(--surface-tint-danger); }

.btn-icon {
  display: grid; place-items: center;
  width: 32px; height: 32px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border);
  background: var(--bg-container);
  color: var(--text-tertiary);
  cursor: pointer;
  transition: background var(--dur) var(--ease-standard), color var(--dur) var(--ease-standard);
}
.btn-icon:hover { background: var(--bg-muted); color: var(--text-primary); }
.btn-icon.is-spinning svg { animation: spin 0.6s linear; }
@keyframes spin { to { transform: rotate(360deg); } }

.btn-danger {
  height: 32px; padding: 0 14px;
  border-radius: var(--radius-control);
  border: 1px solid var(--danger);
  background: var(--danger); color: #fff;
  font-size: var(--fs-sm); font-weight: 500; cursor: pointer;
}
.btn-danger:hover:not(:disabled) { opacity: 0.88; }
.btn-danger:disabled { opacity: 0.4; cursor: not-allowed; }

.err-note {
  padding: 10px 14px; margin-bottom: 12px;
  border-radius: var(--radius-control);
  background: var(--surface-tint-danger);
  box-shadow: inset 0 0 0 1px var(--border-danger);
  font-size: var(--fs-sm); color: var(--danger-text);
}

/* ══ 筛选栏（3 个独立容器）══ */
.filter-row {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
}

/* 1. 搜索容器 */
.fb-search {
  display: flex;
  align-items: center;
  gap: 9px;
  flex: 1;
  min-width: 0;
  height: 40px;
  padding: 0 14px;
  background: var(--lb-bg);
  border: 1px solid var(--lb-border);
  border-radius: 10px;
  color: var(--lb-text-3);
  transition: border-color 0.15s ease;
}
.fb-search:focus-within {
  border-color: #cccccc;
  color: var(--lb-text-2);
}
.fb-search input {
  flex: 1;
  min-width: 0;
  border: none;
  outline: none;
  background: transparent;
  font-size: 13px;
  color: var(--lb-text);
}
.fb-search input::placeholder { color: var(--lb-text-4); }
.fb-clear {
  flex: none;
  width: 18px;
  height: 18px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  color: var(--lb-text-3);
  background: var(--lb-fill-3);
  cursor: pointer;
  transition: background 0.15s ease, color 0.15s ease;
}
.fb-clear:hover { background: var(--lb-fill-2); color: var(--lb-text); }

/* 2. 状态胶囊容器（灰底） */
.status-tabs {
  display: flex;
  align-items: center;
  gap: 2px;
  flex: none;
  height: 40px;
  padding: 3px;
  border-radius: 10px;
  background: #f4f4f5;
}
.status-tab {
  height: 34px;
  padding: 0 13px;
  border-radius: 8px;
  font-size: 13px;
  color: var(--lb-text-2);
  cursor: pointer;
  white-space: nowrap;
  transition: background 0.15s ease, color 0.15s ease, box-shadow 0.15s ease;
}
.status-tab:hover:not(.active) {
  color: var(--lb-text);
}
.status-tab.active {
  background: var(--lb-bg);
  color: var(--lb-text);
  font-weight: 500;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.06);
}

/* 3. 更多筛选按钮 */
.more-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex: none;
  height: 40px;
  padding: 0 14px;
  border-radius: 10px;
  border: 1px solid var(--lb-border);
  background: var(--lb-bg);
  color: var(--lb-text-2);
  font-size: 13px;
  cursor: pointer;
  transition: background 0.15s ease, color 0.15s ease, border-color 0.15s ease;
}
.more-btn:hover { background: #fafafa; color: var(--lb-text); }
.more-btn.is-open {
  background: #f4f4f5;
  border-color: #e0e0e0;
  color: var(--lb-text);
}

/* 更多筛选面板 */
.more-panel {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 12px 16px;
  margin-bottom: 10px;
  background: #fafafa;
  border: 1px solid var(--lb-border-2);
  border-radius: 10px;
  flex-wrap: wrap;
}
.mp-field {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--lb-text-3);
}
.mp-input {
  display: flex;
  align-items: center;
  height: 30px;
  width: 130px;
  border: 1px solid var(--lb-border);
  border-radius: 6px;
  background: var(--lb-bg);
}
.mp-prefix {
  padding: 0 0 0 9px;
  font-size: 12px;
  color: var(--lb-text-4);
}
.mp-input input {
  flex: 1;
  min-width: 0;
  height: 100%;
  padding: 0 8px;
  border: none;
  outline: none;
  background: transparent;
  font-size: 12px;
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, Menlo, Consolas, monospace;
  color: var(--lb-text);
}
.mp-hint { font-size: 11px; color: var(--lb-text-4); margin-left: auto; }

/* ══ 提示条 ══ */
.hint-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 9px 14px;
  margin-bottom: 8px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-control);
  background: var(--bg-layout);
  flex-wrap: wrap;
}
.hint-text { font-size: var(--fs-caption); color: var(--text-tertiary); }
.hint-actions { display: flex; align-items: center; gap: 8px; flex: none; }
.hint-count {
  font-size: var(--fs-caption);
  color: var(--text-primary);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}

/* ══ 表格 ══ */
.panel {
  background: var(--lb-bg);
  border: 1px solid var(--lb-border-2);
  border-radius: 12px;
  overflow: hidden;
}
.table-wrap { overflow-x: auto; }
.rc-table {
  width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
  font-size: var(--fs-body);
  line-height: 20px;
}

.rc-table thead th {
  position: sticky;
  top: 0;
  z-index: 2;
  height: 40px;
  padding: 0 14px;
  text-align: left;
  font-size: 13px;
  font-weight: 500;
  letter-spacing: 0;
  color: var(--lb-text-2);
  background: #fafafa;
  border-bottom: 1px solid #e8e8e8;
  white-space: nowrap;
}

/* 表头首列左内边距与勾选对齐 */
.rc-table thead th.col-check { padding-left: 16px; }
.rc-table thead th.col-op { text-align: right; padding-right: 20px; }

.rc-table tbody td {
  overflow: hidden;
  text-overflow: ellipsis;
  padding: 12px 14px;
  border-bottom: 1px solid #0000000a;
  white-space: nowrap;
  vertical-align: middle;
  color: var(--lb-text);
  line-height: 20px;
}
.rc-table tbody tr:last-child td { border-bottom: none; }
/* 行 hover：背景 + 左边缘 2px 指示条 */
.rc-table tbody tr {
  transition: background var(--dur) var(--ease-standard);
}
/* 行悬停左指示条：挂在第一个 td 上（tr::before 会生成匿名单元格，破坏列对齐） */
.rc-table tbody td:first-child {
  position: relative;
}
.rc-table tbody td:first-child::after {
  content: '';
  position: absolute;
  left: 0;
  top: 8px;
  bottom: 8px;
  width: 2px;
  border-radius: 0 2px 2px 0;
  background: var(--text-primary);
  opacity: 0;
  transition: opacity var(--dur) var(--ease-standard);
  pointer-events: none;
}
.rc-table tbody tr:hover { background: #00000008; }
.rc-table tbody tr:hover td:first-child::after { opacity: 0.35; }
.rc-table tbody tr.is-selected { background: var(--lb-fill-4); }
.rc-table tbody tr.is-selected td:first-child::after { opacity: 1; }

.col-check { width: 42px; padding: 0 0 0 16px !important; }
.col-check input {
  width: 14px; height: 14px;
  cursor: pointer;
  accent-color: var(--text-primary);
}

.col-op { text-align: right; padding-right: 20px !important; }

.sk {
  background: var(--bg-muted);
  border-radius: var(--radius-small);
  animation: sk-shimmer 1.4s ease-in-out infinite;
}
@keyframes sk-shimmer {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.45; }
}

/* 空状态 */
.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 52px 20px 56px;
  text-align: center;
}
.es-icon {
  display: grid;
  place-items: center;
  width: 52px;
  height: 52px;
  border-radius: var(--radius-card);
  background: var(--bg-layout);
  box-shadow: inset 0 0 0 1px var(--border-subtle);
  color: var(--text-tertiary);
  opacity: 0.75;
}
.es-title {
  margin: 14px 0 0;
  font-size: var(--fs-body);
  font-weight: 500;
  color: var(--text-secondary);
}
.es-desc {
  margin: 5px 0 0;
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  max-width: 320px;
  line-height: 1.6;
}

/* 卡号 */
.code-row { display: flex; align-items: center; gap: 6px; }
.code {
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, SFMono-Regular,
    "SF Mono", Menlo, "Cascadia Code", Consolas, "Liberation Mono", monospace;
  font-size: 13px;
  font-weight: 500;
  color: var(--lb-text);
  letter-spacing: 0;
  font-feature-settings: "tnum", "kern";
  font-variant-numeric: tabular-nums;
}
.code-prefix {
  color: var(--lb-text-3);
  font-weight: 500;
}
.code-note { display: none; }

/* 副行：批次号 / 制于 这类信息 */
.remark-text {
  display: inline-block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  vertical-align: middle;
  font-size: 12.5px;
  color: var(--lb-text-2);
}

.sub-line {
  margin-top: 5px;
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, Menlo, Consolas, monospace;
  font-size: 11px;
  line-height: 15px;
  color: var(--lb-text-4);
  letter-spacing: 0;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mono { font-family: var(--font-mono); font-variant-numeric: tabular-nums; }

.copy-btn {
  flex: none;
  width: 20px; height: 20px;
  display: grid; place-items: center;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
  opacity: 0;
  cursor: pointer;
  transition: opacity var(--dur) var(--ease-standard), background var(--dur) var(--ease-standard),
              color var(--dur) var(--ease-standard);
}
.rc-table tbody tr:hover .copy-btn { opacity: 0.5; }
.copy-btn:hover { opacity: 1 !important; background: var(--bg-muted); color: var(--text-primary); }

.sub-line {
  margin-top: 3px;
  font-size: var(--fs-2xs, 10px);
  color: var(--text-tertiary);
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
}
.date-line {
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, SFMono-Regular,
    "SF Mono", Menlo, "Cascadia Code", Consolas, "Liberation Mono", monospace;
  font-size: 12.5px;
  line-height: 20px;
  color: var(--lb-text-2);
  font-variant-numeric: tabular-nums;
  font-feature-settings: "tnum";
}
.date-line.is-empty {
  font-family: inherit;
  color: var(--lb-text-4);
  opacity: 1;
}

/* 面值 */
.amount-cell { padding-left: 18px !important; }
.amt-num {
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, SFMono-Regular,
    "SF Mono", Menlo, "Cascadia Code", Consolas, "Liberation Mono", monospace;
  font-size: 13px;
  font-weight: 600;
  color: var(--lb-text);
  font-variant-numeric: tabular-nums;
  font-feature-settings: "tnum", "kern";
  letter-spacing: 0;
}

.agent-name {
  font-size: 13px;
  font-weight: 500;
  color: var(--lb-text);
}
.muted { color: var(--text-tertiary); }

/* 状态徽章 */
.badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 20px;
  padding: 0 7px;
  border-radius: var(--lb-radius-xs);
  font-size: var(--fs-caption);
  font-weight: 500;
  line-height: 1;
}
.badge::before {
  content: '';
  width: 5px; height: 5px;
  border-radius: var(--radius-pill);
  background: currentColor;
}
.badge.is-ok {
  background: var(--surface-tint-success);
  box-shadow: inset 0 0 0 1px var(--border-success);
  color: var(--success-text);
}
.badge.is-ok::before {
  animation: dot-pulse 2s ease-in-out infinite;
}
@keyframes dot-pulse {
  0%, 100% { opacity: 1; transform: scale(1); }
  50% { opacity: 0.45; transform: scale(0.8); }
}
.badge.is-blue {
  background: #0000000a;
  box-shadow: inset 0 0 0 1px #0000000f;
  color: var(--lb-text-2);
}
.badge.is-off {
  background: var(--surface-tint-danger);
  box-shadow: inset 0 0 0 1px var(--border-danger);
  color: var(--danger-text);
}
.badge.is-idle {
  background: var(--bg-muted);
  box-shadow: inset 0 0 0 1px var(--border);
  color: var(--text-tertiary);
}

/* 行内文字操作 */
.op-text {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 22px;
  padding: 0 8px;
  border-radius: var(--lb-radius-sm);
  font-size: var(--fs-caption);
  line-height: 1;
  font-weight: 500;
  cursor: pointer;
  opacity: 0.55;
  transition: background var(--dur) var(--ease-standard), color var(--dur) var(--ease-standard),
              opacity var(--dur) var(--ease-standard);
}
.rc-table tbody tr:hover .op-text.is-danger { opacity: 1; }
.op-text.is-danger { color: var(--danger-text); }
.op-text.is-danger:hover { background: var(--surface-tint-danger); }
.op-text.is-muted { color: var(--text-tertiary); cursor: default; }

/* 表尾 */
.table-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 11px 16px;
  border-top: 1px solid var(--border-subtle);
  flex-wrap: wrap;
}
.tf-info { font-size: var(--fs-caption); color: var(--text-tertiary); }
.tf-right { display: flex; align-items: center; gap: 12px; }

.pager { display: flex; align-items: center; gap: 4px; }
.pg-btn {
  width: 30px; height: 30px;
  display: grid; place-items: center;
  border-radius: var(--radius-control);
  border: none;
  background: transparent;
  color: var(--text-tertiary);
  cursor: pointer;
  transition: background 0.12s ease, color 0.12s ease;
}
.pg-btn:hover:not(:disabled) { background: var(--bg-muted); }
.pg-btn:disabled { opacity: 0.35; cursor: not-allowed; }
.pg-current {
  min-width: 30px; height: 30px;
  display: grid; place-items: center;
  border-radius: var(--radius-control);
  background: var(--surface-sunken);
  color: var(--text-primary);
  font-size: var(--fs-caption);
  font-weight: 500;
}
.pg-size {
  height: 34px;
  padding: 0 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: 13px;
  color: var(--text-secondary);
  outline: none;
  cursor: pointer;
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
.modal.is-sm { width: min(400px, 100%); }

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

.op-btn {
  width: 26px; height: 26px;
  display: grid; place-items: center;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
  cursor: pointer;
  transition: background var(--dur) var(--ease-standard), color var(--dur) var(--ease-standard);
}
.op-btn:hover { background: var(--bg-muted); color: var(--text-primary); }

.row-2 { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.field { display: flex; flex-direction: column; gap: 8px; }
.field-label { font-size: var(--fs-sm); font-weight: 500; color: var(--text-secondary); }
.field-hint { font-size: var(--fs-caption); color: var(--text-tertiary); }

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

.input-line {
  display: flex; align-items: center; height: 38px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  transition: border-color var(--dur) var(--ease-standard);
}
.input-line:focus-within { border-color: var(--text-tertiary); }
.input-prefix { flex: none; padding: 0 0 0 11px; font-size: var(--fs-sm); color: var(--text-tertiary); }
.input-suffix { flex: none; padding: 0 11px 0 0; font-size: var(--fs-sm); color: var(--text-tertiary); white-space: nowrap; }
.input-line .input { border: none; height: 100%; padding: 0 10px; flex: 1; background: transparent; }

.sum-box {
  display: flex; align-items: center; justify-content: space-between;
  padding: 11px 14px;
  border-radius: var(--radius-control);
  background: var(--bg-layout);
  font-size: var(--fs-sm);
  color: var(--text-tertiary);
}
.sum-box b {
  font-family: var(--font-mono);
  font-size: var(--fs-body);
  font-weight: 600;
  color: var(--text-primary);
  font-variant-numeric: tabular-nums;
}

.result-summary {
  display: flex; align-items: center; justify-content: space-between;
  padding: 11px 14px;
  border-radius: var(--radius-control);
  background: var(--bg-layout);
  font-size: var(--fs-sm);
  color: var(--text-tertiary);
}
.rs-total {
  font-family: var(--font-mono);
  font-weight: 600;
  color: var(--text-primary);
}
.code-list {
  max-height: 300px;
  overflow-y: auto;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
}
.cl-row {
  display: flex; align-items: center; gap: 10px;
  padding: 7px 12px;
  border-bottom: 1px solid var(--border-subtle);
}
.cl-row:last-child { border-bottom: none; }
.cl-idx {
  flex: none;
  min-width: 20px;
  font-size: var(--fs-2xs, 10px);
  color: var(--text-tertiary);
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
}
.cl-code {
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  color: var(--text-primary);
  letter-spacing: 0.2px;
}

.del-text { margin: 0; font-size: var(--fs-body); color: var(--text-primary); line-height: 1.7; }
.del-note { margin: 0; font-size: var(--fs-caption); color: var(--text-tertiary); line-height: 1.7; }

.fade-enter-active, .fade-leave-active { transition: opacity var(--dur) var(--ease-standard); }
.fade-enter-from, .fade-leave-to { opacity: 0; }

/* 充值卡密：发行台 / 台账式版面 */
.rc-masthead {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 24px;
  padding: 4px 2px 16px;
  border-bottom: 1px solid var(--border);
}
.rc-masthead-copy { min-width: 0; }
.rc-kicker, .rc-register-kicker {
  color: var(--text-tertiary);
  font: 600 10px/1.4 var(--font-mono);
  letter-spacing: .12em;
  text-transform: uppercase;
}
.rc-kicker { display: flex; align-items: center; gap: 8px; }
.rc-kicker > span { width: 7px; height: 7px; border-radius: 50%; background: var(--accent-blue); }
.rc-masthead .page-title { margin-top: 7px; font-size: clamp(25px, 3vw, 34px); letter-spacing: -.045em; }
.rc-masthead .page-title small {
  margin-left: 8px;
  color: var(--text-tertiary);
  font-size: .48em;
  font-weight: 500;
  letter-spacing: 0;
  vertical-align: middle;
}
.rc-masthead .page-desc { margin-top: 7px; color: var(--text-secondary); }
.rc-masthead .head-actions { flex-wrap: wrap; justify-content: flex-end; }

.rc-ledger-summary {
  position: relative;
  display: grid;
  grid-template-columns: minmax(240px, .9fr) minmax(380px, 1.5fr) 76px;
  align-items: stretch;
  gap: 26px;
  min-height: 136px;
  margin-top: 15px;
  padding: 22px 24px;
  overflow: hidden;
  border: 1px solid var(--border-inverse);
  border-radius: var(--radius-card);
  background: var(--surface-inverse);
  color: var(--on-dark-strong);
}
.rc-ledger-primary { display: flex; flex-direction: column; justify-content: center; gap: 4px; }
.rc-ledger-label { color: var(--on-dark-soft); font-size: var(--fs-caption); }
.rc-ledger-primary strong {
  font: 500 clamp(29px, 4vw, 42px)/1.05 var(--font-mono);
  font-variant-numeric: tabular-nums;
  letter-spacing: -.045em;
}
.rc-ledger-caption { color: var(--on-dark-faint); font-size: var(--fs-small); }
.rc-ledger-metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  align-items: center;
  border-left: 1px solid var(--on-dark-border);
}
.rc-ledger-metrics > div { display: flex; flex-direction: column; gap: 10px; padding: 3px 20px; }
.rc-ledger-metrics > div + div { border-left: 1px solid var(--on-dark-border); }
.rc-ledger-metrics span { color: var(--on-dark-soft); font-size: var(--fs-caption); }
.rc-ledger-metrics b { color: var(--on-dark-strong); font: 500 21px/1.2 var(--font-mono); font-variant-numeric: tabular-nums; white-space: nowrap; }
.rc-ledger-metrics small { margin-left: 5px; color: var(--on-dark-soft); font: 400 var(--fs-caption)/1 var(--font-sans); }
.rc-ledger-index { display: flex; flex-direction: column; justify-content: space-between; align-items: flex-end; color: var(--on-dark-faint); }
.rc-ledger-index > span { font: 600 14px/1 var(--font-mono); letter-spacing: .14em; }
.rc-ledger-index > i { width: 100%; border-top: 1px dashed var(--on-dark-border); }
.rc-ledger-index > b { font: 500 9px/1.5 var(--font-mono); letter-spacing: .12em; text-align: right; }

.rc-page > .filter-row { margin-top: 17px; }
.rc-page .filter-row, .rc-page .more-panel, .rc-page .hint-bar, .rc-page .rc-register {
  border-color: var(--border-subtle);
  background: var(--bg-container);
}
.rc-page .status-tabs { background: var(--bg-layout); }
.rc-page .status-tab.active { background: var(--bg-container); color: var(--text-primary); box-shadow: var(--shadow-seg); }
.rc-page .fb-search { background: var(--bg-container); border-color: var(--border); }
.rc-page .fb-search input { color: var(--text-primary); }
.rc-page .more-btn { background: var(--bg-container); border-color: var(--border); }
.rc-page .more-btn:hover, .rc-page .more-btn.is-open { background: var(--bg-muted); border-color: var(--border-strong); }
.rc-page .more-panel { margin-top: 8px; border-radius: var(--radius-control); }

.rc-register { margin-top: 4px; overflow: hidden; border: 1px solid var(--border); border-radius: var(--radius-card); }
.rc-register-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 15px 18px;
  border-bottom: 1px solid var(--border-subtle);
}
.rc-register-head h2 { margin: 4px 0 0; color: var(--text-primary); font-size: var(--fs-md); font-weight: 600; }
.rc-register-head > span { color: var(--text-tertiary); font-size: var(--fs-caption); font-variant-numeric: tabular-nums; }
.rc-register .rc-table { min-width: 1040px; }
.rc-register .rc-table thead th { background: var(--bg-layout); border-color: var(--border-subtle); color: var(--text-secondary); }
.rc-register .rc-table tbody td { border-color: var(--border-subtle); color: var(--text-primary); }
.rc-register .rc-table tbody tr:hover { background: var(--bg-hover); }
.rc-register .table-foot { border-top: 1px solid var(--border-subtle); background: var(--bg-container); }
.rc-page .hint-bar { margin: 2px 0 8px; }

@media (max-width: 900px) {
  .rc-ledger-summary { grid-template-columns: minmax(190px, .8fr) minmax(0, 1.4fr); gap: 18px; }
  .rc-ledger-index { display: none; }
  .rc-ledger-metrics > div { padding: 3px 13px; }
}
@media (max-width: 640px) {
  .rc-masthead { align-items: flex-start; flex-direction: column; gap: 14px; }
  .rc-masthead .head-actions { width: 100%; justify-content: flex-start; }
  .rc-ledger-summary { grid-template-columns: 1fr; gap: 17px; padding: 18px; }
  .rc-ledger-primary strong { font-size: 32px; }
  .rc-ledger-metrics { border-top: 1px solid var(--on-dark-border); border-left: 0; }
  .rc-ledger-metrics > div { padding: 13px 9px 2px; }
  .rc-ledger-metrics > div:first-child { padding-left: 0; }
  .rc-ledger-metrics b { font-size: 16px; }
  .rc-register-head { align-items: flex-start; flex-direction: column; padding: 13px 14px; }
  .rc-page .filter-row { gap: 8px; }
  .rc-page .status-tabs { max-width: 100%; overflow-x: auto; flex-wrap: nowrap; }
  .rc-page .more-btn { width: auto; }
}

@media (max-width: 1100px) { .rc-table { min-width: 1040px; } }
@media (max-width: 800px) {
  .filter-row { flex-wrap: wrap; }
  .fb-search { flex: 1 1 100%; }
  .status-tabs { flex-wrap: wrap; height: auto; }
  .more-btn { width: 100%; justify-content: center; }
  .row-2 { grid-template-columns: 1fr; }
}
</style>