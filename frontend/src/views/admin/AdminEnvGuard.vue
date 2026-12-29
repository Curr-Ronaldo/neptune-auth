<script setup lang="ts">
import DataPagination from '../../components/DataPagination.vue'
/**
 * 环境检测（调试器 / 逆向 / 抓包等破解环境）
 *
 * 客户端启动与心跳时拉取 /env-policy（规则串 + 本机是否白名单），登录后和每次心跳扫描：
 * 运行进程 exe 名、注册表卸载项 DisplayName、系统服务名、自身被调试。
 * 有命中静默上报 /env-report（证据为命中的文件路径），命中即封账号（只改账号状态，不动卡密）。
 *
 * 页面主流程：检测记录 → 操作区盾牌图标 → 弹窗选「单条规则」或「整机」→ 保存。
 * 页签：检测记录（默认）/ 高危软件规则 / 白名单。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { adminApi } from '../../api/admin'
import { toastError, toastSuccess } from '../../composables/useToast'
import { confirmDialog } from '../../composables/useDialog'
import FilterSelect from '../../components/FilterSelect.vue'

interface Rule {
  id: number
  match_type: string
  pattern: string
  label: string
  enabled: number
  note: string
  updated_at?: string
}
interface Hit {
  kind?: string
  name?: string
  path?: string
  detail?: string
  /** 客户端标记：这条命中被规则级白名单放过（服务端按自己白名单为准再判一次） */
  exempt?: number
}
interface DeletedRow {
  path?: string
  ok?: boolean
  reason?: string
}
interface Report {
  id: number
  user_id: number | null
  username: string
  session_id: string
  hwid: string
  ip: string
  hit_count: number
  exempt_hits: number
  banned: number
  whitelisted: number
  proof_ok: number
  self_sha256?: string
  items: Hit[]
  deleted: DeletedRow[]
  created_at: string
}
interface WhitelistRow {
  id: number
  hwid: string
  rule_id?: number | null
  rule_type: string
  rule_pattern: string
  scope: string
  note: string
  created_by: string
  created_at: string
}

const tab = ref<'reports' | 'rules' | 'whitelist'>('reports')

const settings = ref({
  enabled: true,
  auto_ban: true,
  missing_ban: false,
})
const savingSettings = ref(false)

const rules = ref<Rule[]>([])
const rulesLoading = ref(false)
const ruleQuery = ref('')
/** 规则新增/编辑弹窗 */
const editing = ref<Partial<Rule> | null>(null)
const savingRule = ref(false)

const whitelist = ref<WhitelistRow[]>([])
const newHwid = ref('')
const newNote = ref('')
/** '' = 整机豁免；"type|pattern" = 只豁免这一条规则 */
const newScope = ref('')
const addingWl = ref(false)

const reports = ref<Report[]>([])
const reportsTotal = ref(0)
const bannedReports = ref(0)
const page = ref(1)
const pageSize = ref(10)
const filterUser = ref('')
const filterHwid = ref('')
const filterBanned = ref('')
const reportsLoading = ref(false)
const detailReport = ref<Report | null>(null)
const totalPages = computed(() => Math.max(1, Math.ceil(reportsTotal.value / pageSize.value)))
const hasReportFilter = computed(
  () => !!filterUser.value.trim() || !!filterHwid.value.trim() || filterBanned.value !== '',
)
const bannedOptions = [
  { label: '全部状态', value: '' },
  { label: '已封禁', value: '1' },
  { label: '未封禁', value: '0' },
]

/* ── 豁免弹窗（从检测记录操作区打开）────────────────────────────── */
const exemptOpen = ref(false)
const exemptReport = ref<Report | null>(null)
const exemptHwid = ref('')
const exemptUser = ref('')
const exemptMode = ref<'rule' | 'whole'>('rule')
const exemptKeys = ref<string[]>([])
const exemptSearch = ref('')
const exemptNote = ref('')
const savingExempt = ref(false)

interface Candidate {
  key: string
  type: string
  pattern: string
  label: string
  fromReport: boolean
}

const filteredRules = computed(() => {
  const q = ruleQuery.value.trim().toLowerCase()
  if (!q) return rules.value
  return rules.value.filter((r) =>
    [r.pattern, r.label, r.note, typeLabel(r.match_type)].some((s) => (s || '').toLowerCase().includes(q)),
  )
})

const enabledRuleCount = computed(() => rules.value.filter((r) => r.enabled === 1).length)

/* 规则 / 白名单列表分页（前端分页） */
const rulePage = ref(1)
const rulePageSize = ref(10)
const pagedRules = computed(() => {
  const start = (rulePage.value - 1) * rulePageSize.value
  return filteredRules.value.slice(start, start + rulePageSize.value)
})
function setRulePageSize(n: number) {
  rulePageSize.value = n
  rulePage.value = 1
}

const whitePage = ref(1)
const whitePageSize = ref(10)
const pagedWhitelist = computed(() => {
  const start = (whitePage.value - 1) * whitePageSize.value
  return whitelist.value.slice(start, start + whitePageSize.value)
})
function setWhitePageSize(n: number) {
  whitePageSize.value = n
  whitePage.value = 1
}

watch([filteredRules, whitelist], () => {
  rulePage.value = 1
  whitePage.value = 1
})
const ruleWhitelistCount = computed(() => whitelist.value.filter((w) => w.scope !== '整机').length)
const wholeWhitelistCount = computed(() => whitelist.value.filter((w) => w.scope === '整机').length)
const targetWhitelist = computed(() =>
  whitelist.value.filter((w) => exemptHwid.value && w.hwid === exemptHwid.value),
)
const targetWhole = computed(() => targetWhitelist.value.some((w) => w.scope === '整机'))

/** 豁免候选：本次命中的规则排前面，其余规则按类型 + 匹配值排 */
const exemptCandidates = computed<Candidate[]>(() => {
  const seen = new Map<string, Candidate>()
  for (const it of exemptReport.value?.items || []) {
    const type = (it.kind || '').trim()
    const pattern = (it.name || '').trim()
    if (!type || !pattern) continue
    const key = `${type}|${pattern}`
    if (seen.has(key)) continue
    seen.set(key, { key, type, pattern, label: '本次命中', fromReport: true })
  }
  for (const r of rules.value) {
    const key = `${r.match_type}|${r.pattern}`
    const hit = seen.get(key)
    if (hit) {
      hit.label = r.label || r.pattern
      continue
    }
    seen.set(key, {
      key,
      type: r.match_type,
      pattern: r.pattern,
      label: r.label || r.pattern,
      fromReport: false,
    })
  }
  let list = [...seen.values()]
  const q = exemptSearch.value.trim().toLowerCase()
  if (q) {
    list = list.filter((c) =>
      [c.pattern, c.label, c.type, typeLabel(c.type)].some((s) => (s || '').toLowerCase().includes(q)),
    )
  }
  return list.sort((a, b) => {
    if (a.fromReport !== b.fromReport) return a.fromReport ? -1 : 1
    return (a.type + a.pattern).localeCompare(b.type + b.pattern)
  })
})

const exemptHitKeys = computed(() =>
  (exemptReport.value?.items || [])
    .map((it) => `${(it.kind || '').trim()}|${(it.name || '').trim()}`)
    .filter((k) => k !== '|'),
)

function typeLabel(t: string): string {
  switch (t) {
    case 'exe_name': return '进程名'
    case 'name_keyword': return '安装软件名'
    case 'service_name': return '服务名'
    case 'debugger_attached': return '自身被调试'
    default: return t
  }
}

