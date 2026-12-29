<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api, type AgentInfo, type PageResult } from '../api'
import { toastError, toastSuccess } from '../composables/useToast'
import { money } from '../utils/money'

const props = defineProps<{ agent?: AgentInfo | null }>()
const emit = defineEmits<{ (e: 'refresh-agent'): void }>()

const code = ref('')
const submitting = ref(false)
const loading = ref(true)
const history = ref<RechargeItem[]>([])
const historyTotal = ref(0)

interface RechargeItem {
  id: number
  amount: number
  balance_after: number
  code: string
  remark?: string
  created_at: string
}

const canSubmit = computed(() => code.value.trim().length > 0 && !submitting.value)

async function loadHistory() {
  loading.value = true
  try {
    const res = await api.get<PageResult<RechargeItem>>('/api/v1/agent/recharge/history?page=1&page_size=20')
    history.value = res.items || []
    historyTotal.value = res.total || 0
  } catch (e: any) {
    toastError(e?.message || '加载充值记录失败')
  } finally {
    loading.value = false
  }
}

async function submit() {
  const val = code.value.trim()
  if (!val) {
    toastError('请输入充值码')
    return
  }
  submitting.value = true
  try {
    const res = await api.post<{ amount: number; balance: number }>('/api/v1/agent/recharge', { code: val })
    toastSuccess(`充值成功，入账 ${money(res.amount)}，当前余额 ${money(res.balance)}`)
    code.value = ''
    emit('refresh-agent')
    await loadHistory()
  } catch (e: any) {
    toastError(e?.message || '充值码兑换失败')
  } finally {
    submitting.value = false
  }
}

onMounted(loadHistory)
</script>

