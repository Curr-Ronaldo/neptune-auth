<script setup lang="ts">
/**
 * 日志中心（通用页）
 *
 * 一个组件按路由 meta.logType 切换类型：system / agent / login / unbind / risk / trust / pricing / release / backup
 * 卡密日志有独立页（AdminCardLogs，带卡号精确检索），这里不重复。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { adminApi as api } from '../../api/admin'
import { toastError, toastSuccess } from '../../composables/useToast'
import FilterSelect from '../../components/FilterSelect.vue'

interface Col {
  key: string
  label: string
  mono?: boolean
  width?: string
  chip?: boolean
  ellipsis?: boolean
}
interface Row {
  [k: string]: any
}

const TYPE_META: Record<string, { title: string; sub: string; columns: Col[]; filters?: { label: string; options: { v: string; n: string }[] } }> = {
  system: {
    title: '系统日志',
    sub: '管理员的增删改与配置变更（审计）',
    columns: [
      { key: 'time', label: '时间', mono: true, width: '165px' },
      { key: 'admin', label: '操作人', width: '120px' },
      { key: 'action', label: '动作', mono: true, width: '160px' },
      { key: 'target', label: '对象', width: '140px' },
      { key: 'before', label: '变更前', ellipsis: true },
      { key: 'after', label: '变更后', ellipsis: true },
      { key: 'ip', label: 'IP', mono: true, width: '130px' },
    ],
  },
  agent: {
    title: '代理日志',
    sub: '代理制卡、折扣、余额、权限与解绑动作',
    columns: [
      { key: 'time', label: '时间', mono: true, width: '165px' },
      { key: 'category', label: '分类', width: '90px' },
      { key: 'action', label: '动作', mono: true, width: '160px' },
      { key: 'level', label: '级别', chip: true, width: '90px' },
      { key: 'operator', label: '操作人', width: '160px' },
      { key: 'message', label: '说明', ellipsis: true },
      { key: 'ip', label: 'IP', mono: true, width: '130px' },
    ],
    filters: {
      label: '级别',
      options: [
        { v: 'info', n: 'info' },
        { v: 'warn', n: 'warn' },
        { v: 'error', n: 'error' },
      ],
    },
  },
  login: {
    title: '登录日志',
    sub: '终端登录成败、设备指纹与来源 IP',
    columns: [
      { key: 'time', label: '时间', mono: true, width: '165px' },
      { key: 'username', label: '账号', width: '140px' },
      { key: 'hwid', label: '机器码', mono: true, ellipsis: true },
      { key: 'ip', label: 'IP', mono: true, width: '130px' },
      { key: 'result', label: '结果', chip: true, width: '90px' },
      { key: 'message', label: '说明', ellipsis: true },
    ],
    filters: {
      label: '结果',
      options: [
        { v: 'ok', n: '成功' },
        { v: 'fail', n: '失败' },
      ],
    },
  },
  unbind: {
    title: '解绑日志',
    sub: '自助解绑（扣授权时长）/ 代理解绑（免费）',
    columns: [
      { key: 'time', label: '时间', mono: true, width: '165px' },
      { key: 'username', label: '账号', width: '140px' },
      { key: 'hwid', label: '原机器码', mono: true, ellipsis: true },
      { key: 'ip', label: 'IP', mono: true, width: '130px' },
      { key: 'mode', label: '方式', chip: true, width: '90px' },
      { key: 'deduct_hours', label: '扣时长', width: '90px' },
      { key: 'result', label: '结果', chip: true, width: '90px' },
      { key: 'message', label: '说明', ellipsis: true },
    ],
  },
  risk: {
    title: '风控日志',
    sub: '设备异常、证书异常、信任分不足与低分告警',
    columns: [
      { key: 'time', label: '时间', mono: true, width: '165px' },
      { key: 'rule', label: '规则', mono: true, width: '170px' },
      { key: 'level', label: '级别', chip: true, width: '90px' },
      { key: 'subject', label: '主体', width: '110px' },
      { key: 'detail', label: '详情', ellipsis: true },
      { key: 'handled', label: '已处理', width: '90px' },
    ],
    filters: {
      label: '级别',
      options: [
        { v: 'high', n: 'high' },
        { v: 'medium', n: 'medium' },
        { v: 'low', n: 'low' },
      ],
    },
  },
  trust: {
    title: '信任分',
    sub: '客户端上报的分散校验结果（分数低于阈值会关功能）',
    columns: [
      { key: 'time', label: '时间', mono: true, width: '165px' },
      { key: 'user_id', label: '账号 ID', width: '100px' },
      { key: 'score', label: '分数', width: '80px' },
      { key: 'missing', label: '缺失项', mono: true, ellipsis: true },
      { key: 'items', label: '明细', mono: true, ellipsis: true },
      { key: 'ip', label: 'IP', mono: true, width: '130px' },
    ],
  },
  pricing: {
    title: '定价日志',
    sub: '平台基准单价调整记录',
    columns: [
      { key: 'time', label: '时间', mono: true, width: '165px' },
      { key: 'admin', label: '操作人', width: '130px' },
      { key: 'old_price', label: '原价', mono: true, width: '110px' },
      { key: 'new_price', label: '新价', mono: true, width: '110px' },
      { key: 'effective_at', label: '生效时间', mono: true, width: '165px' },
      { key: 'note', label: '备注', ellipsis: true },
    ],
  },
  release: {
    title: '发布日志',
    sub: '两条渠道：自动更新（auto）/ 网盘（netdisk）',
    columns: [
      { key: 'time', label: '时间', mono: true, width: '165px' },
      { key: 'version', label: '版本', mono: true, width: '100px' },
      { key: 'channel', label: '渠道', chip: true, width: '110px' },
      { key: 'file_name', label: '文件', ellipsis: true },
      { key: 'file_size', label: '大小', width: '100px' },
      { key: 'result', label: '结果', chip: true, width: '90px' },
      { key: 'is_current', label: '当前版本', width: '100px' },
      { key: 'note', label: '备注', ellipsis: true },
    ],
    filters: {
      label: '渠道/结果',
      options: [
        { v: 'auto', n: '自动更新' },
        { v: 'netdisk', n: '网盘' },
        { v: 'fail', n: '失败' },
        { v: 'rollback', n: '回滚' },
      ],
    },
  },
  pin: {
    title: '证书 Pin 上报',
    sub: '客户端上报「内置 pin 集合」与「实际看到的服务器公钥」，用来看抓包/中间人与证书轮换灰度',
    columns: [
      { key: 'time', label: '时间', mono: true, width: '165px' },
      { key: 'user_id', label: '账号 ID', width: '100px' },
      { key: 'pin_set_hash', label: 'pin 集合摘要', mono: true, width: '190px' },
      { key: 'cert_spki', label: '实际 SPKI', mono: true, ellipsis: true },
      { key: 'result', label: '结果', chip: true, width: '120px' },
      { key: 'ip', label: 'IP', mono: true, width: '130px' },
    ],
    filters: {
      label: '结果',
      options: [
        { v: 'ok', n: 'ok（命中）' },
        { v: 'unpinned', n: 'unpinned（未命中）' },
        { v: 'chain_fail', n: 'chain_fail（链异常）' },
      ],
    },
  },  backup: {
    title: '备份日志',
    sub: '数据库备份产物与结果',
    columns: [
      { key: 'time', label: '时间', mono: true, width: '165px' },
      { key: 'file_name', label: '文件', ellipsis: true },
      { key: 'file_size', label: '大小', width: '110px' },
      { key: 'mode', label: '方式', chip: true, width: '120px' },
      { key: 'result', label: '结果', chip: true, width: '90px' },
      { key: 'operator', label: '操作人', width: '130px' },
      { key: 'message', label: '说明', ellipsis: true },
    ],
    filters: {
      label: '结果',
      options: [
        { v: 'ok', n: '成功' },
        { v: 'fail', n: '失败' },
      ],
    },
  },
}

const route = useRoute()
const type = computed(() => (route.meta.logType as string) || 'system')
const meta = computed(() => TYPE_META[type.value] || TYPE_META.system)
const filterOptions = computed(() => meta.value.filters
  ? [{ label: `全部${meta.value.filters.label}`, value: '' }, ...meta.value.filters.options.map(option => ({ label: option.n, value: option.v }))]
  : [])

const items = ref<Row[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const keyword = ref('')
const filter = ref('')
const loading = ref(false)
const error = ref('')

/* 发布登记（仅 release 页） */
const showRelease = ref(false)
const releasing = ref(false)
const relForm = ref({ version: '', channel: 'auto', file_name: '', file_url: '', note: '' })