function badgeClass(t: string): string {
  switch (t) {
    case 'exe_name': return 'is-blue'
    case 'name_keyword': return 'is-violet'
    case 'service_name': return 'is-amber'
    case 'debugger_attached': return 'is-red'
    default: return 'is-grey'
  }
}

const fmt = (t?: string) => (t || '').replace('T', ' ').slice(0, 19)

/** 该 hwid 是否已存在对应规则的豁免 */
function alreadyExempt(key: string) {
  return targetWhitelist.value.some(
    (w) => w.scope !== '整机' && `${w.rule_type}|${w.rule_pattern}` === key,
  )
}

async function loadSettings() {
  try {
    const res = await adminApi.get<any>('/env-settings')
    settings.value = {
      enabled: !!res.enabled,
      auto_ban: !!res.auto_ban,
      missing_ban: !!res.missing_ban,
    }
  } catch (e: any) {
    toastError(e?.message || '开关加载失败')
  }
}

async function saveSettings() {
  savingSettings.value = true
  try {
    const res = await adminApi.post<any>('/env-settings', settings.value)
    settings.value = {
      enabled: !!res.enabled,
      auto_ban: !!res.auto_ban,
      missing_ban: !!res.missing_ban,
    }
    toastSuccess('已保存（客户端下次心跳生效）')
  } catch (e: any) {
    toastError(e?.message || '保存失败')
  } finally {
    savingSettings.value = false
  }
}

async function loadRules() {
  rulesLoading.value = true
  try {
    const res = await adminApi.get<{ items: Rule[] }>('/env-rules')
    rules.value = res.items || []
  } catch (e: any) {
    toastError(e?.message || '规则加载失败')
  } finally {
    rulesLoading.value = false
  }
}

function startAdd() {
  tab.value = 'rules'
  editing.value = { match_type: 'exe_name', pattern: '', label: '', enabled: 1, note: '' }
}

function startEdit(r: Rule) {
  editing.value = { ...r }
}

async function saveRule() {
  const f = editing.value
  if (!f) return
  const pattern = (f.pattern || '').trim()
  if (!pattern) {
    toastError('请填写匹配值（如 x64dbg.exe）')
    return
  }
  savingRule.value = true
  try {
    await adminApi.post('/env-rules', {
      id: f.id,
      match_type: f.match_type,
      pattern,
      label: (f.label || '').trim() || pattern,
      enabled: f.enabled ? 1 : 0,
      note: (f.note || '').trim(),
    })
    toastSuccess(`已保存 ${pattern}（客户端下次心跳生效）`)
    editing.value = null
    await loadRules()
  } catch (e: any) {
    toastError(e?.message || '保存失败')
  } finally {
    savingRule.value = false
  }
}

async function toggleRule(r: Rule) {
  try {
    await adminApi.post('/env-rules', {
      id: r.id,
      match_type: r.match_type,
      pattern: r.pattern,
      label: r.label,
      enabled: r.enabled === 1 ? 0 : 1,
      note: r.note,
    })
    await loadRules()
  } catch (e: any) {
    toastError(e?.message || '操作失败')
  }
}

async function removeRule(r: Rule) {
  if (!(await confirmDialog(`删除规则 ${r.pattern}？（客户端将不再检测它）`, { danger: true }))) return
  try {
    await adminApi.del(`/env-rules/${r.id}`)
    toastSuccess('已删除')
    await loadRules()
  } catch (e: any) {
    toastError(e?.message || '删除失败')
  }
}

async function loadWhitelist() {
  try {
    const res = await adminApi.get<{ items: WhitelistRow[] }>('/env-whitelist')
    whitelist.value = res.items || []
  } catch (e: any) {
    toastError(e?.message || '白名单加载失败')
  }
}

/** 白名单页签里的手动添加 */
async function addWhitelist() {
  const h = newHwid.value.trim()
  if (!h) {
    toastError('请填写机器码 hwid')
    return
  }
  const scope = newScope.value
  const [ruleType, rulePattern] = scope ? scope.split('|') : ['', '']
  const scopeText = scope ? `只放过「${typeLabel(ruleType)} · ${rulePattern}」，命中其它规则仍然封号` : '整机只免封号（客户端自删不受影响）'
  addingWl.value = true
  try {
    await adminApi.post('/env-whitelist', {
      hwid: h,
      rule_type: ruleType,
      rule_pattern: rulePattern,
      note: newNote.value.trim(),
    })
    toastSuccess(`已加入白名单（${scopeText}）`)
    newHwid.value = ''
    newNote.value = ''
    newScope.value = ''
    await loadWhitelist()
  } catch (e: any) {
    toastError(e?.message || '添加失败')
  } finally {
    addingWl.value = false
  }
}

async function removeWhitelist(w: WhitelistRow) {
  const what = w.scope === '整机' ? '整机白名单' : `规则白名单（${w.scope}）`
  if (!(await confirmDialog(`移除 ${w.hwid} 的${what}？（该规则恢复检测）`, { danger: true }))) return
  try {
    await adminApi.del(`/env-whitelist/${w.id}`)
    toastSuccess('已移除')
    await loadWhitelist()
  } catch (e: any) {
    toastError(e?.message || '删除失败')
  }
}

/* ── 从检测记录打开豁免弹窗 ────────────────────────────────────── */
function openExempt(r: Report, preset?: { type: string; pattern: string }) {
  exemptReport.value = r
  exemptHwid.value = r.hwid || ''
  exemptUser.value = r.username || ''
  exemptMode.value = 'rule'
  exemptSearch.value = ''
  exemptNote.value = ''
  const pre = preset ? `${preset.type}|${preset.pattern}` : ''
  exemptKeys.value = pre && !alreadyExempt(pre) ? [pre] : []
  exemptOpen.value = true
}

function closeExempt() {
  exemptOpen.value = false
  exemptReport.value = null
  exemptKeys.value = []
  exemptSearch.value = ''
  exemptNote.value = ''
}

function selectHitRules() {
  exemptKeys.value = [...new Set([...exemptKeys.value, ...exemptHitKeys.value])].filter((k) => !alreadyExempt(k))
}

async function saveExempt() {
  const h = exemptHwid.value.trim()
  if (!h) {
    toastError('缺少 hwid')
    return
  }
  const note = exemptNote.value.trim()

  if (exemptMode.value === 'whole') {
    if (targetWhole.value) {
      toastSuccess('该机器已在整机白名单中')
      closeExempt()
      return
    }
    savingExempt.value = true
    try {
      await adminApi.post('/env-whitelist', { hwid: h, rule_type: '', rule_pattern: '', note })
      toastSuccess('已整机豁免封号（客户端自删仍会生效）')
      await loadWhitelist()
      closeExempt()
    } catch (e: any) {
      toastError(e?.message || '保存失败')
    } finally {
      savingExempt.value = false
    }
    return
  }

  const keys = exemptKeys.value.filter((k) => !alreadyExempt(k))
  if (!keys.length) {
    toastError('请至少选中一条规则')
    return
  }
  savingExempt.value = true
  try {
    for (const k of keys) {
      const [ruleType, rulePattern] = k.split('|')
      await adminApi.post('/env-whitelist', {
        hwid: h,
        rule_type: ruleType,
        rule_pattern: rulePattern,
        note,
      })
    }
    toastSuccess(`已豁免 ${keys.length} 条规则，命中其它规则仍然封号`)
    await loadWhitelist()
    closeExempt()
  } catch (e: any) {
    toastError(e?.message || '保存失败')
  } finally {
    savingExempt.value = false
  }
}

