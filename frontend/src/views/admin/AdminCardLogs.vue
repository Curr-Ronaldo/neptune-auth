<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { adminApi } from '../../api/admin'
import { copyWithToast } from '../../utils/clipboard'
import FilterSelect from '../../components/FilterSelect.vue'

/** 机器码太长：前 12 + … + 后 6，完整值放 title / 复制 */
function hwidShort(v?: string) {
  const s = (v || '').trim()
  if (!s) return ''
  if (s.length <= 20) return s
  return s.slice(0, 12) + '…' + s.slice(-6)
}

interface LogRow {
  id: number
  card_code?: string
  user_id?: number
  username?: string
  action: string
  source: string
  ip?: string
  machine_code?: string
  mac?: string
  region?: string
  detail?: string
  result: string
  create_time?: string
}

const route = useRoute()
const router = useRouter()

/** 从终端用户页跳进来时带 ?user_id=，显示「返回」 */
const userId = computed(() => {
  const v = route.query.user_id
  return v ? Number(v) : null
})
const userName = computed(() => (route.query.name as string) || '')

const items = ref<LogRow[]>([])
const total = ref(0)
const pages = ref(1)
const page = ref(1)
const pageSize = ref(20)
const loading = ref(true)

const keyword = ref('')
const cardCode = ref('')
const action = ref('')
const source = ref('')
const result = ref('')
const actionOptions = [
  { label: '全部类型', value: '' },
  { label: '登录', value: 'login' },
  { label: '退出', value: 'logout' },
  { label: '充值', value: 'redeem' },
  { label: '激活', value: 'activate' },
  { label: '解绑', value: 'unbind' },
  { label: '封禁', value: 'ban' },
  { label: '解封', value: 'unban' },
]
const sourceOptions = [
  { label: '全部来源', value: '' },
  { label: '客户端', value: 'client' },
  { label: '内部系统', value: 'admin' },
  { label: '系统', value: 'system' },
]
const resultOptions = [
  { label: '全部结果', value: '' },
  { label: '成功', value: 'ok' },
  { label: '失败', value: 'fail' },
]
const pageSizeOptions = [20, 50, 100].map(value => ({ label: `${value} / page`, value }))
const from = ref('')
const to = ref('')
const pageSuccess = computed(() => items.value.filter((row) => row.result === 'ok').length)
const pageFailure = computed(() => items.value.filter((row) => row.result !== 'ok').length)
const pageCardCount = computed(() => new Set(items.value.map((row) => row.card_code).filter(Boolean)).size)

const ACTION_LABEL: Record<string, string> = {
  login: '登录',
  logout: '退出',
  redeem: '充值',
  activate: '激活',
  unbind: '解绑',
  ban: '封禁',
  unban: '解封',
  deduct: '扣点',
}
const ACTION_CLASS: Record<string, string> = {
  login: 'is-ok',
  logout: 'is-idle',
  redeem: 'is-info',
  activate: 'is-info',
  unbind: 'is-warn',
  ban: 'is-bad',
  unban: 'is-ok',
  deduct: 'is-warn',
}
const SOURCE_LABEL: Record<string, string> = {
  client: '客户端',
  admin: '内部系统',
  system: '系统',
}

async function load(showLoading = true) {
  if (showLoading) loading.value = true
  try {
    const qs = new URLSearchParams({
      page: String(page.value),
      page_size: String(pageSize.value),
    })
    if (userId.value) qs.set('user_id', String(userId.value))
    if (keyword.value.trim()) qs.set('keyword', keyword.value.trim())
    if (cardCode.value.trim()) qs.set('card_code', cardCode.value.trim())
    if (action.value) qs.set('action', action.value)
    if (source.value) qs.set('source', source.value)
    if (result.value) qs.set('result', result.value)
    if (from.value) qs.set('from', from.value.replace('T', ' ').replace(/-/g, '-') + ':00')
    if (to.value) qs.set('to', to.value.replace('T', ' ').replace(/-/g, '-') + ':59')

    const r = await adminApi.get<any>('/card-logs?' + qs)
    items.value = r.items || []
    total.value = r.total || 0
    pages.value = r.pages || 1
  } catch {
    items.value = []
    total.value = 0
    pages.value = 1
  } finally {
    if (showLoading) loading.value = false
  }
}

