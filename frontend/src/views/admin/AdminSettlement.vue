<script setup lang="ts">
import { alertDialog } from '../../composables/useDialog'
import { computed, onMounted, ref } from 'vue'
import { adminApi } from '../../api/admin'

interface SettlementRow {
  id: number
  username: string
  opening: number
  recharge: number
  consume: number
  closing: number
}

const items = ref<SettlementRow[]>([])
const period = ref('')
const loading = ref(true)
const error = ref('')
const refreshing = ref(false)

/** 可选月份：最近 12 个月 */
const periodOptions = computed(() => {
  const out: { key: string; label: string }[] = []
  const now = new Date()
  for (let i = 0; i < 12; i++) {
    const d = new Date(now.getFullYear(), now.getMonth() - i, 1)
    const k = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`
    out.push({ key: k, label: k.replace('-', ' 年 ') + ' 月' })
  }
  return out
})

/** 汇总 */
const summary = computed(() => {
  const list = items.value
  const recharge = list.reduce((s, r) => s + Number(r.recharge || 0), 0)
  const consume = list.reduce((s, r) => s + Number(r.consume || 0), 0)
  const closing = list.reduce((s, r) => s + Number(r.closing || 0), 0)
  const opening = list.reduce((s, r) => s + Number(r.opening || 0), 0)
  return { recharge, consume, closing, opening, margin: recharge - consume }
})

async function load(showLoading = true) {
  if (showLoading) loading.value = true
  error.value = ''
  try {
    const qs = period.value ? '?period=' + encodeURIComponent(period.value) : ''
    const r = await adminApi.get<any>('/settlement' + qs)
    items.value = r.items || []
    if (!period.value && r.period) period.value = r.period
  } catch (e: any) {
    error.value = e?.message || '读取失败'
    items.value = []
  } finally {
    if (showLoading) loading.value = false
  }
}

async function refresh() {
  refreshing.value = true
  await load(false)
  setTimeout(() => { refreshing.value = false }, 400)
}

function changePeriod() {
  load()
}

function money(n?: number) {
  return n === undefined || n === null ? '—' : '¥' + Number(n).toFixed(2)
}
function signed(n: number) {
  return (n >= 0 ? '+' : '−') + '¥' + Math.abs(n).toFixed(2)
}

/* ══ 导出 CSV ══ */
function exportCsv() {
  if (!items.value.length) { alertDialog('当前没有可导出的数据'); return }
  const head = ['代理', '期初余额', '本月充值', '本月消费', '期末余额', '净变动']
  const body = items.value.map((r) => [
    r.username,
    Number(r.opening).toFixed(2),
    Number(r.recharge).toFixed(2),
    Number(r.consume).toFixed(2),
    Number(r.closing).toFixed(2),
    (Number(r.recharge) - Number(r.consume)).toFixed(2),
  ])
  const foot = ['合计', summary.value.opening, summary.value.recharge, summary.value.consume, summary.value.closing, summary.value.margin]
    .map((v) => (typeof v === 'number' ? v.toFixed(2) : v))
  const csv = [head, ...body, foot].map((r) => r.map((v) => `"${String(v).replace(/"/g, '""')}"`).join(',')).join('\r\n')
  const blob = new Blob(['\uFEFF' + csv], { type: 'text/csv;charset=utf-8' })
  const a = document.createElement('a')
  a.href = URL.createObjectURL(blob)
  a.download = `财务结算_${period.value || new Date().toISOString().slice(0, 7)}.csv`
  a.click()
  URL.revokeObjectURL(a.href)
}

onMounted(load)
</script>