async function loadReports() {
  reportsLoading.value = true
  try {
    const qs = new URLSearchParams({ page: String(page.value), page_size: String(pageSize.value) })
    if (filterUser.value.trim()) qs.set('username', filterUser.value.trim())
    if (filterHwid.value.trim()) qs.set('hwid', filterHwid.value.trim())
    if (filterBanned.value !== '') qs.set('banned', filterBanned.value)
    const res = await adminApi.get<{ items: Report[]; total: number }>(`/env-reports?${qs}`)
    reports.value = res.items || []
    reportsTotal.value = res.total || 0
    // 概览卡片：已封禁记录数
    adminApi
      .get<{ total: number }>('/env-reports?page=1&page_size=1&banned=1')
      .then((r) => { bannedReports.value = r.total || 0 })
      .catch(() => {})
  } catch (e: any) {
    toastError(e?.message || '检测记录加载失败')
  } finally {
    reportsLoading.value = false
  }
}

function searchReports() {
  page.value = 1
  loadReports()
}

function clearReportFilter() {
  filterUser.value = ''
  filterHwid.value = ''
  filterBanned.value = ''
  searchReports()
}

function pickBanned() {
  tab.value = 'reports'
  filterBanned.value = '1'
  searchReports()
}

function goPage(n: number) {
  page.value = Math.min(Math.max(1, n), totalPages.value)
  loadReports()
}

function setPageSize(n: number) {
  pageSize.value = n
  page.value = 1
  loadReports()
}

function openDetail(r: Report) {
  detailReport.value = r
}

async function reloadAll() {
  await Promise.all([loadSettings(), loadRules(), loadWhitelist(), loadReports()])
}

onMounted(reloadAll)
</script>