<template>
  <div class="page">
    <!-- ── 页头 ──────────────────────────────────────────────── -->
    <header class="page-head">
      <div class="hero-copy">
        <div class="hero-eyebrow"><span class="hero-pulse"></span> ACCOUNT RECHARGE</div>
        <h1 class="a-title">账户充值</h1>
        <p class="hero-sub">
          输入渠道充值码即时入账至可用余额 · 一码一次，充值后可立即用于生成卡密
          <span class="chip chip-plain">历史充值 {{ historyTotal }} 笔</span>
          <span class="chip chip-plain">当前余额 {{ money(agent?.balance) }}</span>
        </p>
      </div>
      <div class="head-actions">
        <router-link to="/ledger" class="btn btn-outline btn-sm">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <rect x="3" y="4" width="18" height="16" rx="2" />
            <path d="M7 9h10M7 13h6" />
          </svg>
          充值流水
        </router-link>
        <button class="btn btn-outline btn-icon" title="刷新" @click="loadHistory">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 12a9 9 0 1 1-3-6.7M21 3v6h-6" />
          </svg>
        </button>
      </div>
    </header>

    <!-- ── 上：左深色资金卡 + 右兑换卡 ─────────────────────── -->
    <div class="top-grid">
      <!-- 深色资金账户卡 -->
      <section class="fund-card">
        <div class="fund-head">
          <span class="fund-label">
            <svg width="13" height="13" viewBox="0 0 24 24" fill="currentColor" stroke="none">
              <path d="M12 3.2l1.7 4.9a2 2 0 0 0 1.2 1.2l4.9 1.7-4.9 1.7a2 2 0 0 0-1.2 1.2L12 18.8l-1.7-4.9a2 2 0 0 0-1.2-1.2L4.2 11l4.9-1.7a2 2 0 0 0 1.2-1.2z" />
            </svg>
            代理资金账户
          </span>
          <span class="fund-badge">
            <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
              <circle cx="12" cy="12" r="9" />
              <path d="M12 8v8M8 12h8" />
            </svg>
            {{ agent?.username }} · {{ ((agent?.discount ?? 1) * 10).toFixed(0) }} 折
          </span>
        </div>

        <div class="fund-balance-label">
          账户实时可用余额
          <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M7 17L17 7M17 7H8M17 7v9" />
          </svg>
        </div>
        <div class="fund-balance">{{ money(agent?.balance) }}</div>
        <p class="fund-desc">一码一次，核验通过后实时入账，充值后可立即用于生成卡密</p>

        <!-- 内嵌三指标 -->
        <div class="fund-metrics">
          <div class="metric">
            <span class="metric-label">当前计费折扣</span>
            <span class="metric-value">{{ ((agent?.discount ?? 1) * 10).toFixed(0) }} 折</span>
          </div>
          <div class="metric">
            <span class="metric-label">折后单价</span>
            <span class="metric-value">{{ money(agent?.agent_unit_price) }} / 小时</span>
          </div>
          <div class="metric">
            <span class="metric-label">平台基准单价</span>
            <span class="metric-value">{{ money(agent?.unit_price) }} / 小时</span>
          </div>
        </div>

        <div class="fund-foot">
          <span class="fund-tip">如需购买充值码，请联系渠道管理员</span>
          <router-link to="/ledger" class="fund-btn">
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <rect x="3" y="4" width="18" height="16" rx="2" />
              <path d="M7 9h10M7 13h6" />
            </svg>
            余额流水
          </router-link>
        </div>
      </section>

      <!-- 兑换充值码 -->
      <section class="card redeem-card">
        <div class="redeem-head">
          <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <circle cx="8" cy="15" r="4" />
            <path d="m10.8 12.2 7.2-7.2 2 2-2 2 2 2-2 2-2-2-1.5 1.5" />
          </svg>
          <b>兑换充值码</b>
        </div>
        <p class="redeem-desc">粘贴充值码后按回车或点击确认，核验通过即刻到账</p>

        <label class="redeem-label">充值码</label>
        <input
          v-model="code"
          class="redeem-input"
          placeholder="请粘贴或输入充值码（自动去除首尾空白）"
          @keyup.enter="submit"
        />
        <p class="redeem-hint">自动过滤首尾空格与换行符，严格区分字母大小写；支持直接按 Enter 提交。</p>

        <!-- 安全提示框 -->
        <div class="safety-box">
          <div class="safety-head">
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z" />
            </svg>
            资金安全与防误操作保护
          </div>
          <ol class="safety-list">
            <li>无效、已作废或已使用的充值码会统一提示；连续输错多次将触发临时频率保护。</li>
            <li>系统已开启防重复提交保护，遇网络超时后重试不会重复入账。</li>
          </ol>
        </div>

        <button class="redeem-btn" :class="{ disabled: !canSubmit }" :disabled="!canSubmit" @click="submit">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="currentColor" stroke="none">
            <path d="M12 3.2l1.7 4.9a2 2 0 0 0 1.2 1.2l4.9 1.7-4.9 1.7a2 2 0 0 0-1.2 1.2L12 18.8l-1.7-4.9a2 2 0 0 0-1.2-1.2L4.2 11l4.9-1.7a2 2 0 0 0 1.2-1.2z" />
          </svg>
          {{ submitting ? '核验中…' : '确认兑换充值码' }}
        </button>
      </section>
    </div>

    <!-- ── 历史充值记录 ──────────────────────────────────────── -->
    <section class="history">
      <div class="history-head">
        <div>
          <h2 class="history-title">历史充值记录</h2>
          <p class="history-desc">按时间倒序保留本账号全部充值码入账记录，方便日常财务核对</p>
        </div>
        <div class="history-right">
          <span class="history-count">共 {{ historyTotal }} 条</span>
          <router-link to="/ledger" class="history-link">
            前往余额流水核对
            <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M7 17L17 7M17 7H8M17 7v9" />
            </svg>
          </router-link>
        </div>
      </div>

      <div class="history-body card">
        <div v-if="loading" class="skeleton" style="height: 120px"></div>

        <div v-else-if="!history.length" class="history-empty">
          <div class="empty-title">暂无充值记录</div>
          <p class="empty-desc">
            使用上方输入框成功兑换充值码后，这里<br />
            会按时间倒序保留每笔充值码入账记录。
          </p>
        </div>

        <table v-else class="table">
          <thead>
            <tr>
              <th style="width: 32%">充值码</th>
              <th style="width: 16%">入账金额</th>
              <th style="width: 18%">入账后余额</th>
              <th style="width: 18%">时间</th>
              <th>备注</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="h in history" :key="h.id">
              <td><span class="mono strong">{{ h.code || '—' }}</span></td>
              <td><span class="amount-in">+{{ money(h.amount) }}</span></td>
              <td><span class="mono">{{ money(h.balance_after) }}</span></td>
              <td><span class="muted">{{ (h.created_at || '').replace('T', ' ').slice(0, 19) }}</span></td>
              <td><span class="muted">{{ h.remark || '充值码兑换入账' }}</span></td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </div>