<template>
  <div class="admin-page st-page">
    <!-- ══ 页头 ══ -->
    <header class="page-head a-rise">
      <div class="head-main hero-copy">
        <div class="hero-eyebrow"><span class="hero-pulse"></span> SUPER ADMIN · FINANCE SETTLEMENT</div>
        <h1 class="a-title">财务结算</h1>
        <p class="hero-sub">
          按月统计各代理的期初余额、充值、消费与期末余额
          <span class="chip">{{ items.length }} 个代理</span>
          <span class="chip">期初 {{ money(summary.opening) }}</span>
          <span class="chip chip-in">充值 {{ money(summary.recharge) }}</span>
          <span class="chip">消费 {{ money(summary.consume) }}</span>
          <span class="chip">期末 {{ money(summary.closing) }}</span>
          <span class="chip" :class="summary.margin >= 0 ? 'chip-in' : 'chip-out'">
            净 {{ signed(summary.margin) }}
          </span>
        </p>
      </div>

      <div class="head-actions">
        <select v-model="period" class="period-select" @change="changePeriod">
          <option value="">本月</option>
          <option v-for="p in periodOptions" :key="p.key" :value="p.key">{{ p.label }}</option>
        </select>

        <button class="btn-line" @click="exportCsv">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
            <path d="M7 10l5 5 5-5M12 15V3" />
          </svg>
          导出 CSV
        </button>

        <button class="btn-icon" :class="{ 'is-spinning': refreshing }" title="刷新" @click="refresh">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M3 12a9 9 0 1 0 3-6.7L3 8" /><path d="M3 3v5h5" />
          </svg>
        </button>
      </div>
    </header>

    <div v-if="error" class="err-note a-rise">{{ error }}</div>

    <!-- ══ 表格 ══ -->
    <div class="panel a-rise">
      <div class="table-wrap">
        <table class="st-table">
          <colgroup>
            <col />
            <col style="width: 148px" />
            <col style="width: 148px" />
            <col style="width: 148px" />
            <col style="width: 148px" />
            <col style="width: 148px" />
          </colgroup>
          <thead>
            <tr>
              <th>代理</th>
              <th>期初余额</th>
              <th>本月充值</th>
              <th>本月消费</th>
              <th>期末余额</th>
              <th>净变动</th>
            </tr>
          </thead>
          <tbody>
            <template v-if="loading">
              <tr v-for="i in 4" :key="'sk' + i">
                <td><div class="sk" :style="{ width: (90 - i * 9) + 'px', height: '12px' }"></div></td>
                <td><div class="sk" style="width: 68px; height: 12px"></div></td>
                <td><div class="sk" style="width: 68px; height: 12px"></div></td>
                <td><div class="sk" style="width: 62px; height: 12px"></div></td>
                <td><div class="sk" style="width: 72px; height: 12px"></div></td>
                <td><div class="sk" style="width: 66px; height: 12px"></div></td>
              </tr>
            </template>

            <tr v-else-if="!items.length">
              <td colspan="6">
                <div class="empty-state">
                  <div class="es-icon">
                    <svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                         stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round">
                      <rect x="3" y="4" width="18" height="17" rx="2" />
                      <path d="M8 2v4M16 2v4M3 10h18M8 15h2M14 15h2" />
                    </svg>
                  </div>
                  <p class="es-title">该月暂无结算数据</p>
                  <p class="es-desc">换一个月份试试，或等代理产生充值 / 消费后再查看</p>
                </div>
              </td>
            </tr>

            <tr v-for="r in items" v-else :key="r.id">
              <td>
                <span class="agent-name">{{ r.username }}</span>
              </td>
              <td>
                <span class="num muted">{{ money(r.opening) }}</span>
              </td>
              <td>
                <span class="num is-in">{{ money(r.recharge) }}</span>
              </td>
              <td>
                <span class="num">{{ money(r.consume) }}</span>
              </td>
              <td>
                <span class="num strong">{{ money(r.closing) }}</span>
              </td>
              <td>
                <span
                  class="num"
                  :class="(Number(r.recharge) - Number(r.consume)) >= 0 ? 'is-in' : 'is-out'"
                >
                  {{ signed(Number(r.recharge) - Number(r.consume)) }}
                </span>
              </td>
            </tr>
          </tbody>

          <tfoot v-if="items.length && !loading">
            <tr class="total-row">
              <td>合计</td>
              <td><span class="num muted">{{ money(summary.opening) }}</span></td>
              <td><span class="num is-in">{{ money(summary.recharge) }}</span></td>
              <td><span class="num">{{ money(summary.consume) }}</span></td>
              <td><span class="num strong">{{ money(summary.closing) }}</span></td>
              <td>
                <span class="num" :class="summary.margin >= 0 ? 'is-in' : 'is-out'">
                  {{ signed(summary.margin) }}
                </span>
              </td>
            </tr>
          </tfoot>
        </table>
      </div>
    </div>

    <p class="foot-note a-rise">
      期初 = 月初余额，期末 = 期初 + 本月充值 − 本月消费。消费指生成卡密扣款。
    </p>
  </div>
</template>

<style scoped>
.st-page {
  max-width: 1500px;

  /* ── 与充值卡密 / 余额流水一致的字体规格 ── */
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
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, Menlo, Consolas, monospace;
  font-variant-numeric: tabular-nums;
  font-feature-settings: "tnum";
}
.chip-in { color: var(--success-text); box-shadow: inset 0 0 0 1px var(--border-success); background: var(--surface-tint-success); }
.chip-out { color: var(--lb-text-2); }

.head-actions { display: flex; align-items: center; gap: 8px; flex: none; }