<template>
  <div class="admin-page env-page">
    <!-- 页头 -->
    <header class="users-hero a-rise">
      <div class="hero-copy">
        <div class="hero-eyebrow"><span class="hero-pulse"></span> SUPER ADMIN · ENV GUARD</div>
        <h1 class="a-title">环境检测</h1>
        <p class="hero-sub">
          实时查看客户端调试 / 逆向 / 抓包环境检测结果；命中即留证并封禁账号，可在检测记录操作区为指定用户豁免单条规则或整机。
        </p>
      </div>
      <div class="hero-actions">
        <button class="hero-ghost" title="立即刷新" @click="reloadAll">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 12a9 9 0 1 1-2.64-6.36" />
            <path d="M21 3v6h-6" />
          </svg>
          刷新
        </button>
        <button class="a-btn is-primary" @click="startAdd">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="2.2" stroke-linecap="round"><path d="M12 5v14M5 12h14" /></svg>
          新增规则
        </button>
      </div>
    </header>

    <!-- 状态概览 -->
    <section class="stat-grid a-rise" aria-label="环境检测概览">
      <button class="stat-card is-reports" :class="{ 'is-selected': tab === 'reports' }" @click="tab = 'reports'">
        <span class="stat-label">检测记录</span>
        <strong class="stat-value">{{ reportsTotal }}</strong>
      </button>
      <button class="stat-card is-ban" :class="{ 'is-selected': tab === 'reports' && filterBanned === '1' }" @click="pickBanned">
        <span class="stat-label">已封禁记录</span>
        <strong class="stat-value">{{ bannedReports }}</strong>
      </button>
      <button class="stat-card is-wl" :class="{ 'is-selected': tab === 'whitelist' }" @click="tab = 'whitelist'">
        <span class="stat-label">规则豁免</span>
        <strong class="stat-value">{{ ruleWhitelistCount }}</strong>
      </button>
      <button class="stat-card is-whole" :class="{ 'is-selected': tab === 'whitelist' }" @click="tab = 'whitelist'">
        <span class="stat-label">整机白名单</span>
        <strong class="stat-value">{{ wholeWhitelistCount }}</strong>
      </button>
      <button class="stat-card is-rule" :class="{ 'is-selected': tab === 'rules' }" @click="tab = 'rules'">
        <span class="stat-label">启用规则</span>
        <strong class="stat-value">{{ enabledRuleCount }}<small> / {{ rules.length }}</small></strong>
      </button>
    </section>

    <!-- 页签 -->
    <nav class="tabs a-rise">
      <button class="tab" :class="{ 'is-active': tab === 'reports' }" @click="tab = 'reports'">
        检测记录 <span class="tab-count">{{ reportsTotal }}</span>
      </button>
      <button class="tab" :class="{ 'is-active': tab === 'rules' }" @click="tab = 'rules'">
        高危软件规则 <span class="tab-count">{{ rules.length }}</span>
      </button>
      <button class="tab" :class="{ 'is-active': tab === 'whitelist' }" @click="tab = 'whitelist'">
        白名单 <span class="tab-count">{{ whitelist.length }}</span>
      </button>
    </nav>

    <!-- ═══ 页签：检测记录 ═══ -->
    <section v-show="tab === 'reports'" class="filter-bar a-rise">
      <div class="filter-head">
        <div class="filter-title">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
            <path d="M4 6h16M7 12h10M10 18h4" />
          </svg>
          筛选检测记录
        </div>
        <button class="fb-link" :class="{ 'is-dim': !hasReportFilter }" @click="clearReportFilter">清空筛选</button>
      </div>
      <div class="fb-row">
        <div class="fb-field is-grow">
          <svg class="fb-icon" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2" />
            <circle cx="12" cy="7" r="4" />
          </svg>
          <input v-model="filterUser" class="fb-input" placeholder="用户名" @keyup.enter="searchReports" />
        </div>
        <div class="fb-field is-grow">
          <svg class="fb-icon" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <rect x="2" y="4" width="20" height="13" rx="2" />
            <path d="M8 21h8M12 17v4" />
          </svg>
          <input v-model="filterHwid" class="fb-input" placeholder="hwid 机器码" @keyup.enter="searchReports" />
        </div>
        <FilterSelect
          v-model="filterBanned"
          class="fb-status-select"
          :options="bannedOptions"
          aria-label="封禁状态"
          @change="searchReports"
        />
        <button class="a-btn is-primary is-sm" style="height: 36px" @click="searchReports">查询</button>
      </div>
    </section>

    <section v-show="tab === 'reports'" class="users-table-card a-rise">
      <div class="table-toolbar">
        <div class="table-heading">
          <div>
            <h2 class="table-title">检测记录</h2>
            <p class="table-sub">共 {{ reportsTotal }} 条 · 点行尾盾牌可为该用户豁免单条规则或整机豁免</p>
          </div>
        </div>
      </div>
      <div class="table-scroll">
        <table class="a-table users-table env-reports-table">
          <thead>
            <tr>
              <th style="width: 156px">时间</th>
              <th style="width: 140px">用户</th>
              <th>hwid</th>
              <th style="width: 62px">命中</th>
              <th style="width: 62px">豁免</th>
              <th style="width: 86px">整机白名单</th>
              <th style="width: 74px">封禁</th>
              <th style="width: 66px">proof</th>
              <th class="a-col-actions">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="reportsLoading && !reports.length">
              <td colspan="9" class="a-td-center">加载中…</td>
            </tr>
            <tr v-else-if="!reports.length">
              <td colspan="9">
                <div class="a-empty" style="padding: 52px 20px">
                  <div class="a-empty-art">
                    <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M12 3 4 6v6c0 4.5 3.2 8.2 8 9 4.8-.8 8-4.5 8-9V6l-8-3z" />
                    </svg>
                  </div>
                  <p class="a-empty-title">{{ hasReportFilter ? '没有匹配的检测记录' : '还没有检测记录' }}</p>
                  <p class="a-empty-desc">
                    {{ hasReportFilter ? '换个条件试试，或点「清空筛选」' : '客户端命中高危环境后会自动上报到这里' }}
                  </p>
                </div>
              </td>
            </tr>
            <tr v-for="r in reports" v-else :key="r.id">
              <td><span class="a-text-sm mono">{{ fmt(r.created_at) }}</span></td>
              <td>
                <span class="u-name">{{ r.username || '—' }}</span>
                <span class="user-id"> #{{ r.user_id ?? '—' }}</span>
              </td>
              <td>
                <span class="a-text-sm mono hwid-cell" :title="r.hwid">{{ r.hwid || '—' }}</span>
              </td>
              <td><span class="a-text-sm mono">{{ r.hit_count }}</span></td>
              <td>
                <span class="pill" :class="r.exempt_hits > 0 ? 'is-on' : 'is-off'">{{ r.exempt_hits || 0 }}</span>
              </td>
              <td>
                <span class="pill" :class="r.whitelisted === 1 ? 'is-on' : 'is-off'">{{ r.whitelisted === 1 ? '是' : '否' }}</span>
              </td>
              <td>
                <span class="pill" :class="r.banned === 1 ? 'is-bad' : 'is-off'">{{ r.banned === 1 ? '已封' : '未封' }}</span>
              </td>
              <td>
                <span class="pill" :class="r.proof_ok === 1 ? 'is-on' : 'is-bad'">{{ r.proof_ok === 1 ? 'OK' : '失败' }}</span>
              </td>
              <td class="a-col-actions">
                <div class="a-row action-group">
                  <button class="a-icon-btn" title="查看详情" aria-label="查看详情" @click="openDetail(r)">
                    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M1.5 12S5.5 5 12 5s10.5 7 10.5 7-4 7-10.5 7S1.5 12 1.5 12z" />
                      <circle cx="12" cy="12" r="3" />
                    </svg>
                  </button>
                  <button
                    class="a-icon-btn is-primary"
                    :title="r.hwid ? '豁免设置（单条规则 / 整机）' : '缺少 hwid'"
                    aria-label="豁免设置"
                    :disabled="!r.hwid"
                    @click="openExempt(r)"
                  >
                    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M12 3 4 6v6c0 4.5 3.2 8.2 8 9 4.8-.8 8-4.5 8-9V6l-8-3z" />
                      <path d="m9 12 2 2 4-4" />
                    </svg>
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <DataPagination
        :total="reportsTotal"
        :page="page"
        :page-size="pageSize"
        @update:page="goPage"
        @update:page-size="setPageSize"
      />
    </section>

    <!-- ═══ 页签：高危软件规则 ═══ -->
    <section v-show="tab === 'rules'" class="users-table-card a-rise">
      <div class="table-toolbar">
        <div class="table-heading">
          <div>
            <h2 class="table-title">检测开关</h2>
            <p class="table-sub">缺报 / 哈希不符只记风控；自删除由客户端自行执行，只删自己 exe。保存后客户端下次心跳生效。</p>
          </div>
        </div>
        <button class="a-btn is-primary is-sm" :disabled="savingSettings" @click="saveSettings">
          {{ savingSettings ? '保存中…' : '保存开关' }}
        </button>
      </div>
      <div class="set-grid">
        <label class="sw">
          <input v-model="settings.enabled" type="checkbox" />
          <span class="sw-track"><span class="sw-thumb"></span></span>
          <span class="sw-text"><b>总开关</b><small>关 = 不扫描不封</small></span>
        </label>
        <label class="sw">
          <input v-model="settings.auto_ban" type="checkbox" />
          <span class="sw-track"><span class="sw-thumb"></span></span>
          <span class="sw-text"><b>命中即封账号</b><small>只改账号，不动卡密</small></span>
        </label>
        <label class="sw">
          <input v-model="settings.missing_ban" type="checkbox" />
          <span class="sw-track"><span class="sw-thumb"></span></span>
          <span class="sw-text"><b>连续缺报自动封</b><small>超过 3 个心跳周期未上报</small></span>
        </label>
      </div>
    </section>

    <section v-show="tab === 'rules'" class="filter-bar a-rise">
      <div class="filter-head">
        <div class="filter-title">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
            <path d="M4 6h16M7 12h10M10 18h4" />
          </svg>
          筛选高危软件规则
        </div>
        <button class="fb-link" :class="{ 'is-dim': !ruleQuery }" @click="ruleQuery = ''">清空搜索</button>
      </div>
      <div class="fb-row">
        <div class="fb-field is-grow">
          <svg class="fb-icon" width="14" height="14" viewBox="0 0 24 24" fill="none"
               stroke="currentColor" stroke-width="2" stroke-linecap="round">
            <circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5" />
          </svg>
          <input v-model="ruleQuery" class="fb-input" placeholder="搜索匹配值 / 显示名 / 类型" />
        </div>
        <button class="a-btn is-primary is-sm" style="height: 36px" @click="startAdd">新增规则</button>
      </div>
    </section>

    <section v-show="tab === 'rules'" class="users-table-card a-rise">
      <div class="table-toolbar">
        <div class="table-heading">
          <div>
            <h2 class="table-title">高危软件规则</h2>
            <p class="table-sub">共 {{ rules.length }} 条 · 匹配值不区分大小写</p>
          </div>
        </div>
      </div>
      <div class="table-scroll">
        <table class="a-table users-table env-rules-table">
          <thead>
            <tr>
              <th style="width: 110px">类型</th>
              <th style="width: 230px">匹配值</th>
              <th>显示名</th>
              <th>备注</th>
              <th style="width: 90px">启用</th>
              <th class="a-col-actions">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="rulesLoading && !rules.length">
              <td colspan="6" class="a-td-center">加载中…</td>
            </tr>
            <tr v-else-if="!filteredRules.length">
              <td colspan="6" class="a-td-center">没有匹配的规则</td>
            </tr>
            <tr v-for="r in pagedRules" v-else :key="r.id">
              <td>
                <span class="badge" :class="badgeClass(r.match_type)">{{ typeLabel(r.match_type) }}</span>
              </td>
              <td><span class="a-text-sm mono">{{ r.pattern }}</span></td>
              <td><span class="u-name">{{ r.label }}</span></td>
              <td><span class="a-text-sm note">{{ r.note || '—' }}</span></td>
              <td>
                <button class="pill pill-btn" :class="r.enabled === 1 ? 'is-on' : 'is-off'" @click="toggleRule(r)">
                  {{ r.enabled === 1 ? '已启用' : '已停用' }}
                </button>
              </td>
              <td class="a-col-actions">
                <div class="a-row action-group">
                  <button class="a-icon-btn" title="编辑规则" aria-label="编辑规则" @click="startEdit(r)">
                    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M12 20h9M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4 12.5-12.5z" />
                    </svg>
                  </button>
                  <button class="a-icon-btn is-danger" title="删除规则" aria-label="删除规则" @click="removeRule(r)">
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
      <DataPagination
        :total="filteredRules.length"
        :page="rulePage"
        :page-size="rulePageSize"
        @update:page="rulePage = $event"
        @update:page-size="setRulePageSize"
      />
    </section>

    <!-- ═══ 页签：白名单 ═══ -->
    <section v-show="tab === 'whitelist'" class="filter-bar a-rise">
      <div class="filter-head">
        <div class="filter-title">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 3 4 6v6c0 4.5 3.2 8.2 8 9 4.8-.8 8-4.5 8-9V6l-8-3z" />
          </svg>
          手动添加白名单
        </div>
        <span class="sub">整机：只免封号；规则：只免这一条的封号。客户端内置检测命中仍会自删</span>
      </div>
      <div class="fb-row">
        <div class="fb-field is-grow">
          <svg class="fb-icon" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <rect x="2" y="4" width="20" height="13" rx="2" />
            <path d="M8 21h8M12 17v4" />
          </svg>
          <input v-model="newHwid" class="fb-input" placeholder="hwid 机器码" />
        </div>
        <select v-model="newScope" class="fb-select" aria-label="作用范围">
          <option value="">整机豁免封号（客户端自删仍生效）</option>
          <option v-for="r in rules" :key="r.id" :value="`${r.match_type}|${r.pattern}`">
            只豁免：{{ typeLabel(r.match_type) }} · {{ r.pattern }}
          </option>
        </select>
        <div class="fb-field is-grow">
          <svg class="fb-icon" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 20h9M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4 12.5-12.5z" />
          </svg>
          <input v-model="newNote" class="fb-input" placeholder="备注（谁 / 为什么）" />
        </div>
        <button class="a-btn is-primary is-sm" style="height: 36px" :disabled="addingWl" @click="addWhitelist()">
          {{ addingWl ? '添加中…' : '添加' }}
        </button>
      </div>
    </section>

    <section v-show="tab === 'whitelist'" class="users-table-card a-rise">
      <div class="table-toolbar">
        <div class="table-heading">
          <div>
            <h2 class="table-title">白名单</h2>
            <p class="table-sub">共 {{ whitelist.length }} 条 · 也可在检测记录操作区直接为该用户豁免</p>
          </div>
        </div>
      </div>
      <div class="table-scroll">
        <table class="a-table users-table env-wl-table">
          <thead>
            <tr>
              <th style="width: 260px">hwid</th>
              <th style="width: 250px">作用范围</th>
              <th>备注</th>
              <th style="width: 90px">添加人</th>
              <th style="width: 156px">时间</th>
              <th class="a-col-actions">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="!whitelist.length">
              <td colspan="6">
                <div class="a-empty" style="padding: 44px 20px">
                  <div class="a-empty-art">
                    <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M12 3 4 6v6c0 4.5 3.2 8.2 8 9 4.8-.8 8-4.5 8-9V6l-8-3z" />
                    </svg>
                  </div>
                  <p class="a-empty-title">还没有白名单</p>
                  <p class="a-empty-desc">在检测记录的操作区点盾牌图标，或在上方手动添加</p>
                </div>
              </td>
            </tr>
            <tr v-for="w in pagedWhitelist" v-else :key="w.id">
              <td><span class="a-text-sm mono">{{ w.hwid }}</span></td>
              <td>
                <span class="pill" :class="w.scope === '整机' ? 'is-on' : 'is-rule'">{{ w.scope }}</span>
              </td>
              <td><span class="a-text-sm">{{ w.note || '—' }}</span></td>
              <td><span class="a-text-sm mono">{{ w.created_by }}</span></td>
              <td><span class="a-text-sm mono">{{ fmt(w.created_at) }}</span></td>
              <td class="a-col-actions">
                <div class="a-row action-group">
                  <button class="a-icon-btn is-danger" title="删除白名单" aria-label="删除白名单" @click="removeWhitelist(w)">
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
      <DataPagination
        :total="whitelist.length"
        :page="whitePage"
        :page-size="whitePageSize"
        @update:page="whitePage = $event"
        @update:page-size="setWhitePageSize"
      />
    </section>

    <!-- ═══ 弹窗：新增/编辑规则 ═══ -->
    <Transition name="mask-fade">
      <div v-if="editing" class="uc-mask">
        <section class="uc-modal is-narrow" role="dialog" aria-modal="true" aria-labelledby="env-rule-title">
          <header class="uc-head">
            <div class="uc-mark" aria-hidden="true">
              <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <path d="M12 3 4 6v6c0 4.5 3.2 8.2 8 9 4.8-.8 8-4.5 8-9V6l-8-3z" />
                <path d="M12 8v4M12 15.5v.5" />
              </svg>
            </div>
            <div class="uc-heading">
              <span class="uc-eyebrow">SUPER ADMIN · ENV RULE</span>
              <h3 id="env-rule-title">{{ editing.id ? '编辑规则' : '新增规则' }}</h3>
              <p>规则改动后客户端下次心跳拉取生效；匹配值不区分大小写。</p>
            </div>
            <button class="uc-close" type="button" aria-label="关闭" @click="editing = null">×</button>
          </header>
          <div class="uc-body">
            <div class="form-grid">
              <label class="fld">
                <span>类型</span>
                <select v-model="editing.match_type" class="ipt" :disabled="!!editing.id">
                  <option value="exe_name">exe_name（进程名）</option>
                  <option value="name_keyword">name_keyword（安装软件名包含）</option>
                  <option value="service_name">service_name（服务名）</option>
                  <option value="debugger_attached">debugger_attached（自身被调试）</option>
                </select>
              </label>
              <label class="fld">
                <span>匹配值</span>
                <input v-model="editing.pattern" class="ipt mono" placeholder="x64dbg.exe" :disabled="!!editing.id" />
              </label>
              <label class="fld">
                <span>显示名</span>
                <input v-model="editing.label" class="ipt" placeholder="x64dbg" />
              </label>
              <label class="fld">
                <span>启用</span>
                <div class="inline-checks">
                  <label><input v-model.number="editing.enabled" type="checkbox" :true-value="1" :false-value="0" /> 启用</label>
                </div>
              </label>
              <label class="fld fld-wide">
                <span>备注</span>
                <input v-model="editing.note" class="ipt" placeholder="说明" />
              </label>
            </div>
          </div>
          <footer class="uc-foot">
            <button class="a-btn is-ghost" @click="editing = null">取消</button>
            <button class="a-btn is-primary" :disabled="savingRule" @click="saveRule">
              {{ savingRule ? '保存中…' : '保存规则' }}
            </button>
          </footer>
        </section>
      </div>
    </Transition>

    <!-- ═══ 弹窗：豁免（整机 / 单条规则）═══ -->
    <Transition name="mask-fade">
      <div v-if="exemptOpen" class="uc-mask">
        <section class="uc-modal" role="dialog" aria-modal="true" aria-labelledby="env-exempt-title">
          <header class="uc-head">
            <div class="uc-mark" aria-hidden="true">
              <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <path d="M12 3 4 6v6c0 4.5 3.2 8.2 8 9 4.8-.8 8-4.5 8-9V6l-8-3z" />
                <path d="m9 12 2 2 4-4" />
              </svg>
            </div>
            <div class="uc-heading">
              <span class="uc-eyebrow">SUPER ADMIN · ENV EXEMPTION</span>
              <h3 id="env-exempt-title">豁免设置 · {{ exemptUser || '未知用户' }}</h3>
              <p class="uc-hwid mono">hwid {{ exemptHwid || '—' }}</p>
            </div>
            <button class="uc-close" type="button" aria-label="关闭" @click="closeExempt">×</button>
          </header>

          <div class="uc-body">
            <div class="exempt-mode">
              <button class="mode-card" :class="{ 'is-active': exemptMode === 'rule' }" @click="exemptMode = 'rule'">
                <span class="mode-title">单个规则豁免</span>
                <span class="mode-desc">只放过选中的规则，命中其它规则仍然封号</span>
              </button>
              <button class="mode-card is-whole" :class="{ 'is-active': exemptMode === 'whole' }" @click="exemptMode = 'whole'">
                <span class="mode-title">整机豁免</span>
                <span class="mode-desc">该机器命中只免封号，客户端自删仍会生效</span>
              </button>
            </div>

            <template v-if="exemptMode === 'rule'">
              <div class="picker-head">
                <input v-model="exemptSearch" class="ipt" placeholder="搜索规则（匹配值 / 显示名 / 类型）" />
                <button v-if="exemptHitKeys.length" class="a-btn is-ghost is-sm" @click="selectHitRules">
                  全选本次命中
                </button>
                <span class="picker-count">已选 {{ exemptKeys.length }}</span>
              </div>
              <div class="picker-list">
                <label
                  v-for="c in exemptCandidates"
                  :key="c.key"
                  class="picker-row"
                  :class="{ 'is-hit': c.fromReport, 'is-disabled': alreadyExempt(c.key) }"
                >
                  <input v-model="exemptKeys" type="checkbox" :value="c.key" :disabled="alreadyExempt(c.key)" />
                  <span class="badge" :class="badgeClass(c.type)">{{ typeLabel(c.type) }}</span>
                  <span class="mono picker-pattern">{{ c.pattern }}</span>
                  <span class="picker-label">{{ c.label }}</span>
                  <span v-if="c.fromReport" class="tag is-hit">本次命中</span>
                  <span v-if="alreadyExempt(c.key)" class="tag is-on">已豁免</span>
                </label>
                <div v-if="!exemptCandidates.length" class="picker-empty">没有匹配的规则</div>
              </div>
            </template>
            <template v-else>
              <div class="whole-note">
                <strong>整机豁免</strong>：这台机器（hwid {{ exemptHwid || '—' }}）命中后不封号；客户端自身的环境检测与自删除照常。
                只想过掉某一条规则时请改选「单个规则豁免」，命中其它规则仍然封号。
                <span v-if="targetWhole" class="tag is-on">当前已在整机白名单</span>
              </div>
            </template>

            <label class="fld">
              <span>备注（选填）</span>
              <input v-model="exemptNote" class="ipt" placeholder="谁 / 为什么豁免" />
            </label>
          </div>

          <footer class="uc-foot">
            <button class="a-btn is-ghost" @click="closeExempt">取消</button>
            <button class="a-btn is-primary" :disabled="savingExempt" @click="saveExempt">
              {{ savingExempt ? '保存中…' : '保存豁免' }}
            </button>
          </footer>
        </section>
      </div>
    </Transition>

    <!-- ═══ 详情抽屉：完整封禁证据 ═══ -->
    <Transition name="mask-fade">
      <div v-if="detailReport" class="a-drawer-mask">
        <aside class="a-drawer" role="dialog" aria-modal="true">
          <header class="a-drawer-head">
            <div>
              <h2 class="a-title" style="font-size: 16px">{{ detailReport.username || '检测记录' }} · 封禁证据</h2>
              <p class="a-sub" style="margin-top: 3px">
                #{{ detailReport.id }} · {{ fmt(detailReport.created_at) }}
              </p>
            </div>
            <button class="a-icon-btn" aria-label="关闭" @click="detailReport = null">
              <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
                <path d="M18 6L6 18M6 6l12 12" />
              </svg>
            </button>
          </header>
          <div class="a-drawer-body">
            <div class="meta-grid">
              <div class="meta"><span>用户</span><b class="mono">{{ detailReport.username || '—' }} #{{ detailReport.user_id ?? '—' }}</b></div>
              <div class="meta"><span>hwid</span><b class="mono wrap">{{ detailReport.hwid || '—' }}</b></div>
              <div class="meta"><span>IP</span><b class="mono">{{ detailReport.ip || '—' }}</b></div>
              <div class="meta"><span>会话</span><b class="mono wrap">{{ detailReport.session_id || '—' }}</b></div>
              <div class="meta"><span>命中数</span><b class="mono">{{ detailReport.hit_count }}</b></div>
              <div class="meta"><span>规则豁免</span><b class="mono">{{ detailReport.exempt_hits || 0 }} 项</b></div>
              <div class="meta"><span>整机白名单</span><b>{{ detailReport.whitelisted === 1 ? '是' : '否' }}</b></div>
              <div class="meta"><span>封禁</span><b>{{ detailReport.banned === 1 ? '已封' : '未封' }}</b></div>
              <div class="meta"><span>proof</span><b>{{ detailReport.proof_ok === 1 ? 'OK' : '失败' }}</b></div>
              <div class="meta meta-wide"><span>自身 exe 哈希</span><b class="mono wrap">{{ detailReport.self_sha256 || '—' }}</b></div>
            </div>

            <div>
              <h3 class="sec-title">命中的高危文件（{{ (detailReport.items || []).length }}）</h3>
              <div v-if="detailReport.items && detailReport.items.length" class="ev-list">
                <div v-for="(it, i) in detailReport.items" :key="i" class="ev">
                  <div class="ev-head">
                    <span class="hit-kind">{{ typeLabel(it.kind || '') }}</span>
                    <span class="ev-name mono">{{ it.name }}</span>
                    <span v-if="it.exempt === 1" class="pill is-on">已豁免</span>
                    <button
                      v-if="detailReport.hwid && it.kind && it.name"
                      class="a-btn is-ghost is-sm ev-exempt"
                      @click="openExempt(detailReport, { type: it.kind || '', pattern: it.name || '' })"
                    >
                      豁免此规则
                    </button>
                  </div>
                  <div class="ev-path mono">{{ it.path || '（无路径）' }}</div>
                  <div v-if="it.detail" class="ev-detail">{{ it.detail }}</div>
                </div>
              </div>
              <div v-else class="sub">无命中项</div>
            </div>

            <div v-if="detailReport.deleted && detailReport.deleted.length">
              <h3 class="sec-title">客户端自删除回执（{{ detailReport.deleted.length }}）</h3>
              <div class="ev-list">
                <div v-for="(d, i) in detailReport.deleted" :key="'d' + i" class="ev">
                  <div class="ev-head">
                    <span class="pill" :class="d.ok ? 'is-on' : 'is-bad'">{{ d.ok ? '已删除' : '删除失败' }}</span>
                  </div>
                  <div class="ev-path mono">{{ d.path }}</div>
                  <div v-if="d.reason" class="ev-detail">{{ d.reason }}</div>
                </div>
              </div>
            </div>

            <div v-if="detailReport.hwid && !detailReport.whitelisted" class="drawer-foot">
              <button class="a-btn is-ghost is-sm" @click="detailReport = null">关闭</button>
            </div>
          </div>
        </aside>
      </div>
    </Transition>
  </div>