</template>

<style scoped>
.page {
  display: flex;
  flex-direction: column;
  gap: 18px;
  width: 1500px;
  max-width: 100%;
  margin: 0 auto;
}

/* ── 页头 ─────────────────────────────────────────────────── */
.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.page-title {
  margin: 0 0 4px;
  font-size: var(--fs-title);
  font-weight: 600;
  letter-spacing: -0.3px;
}

.page-desc {
  margin: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
}

.head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
}

.btn-icon {
  width: 32px;
  height: 32px;
  padding: 0;
}

/* ── 上排两栏 ─────────────────────────────────────────────── */
.top-grid {
  display: grid;
  grid-template-columns: 1.12fr 1fr;
  gap: 16px;
  align-items: stretch;
}

/* 深色资金卡 */
.fund-card {
  display: flex;
  flex-direction: column;
  padding: 22px 24px 20px;
  border-radius: var(--radius-card);
  background: var(--surface-inverse);
  color: var(--on-dark-strong);
}

.fund-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 26px;
}

.fund-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: var(--accent-gold);
  letter-spacing: 0.2px;
}

.fund-label svg {
  color: var(--accent-gold);
  flex: none;
}

/* 右上角胶囊徽章 */
/* 右上角胶囊徽章：深底 + 金描边 + 金字（对齐卡密类型卡的 DAY 标签） */
.fund-badge {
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

.fund-badge svg {
  flex: none;
}

.fund-balance-label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 11.5px;
  color: var(--on-dark-faint);
  margin-bottom: 6px;
}

.fund-balance {
  font-size: 42px;
  font-weight: 700;
  letter-spacing: -1.4px;
  line-height: 1.1;
  margin-bottom: 10px;
}

.fund-desc {
  margin: 0 0 22px;
  font-size: 11.5px;
  color: var(--on-dark-ghost);
  line-height: 1.6;
}

/* 内嵌三指标卡 */
.fund-metrics {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
  padding: 14px 16px;
  margin-bottom: 20px;
  border-radius: var(--radius-card);
  background: var(--on-dark-surface);
}

.metric {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.metric-label {
  font-size: 11px;
  color: var(--on-dark-ghost);
}

.metric-value {
  font-size: 15px;
  font-weight: 700;
  /* 米白：接近白色，只带一丝暖金调 */
  color: var(--accent-gold-soft);
  letter-spacing: -0.3px;
}

.fund-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: auto;
}

.fund-tip {
  font-size: 11px;
  color: var(--on-dark-ghost);
}

.fund-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 32px;
  padding: 0 14px;
  border: none;
  border-radius: var(--radius-control);
  background: var(--on-dark-surface-hover);
  font-size: 11.5px;
  color: var(--on-dark-medium);
  white-space: nowrap;
  transition: background 0.12s ease;
}

.fund-btn:hover {
  background: var(--on-dark-surface-hover);
}

/* 右侧兑换卡 */
.redeem-card {
  display: flex;
  flex-direction: column;
  padding: 20px 22px 22px;
}

.redeem-head {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 14px;
  font-weight: 600;
  margin-bottom: 6px;
}

.redeem-head svg {
  color: var(--accent-blue);
  flex: none;
}

.redeem-desc {
  margin: 0 0 16px;
  font-size: 11.5px;
  color: var(--text-tertiary);
}

.redeem-label {
  display: block;
  font-size: 12px;
  color: var(--text-secondary);
  margin-bottom: 7px;
}

.redeem-input {
  width: 100%;
  height: 42px;
  padding: 0 14px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: 13px;
  font-family: var(--font-mono);
  color: var(--text-primary);
  outline: none;
  transition: border-color 0.12s ease, box-shadow 0.12s ease;
}