.period-select {
  height: 28px;
  padding: 0 8px;
  border: 1px solid var(--lb-border);
  border-radius: var(--radius-control);
  background: var(--lb-bg);
  font-size: var(--fs-caption);
  color: var(--lb-text);
  outline: none;
  cursor: pointer;
  transition: border-color var(--dur) var(--ease-standard);
}
.period-select:focus { border-color: var(--border-strong); }

.btn-line {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 10px;
  border-radius: var(--radius-control);
  border: 1px solid var(--lb-border);
  background: var(--lb-bg);
  color: var(--lb-text-2);
  font-size: var(--fs-caption);
  cursor: pointer;
  transition: background var(--dur) var(--ease-standard), color var(--dur) var(--ease-standard);
}
.btn-line:hover { background: var(--fill-hover); color: var(--lb-text); }

.btn-icon {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: var(--radius-control);
  border: 1px solid var(--lb-border);
  background: var(--lb-bg);
  color: var(--lb-text-3);
  cursor: pointer;
  transition: background var(--dur) var(--ease-standard), color var(--dur) var(--ease-standard);
}
.btn-icon:hover { background: var(--fill-hover); color: var(--lb-text); }
.btn-icon.is-spinning svg { animation: spin 0.6s linear; }
@keyframes spin { to { transform: rotate(360deg); } }

.err-note {
  padding: 10px 14px;
  margin-bottom: 12px;
  border-radius: var(--radius-control);
  background: var(--surface-tint-danger);
  box-shadow: inset 0 0 0 1px var(--border-danger);
  font-size: var(--fs-caption);
  color: var(--danger-text);
}

/* ══ 表格 ══ */
.panel {
  background: var(--lb-bg);
  border: 1px solid var(--lb-border-2);
  border-radius: 12px;
  overflow: hidden;
}
.table-wrap { overflow-x: auto; }

.st-table {
  width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
  font-size: var(--fs-body);
  line-height: 20px;
}
.st-table thead th {
  height: 40px;
  padding: 0 14px;
  text-align: left;
  font-size: 13px;
  font-weight: 500;
  color: var(--lb-text-2);
  background: var(--bg-layout);
  border-bottom: 1px solid var(--border-subtle);
  white-space: nowrap;
}
.st-table tbody td {
  overflow: hidden;
  text-overflow: ellipsis;
  padding: 12px 14px;
  border-bottom: 1px solid var(--border-subtle);
  white-space: nowrap;
  vertical-align: middle;
  color: var(--lb-text);
  line-height: 20px;
}
.st-table tbody tr { transition: background var(--dur) var(--ease-standard); }
.st-table tbody tr:hover { background: var(--surface-row-hover); }

/* 合计行 */
.st-table tfoot td {
  height: 46px;
  padding: 0 14px;
  background: var(--bg-layout);
  border-top: 1px solid var(--border-subtle);
  font-size: 13px;
  font-weight: 600;
  color: var(--lb-text);
  white-space: nowrap;
}

.agent-name {
  font-size: 13px;
  font-weight: 500;
  color: var(--lb-text);
}
.num {
  font-family: "Geist Mono", "JetBrains Mono", ui-monospace, SFMono-Regular,
    "SF Mono", Menlo, "Cascadia Code", Consolas, "Liberation Mono", monospace;
  font-size: 12.5px;
  font-variant-numeric: tabular-nums;
  font-feature-settings: "tnum";
  letter-spacing: 0;
}
.num.is-in { color: var(--success-text); }
.num.is-out { color: var(--lb-text); }
.num.strong { font-weight: 600; color: var(--lb-text); }
.num.muted { color: var(--lb-text-3); }

/* 骨架 */
.sk {
  background: var(--lb-fill-3);
  border-radius: 4px;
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
  border-radius: 10px;
  background: var(--lb-fill-4);
  box-shadow: inset 0 0 0 1px var(--lb-fill-2);
  color: var(--lb-text-4);
}
.es-title {
  margin: 14px 0 0;
  font-size: var(--fs-body);
  font-weight: 500;
  color: var(--lb-text-2);
}
.es-desc {
  margin: 5px 0 0;
  font-size: var(--fs-caption);
  color: var(--lb-text-3);
  max-width: 340px;
  line-height: 1.6;
}

.foot-note {
  margin: 12px 0 0;
  font-size: 12px;
  line-height: 1.7;
  color: var(--lb-text-3);
}

@media (max-width: 1100px) {
  .st-table { min-width: 900px; }
}
@media (max-width: 800px) {
  .page-head { flex-wrap: wrap; }
  .head-actions { width: 100%; }
}
</style>