</template>

<style scoped>
/* ── 页面骨架（对齐用户管理页） ─────────────────────────────── */
.env-page {
  display: flex;
  flex-direction: column;
  gap: 18px;
}
.hero-sub {
  margin: 7px 0 0;
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--a-ink-3, var(--text-tertiary));
}
.users-hero {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 18px;
  padding: 4px 2px 0;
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
  color: var(--a-ink-2, var(--text-secondary));
  font: inherit;
  font-size: 12.5px;
  font-weight: 500;
  cursor: pointer;
  transition: border-color .15s ease, background .15s ease, color .15s ease;
}
.hero-ghost:hover {
  border-color: var(--a-line-strong, var(--text-tertiary));
  background: var(--a-bg-subtle);
  color: var(--a-ink);
}

/* ── 状态概览 ─────────────────────────────────────────────── */
.stat-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  overflow: hidden;
  border: 1px solid var(--a-line);
  border-radius: var(--radius-card);
  background: var(--a-surface);
}
.stat-card {
  --stat-color: var(--a-ink-2, var(--text-secondary));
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
  transition: background .15s ease, color .15s ease;
}
.stat-card:last-child { border-right: 0; }
.stat-card:hover { background: var(--a-bg-subtle); }
.stat-card.is-selected {
  background: var(--a-bg-subtle);
  box-shadow: inset 0 -2px var(--stat-color);
}
.stat-card.is-reports { --stat-color: var(--a-accent); }
.stat-card.is-ban { --stat-color: var(--a-danger); }
.stat-card.is-wl { --stat-color: var(--a-success); }
.stat-card.is-whole { --stat-color: var(--a-warning); }
.stat-card.is-rule { --stat-color: var(--a-accent); }
.stat-label {
  color: var(--a-ink-3, var(--text-tertiary));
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
.stat-value small {
  font-size: 12px;
  font-weight: 500;
  color: var(--a-ink-4, var(--text-tertiary));
}
.stat-card.is-selected .stat-label,
.stat-card.is-selected .stat-value { color: var(--stat-color); }

/* ── 页签 ─────────────────────────────────────────────────── */
.tabs { display: flex; gap: 8px; }
.tab {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 14px;
  border-radius: 9px;
  border: 1px solid var(--a-line);
  background: var(--a-surface);
  color: var(--a-ink-3, var(--text-secondary));
  font-size: 12.5px;
  cursor: pointer;
  transition: all .15s ease;
}
.tab:hover { color: var(--a-ink); }
.tab.is-active {
  background: var(--a-bg-subtle);
  color: var(--a-ink);
  font-weight: 600;
  border-color: var(--a-ink-4, var(--text-tertiary));
}
.tab-count {
  padding: 0 6px;
  border-radius: 999px;
  background: rgba(120, 120, 130, 0.14);
  font-size: 11px;
  color: var(--a-ink-4, var(--text-tertiary));
}

/* ── 筛选条（对齐用户管理 .filter-bar） ────────────────────── */
.filter-bar {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 14px 16px;
  background: var(--a-surface);
  border: 1px solid var(--a-line);
  border-radius: var(--radius-card);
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
.filter-title svg { color: var(--a-ink-4, var(--text-tertiary)); }
.fb-link {
  flex: none;
  padding: 0 4px;
  font-size: 12px;
  color: var(--a-ink-2, var(--text-secondary));
  cursor: pointer;
  white-space: nowrap;
  text-underline-offset: 3px;
}
.fb-link:hover { text-decoration: underline; color: var(--a-ink); }
.fb-link.is-dim { color: var(--a-ink-4, var(--text-tertiary)); }
.fb-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.fb-field {
  display: flex;
  align-items: center;
  gap: 7px;
  height: 36px;
  padding: 0 11px;
  border: 1px solid var(--a-line);
  border-radius: var(--radius-control);
  background: var(--a-surface);
  transition: border-color .15s ease, box-shadow .15s ease;
}
.fb-field:focus-within {
  border-color: var(--a-ink-4, var(--text-tertiary));
  box-shadow: 0 0 0 3px rgba(24, 24, 27, 0.05);
}
.fb-field.is-grow { flex: 1; min-width: 170px; }
.fb-input {
  flex: 1;
  min-width: 0;
  border: none;
  outline: none;
  background: transparent;
  font-size: 12.5px;
  color: var(--a-ink);
  font-family: inherit;
}
.fb-input::placeholder { color: var(--a-ink-4, var(--text-tertiary)); }
.fb-icon { flex: none; color: var(--a-ink-4, var(--text-tertiary)); }
.fb-status-select { width: 128px; flex: none; }
.fb-select {
  height: 36px;
  padding: 0 10px;
  border: 1px solid var(--a-line);
  border-radius: var(--radius-control);
  background: var(--a-surface);
  color: var(--a-ink);
  font-size: 12.5px;
  font-family: inherit;
  max-width: 320px;
}
.fb-select:focus-visible {
  outline: none;
  border-color: var(--a-ink-4, var(--text-tertiary));
  box-shadow: 0 0 0 3px rgba(24, 24, 27, 0.05);
}

/* ── 表格卡片（对齐用户管理 .users-table-card） ────────────── */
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
  color: var(--a-ink-4, var(--text-tertiary));
}
.table-scroll {
  overflow-x: auto;
  border-top: 1px solid var(--a-line-faint);
}
.users-table { min-width: 960px; }
.users-table.env-reports-table { min-width: 1080px; }
.users-table thead th { height: 40px; }
.users-table tbody td { height: 58px; }
/* 操作列标题与按钮居中（全局 .a-col-actions 默认右对齐） */
.users-table .a-col-actions { text-align: center; }
.users-table .a-col-actions .a-row { justify-content: center; }
.users-table .action-group { flex-wrap: nowrap; }
.a-icon-btn.is-primary { color: var(--a-accent, var(--primary)); }
.a-icon-btn.is-primary:hover { color: var(--a-accent, var(--primary)); background: var(--a-bg-subtle); }
.a-icon-btn:disabled { opacity: .3; cursor: not-allowed; }
.u-name { font-weight: 500; color: var(--text-primary); }
.user-id {
  font-size: 10.5px;
  color: var(--a-ink-4, var(--text-tertiary));
  font-variant-numeric: tabular-nums;
}
.hwid-cell { display: inline-block; max-width: 260px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; vertical-align: bottom; }
.note { color: var(--text-secondary); }
.a-td-center { text-align: center; color: var(--a-ink-4, var(--text-tertiary)); padding: 20px 0; }

/* ── 表格底部（对齐用户管理 .table-foot） ──────────────────── */
.table-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 12px 18px;
  border-top: 1px solid var(--a-line-faint);
}
.tf-info { font-size: 12px; color: var(--a-ink-3, var(--text-tertiary)); }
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
  transition: background .12s ease, color .12s ease;
}
.tf-btn:hover:not(:disabled) {
  background: var(--a-bg-subtle);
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
  transition: background .12s ease, color .12s ease;
}
.tf-num:hover { background: var(--surface-subtle); }
.tf-num.is-active {
  background: var(--surface-sunken);
  color: var(--text-primary);
  border-color: transparent;
}