function search() {
  page.value = 1
  load()
}

function reset() {
  keyword.value = ''
  cardCode.value = ''
  action.value = ''
  source.value = ''
  result.value = ''
  from.value = ''
  to.value = ''
  page.value = 1
  load()
}

function goPage(p: number) {
  if (p < 1 || p > pages.value) return
  page.value = p
  load(false)
}

function dt(s?: string) {
  return s ? s.replace('T', ' ').slice(0, 19) : '—'
}
function txt(v?: string) {
  return v || '—'
}
function back() {
  router.push('/admin_panel/users')
}

onMounted(() => load())
</script>

<template>
  <div class="admin-page ax-page card-logs-page">
    <header class="ax-hero a-rise">
      <div class="ax-hero-main">
        <div>
          <div class="ax-eyebrow">SUPER ADMIN · CARD AUDIT</div>
          <h1 class="ax-title">{{ userId ? (userName || `账号 #${userId}`) : '卡密日志' }}</h1>
          <p class="ax-desc">{{ userId ? '该账号的登录、充值、解绑与状态变更记录' : '全平台卡密操作记录，可按卡号、账号、IP 与时间范围组合筛选' }}</p>
          <div class="ax-hero-meta">
            <span class="ax-chip"><i class="is-green"></i>共 {{ total }} 条记录</span>
            <span class="ax-chip"><i class="is-blue"></i>本页 {{ pageCardCount }} 张卡</span>
            <span class="ax-chip"><i class="is-amber"></i>每页 {{ pageSize }} 条</span>
          </div>
        </div>
      </div>
      <div class="ax-hero-actions">
        <button v-if="userId" class="a-btn is-ghost is-sm" @click="back">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="m15 18-6-6 6-6" /></svg>
          返回账号
        </button>
        <button class="a-btn is-ghost is-sm" :disabled="loading" @click="load()">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 12a9 9 0 1 1-3-6.7M21 3v6h-6" />
          </svg>
          刷新
        </button>
      </div>
    </header>

    <nav v-if="!userId" class="audit-nav a-rise" aria-label="日志分类">
      <button @click="$router.push({ name: 'adminLogsSystem' })">系统日志</button>
      <button @click="$router.push({ name: 'adminLogsAgent' })">代理日志</button>
      <button class="active">卡密日志</button>
      <button @click="$router.push({ name: 'adminLogsBackup' })">备份日志</button>
    </nav>

    <div class="ax-stats a-rise">
      <div class="ax-stat">
        <div class="ax-stat-label"><span class="ax-stat-dot is-blue"></span>筛选结果</div>
        <div class="ax-stat-value">{{ total }}<small>条</small></div>
        <div class="ax-stat-foot">符合当前筛选条件的记录数</div>
      </div>
      <div class="ax-stat">
        <div class="ax-stat-label"><span class="ax-stat-dot is-green"></span>本页成功</div>
        <div class="ax-stat-value">{{ pageSuccess }}<small>条</small></div>
        <div class="ax-stat-foot">操作成功记录</div>
      </div>
      <div class="ax-stat">
        <div class="ax-stat-label"><span class="ax-stat-dot is-red"></span>本页失败</div>
        <div class="ax-stat-value">{{ pageFailure }}<small>条</small></div>
        <div class="ax-stat-foot">操作失败记录</div>
      </div>
      <div class="ax-stat">
        <div class="ax-stat-label"><span class="ax-stat-dot is-amber"></span>本页涉及卡片</div>
        <div class="ax-stat-value">{{ pageCardCount }}<small>张</small></div>
        <div class="ax-stat-foot">按卡密编码去重</div>
      </div>
    </div>

    <!-- 筛选区 -->
    <section class="filter-card a-rise">
      <div class="fc-row">
        <div class="fc-field is-grow">
          <input
            v-model="keyword"
            class="fc-input"
            placeholder="关键字：卡号 / IP / 机器码 / MAC / 地区"
            @keyup.enter="search"
          />
        </div>
        <div class="fc-field is-mid">
          <input v-model="cardCode" class="fc-input" placeholder="精确卡号" @keyup.enter="search" />
        </div>
        <FilterSelect v-model="action" class="fc-filter-select" :options="actionOptions" aria-label="卡密日志类型" @change="search" />
      </div>

      <div class="fc-row">
        <FilterSelect v-model="source" class="fc-filter-select" :options="sourceOptions" aria-label="日志来源" @change="search" />
        <FilterSelect v-model="result" class="fc-filter-select" :options="resultOptions" aria-label="日志结果" @change="search" />
      </div>

      <div class="fc-row">
        <div class="fc-date">
          <input v-model="from" class="fc-input" type="datetime-local" />
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <rect x="3" y="5" width="18" height="16" rx="2" />
            <path d="M8 3v4M16 3v4M3 11h18" />
          </svg>
        </div>
        <span class="fc-sep-word">至</span>
        <div class="fc-date">
          <input v-model="to" class="fc-input" type="datetime-local" />
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <rect x="3" y="5" width="18" height="16" rx="2" />
            <path d="M8 3v4M16 3v4M3 11h18" />
          </svg>
        </div>
        <button class="fc-icon-btn" title="查询" @click="search">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="2" stroke-linecap="round">
            <circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5" />
          </svg>
        </button>
        <button class="fc-reset" @click="reset">重置</button>
      </div>

      <p class="fc-note">
        此处为服务端实际操作日志；直接关闭程序或断网不会产生精确退出记录，MAC 与地区为客户端自报字段、需主动上报。
      </p>
    </section>

    <!-- 表格 -->
    <div class="a-table-wrap a-rise card-logs-table">
      <header class="card-logs-table-head">
        <div>
          <h2>卡密操作明细</h2>
          <p>登录、退出、充值、激活、解绑及管理动作</p>
        </div>
        <span class="ax-pill">{{ page }}/{{ pages }} 页 · {{ total }} 条</span>
      </header>
      <table class="a-table">
        <thead>
          <tr>
            <th style="width:172px">时间</th>
            <th style="width:96px">类型</th>
            <th>卡号</th>
            <th style="width:110px">账号</th>
            <th style="width:120px">IP</th>
            <th style="width:150px">机器码</th>
            <th style="width:70px">结果</th>
            <th>说明</th>
          </tr>
        </thead>
        <tbody>
          <tr v-if="loading"><td colspan="8" class="a-td-center">加载中…</td></tr>
          <tr v-else-if="!items.length">
            <td colspan="8">
              <div class="a-empty" style="padding: 46px 20px">
                <div class="a-empty-art">
                  <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                       stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round">
                    <rect x="2" y="5" width="20" height="14" rx="2" />
                    <path d="m2 8 10 6 10-6" />
                  </svg>
                </div>
                <p class="a-empty-title">暂无卡密日志</p>
                <p class="a-empty-desc">
                  客户端发生登录、退出、充值、激活后，记录会显示在这里
                </p>
              </div>
            </td>
          </tr>
          <tr v-for="l in items" v-else :key="l.id">
            <td class="time-cell">{{ dt(l.create_time) }}</td>
            <td>
              <span class="a-badge" :class="ACTION_CLASS[l.action] || 'is-idle'">
                {{ ACTION_LABEL[l.action] || l.action }}
              </span>
            </td>
            <td>
              <span v-if="l.card_code" class="a-code-sm" :title="l.card_code">{{ l.card_code }}</span>
              <span v-else class="a-text-xs">—</span>
            </td>
            <td>
              <span v-if="l.username" class="a-text-sm">{{ l.username }}</span>
              <span v-else-if="l.user_id" class="a-text-sm">#{{ l.user_id }}</span>
              <span v-else class="a-text-xs">—</span>
            </td>
            <td><span class="a-code-sm">{{ txt(l.ip) }}</span></td>
            <td>
              <span v-if="l.machine_code" class="hwid-cell">
                <span class="a-code-sm" :title="l.machine_code">{{ hwidShort(l.machine_code) }}</span>
                <button class="hwid-copy" title="复制完整机器码"
                        @click.stop="copyWithToast(l.machine_code!, '已复制机器码')">
                  <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                       stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                    <rect x="9" y="9" width="12" height="12" rx="2" />
                    <path d="M5 15V5a2 2 0 0 1 2-2h10" />
                  </svg>
                </button>
              </span>
              <span v-else class="a-text-xs">—</span>
            </td>
            <td>
              <span class="a-badge" :class="l.result === 'ok' ? 'is-ok' : 'is-bad'">
                {{ l.result === 'ok' ? '成功' : '失败' }}
              </span>
            </td>
            <td class="a-text-sm">{{ txt(l.detail) }}</td>
          </tr>
        </tbody>
      </table>

      <!-- 底部 -->
      <div class="table-foot">
        <div class="tf-left">
          <FilterSelect v-model="pageSize" class="tf-size-select" :options="pageSizeOptions" aria-label="每页条数" @change="page = 1; load()" />
          <span class="tf-info">共 {{ total }} 条，第 {{ page }}/{{ pages }} 页</span>
        </div>
        <div class="tf-pager">
          <button class="tf-btn" :disabled="page === 1" title="首页" @click="goPage(1)">
            <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
              <path d="m11 17-5-5 5-5M18 17l-5-5 5-5" />
            </svg>
          </button>
          <button class="tf-btn" :disabled="page === 1" title="上一页" @click="goPage(page - 1)">
            <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
              <path d="m15 18-6-6 6-6" />
            </svg>
          </button>
          <span class="tf-num is-active">{{ page }}</span>
          <button class="tf-btn" :disabled="page === pages" title="下一页" @click="goPage(page + 1)">
            <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
              <path d="m9 6 6 6-6 6" />
            </svg>
          </button>
          <button class="tf-btn" :disabled="page === pages" title="末页" @click="goPage(pages)">
            <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
              <path d="m13 7 5 5-5 5M6 7l5 5-5 5" />
            </svg>
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
/* ══ 自绘筛选菜单 ══ */
.fc-filter-select { flex: 0 0 auto; width: 148px; }
.tf-size-select { flex: none; width: 118px; }