.redeem-input::placeholder {
  font-family: var(--font-sans);
  color: var(--text-tertiary);
}

.redeem-input:focus {
  border-color: var(--accent-blue);
  box-shadow: 0 0 0 3px var(--focus-halo);
}

.redeem-hint {
  margin: 7px 0 0;
  font-size: 11px;
  color: var(--text-tertiary);
  line-height: 1.6;
}

/* 安全提示 */
.safety-box {
  margin: 14px 0 16px;
  padding: 13px 15px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-card);
  background: var(--surface-soft);
}

.safety-head {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-weight: 600;
  color: var(--text-secondary);
  margin-bottom: 7px;
}

.safety-head svg {
  color: var(--accent-blue);
  flex: none;
}

.safety-list {
  margin: 0;
  padding-left: 18px;
  font-size: 11px;
  line-height: 1.75;
  color: var(--text-tertiary);
}

/* 兑换按钮 */
.redeem-btn {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  width: 100%;
  height: 42px;
  margin-top: auto;
  border-radius: var(--radius-control);
  background: var(--primary);
  color: var(--btn-primary-text);
  font-size: var(--fs-body);
  font-weight: 500;
  cursor: pointer;
  transition: background 0.12s ease;
}

.redeem-btn:hover:not(.disabled) {
  background: var(--primary-hover);
}

.redeem-btn.disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

/* ── 历史记录 ─────────────────────────────────────────────── */
.history-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 10px;
}

.history-title {
  margin: 0 0 3px;
  font-size: 15px;
  font-weight: 600;
}

.history-desc {
  margin: 0;
  font-size: var(--fs-small);
  color: var(--text-tertiary);
}

.history-right {
  display: flex;
  align-items: center;
  gap: 12px;
  flex: none;
}

.history-count {
  font-size: var(--fs-small);
  color: var(--text-tertiary);
}

.history-link {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  font-size: var(--fs-small);
  color: var(--accent-blue);
}

.history-link:hover {
  text-decoration: underline;
}

.history-body {
  padding: 0;
  overflow: hidden;
}

/* 空状态 */
.history-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 72px 20px 84px;
  text-align: center;
}

.empty-title {
  font-size: 14px;
  font-weight: 500;
  color: var(--text-secondary);
  margin-bottom: 8px;
}

.empty-desc {
  margin: 0;
  font-size: var(--fs-small);
  line-height: 1.8;
  color: var(--text-tertiary);
}

/* 表格 */
.table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--fs-caption);
}

.table thead th {
  height: 42px;
  padding: 0 18px;
  text-align: left;
  font-size: var(--fs-small);
  font-weight: 500;
  color: var(--text-tertiary);
  background: var(--surface-soft);
  border-bottom: 1px solid var(--border-subtle);
}

.table tbody td {
  padding: 13px 18px;
  border-bottom: 1px solid var(--border-subtle);
}

.table tbody tr:last-child td {
  border-bottom: none;
}

.table tbody tr:hover {
  background: var(--surface-row-hover);
}

.strong {
  font-weight: 600;
  font-size: 12.5px;
}

.amount-in {
  font-weight: 600;
  color: var(--success-text);
}

.muted {
  color: var(--text-tertiary);
}

@media (max-width: 1200px) {
  .top-grid {
    grid-template-columns: 1fr;
  }
}

/* ── 窄屏适配 ─────────────────────────────────────────────── */
@media (max-width: 1024px) {
  .top-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 480px) {
  .page-head {
    flex-direction: column;
    align-items: stretch;
    gap: 10px;
  }

  .fund-card {
    padding: 18px 16px 16px;
  }

  .fund-balance {
    font-size: 34px;
    letter-spacing: -1px;
  }

  .fund-metrics {
    grid-template-columns: 1fr;
    gap: 10px;
    padding: 12px 14px;
  }

  .fund-foot {
    flex-direction: column;
    align-items: flex-start;
    gap: 8px;
  }

  .redeem-card {
    padding: 16px;
  }

  .history-head {
    flex-direction: column;
    align-items: flex-start;
    gap: 8px;
  }

  .history-empty {
    padding: 48px 16px 56px;
  }
}
</style>