const pages = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)))

function fmt(v: any, col: Col): string {
  if (v === null || v === undefined || v === '') return '—'
  if (col.key === 'file_size' || col.key === 'deduct_hours') {
    if (col.key === 'deduct_hours') return `${v} h`
    const n = Number(v)
    if (!n) return '—'
    return n > 1048576 ? `${(n / 1048576).toFixed(1)} MB` : `${(n / 1024).toFixed(0)} KB`
  }
  if (col.key === 'is_current') return Number(v) === 1 ? '当前' : '—'
  if (col.key === 'handled') return Number(v) === 1 ? '已处理' : '未处理'
  if (col.key === 'time' || col.key === 'effective_at') return String(v).replace('T', ' ').slice(0, 19)
  return String(v)
}

function chipClass(col: Col, v: any): string {
  const s = String(v ?? '').toLowerCase()
  if (col.key === 'level') return s === 'high' ? 'is-danger' : s === 'medium' ? 'is-warn' : 'is-neutral'
  if (col.key === 'channel') return s === 'netdisk' ? 'is-warn' : 'is-info'
  if (col.key === 'mode') return s === 'agent' ? 'is-info' : s === 'self' ? 'is-neutral' : 'is-neutral'
  if (['ok', 'success', 'info'].includes(s)) return 'is-success'
  if (['fail', 'error', 'high', 'rollback'].includes(s)) return 'is-danger'
  if (['warn', 'medium', 'netdisk', 'scheduled'].includes(s)) return 'is-warn'
  return 'is-neutral'
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const qs = new URLSearchParams({ page: String(page.value), page_size: String(pageSize.value) })
    if (keyword.value.trim()) qs.set('keyword', keyword.value.trim())
    if (filter.value) qs.set('result', filter.value)
    const res = await api.get<{ items: Row[]; total: number }>(`/logs/${type.value}?${qs}`)
    items.value = res.items || []
    total.value = res.total || 0
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

function search() {
  page.value = 1
  load()
}

function goPage(p: number) {
  if (p < 1 || p > pages.value) return
  page.value = p
  load()
}

async function doRelease() {
  if (!relForm.value.version.trim()) return toastError('请填写版本号')
  releasing.value = true
  try {
    await api.post('/logs/release', {
      version: relForm.value.version.trim(),
      channel: relForm.value.channel,
      file_name: relForm.value.file_name || null,
      file_url: relForm.value.file_url || null,
      note: relForm.value.note || null,
    })
    toastSuccess('已登记发布记录')
    showRelease.value = false
    relForm.value = { version: '', channel: 'auto', file_name: '', file_url: '', note: '' }
    await load()
  } catch (e: any) {
    toastError(e?.message || '登记失败')
  } finally {
    releasing.value = false
  }
}

watch(type, () => {
  page.value = 1
  keyword.value = ''
  filter.value = ''
  load()
})

onMounted(load)
</script>

<template>
  <div class="admin-page ax-page logs-page">
    <header class="ax-hero a-rise">
      <div class="ax-hero-main">
        <div>
          <div class="ax-eyebrow">SUPER ADMIN · AUDIT CENTER</div>
          <h1 class="ax-title">{{ meta.title }}</h1>
          <p class="ax-desc">{{ meta.sub }}</p>
          <div class="ax-hero-meta">
            <span class="ax-chip"><i class="is-green"></i>共 {{ total }} 条记录</span>
            <span class="ax-chip"><i></i>第 {{ page }}/{{ pages }} 页</span>
            <span class="ax-chip"><i class="is-amber"></i>每页 {{ pageSize }} 条</span>
          </div>
        </div>
      </div>
      <div class="ax-hero-actions">
        <button v-if="type === 'release'" class="a-btn is-primary is-sm" @click="showRelease = true">登记发布</button>
        <button class="a-btn is-ghost is-sm" :disabled="loading" @click="load()">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 12a9 9 0 1 1-3-6.7M21 3v6h-6" />
          </svg>
          刷新
        </button>
      </div>
    </header>

    <nav class="audit-nav a-rise" aria-label="日志分类">
      <button :class="{ active: type === 'system' }" @click="$router.push({ name: 'adminLogsSystem' })">系统日志</button>
      <button :class="{ active: type === 'agent' }" @click="$router.push({ name: 'adminLogsAgent' })">代理日志</button>
      <button @click="$router.push({ name: 'adminCardLogs' })">卡密日志</button>
      <button :class="{ active: type === 'backup' }" @click="$router.push({ name: 'adminLogsBackup' })">备份日志</button>
      <button v-if="type === 'pin'" class="active" @click="$router.push({ name: 'adminLogsPin' })">证书 Pin</button>
    </nav>

    <div v-if="type === 'card' || type === 'pin'" class="log-tabs">
      <button
        class="log-tab"
        :class="{ on: type === 'card' }"
        @click="$router.push({ name: 'adminCardLogs' })"
      >卡密日志</button>
      <button
        class="log-tab"
        :class="{ on: type === 'pin' }"
        @click="$router.push({ name: 'adminLogsPin' })"
      >证书 Pin</button>
    </div>
    <section class="filter-card a-rise logs-filter">
      <div class="fc-row">
        <div class="fc-field is-grow">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="2" stroke-linecap="round" stroke-linejoin="round"
               style="color: var(--a-ink-4); flex: none">
            <circle cx="11" cy="11" r="7" />
            <path d="m20 20-3.5-3.5" />
          </svg>
          <input v-model="keyword" class="fc-input" placeholder="关键字搜索" @keyup.enter="search" />
        </div>
        <FilterSelect v-if="meta.filters" v-model="filter" class="log-filter-select" :options="filterOptions" :aria-label="`筛选${meta.filters.label}`" @change="search" />
        <button class="a-btn is-primary is-sm" @click="search">
          <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
            <circle cx="11" cy="11" r="7" />
            <path d="m20 20-3.5-3.5" />
          </svg>
          查询
        </button>
        <button class="a-btn is-ghost is-sm" @click="keyword = ''; filter = ''; search()">重置</button>
      </div>
      <p class="fc-hint">此处为服务端实际操作日志；直接关闭程序或断网不会产生精确退出记录。</p>
    </section>

    <div v-if="error" class="err-note">{{ error }}</div>

    <div class="a-table-wrap a-rise logs-table-card">
      <header class="logs-table-head">
        <div>
          <h2>{{ meta.title }}明细</h2>
          <p>按当前条件检索到 {{ total }} 条记录</p>
        </div>
        <span class="ax-pill">{{ page }}/{{ pages }} 页</span>
      </header>
      <table class="a-table">
        <thead>
          <tr>
            <th v-for="c in meta.columns" :key="c.key" :style="c.width ? { width: c.width } : undefined">{{ c.label }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-if="loading"><td :colspan="meta.columns.length" class="empty">加载中…</td></tr>
          <tr v-else-if="!items.length"><td :colspan="meta.columns.length" class="empty">暂无日志</td></tr>
          <tr v-for="(r, i) in items" :key="i">
            <td v-for="c in meta.columns" :key="c.key" :class="{ 'is-mono': c.mono, 'is-clip': c.ellipsis }">
              <span v-if="c.chip" class="chip" :class="chipClass(c, r[c.key])">{{ fmt(r[c.key], c) }}</span>
              <template v-else>{{ fmt(r[c.key], c) }}</template>
            </td>
          </tr>
        </tbody>
      </table>

      <div class="table-foot">
        <span class="tf-info">共 {{ total }} 条 · 第 {{ page }}/{{ pages }} 页</span>
        <div class="pager">
          <button class="tf-btn" :disabled="page === 1" @click="goPage(page - 1)">‹</button>
          <span class="tf-num is-active">{{ page }}</span>
          <button class="tf-btn" :disabled="page >= pages" @click="goPage(page + 1)">›</button>
        </div>
      </div>
    </div>

    <!-- 发布登记 -->
    <Teleport to="body">
      <div v-if="showRelease" class="mask">
        <div class="modal">
          <header class="modal-head"><h2>登记发布记录</h2></header>
          <div class="modal-body">
            <label class="field"><span class="field-label">版本号</span>
              <input v-model="relForm.version" class="input" placeholder="如 1.4.2" /></label>
            <label class="field"><span class="field-label">渠道</span>
              <select v-model="relForm.channel" class="input">
                <option value="auto">自动更新（auto）</option>
                <option value="netdisk">网盘（netdisk）</option>
              </select></label>
            <label class="field"><span class="field-label">文件名</span>
              <input v-model="relForm.file_name" class="input" placeholder="Neptune-1.4.2.zip" /></label>
            <label class="field"><span class="field-label">下载地址</span>
              <input v-model="relForm.file_url" class="input" placeholder="https://… 或网盘链接" /></label>
            <label class="field"><span class="field-label">备注</span>
              <input v-model="relForm.note" class="input" placeholder="如：主渠道正常，备用网盘同步上传" /></label>
          </div>
          <footer class="modal-foot">
            <button class="btn btn-ghost btn-sm" @click="showRelease = false">取消</button>
            <button class="btn btn-primary btn-sm" :disabled="releasing" @click="doRelease">
              {{ releasing ? '提交中…' : '登记' }}
            </button>
          </footer>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.log-filter-select { flex: 0 1 220px; min-width: 172px; }
.audit-nav {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
  padding: 4px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-card);
  background: var(--bg-container);
}
.audit-nav button {
  height: 30px;
  padding: 0 12px;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
  font-size: var(--fs-caption);
  cursor: pointer;
  transition: background var(--dur) var(--ease-standard), color var(--dur) var(--ease-standard);
}
.audit-nav button:hover { background: var(--bg-layout); color: var(--text-primary); }
.audit-nav button.active { background: var(--surface-subtle); color: var(--text-primary); font-weight: 600; }
.log-tabs { display: flex; gap: 6px; margin: 10px 0 4px; }
.log-tab {
  height: 28px; padding: 0 12px;
  border: 1px solid var(--border); border-radius: var(--radius-control);
  background: var(--bg-container); color: var(--text-secondary);
  font-size: var(--fs-caption); cursor: pointer;
}
.log-tab:hover { background: var(--bg-hover); color: var(--text-primary); }
.log-tab.on { background: var(--accent-green); border-color: var(--accent-green); color: #fff; }
.logs-filter { margin-bottom: 0; }
.logs-table-card { padding: 0; overflow: hidden; }
.logs-table-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 18px;
  border-bottom: 1px solid var(--border-subtle);
}
.logs-table-head h2 { margin: 0; color: var(--text-primary); font-size: var(--fs-md); font-weight: 600; }
.logs-table-head p { margin: 3px 0 0; color: var(--text-tertiary); font-size: var(--fs-caption); }
.logs-table-card > .a-table { min-width: 860px; }
.logs-table-card .a-table thead th { height: 40px; }
.logs-table-card .a-table tbody td { height: 48px; }
.err-note { margin: 0; padding: 10px 14px; border-radius: var(--radius-control); background: var(--surface-tint-danger); color: var(--danger-text); font-size: var(--fs-caption); }
.a-table tbody tr:hover { background: var(--bg-hover); }
.is-mono { font-family: var(--font-mono); font-size: var(--fs-small); color: var(--text-tertiary); }
.is-clip { max-width: 320px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.empty { text-align: center; padding: 34px 0; color: var(--text-tertiary); }
.table-foot { display: flex; align-items: center; justify-content: space-between; padding: 10px 14px; border-top: 1px solid var(--border-subtle); }
.tf-info { font-size: var(--fs-caption); color: var(--text-tertiary); }
.pager { display: flex; align-items: center; gap: 4px; }

.chip.is-success { background: var(--surface-tint-success); color: var(--success-text); }
.chip.is-danger { background: var(--surface-tint-danger); color: var(--danger-text); }
.chip.is-warn { background: var(--surface-tint-warning); color: var(--warning-text); }
.chip.is-info { background: var(--surface-tint-info); color: var(--info-text); }
.chip.is-neutral { background: var(--bg-muted); color: var(--text-secondary); }

.mask { position: fixed; inset: 0; z-index: 1200; display: grid; place-items: center; background: rgba(24,24,27,0.28); }
.modal { width: 420px; max-width: 92vw; background: var(--bg-container); border: 1px solid var(--border); border-radius: var(--radius-card); box-shadow: 0 18px 48px rgba(24,24,27,0.18); }
.modal-head { padding: 16px 18px 8px; }
.modal-head h2 { margin: 0; font-size: var(--fs-subtitle); font-weight: 600; }
.modal-body { padding: 4px 18px 14px; display: flex; flex-direction: column; gap: 10px; }
.modal-foot { display: flex; justify-content: flex-end; gap: 8px; padding: 12px 18px; border-top: 1px solid var(--border-subtle); }
.field { display: flex; flex-direction: column; gap: 5px; }
.field-label { font-size: var(--fs-caption); color: var(--text-secondary); }
.input { height: 32px; padding: 0 10px; border: 1px solid var(--border); border-radius: var(--radius-control); background: var(--bg-container); color: var(--text-primary); font-size: var(--fs-body); }

@media (max-width: 720px) {
  .logs-table-head { padding: 12px 14px; }
  .logs-table-head .ax-pill { display: none; }
  .audit-nav { overflow-x: auto; flex-wrap: nowrap; }
}
</style>
