<script setup lang="ts">
import { alertDialog } from '../../composables/useDialog'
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
const tiers = ref<any[]>([])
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
  perDay.value ? perDay.value.toFixed(2) : (basePrice.value * 24).toFixed(2)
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
    // 生效代理等级：提卡价 = 基准价 × 档位折扣
    const t = await adminApi.get<any>('/agent-tiers')
    tiers.value = (t.items || []).slice().sort((a: any, b: any) => a.level - b.level)
    history.value = h.items || []
  } catch (e: any) {
    error.value = e?.message || '读取失败'
  } finally {
    loading.value = false
  }
}

function openAdjust() {
  // 预填保留两位（0.08，不显示 0.0800）
  newPrice.value = Number(basePrice.value).toFixed(2)
  note.value = ''
  syncAgents.value = true
  showAdjust.value = true
}

async function doAdjust() {
  if (saving.value) return
  const p = Number(newPrice.value)
  if (!Number.isFinite(p) || p <= 0) {
    alertDialog('请输入大于 0 的单价')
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
    alertDialog(e?.message || '调整失败')
  } finally {
    saving.value = false
  }
}

function dt(s?: string) {
  return s ? s.replace('T', ' ').slice(0, 16) : '—'
}
function money(n?: number) {
  return n === undefined || n === null ? '—' : '¥' + Number(n).toFixed(2)
}
function discountText(d?: number) {
  if (d === undefined || d === null) return '—'
  const x = Number(d) * 10
  return (Number.isInteger(x) ? String(x) : x.toFixed(1)) + ' 折'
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
    <div class="price-grid">
      <section class="price-card a-rise">
        <div class="pc-head">
          <span class="pc-label">
            <svg width="13" height="13" viewBox="0 0 24 24" fill="currentColor" stroke="none">
              <path d="M12 3.2l1.7 4.9a2 2 0 0 0 1.2 1.2l4.9 1.7-4.9 1.7a2 2 0 0 0-1.2 1.2L12 18.8l-1.7-4.9a2 2 0 0 0-1.2-1.2L4.2 11l4.9-1.7a2 2 0 0 0 1.2-1.2z" />
            </svg>
            平台基准单价
          </span>
          <span class="pc-badge">
            <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
              <circle cx="12" cy="12" r="9" />
              <path d="M12 8v8M8 12h8" />
            </svg>
            {{ tiers.length }} 个等级在生效
          </span>
        </div>

        <div class="pc-caption">
          当前基准价
          <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M7 17L17 7M17 7H8M17 7v9" />
          </svg>
        </div>
        <div class="pc-value">¥{{ basePrice.toFixed(2) }}<span class="pc-unit"> / 小时</span></div>
        <p class="pc-desc">所有代理的到手价 = 这个基准价 × 各自折扣；调整后立即影响新制卡成本，历史订单按当时价格结算</p>

        <!-- 内嵌三指标 -->
        <div class="pc-metrics">
          <div class="metric">
            <span class="metric-label">日单价</span>
            <span class="metric-value">¥{{ dailyPrice }}</span>
          </div>
          <div class="metric">
            <span class="metric-label">折扣跨度</span>
            <span class="metric-value">{{ discountRange ? `${discountRange.min.toFixed(1)} – ${discountRange.max.toFixed(1)} 折` : "—" }}</span>
          </div>
          <div class="metric">
            <span class="metric-label">最后调整</span>
            <span class="metric-value">{{ history.length ? dt(history[0].effective_at || history[0].create_time) : "—" }}</span>
          </div>
        </div>

        <div class="pc-foot">
          <span class="pc-tip">共 {{ syncedAgents }} 个代理按此价计算</span>
          <button class="pc-btn" @click="openAdjust">
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 20h9M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4 12.5-12.5z" />
            </svg>
            调整单价
          </button>
        </div>
      </section>

      <!-- 生效代理等级 -->
      <section class="tier-card a-rise">
        <div class="tc-head">
          <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 2 3 7v6c0 5 3.8 8.4 9 9 5.2-.6 9-4 9-9V7l-9-5z" />
          </svg>
          <h2 class="tc-title">生效代理等级</h2>
        </div>
        <p class="tc-desc">代理的提卡价由所属等级决定：基准价 × 档位折扣</p>

        <div v-if="!tiers.length" class="tc-empty">还没有配置代理等级</div>
        <ul v-else class="tc-list">
          <li v-for="t in tiers" :key="t.id" class="tc-row">
            <span class="tc-level">L{{ t.level }}</span>
            <span class="tc-name">{{ t.name }}</span>
            <span class="tc-disc">{{ discountText(t.discount) }}</span>
            <span class="tc-price">¥{{ (basePrice * Number(t.discount)).toFixed(2) }}<i>/小时</i></span>
          </li>
        </ul>

        <div class="tc-foot">
          <span class="tc-tip">等级越高折扣越低，具体归属在「代理等级」里维护</span>
        </div>
      </section>
    </div>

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
              <span class="field-hint">约 ¥{{ (Number(newPrice || 0) * 24).toFixed(2) }} / 天（× 24 小时）</span>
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
.price-page { max-width: 1560px; }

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

/* ── 两列布局（左基准价卡 / 右等级卡） ── */
.price-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.15fr) minmax(0, 1fr);
  gap: 12px;
  align-items: start;
  margin-bottom: 12px;
}
@media (max-width: 1180px) {
  .price-grid { grid-template-columns: minmax(0, 1fr); }
}
.price-grid .price-card { margin-bottom: 0; }