/* ── 开关 ─────────────────────────────────────────────────── */
.set-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 10px 18px;
  padding: 0 18px 16px;
  border-top: 1px solid var(--a-line-faint);
  padding-top: 14px;
}
.sw {
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
  user-select: none;
}
.sw input { position: absolute; opacity: 0; pointer-events: none; }
.sw-track {
  position: relative;
  flex: none;
  width: 34px;
  height: 20px;
  border-radius: 999px;
  background: var(--border);
  transition: background .18s ease;
}
.sw-thumb {
  position: absolute;
  top: 2px;
  left: 2px;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: #fff;
  box-shadow: 0 1px 2px rgba(0, 0, 0, .18);
  transition: transform .18s ease;
}
.sw input:checked + .sw-track { background: var(--a-accent, var(--primary)); }
.sw input:checked + .sw-track .sw-thumb { transform: translateX(14px); }
.sw input:focus-visible + .sw-track { box-shadow: 0 0 0 3px color-mix(in srgb, var(--a-accent, var(--primary)) 24%, transparent); }
.sw-text { display: flex; flex-direction: column; gap: 1px; min-width: 0; }
.sw-text b { font-size: var(--fs-caption); font-weight: 600; color: var(--text-primary); }
.sw-text small { font-size: var(--fs-small); color: var(--text-tertiary); }

