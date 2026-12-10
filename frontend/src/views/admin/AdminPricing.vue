<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { adminApi } from '../../api/admin'

interface HistoryRow {
  id: number
  old_price: number
  new_price: number
  admin_name?: string
  note?: string
  effective_at?: string
  create_time?: string
}

interface AgentPrice {
  id: number
  username: string
  discount: number
  current_unit_price: number
  current_pay: number
  new_pay: number
}

const loading = ref(true)
const saving = ref(false)
const error = ref('')

const basePrice = ref(0)
const perDay = ref(0)
const agents = ref<AgentPrice[]>([])
const history = ref<HistoryRow[]>([])
const syncedAgents = ref(0)

const showAdjust = ref(false)
const newPrice = ref('')
const note = ref('')
const syncAgents = ref(true)

/** 提卡价区间：按当前折扣算出的到手价范围（不展示代理名，代理再多也能看） */
const payRange = computed(() => {
  const arr = agents.value.map((a) => Number(a.new_pay ?? a.current_pay ?? 0)).filter((n) => n > 0)
  if (!arr.length) return null
  const min = Math.min(...arr)
  const max = Math.max(...arr)
  return { min, max, same: Math.abs(max - min) < 1e-6 }
})

/** 折扣区间（档位跨度） */
const discountRange = computed(() => {
  const arr = agents.value.map((a) => Number(a.discount || 0)).filter((n) => n > 0)
  if (!arr.length) return null
  return { min: Math.min(...arr) * 10, max: Math.max(...arr) * 10 }
})

/** 每日价：优先用后端算好的 */
const dailyPrice = computed(() =>
  perDay.value ? perDay.value.toFixed(4) : (basePrice.value * 24).toFixed(4)
)

async function load() {
  loading.value = true
  error.value = ''
  try {
    const r = await adminApi.get<any>('/pricing')
    basePrice.value = Number(r.base_price || 0)
    perDay.value = Number(r.base_price_per_day || 0)
    agents.value = r.agents || []
    syncedAgents.value = agents.value.length
    const h = await adminApi.get<any>('/pricing/history?limit=30')
    history.value = h.items || []
  } catch (e: any) {
    error.value = e?.message || '读取失败'
  } finally {
    loading.value = false
  }
}

function openAdjust() {
  newPrice.value = String(basePrice.value)
  note.value = ''
  syncAgents.value = true
  showAdjust.value = true
}

async function doAdjust() {
  if (saving.value) return
  const p = Number(newPrice.value)
  if (!Number.isFinite(p) || p <= 0) {
    alert('请输入大于 0 的单价')
    return
  }
  saving.value = true
  try {
    await adminApi.post('/pricing', {
      base_price: p,
      sync_agents: syncAgents.value,
      note: note.value.trim() || null,
    })
    showAdjust.value = false
    await load()
  } catch (e: any) {
    alert(e?.message || '调整失败')
  } finally {
    saving.value = false
  }
}

function dt(s?: string) {
  return s ? s.replace('T', ' ').slice(0, 16) : '—'
}
function money(n?: number) {
  return n === undefined || n === null ? '—' : '¥' + Number(n).toFixed(4)
}
function discountText(d?: number) {
  if (d === undefined || d === null) return '—'
  return (Number(d) * 10).toFixed(1) + ' 折'
}

function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape' && showAdjust.value) showAdjust.value = false
}

onMounted(() => {
  load()
  document.addEventListener('keydown', onKeydown)
})
onBeforeUnmount(() => document.removeEventListener('keydown', onKeydown))
</script>