/* ══ 返回按钮 ══ */
.back-btn {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 30px;
  padding: 0 11px;
  margin-top: 2px;
  border-radius: var(--radius-control);
  background: var(--a-bg-subtle);
  box-shadow: inset 0 0 0 1px var(--a-line-faint);
  font-size: 12.5px;
  color: var(--a-ink-2);
  cursor: pointer;
  transition: background var(--a-dur-1) var(--a-ease), color var(--a-dur-1) var(--a-ease);
}
.back-btn:hover { background: var(--a-line); color: var(--a-ink); }

/* ══ 筛选卡片 ══ */
.filter-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 14px 16px;
  margin-bottom: 14px;
  background: var(--a-surface);
  border: 1px solid var(--a-line);
  border-radius: var(--radius-card);
  box-shadow: none;
}
.fc-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.fc-field {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 34px;
  padding: 0 10px;
  border: 1px solid var(--a-line);
  border-radius: var(--radius-control);
  background: var(--a-surface);
  transition: border-color var(--a-dur-1) var(--a-ease),
              box-shadow var(--a-dur-1) var(--a-ease);
}
.fc-field:focus-within {
  border-color: var(--a-ink-4);
  box-shadow: 0 0 0 3px rgba(24, 24, 27, 0.05);
}
.fc-field.is-grow { flex: 1 1 320px; }
.fc-field.is-mid { flex: 1 1 220px; }
.fc-field.is-sel { flex: 0 0 auto; min-width: 148px; position: relative; }