/* ── 徽标 / 胶囊 ──────────────────────────────────────────── */
.badge {
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 8px;
  border-radius: 6px;
  font-size: var(--fs-small);
  font-weight: 500;
  white-space: nowrap;
}
.badge.is-blue { background: color-mix(in srgb, var(--info, #3b82f6) 14%, transparent); color: var(--info, #3b82f6); }
.badge.is-violet { background: rgba(139, 92, 246, 0.14); color: #7c3aed; }
.badge.is-amber { background: color-mix(in srgb, var(--warning-text, #d97706) 16%, transparent); color: var(--warning-text, #d97706); }
.badge.is-red { background: color-mix(in srgb, var(--danger-text, #dc2626) 14%, transparent); color: var(--danger-text, #dc2626); }
.badge.is-grey { background: rgba(120, 120, 130, 0.14); color: var(--text-tertiary); }
.pill {
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  font-size: var(--fs-small);
  white-space: nowrap;
}
.pill.is-on { background: var(--surface-tint-success); color: var(--success-text); }
.pill.is-off { background: rgba(120, 120, 130, 0.12); color: var(--text-tertiary); }
.pill.is-bad { background: var(--surface-tint-danger); color: var(--danger-text); }
.pill.is-rule { background: color-mix(in srgb, var(--info, #3b82f6) 14%, transparent); color: var(--info, #3b82f6); }
.pill-btn { border: 0; cursor: pointer; }

/* ── 弹窗 ─────────────────────────────────────────────────── */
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
.uc-hwid { word-break: break-all; }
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
.uc-foot {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  padding: 14px 25px 20px;
  border-top: 1px solid var(--border-subtle);
}

/* 豁免弹窗内部 */
.exempt-mode {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}
.mode-card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 12px 14px;
  border: 1px solid var(--border);
  border-radius: 12px;
  background: var(--bg-container);
  text-align: left;
  cursor: pointer;
  transition: border-color .15s ease, background .15s ease, box-shadow .15s ease;
}
.mode-card:hover { border-color: var(--text-tertiary); }
.mode-card.is-active {
  border-color: var(--a-accent, var(--primary));
  background: color-mix(in srgb, var(--a-accent, var(--primary)) 7%, var(--bg-container));
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--a-accent, var(--primary)) 16%, transparent);
}
.mode-title { font-size: var(--fs-caption); font-weight: 600; color: var(--text-primary); }
.mode-desc { font-size: var(--fs-small); color: var(--text-tertiary); line-height: 1.5; }
.mode-card.is-whole.is-active {
  border-color: var(--warning-text, #d97706);
  background: color-mix(in srgb, var(--warning-text, #d97706) 7%, var(--bg-container));
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--warning-text, #d97706) 18%, transparent);
}
.picker-head { display: flex; align-items: center; gap: 8px; }
.picker-head .ipt { flex: 1; min-width: 0; }
.picker-count { flex: none; font-size: var(--fs-small); color: var(--text-tertiary); }
.picker-list {
  max-height: 270px;
  overflow-y: auto;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: var(--bg-container);
}
.picker-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  border-bottom: 1px solid var(--border-subtle);
  cursor: pointer;
  font-size: var(--fs-caption);
}
.picker-row:last-child { border-bottom: 0; }
.picker-row:hover { background: var(--bg-layout); }
.picker-row.is-hit { background: color-mix(in srgb, var(--a-accent, var(--primary)) 4%, transparent); }
.picker-row.is-disabled { opacity: .55; cursor: default; }
.picker-row input { flex: none; margin: 0; }
.picker-pattern { font-weight: 600; color: var(--text-primary); word-break: break-all; }
.picker-label { color: var(--text-tertiary); min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.picker-empty { padding: 18px 12px; text-align: center; color: var(--text-tertiary); font-size: var(--fs-small); }
.tag {
  flex: none;
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  height: 20px;
  padding: 0 7px;
  border-radius: 5px;
  font-size: 10.5px;
  font-weight: 500;
  white-space: nowrap;
}
.tag.is-hit { background: color-mix(in srgb, var(--danger-text, #dc2626) 12%, transparent); color: var(--danger-text, #dc2626); }
.tag.is-on { background: var(--surface-tint-success); color: var(--success-text); }
.whole-note {
  padding: 12px 14px;
  border: 1px solid color-mix(in srgb, var(--warning-text, #d97706) 30%, var(--border));
  border-radius: 10px;
  background: color-mix(in srgb, var(--warning-text, #d97706) 6%, var(--bg-container));
  color: var(--text-secondary);
  font-size: var(--fs-caption);
  line-height: 1.7;
}
.whole-note strong { color: var(--text-primary); }
.whole-note .tag { margin-left: 6px; }

.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px 14px;
}
.fld { display: flex; flex-direction: column; gap: 5px; }
.fld-wide { grid-column: 1 / -1; }
.fld > span { font-size: var(--fs-caption); color: var(--text-tertiary); }
.inline-checks { display: flex; gap: 14px; align-items: center; height: 32px; font-size: var(--fs-caption); }
.ipt {
  height: 32px;
  padding: 0 10px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--bg-container);
  color: var(--text-primary);
  font-size: var(--fs-caption);
}

/* ── 详情抽屉 ─────────────────────────────────────────────── */
.meta-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px 14px; }
.meta { display: flex; flex-direction: column; gap: 3px; min-width: 0; }
.meta > span { font-size: var(--fs-small); color: var(--text-tertiary); }
.meta > b { font-size: var(--fs-caption); font-weight: 500; color: var(--text-primary); }
.meta-wide { grid-column: 1 / -1; }
.wrap { word-break: break-all; }
.sec-title { margin: 0 0 8px; font-size: var(--fs-caption); font-weight: 600; color: var(--text-primary); }
.ev-list { display: flex; flex-direction: column; gap: 8px; }
.ev { padding: 10px 12px; border: 1px solid var(--border); border-radius: 10px; background: var(--bg-layout); }
.ev-head { display: flex; align-items: center; gap: 8px; margin-bottom: 4px; flex-wrap: wrap; }
.hit-kind { padding: 0 6px; border-radius: 6px; background: var(--bg-container); color: var(--text-tertiary); font-size: var(--fs-small); }
.ev-name { font-weight: 600; }
.ev-exempt { margin-left: auto; }
.ev-path { font-size: var(--fs-caption); color: var(--text-secondary); word-break: break-all; }
.ev-detail { margin-top: 2px; font-size: var(--fs-small); color: var(--text-tertiary); word-break: break-all; }
.drawer-foot { display: flex; justify-content: flex-end; padding-top: 4px; }

@media (max-width: 1080px) {
  .stat-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .stat-card:nth-child(3n) { border-right: 0; }
}
@media (max-width: 720px) {
  .users-hero { align-items: flex-start; flex-direction: column; }
  .hero-actions { width: 100%; }
  .hero-actions > * { flex: 1; justify-content: center; }
  .stat-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .stat-card:nth-child(2n) { border-right: 0; }
  .stat-card { min-height: 66px; padding: 10px 12px; }
  .tabs { max-width: 100%; overflow-x: auto; }
  .tab { flex: none; white-space: nowrap; }
  .fb-row { align-items: stretch; }
  .fb-field.is-grow { flex: 1 1 100%; }
  .fb-status-select { width: 100%; }
  .fb-select { width: 100%; max-width: 100%; }
  .form-grid { grid-template-columns: 1fr; }
  .exempt-mode { grid-template-columns: 1fr; }
  .table-foot { flex-wrap: wrap; justify-content: center; }
  .uc-head { padding: 16px 18px; }
  .uc-body { padding: 16px 18px; }
  .uc-foot { padding: 12px 18px 16px; }
}
.mask-fade-enter-active, .mask-fade-leave-active { transition: opacity .18s ease; }
.mask-fade-enter-from, .mask-fade-leave-to { opacity: 0; }
</style>