<template>
  <div class="admin-page price-page">
    <!-- 页头 -->
    <div class="page-bar a-rise">
      <div>
        <h1 class="page-title">平台基准单价</h1>
        <p class="page-desc">所有代理的到手价都按这个基准价 × 各自折扣计算</p>
      </div>

    </div>

    <div v-if="error" class="err-note a-rise">{{ error }}</div>

    <!-- 价格概览 -->
    <section class="panel panel-hero a-rise">
      <div class="hero-head">
        <span class="hero-eyebrow">
          <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 3v4M12 17v4M3 12h4M17 12h4M5.6 5.6l2.8 2.8M15.6 15.6l2.8 2.8M18.4 5.6l-2.8 2.8M8.4 15.6l-2.8 2.8" />
          </svg>
          平台基准单价
        </span>
        <span class="hero-pill">
          <template v-if="payRange">
            代理提卡
            <b v-if="payRange.same">¥{{ payRange.min.toFixed(4) }}</b>
            <b v-else>¥{{ payRange.min.toFixed(4) }} – ¥{{ payRange.max.toFixed(4) }}</b>
            /小时
          </template>
          <template v-else>暂无代理</template>
        </span>
      </div>
      <div class="price-row">
        <div class="pr-main">
          <span class="pr-label">当前基准价（所有代理按此价 × 各自折扣）</span>
          <div class="pr-value">
            <span class="cur">¥</span>{{ basePrice.toFixed(4) }}<span class="unit">/ 小时</span>
          </div>
        </div>
        <div class="pr-stats">
          <div class="pr-stat">
            <span class="prs-label">日单价</span>
            <span class="prs-value">¥{{ dailyPrice }}</span>
          </div>
          <div class="pr-stat">
            <span class="prs-label">折扣跨度</span>
            <span class="prs-value">{{ discountRange ? `${discountRange.min.toFixed(1)} – ${discountRange.max.toFixed(1)} 折` : "—" }}</span>
          </div>
          <div class="pr-stat">
            <span class="prs-label">最后调整</span>
            <span class="prs-value">{{ history.length ? dt(history[0].effective_at || history[0].create_time) : "—" }}</span>
          </div>
        </div>
      </div>
      <div class="hero-foot">
        <span class="hero-note">调整后立即影响新制卡成本，历史订单按当时价格结算</span>
        <button class="hero-btn" @click="openAdjust">调整单价</button>
      </div>
    </section>

    <!-- 代理到手价 -->
    <section class="panel a-rise">
      <header class="panel-head">
        <h2 class="panel-title">代理到手价</h2>
        <span class="panel-hint">基准价 × 各自折扣</span>
      </header>
      <div class="table-wrap">
        <table class="table">
          <thead>
            <tr>
              <th>代理</th>
              <th style="width:100px">折扣</th>
              <th style="width:140px">专属单价</th>
              <th style="width:140px">到手单价</th>
              <th style="width:140px">日成本</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading"><td colspan="5" class="td-center">加载中…</td></tr>
            <tr v-else-if="!agents.length"><td colspan="5" class="td-center">暂无代理</td></tr>
            <tr v-for="a in agents" v-else :key="a.id">
              <td><span class="strong">{{ a.username }}</span></td>
              <td><span class="discount">{{ discountText(a.discount) }}</span></td>
              <td class="num muted">{{ money(a.current_unit_price) }}</td>
              <td class="num strong">{{ money(a.current_pay) }}</td>
              <td class="num muted">{{ money(a.current_pay * 24) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <!-- 变更历史 -->
    <section class="panel a-rise">
      <header class="panel-head">
        <h2 class="panel-title">价格变更历史</h2>
        <span class="panel-hint">最近 30 条</span>
      </header>
      <div class="table-wrap">
        <table class="table">
          <thead>
            <tr>
              <th style="width:160px">生效时间</th>
              <th style="width:130px">旧价</th>
              <th style="width:130px">新价</th>
              <th style="width:120px">操作人</th>
              <th>备注</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading"><td colspan="5" class="td-center">加载中…</td></tr>
            <tr v-else-if="!history.length"><td colspan="5" class="td-center">暂无变更记录</td></tr>
            <tr v-for="h in history" v-else :key="h.id">
              <td class="time">{{ dt(h.effective_at || h.create_time) }}</td>
              <td class="num muted">{{ money(h.old_price) }}</td>
              <td class="num strong">{{ money(h.new_price) }}</td>
              <td>{{ h.admin_name || '—' }}</td>
              <td class="muted">{{ h.note || '—' }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <!-- 调整弹窗 -->
    <Transition name="fade">
      <div v-if="showAdjust" class="modal-mask" @click.self="showAdjust = false">
        <div class="modal" role="dialog" aria-modal="true">
          <header class="modal-head">
            <h3 class="modal-title">调整基准单价</h3>
            <button class="icon-btn" aria-label="关闭" @click="showAdjust = false">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
                <path d="M18 6L6 18M6 6l12 12" />
              </svg>
            </button>
          </header>

          <div class="modal-body">
            <label class="field">
              <span class="field-label">新单价（元 / 小时）</span>
              <div class="input-line">
                <span class="input-prefix">¥</span>
                <input v-model="newPrice" class="input" type="number" step="0.0001" min="0.0001" />
                <span class="input-suffix">/ 小时</span>
              </div>
              <span class="field-hint">约 ¥{{ (Number(newPrice || 0) * 24).toFixed(4) }} / 天（× 24 小时）</span>
            </label>

            <label class="field">
              <span class="field-label">备注</span>
              <input v-model="note" class="input" placeholder="例如：季度调价" />
            </label>

            <label class="check-row">
              <input v-model="syncAgents" type="checkbox" />
              <span>同时按新基准价重算所有代理的专属单价</span>
            </label>

            <div class="modal-tip">
              调整只影响之后售出的卡密，已激活的卡按原价到期。
            </div>
          </div>

          <footer class="modal-foot">
            <button class="btn-ghost" @click="showAdjust = false">取消</button>
            <button class="btn-dark" :disabled="saving" @click="doAdjust">
              {{ saving ? '保存中…' : '确认调整' }}
            </button>
          </footer>
        </div>
      </div>
    </Transition>
  </div>
</template>

<style scoped>
.price-page { max-width: 1080px; }

/* ── 页头 ── */
.page-bar {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
}
.page-title {
  margin: 0;
  font-size: var(--fs-title);
  font-weight: 600;
  letter-spacing: -0.2px;
  color: var(--text-primary);
}
.page-desc {
  margin: 3px 0 0;
  font-size: var(--fs-sm);
  color: var(--text-tertiary);
}

.btn-dark:hover:not(:disabled) { background: var(--primary-hover); }
.btn-dark:disabled { opacity: 0.4; cursor: not-allowed; }

.btn-ghost {
  height: 30px;
  padding: 0 11px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border);
  background: var(--bg-container);
  color: var(--text-secondary);
  font-size: var(--fs-sm);
  cursor: pointer;
}
.btn-ghost:hover { background: var(--bg-muted); color: var(--text-primary); }

.err-note {
  padding: 9px 12px;
  margin-bottom: 12px;
  border-radius: var(--radius-control);
  background: var(--surface-tint-danger);
  box-shadow: inset 0 0 0 1px var(--border-danger);
  font-size: var(--fs-sm);
  color: var(--danger-text);
}

/* ── 面板 ── */
.panel {
  margin-bottom: 12px;
  background: var(--bg-container);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  overflow: hidden;
}
.panel-head {
  display: flex;
  align-items: baseline;
  gap: 8px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--border-subtle);
}
.panel-title {
  margin: 0;
  font-size: var(--fs-md);
  font-weight: 600;
  color: var(--text-primary);
}
.panel-hint {
  font-size: var(--fs-sm);
  color: var(--text-tertiary);
}

/* ── 基准价 Hero（深色卡） ── */

.panel-hero {

  position: relative;

  background:

    radial-gradient(120% 140% at 100% 0%, rgba(232, 190, 110, 0.10), transparent 42%),

    #18181b;

  border-color: #18181b;

  color: #fff;

  box-shadow: 0 12px 32px rgba(24, 24, 27, 0.16);

}

.hero-head {

  display: flex;

  align-items: center;

  justify-content: space-between;

  gap: 12px;

  padding: 14px 18px 0;

}

.hero-eyebrow {

  display: inline-flex;

  align-items: center;

  gap: 6px;

  font-size: var(--fs-sm);

  color: rgba(255, 255, 255, 0.62);

}

.hero-eyebrow svg { color: #e8be6e; flex: none; }

.hero-pill {

  padding: 3px 10px;

  border-radius: 999px;

  border: 1px solid rgba(232, 190, 110, 0.55);

  background: rgba(232, 190, 110, 0.10);

  color: #e8be6e;

  font-size: var(--fs-sm);

  font-weight: 500;

  white-space: nowrap;

}

.panel-hero .price-row { padding: 12px 18px 18px; align-items: stretch; }

.panel-hero .pr-label { color: rgba(255, 255, 255, 0.5); }

.panel-hero .pr-value { color: #fff; }

.panel-hero .pr-value .cur { color: rgba(255, 255, 255, 0.7); }

.panel-hero .pr-value .unit { color: rgba(255, 255, 255, 0.45); }

.panel-hero .pr-divider { background: rgba(255, 255, 255, 0.12); }

.panel-hero .pr-stats { gap: 10px; }

.panel-hero .pr-stat {

  flex: 1;

  min-width: 120px;

  padding: 10px 14px;

  border-radius: 12px;

  background: rgba(255, 255, 255, 0.06);

  border: 1px solid rgba(255, 255, 255, 0.08);

}

.panel-hero .prs-label { color: rgba(255, 255, 255, 0.45); }

.panel-hero .prs-value { color: #fff; font-size: var(--fs-md); }

.hero-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin: 0 18px;
  padding: 12px 0 16px;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
  flex-wrap: wrap;
}
.hero-note { font-size: var(--fs-sm); color: rgba(255, 255, 255, 0.42); }
.hero-btn {
  height: 30px;
  padding: 0 14px;
  border-radius: var(--radius-control);
  border: 1px solid rgba(232, 190, 110, 0.55);
  background: rgba(232, 190, 110, 0.12);
  color: #e8be6e;
  font-size: var(--fs-sm);
  font-weight: 500;
  cursor: pointer;
}
.hero-btn:hover { background: rgba(232, 190, 110, 0.2); }
/* ── 价格概览 ── */
.price-row {
  display: flex;
  align-items: center;
  gap: 24px;
  padding: 20px 18px;
  flex-wrap: wrap;
}
.pr-main { min-width: 0; }
.pr-label {
  display: block;
  font-size: var(--fs-sm);
  color: var(--text-tertiary);
  margin-bottom: 6px;
}
.pr-value {
  font-family: var(--font-mono);
  font-size: 30px;
  font-weight: 600;
  letter-spacing: -1px;
  line-height: 1.05;
  color: var(--text-primary);
  font-variant-numeric: tabular-nums;
}
.pr-value .cur {
  font-size: 17px;
  font-weight: 500;
  margin-right: 2px;
  color: var(--text-secondary);
}
.pr-value .unit {
  font-size: var(--fs-sm);
  font-family: var(--font-sans);
  font-weight: 400;
  letter-spacing: 0;
  color: var(--text-tertiary);
  margin-left: 7px;
}

.pr-divider {
  width: 1px;
  align-self: stretch;
  min-height: 44px;
  background: var(--border-subtle);
  flex: none;
}

.pr-stats {
  display: flex;
  gap: 32px;
  flex-wrap: wrap;
  flex: 1;
}
.pr-stat { min-width: 0; }
.prs-label {
  display: block;
  font-size: var(--fs-2xs, 10px);
  color: var(--text-tertiary);
  margin-bottom: 5px;
}
.prs-value {
  font-size: var(--fs-body);
  font-weight: 500;
  color: var(--text-primary);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

/* ── 表格 ── */
.table-wrap { overflow-x: auto; }
.table {
  width: 100%;
  border-collapse: separate;
  border-spacing: 0;
  font-size: var(--fs-body);
}
.table thead th {
  height: 34px;
  padding: 0 16px;
  text-align: left;
  font-size: var(--fs-sm);
  font-weight: 500;
  color: var(--text-secondary);
  background: var(--bg-layout);
  border-bottom: 1px solid var(--border);
  white-space: nowrap;
}
.table tbody td {
  height: 40px;
  padding: 0 16px;
  border-bottom: 1px solid var(--border-subtle);
  white-space: nowrap;
}
.table tbody tr:last-child td { border-bottom: none; }
.table tbody tr:hover { background: var(--bg-layout); }

.td-center { text-align: center; color: var(--text-tertiary); font-size: var(--fs-sm); }
.num { font-family: var(--font-mono); font-variant-numeric: tabular-nums; }
.muted { color: var(--text-tertiary); }
.strong { font-weight: 500; color: var(--text-primary); }
.time { font-family: var(--font-mono); font-size: var(--fs-sm); color: var(--text-secondary); }
.discount {
  display: inline-block;
  padding: 2px 7px;
  border-radius: var(--radius-small);
  background: var(--surface-tint-info);
  box-shadow: inset 0 0 0 1px var(--border-info);
  font-size: var(--fs-sm);
  font-weight: 500;
  color: var(--info-text);
}

/* ── 弹窗 ── */
.modal-mask {
  position: fixed;
  inset: 0;
  z-index: 60;
  display: grid;
  place-items: center;
  padding: 20px;
  background: var(--overlay);
}
.modal {
  width: min(480px, 100%);
  max-height: 86vh;
  overflow-y: auto;
  border-radius: var(--radius-card);
  background: var(--bg-container);
  border: 1px solid var(--border);
  box-shadow: var(--shadow-dialog);
}
.modal-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 16px 20px;
  border-bottom: 1px solid var(--border-subtle);
}
.modal-title {
  margin: 0;
  font-size: var(--fs-md);
  font-weight: 600;
  color: var(--text-primary);
}
.icon-btn {
  width: 24px; height: 24px;
  display: grid; place-items: center;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
  cursor: pointer;
}
.icon-btn:hover { background: var(--bg-muted); color: var(--text-primary); }

.modal-body {
  padding: 20px;
  display: flex;
  flex-direction: column;
  gap: 18px;
}
.field { display: flex; flex-direction: column; gap: 8px; }
.field-label { font-size: var(--fs-sm); font-weight: 500; color: var(--text-secondary); }
.field-hint { font-size: var(--fs-sm); color: var(--text-tertiary); }

.input-line {
  display: flex;
  align-items: center;
  height: 38px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  transition: border-color var(--dur) var(--ease-standard);
}
.input-line:focus-within { border-color: var(--text-tertiary); }
.input-prefix {
  flex: none;
  padding: 0 4px 0 12px;
  font-size: var(--fs-sm);
  color: var(--text-tertiary);
  white-space: nowrap;
}
.input-suffix {
  flex: none;
  padding: 0 12px 0 4px;
  font-size: var(--fs-sm);
  color: var(--text-tertiary);
  white-space: nowrap;
}

.input {
  width: 100%;
  height: 38px;
  padding: 0 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: var(--fs-body);
  color: var(--text-primary);
  outline: none;
  transition: border-color var(--dur) var(--ease-standard);
}
.input:focus { border-color: var(--text-tertiary); }
.input-line .input { border: none; height: 100%; padding: 0; }

.check-row {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 2px 0;
  font-size: var(--fs-sm);
  line-height: 1.5;
  color: var(--text-secondary);
  cursor: pointer;
}
.check-row input { width: 14px; height: 14px; accent-color: var(--primary); cursor: pointer; }

.modal-tip {
  padding: 11px 14px;
  border-radius: var(--radius-control);
  background: var(--bg-layout);
  box-shadow: inset 0 0 0 1px var(--border-subtle);
  font-size: var(--fs-sm);
  line-height: 1.7;
  color: var(--text-tertiary);
}

.modal-foot {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  padding: 14px 20px;
  border-top: 1px solid var(--border-subtle);
}

.fade-enter-active, .fade-leave-active { transition: opacity var(--dur) var(--ease-standard); }
.fade-enter-from, .fade-leave-to { opacity: 0; }

@media (max-width: 720px) {
  .price-block { gap: 16px; }
  .price-value { font-size: 24px; }
  .page-bar { flex-wrap: wrap; }
}
</style>