.fc-input {
  flex: 1;
  min-width: 0;
  border: none;
  outline: none;
  background: transparent;
  font-size: 12.5px;
  color: var(--a-ink);
}
.fc-input::placeholder { color: var(--a-ink-4); }

.fc-select {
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
.fc-chevron {
  position: absolute;
  right: 10px;
  color: var(--a-ink-4);
  pointer-events: none;
}

/* 日期 */
.fc-date {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 34px;
  padding: 0 10px;
  flex: 0 0 auto;
  min-width: 196px;
  border: 1px solid var(--a-line);
  border-radius: var(--radius-control);
  background: var(--a-surface);
  transition: border-color var(--a-dur-1) var(--a-ease);
}
.fc-date:focus-within { border-color: var(--a-ink-4); }
.fc-date input::-webkit-calendar-picker-indicator { opacity: 0.4; cursor: pointer; }
.fc-date > svg { flex: none; color: var(--a-ink-4); pointer-events: none; }

.fc-sep-word { font-size: 12px; color: var(--a-ink-4); flex: none; }

.fc-icon-btn {
  flex: none;
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-control);
  border: 1px solid var(--a-line);
  background: var(--a-surface);
  color: var(--a-ink-2);
  cursor: pointer;
  transition: background var(--a-dur-1) var(--a-ease), border-color var(--a-dur-1) var(--a-ease);
}
.fc-icon-btn:hover { background: var(--a-bg-subtle); border-color: var(--a-line-strong); color: var(--a-ink); }