/* 生效代理等级卡 */
.tier-card {
  display: flex;
  flex-direction: column;
  padding: 18px 20px 16px;
  border-radius: var(--radius-card);
  background: var(--bg-container);
  border: 1px solid var(--border);
}
.tc-head { display: flex; align-items: center; gap: 8px; }
.tc-head svg { color: #1d4ed8; flex: none; }
.tc-title { margin: 0; font-size: var(--fs-md); font-weight: 600; color: var(--text-primary); }
.tc-desc { margin: 6px 0 12px; font-size: var(--fs-small); color: var(--text-tertiary); line-height: 1.6; }
.tc-empty { padding: 24px 0; text-align: center; font-size: var(--fs-caption); color: var(--text-tertiary); }

.tc-list { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 6px; }
.tc-row {
  display: grid;
  grid-template-columns: 34px minmax(0, 1fr) 62px auto;
  align-items: center;
  gap: 8px;
  padding: 9px 10px;
  border-radius: var(--radius-control);
  background: var(--bg-layout);
}
.tc-level {
  font-family: var(--font-mono);
  font-size: 11px;
  font-weight: 600;
  color: var(--text-secondary);
  text-align: center;
  padding: 1px 0;
  border-radius: 5px;
  background: var(--bg-container);
}
.tc-name { font-size: var(--fs-caption); color: var(--text-primary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.tc-disc { font-size: var(--fs-small); color: #1d4ed8; text-align: right; }
.tc-price { font-size: var(--fs-caption); font-weight: 600; color: var(--text-primary); font-variant-numeric: tabular-nums; white-space: nowrap; }
.tc-price i { font-style: normal; font-size: 10.5px; font-weight: 400; color: var(--text-tertiary); }
.tc-foot { margin-top: 12px; padding-top: 10px; border-top: 1px solid var(--border-subtle); }
.tc-tip { font-size: 11px; color: var(--text-tertiary); }
/* ── 基准价卡（对齐代理端「资金账户」卡的排版） ── */
.price-card {
  display: flex;
  flex-direction: column;
  margin-bottom: 12px;
  padding: 22px 24px 20px;
  border-radius: var(--radius-card);
  background: var(--surface-inverse);
  color: var(--on-dark-strong);
}

.pc-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 26px;
}

.pc-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: var(--accent-gold);
  letter-spacing: 0.2px;
}

.pc-badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 11px;
  border-radius: 999px;
  border: 1px solid rgba(232, 190, 110, 0.55);
  background: rgba(232, 190, 110, 0.10);
  font-size: 11.5px;
  font-weight: 500;
  color: #e8be6e;
  white-space: nowrap;
}

.pc-caption {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 11.5px;
  color: var(--on-dark-faint);
  margin-bottom: 6px;
}

.pc-value {
  font-size: 42px;
  font-weight: 700;
  letter-spacing: -1.4px;
  line-height: 1.1;
  margin-bottom: 10px;
  font-variant-numeric: tabular-nums;
}

.pc-unit {
  font-size: 15px;
  font-weight: 500;
  letter-spacing: 0;
  color: var(--on-dark-ghost);
}

.pc-desc {
  margin: 0 0 22px;
  font-size: 11.5px;
  color: var(--on-dark-ghost);
  line-height: 1.6;
}

.pc-metrics {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
  padding: 14px 16px;
  margin-bottom: 20px;
  border-radius: var(--radius-card);
  background: var(--on-dark-surface);
}

.pc-metrics .metric {
  display: flex;
  flex-direction: column;
  gap: 5px;
  min-width: 0;
}

.pc-metrics .metric-label {
  font-size: 11px;
  color: var(--on-dark-ghost);
}

.pc-metrics .metric-value {
  font-size: var(--fs-body);
  font-weight: 600;
  color: var(--on-dark-strong);
  font-variant-numeric: tabular-nums;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pc-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.pc-tip { font-size: 11.5px; color: var(--on-dark-ghost); }

.pc-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 30px;
  padding: 0 13px;
  border-radius: var(--radius-control);
  border: 1px solid rgba(255, 255, 255, 0.14);
  background: rgba(255, 255, 255, 0.08);
  color: var(--on-dark-strong);
  font-size: 11.5px;
  cursor: pointer;
}

.pc-btn:hover { background: rgba(255, 255, 255, 0.14); }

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