.fc-reset {
  flex: none;
  height: 34px;
  padding: 0 14px;
  border-radius: var(--radius-control);
  border: 1px solid var(--a-line);
  background: var(--a-surface);
  font-size: 12.5px;
  color: var(--a-ink-2);
  cursor: pointer;
  transition: background var(--a-dur-1) var(--a-ease), border-color var(--a-dur-1) var(--a-ease);
}
.fc-reset:hover { background: var(--a-bg-subtle); border-color: var(--a-line-strong); color: var(--a-ink); }

.fc-note {
  margin: 2px 0 0;
  font-size: 11px;
  line-height: 1.7;
  color: var(--a-ink-4);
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
.tf-left { display: flex; align-items: center; gap: 12px; }
.tf-page-size {
  height: 34px;
  padding: 0 12px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border);
  background: var(--bg-container);
  font-size: 13px;
  color: var(--text-secondary);
  cursor: pointer;
  outline: none;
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
.tf-btn:hover:not(:disabled) { background: var(--surface-subtle); color: var(--text-primary); }
.tf-btn:disabled { opacity: 0.35; cursor: not-allowed; }
.tf-num {
  min-width: 30px;
  height: 30px;
  padding: 0 7px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-control);
  font-size: var(--fs-caption);
  font-weight: 500;
  color: var(--text-primary);
  background: var(--surface-sunken);
}

@media (max-width: 900px) {
  .fc-field.is-grow, .fc-field.is-mid { flex: 1 1 100%; }
  .fc-field.is-sel, .fc-date { flex: 1 1 100%; min-width: 0; }
  .fc-icon-btn, .fc-reset { flex: 1; }
  .table-foot { flex-wrap: wrap; }
}
/* ══ 时间列：等宽字体，禁止折行 ══ */
.time-cell {
  font-family: var(--font-mono);
  font-size: var(--fs-small);
  color: var(--text-tertiary);
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

/* ══ 卡号列：等宽 ══ */
.a-code-sm {
  font-family: var(--font-mono);
  font-size: var(--fs-small);
  color: var(--text-tertiary);
  letter-spacing: 0;
}
/* 机器码：截断显示 + 复制按钮 */
.hwid-cell { display: inline-flex; align-items: center; gap: 4px; max-width: 100%; }
.hwid-cell .a-code-sm { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.hwid-copy {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  border: 1px solid var(--border-subtle);
  border-radius: 4px;
  background: transparent;
  color: var(--text-tertiary);
  cursor: pointer;
}
.hwid-copy:hover { border-color: var(--accent-blue); color: var(--accent-blue); }

.card-logs-page { gap: 14px; }
.card-logs-table { padding: 0; overflow: hidden; }
.card-logs-table-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 18px;
  border-bottom: 1px solid var(--border-subtle);
}
.card-logs-table-head h2 { margin: 0; color: var(--text-primary); font-size: var(--fs-md); font-weight: 600; }
.card-logs-table-head p { margin: 3px 0 0; color: var(--text-tertiary); font-size: var(--fs-caption); }
.card-logs-table > .a-table { min-width: 1060px; }
.card-logs-table .a-table thead th { height: 40px; }
.card-logs-table .a-table tbody td { height: 48px; }
.card-logs-page .filter-card { margin-bottom: 0; }

@media (max-width: 720px) {
  .card-logs-table-head { padding: 12px 14px; }
  .card-logs-table-head .ax-pill { display: none; }
  .card-logs-page .filter-card { padding: 12px; }
}
</style>