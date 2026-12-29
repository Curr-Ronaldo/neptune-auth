<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api, type AgentInfo, type DashboardData } from '../api'
import { toastError } from '../composables/useToast'
import { money } from '../utils/money'
import TrendChart from '../components/charts/TrendChart.vue'

const props = defineProps<{ agent?: AgentInfo | null }>()
const emit = defineEmits<{ (e: 'refresh-agent'): void }>()
const router = useRouter()

const data = ref<DashboardData | null>(null)
const loading = ref(true)
const trendDays = ref(7)

/** 5 个统计卡的文案与跳转 */
const statCards = computed(() => {
  const d = data.value
  const days = trendDays.value
  return [
    {
      label: '今日制卡张数',
      value: String(d?.today_count ?? 0),
      unit: '张',
      desc: `名下累计制卡 ${d?.total_cards ?? 0} 张`,
      to: '/cards',
    },
    {
      label: '今日消耗金额',
      value: money(d?.today_amount),
      unit: '',
      desc: `折后单价 ${money(d?.agent_unit_price)}/小时（${((d?.discount ?? 1) * 10).toFixed(0)} 折）`,
      to: '/ledger',
    },
    {
      label: '今日作废退回',
      value: money(d?.today_refund),
      unit: '',
      desc: '今日暂无作废或撤卡退款',
      to: '/ledger',
    },
    {
      label: '今日客户领取',
      value: String(d?.today_redeems ?? 0),
      unit: '次',
      desc: `累计领取 ${d?.total_redeems ?? 0} · 今日换号 ${d?.today_redeems ?? 0}`,
      to: '/redeem-orders',
    },
    {
      label: `近 ${days} 天消耗`,
      value: money(d?.week_amount),
      unit: '',
      desc: `近 ${days} 天${(d?.week_amount ?? 0) > 0 ? '已产生消耗' : '暂无制卡消耗'}`,
      to: '/ledger',
    },
  ]
})

async function load() {
  loading.value = true
  try {
    data.value = await api.get<DashboardData>(
      `/api/v1/agent/dashboard?trend_days=${trendDays.value}`,
    )
  } catch (e: any) {
    toastError(e?.message || '加载失败')
  } finally {
    loading.value = false
  }
}

function switchTrend(days: number) {
  trendDays.value = days
  load()
}

/** 库存状态 5 段（对齐 Vento 的五段进度条与 2×2+跨列格子） */
const stockSegments = computed(() => {
  const d = data.value
  if (!d) return []
  const total = Math.max(d.total_cards, 1)
  const segs = [
    {
      key: 'unused',
      label: '可用未用',
      desc: '有效期内可售库存',
      value: d.unused,
      color: 'var(--success)',
    },
    {
      key: 'activated',
      label: '使用中',
      desc: '已激活，客户正在使用',
      value: d.activated,
      color: 'var(--info)',
    },
    {
      key: 'expiring',
      label: '部分剩余',
      desc: '剩余有效期不足 3 天',
      value: d.expiring,
      color: 'var(--warning)',
    },
    {
      key: 'expired',
      label: '已用完',
      desc: '有效期已结束',
      value: d.expired,
      color: 'var(--neutral)',
    },
    {
      key: 'disabled',
      label: '已作废 / 已过期',
      desc: '已停用或超过有效期',
      value: d.disabled,
      color: 'var(--danger)',
    },
  ]
  return segs.map((s) => ({ ...s, pct: (s.value / total) * 100 }))
})

/** 交给 TrendChart 的数据：values=领取次数，secondary=消耗金额（虚线） */
const chart = computed(() => {
  const d = data.value
  if (!d) return null
  const redeems = d.redeems_trend || []
  const spends = d.spend_trend || []
  if (!redeems.length) return null

  return {
    labels: redeems.map((r) => r.label),
    redeemValues: redeems.map((r) => r.count),
    spendValues: spends.map((s) => s.amount),
    totalCount: redeems.reduce((s, r) => s + r.count, 0),
    totalAmount: spends.reduce((s, r) => s + r.amount, 0),
  }
})

onMounted(load)
</script>

<template>
  <div class="dash">
    <!-- ── 页头 ─────────────────────────────────────────────── -->
    <div class="page-head">
      <div class="hero-copy">
        <div class="hero-eyebrow"><span class="hero-pulse"></span> AGENT OVERVIEW</div>
        <h1 class="a-title">数据概览</h1>
        <p class="hero-sub">
          实时掌握账户可用余额、卡密库存状态与近期领取消耗趋势
          <span class="pill">每 15 秒自动同步</span>
          <span class="pill">计费折扣：{{ ((data?.discount ?? 1) * 10).toFixed(0) }} 折</span>
        </p>
      </div>
      <div class="head-actions">
        <router-link to="/generate" class="btn btn-primary btn-sm">
          <span class="plus-circle">
            <svg width="9" height="9" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3">
              <path d="M12 5v14M5 12h14" />
            </svg>
          </span>
          立即生成卡密
        </router-link>
        <button class="btn btn-outline btn-icon" title="刷新" @click="load">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
            <path d="M21 12a9 9 0 1 1-3-6.7M21 3v6h-6" />
          </svg>
        </button>
      </div>
    </div>

    <!-- ── 大卡：余额 + 库存 ─────────────────────────────────── -->
    <div class="hero">
      <section class="card hero-balance">
        <div class="card-header">
          <div class="card-title">
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
              <rect x="2" y="6" width="20" height="13" rx="2" />
              <path d="M2 10h20" />
            </svg>
            账户实时可用余额
            <span class="chip chip-info">折扣 {{ ((data?.discount ?? 1) * 10).toFixed(0) }} 折</span>
            <span class="chip chip-success"><span class="chip-dot"></span>资金正常</span>
          </div>
          <router-link to="/ledger" class="link">查看收支明细 ↗</router-link>
        </div>

        <div class="balance-value">{{ money(data?.balance) }}</div>

        <div class="balance-meta">
          <div class="meta-item">
            <span class="meta-label">折后单价</span>
            <span class="meta-value">{{ money(data?.agent_unit_price) }} / 小时</span>
          </div>
          <div class="meta-item">
            <span class="meta-label">平台基准单价</span>
            <span class="meta-value">{{ money(data?.quota_price ?? data?.unit_price) }} / 小时</span>
          </div>
          <div class="meta-item">
            <span class="meta-label">历史累计充值</span>
            <span class="meta-value">{{ money(data?.total_charged) }}</span>
          </div>
        </div>

        <div class="balance-actions">
          <router-link to="/generate" class="btn btn-primary btn-sm">
            <span class="plus-circle">
              <svg width="9" height="9" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3">
                <path d="M12 5v14M5 12h14" />
              </svg>
            </span>
            立即生成卡密
          </router-link>
          <router-link to="/recharge" class="btn btn-outline btn-sm">
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
              <rect x="2" y="6" width="20" height="13" rx="2" />
              <path d="M2 10h20" />
            </svg>
            账户充值
          </router-link>
          <router-link to="/ledger" class="btn btn-outline btn-sm">
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
              <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
              <path d="M14 2v6h6" />
            </svg>
            查看流水
          </router-link>
        </div>
      </section>

      <section class="card hero-stock">
        <div class="card-header">
          <div class="card-title">
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
              <path d="M12 2L2 7l10 5 10-5-10-5z" />
              <path d="M2 17l10 5 10-5M2 12l10 5 10-5" />
            </svg>
            卡密库存状态分布
          </div>
          <router-link to="/cards" class="link">
            管理全部卡密（{{ data?.total_cards ?? 0 }} 张）↗
          </router-link>
        </div>

        <div class="stock-head">
          <span class="stock-value">{{ data?.unused ?? 0 }}</span>
          <span class="stock-unit">张</span>
          <span class="stock-desc">
            当前可用库存 · 今日新增 {{ data?.today_count ?? 0 }} 张
          </span>
        </div>

        <!-- 5 段进度条：每段独立圆角胶囊，按占比分配宽度，小占比自动退化为圆点 -->
        <div class="stock-bar">
          <div
            v-for="seg in stockSegments"
            :key="seg.key"
            class="stock-seg"
            :style="{ flexGrow: Math.max(seg.value, 0.001), background: seg.color }"
            :title="`${seg.label} ${seg.value} 张（${seg.pct.toFixed(1)}%）`"
          ></div>
        </div>

        <div class="stock-grid">
          <router-link
            v-for="seg in stockSegments"
            :key="seg.key"
            :to="{ path: '/cards', query: { status: seg.key } }"
            class="stock-cell"
            :class="{ 'span-2': seg.key === 'disabled' }"
          >
            <div class="stock-cell-head">
              <span class="dot" :style="{ background: seg.color }"></span>
              <span class="stock-cell-label">{{ seg.label }}</span>
              <svg class="arrow" width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <path d="M7 17L17 7M17 7H8M17 7v9" />
              </svg>
            </div>
            <div class="stock-cell-body">
              <div class="stock-cell-value">{{ seg.value }} 张</div>
              <span class="stock-cell-pct">{{ seg.pct.toFixed(1) }}%</span>
            </div>
            <div class="stock-cell-desc">{{ seg.desc }}</div>
          </router-link>
        </div>
      </section>
    </div>

    <!-- ── 5 个统计卡（对齐 Vento）───────────────────────────── -->
    <div class="stats">
      <div v-for="s in statCards" :key="s.label" class="stat">
        <!-- 悬停时右上角出现箭头按钮（Lucide arrow-up-right） -->
        <button class="stat-arrow" title="查看详情" @click="router.push(s.to)">
          <svg
            xmlns="http://www.w3.org/2000/svg"
            width="13"
            height="13"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <path d="M7 7h10v10" />
            <path d="M7 17 17 7" />
          </svg>
        </button>

        <div class="stat-label">
          <span class="label-dot"></span>
          {{ s.label }}
          <svg class="info" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
            <circle cx="12" cy="12" r="9" />
            <path d="M9.2 9.2a2.9 2.9 0 0 1 5.6 1c0 1.9-2.8 2.9-2.8 2.9M12 17h.01" />
          </svg>
        </div>

        <div class="stat-value">
          {{ s.value }}<span v-if="s.unit" class="unit">{{ s.unit }}</span>
        </div>

        <div class="stat-desc">{{ s.desc }}</div>
      </div>
    </div>

    <!-- ── 图表区：双轴（领取 + 消耗）────────────────────────── -->
    <div class="charts">
      <section class="card chart-card">
        <!-- 头部 3 行：标题 / 副标题 / 图例+切换（保留 Vento 原版文字） -->
        <div class="chart-head">
          <h3 class="chart-title">近 {{ trendDays === 30 ? '30' : '7' }} 天领取与消耗趋势</h3>
          <p class="chart-sub">柱状为客户领取单数 · 折线为制卡扣款金额</p>

          <div class="chart-controls">
            <span class="legend-item">
              <i class="legend-dot is-primary"></i>领取单数
              <b>{{ chart?.totalCount ?? 0 }}</b> 次
            </span>
            <span class="legend-item">
              <i class="legend-dot is-secondary"></i>消耗金额
              <b>{{ money(chart?.totalAmount) }}</b>
            </span>
            <div class="seg-pill">
              <button :class="{ active: trendDays === 7 }" @click="switchTrend(7)">7 天</button>
              <button :class="{ active: trendDays === 30 }" @click="switchTrend(30)">30 天</button>
            </div>
          </div>
        </div>

        <TrendChart
          v-if="chart"
          :values="chart.redeemValues"
          :secondary="chart.spendValues"
          :labels="chart.labels"
          primary-label="领取"
          secondary-label="消耗"
          :height="220"
          tone="blue"
          force-line
        />

        <div v-else class="empty" style="padding: 48px 0">
          <div>暂无趋势数据</div>
        </div>
      </section>

      <!-- 类型分布 -->
      <section class="card">
        <div class="card-header">
          <div class="card-title">
            各卡种库存分布
            <span class="hint">前 {{ data?.type_distribution?.length ?? 0 }} 名</span>
          </div>
          <router-link to="/card-types" class="link">管理卡种 ↗</router-link>
        </div>

        <div v-if="data?.type_distribution?.length" class="type-list">
          <div v-for="(t, i) in data.type_distribution" :key="t.type_id" class="type-row">
            <span class="type-rank">{{ i + 1 }}</span>
            <div class="type-info">
              <div class="type-name">{{ t.type_name }}</div>
              <div class="type-sub">点击查看该卡种下卡密</div>
            </div>
            <div class="type-value">
              <span class="type-count">{{ t.count }} 张</span>
              <span class="type-pct">
                占库存 {{ data.total_cards ? ((t.count / data.total_cards) * 100).toFixed(1) : 0 }}%
              </span>
            </div>
          </div>
        </div>
        <div v-else class="empty" style="padding: 40px 0">
          <div>还没有生成过卡密</div>
          
          <router-link to="/generate" class="btn btn-primary btn-sm">
            <span class="plus-circle">
              <svg width="9" height="9" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round">
                <path d="M12 5v14M5 12h14" />
              </svg>
            </span>
            立即生成卡密
          </router-link>
        </div>

        <!-- 余额与库存快览（填补留白，Vento 同位置放的是完整分布列表） -->
        <div class="type-summary">
          <div class="summary-row">
            <span class="summary-label">库存总量</span>
            <span class="summary-value">{{ data?.total_cards ?? 0 }} 张</span>
          </div>
          <div class="summary-row">
            <span class="summary-label">占比最高卡种</span>
            <span class="summary-value">
              {{ data?.type_distribution?.[0]?.type_name || '—' }}
            </span>
          </div>
          <div class="summary-row">
            <span class="summary-label">已产生消耗</span>
            <span class="summary-value">{{ money(data?.today_amount) }}</span>
          </div>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.dash {
  display: flex;
  flex-direction: column;
  gap: var(--card-gap);
  max-width: 1500px;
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

.pill {
  display: inline-flex;
  align-items: center;
  height: 20px;
  padding: 0 7px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-small);
  font-size: 11px;
  color: var(--text-secondary);
}

.head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
}

.btn-icon {
  width: 30px;
  height: 30px;
  padding: 0;
}

/* 主按钮里的「+」：白色描边空心圆（Vento 同款） */
.link {
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  transition: color 0.12s ease;
}

.link:hover {
  color: var(--text-primary);
}

/* ── 大卡 ─────────────────────────────────────────────────── */
.hero {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: var(--card-gap);
}

.hero-balance {
  display: flex;
  flex-direction: column;
}

.balance-value {
  font-size: var(--fs-digit-xl);
  font-weight: 700;
  letter-spacing: -1px;
  margin: 12px 0 18px;
}

.balance-meta {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 12px;
  padding: 12px 14px;
  background: var(--bg-muted);
  border-radius: var(--radius-control);
}

.meta-item {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.meta-label {
  font-size: var(--fs-small);
  color: var(--text-tertiary);
}

.meta-value {
  font-size: var(--fs-caption);
  font-weight: 600;
}

.balance-actions {
  display: flex;
  gap: 8px;
  margin-top: auto;
  padding-top: 20px;
}

/* ── 库存卡 ───────────────────────────────────────────────── */
.stock-head {
  display: flex;
  align-items: baseline;
  gap: 5px;
  margin: 12px 0 14px;
}

.stock-value {
  font-size: var(--fs-digit-lg);
  font-weight: 700;
  letter-spacing: -0.6px;
}

.stock-unit {
  font-size: var(--fs-caption);
  font-weight: 500;
  color: var(--text-secondary);
}

.stock-desc {
  margin-left: 8px;
  font-size: var(--fs-small);
  color: var(--text-tertiary);
}

/* 5 段进度条：比之前粗一倍，每段独立全圆角胶囊，段间 4px 间隙 */
.stock-bar {
  display: flex;
  gap: 4px;
  height: 9px;
  margin-bottom: 16px;
}

.stock-seg {
  height: 100%;
  flex-basis: 0;
  flex-shrink: 1;
  /* 最小宽度 = 高度，占比极小时退化为圆点（与 Vento 一致） */
  min-width: 9px;
  border-radius: 999px;
  transition: all var(--dur-slow) var(--ease-standard);
}

.stock-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}

/* 第 5 格（已作废/已过期）跨满两列，与 Vento 一致 */
.stock-cell.span-2 {
  grid-column: span 2;
}

/* 默认：很浅的灰底 + 淡描边（让 5 个卡片边界清楚） */
.stock-cell {
  display: block;
  padding: 12px 14px;
  background: var(--surface-hover);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-card);
  transition: border-color 0.12s ease;
}

/* 悬停：描边加深（背景仍不变） */
.stock-cell:hover {
  border-color: var(--border-strong);
}

.stock-cell-head {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 8px;
}

.dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  flex: none;
}

.stock-cell-label {
  font-size: var(--fs-small);
  font-weight: 600;
  color: var(--text-primary);
}

/* 箭头默认就显示（淡灰），悬停时加深 —— 与 Vento 一致 */
.arrow {
  margin-left: auto;
  color: var(--text-tertiary);
  opacity: 0.5;
  transition: opacity 0.12s ease;
}

.stock-cell:hover .arrow {
  opacity: 1;
}

/* 数值 + 百分比同一行，百分比靠右 */
.stock-cell-body {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 3px;
}

.stock-cell-value {
  font-size: 17px;
  font-weight: 700;
  letter-spacing: -0.3px;
}

.stock-cell-pct,
.stock-cell-desc {
  font-size: 11px;
  color: var(--text-tertiary);
}

/* ── 统计卡 ───────────────────────────────────────────────── */
.stats {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: var(--card-gap);
}

/* 卡片需要相对定位，给悬停箭头做锚点 */
.stats .stat {
  position: relative;
  transition: border-color 0.12s ease;
}

/* 悬停：卡片描边加深（与库存卡同一套交互） */
.stats .stat:hover {
  border-color: var(--border-strong);
}

/* 悬停时右上角出现的箭头按钮 */
.stat-arrow {
  position: absolute;
  top: 12px;
  right: 12px;
  width: 24px;
  height: 24px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-small);
  background: var(--surface-sunken);
  color: var(--text-secondary);
  opacity: 0;
  transition: opacity 0.12s ease, background 0.12s ease;
}

.stat:hover .stat-arrow {
  opacity: 1;
}

.stat-arrow:hover {
  background: var(--border-subtle);
  color: var(--text-primary);
}

/* 标签前的圆点 */
.label-dot {
  width: 5px;
  height: 5px;
  flex: none;
  border-radius: 50%;
  background: var(--border-strong);
}

.stat-label .info {
  color: var(--text-tertiary);
  opacity: 0.7;
  flex: none;
}

/* ── 图表（Vento 3 行头部 + MailNex TrendChart 本体）───────────── */
.charts {
  display: grid;
  grid-template-columns: 1.5fr 1fr;
  gap: var(--card-gap);
}

.chart-head {
  margin-bottom: 10px;
}

.chart-title {
  margin: 0;
  font-size: var(--fs-body);
  font-weight: 600;
  color: var(--text-primary);
  letter-spacing: -0.2px;
}

.chart-sub {
  margin: 4px 0 0;
  font-size: var(--fs-small);
  color: var(--text-tertiary);
}

.chart-controls {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-top: 14px;
}

.legend-item {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-small);
  color: var(--text-tertiary);
}

.legend-item b {
  color: var(--text-primary);
  font-weight: 600;
}

/* 图例圆点：蓝=领取，绿=消耗（与 TrendChart 的两条线同色） */
.legend-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex: none;
}

.legend-dot.is-primary {
  background: var(--accent-blue);
}

.legend-dot.is-secondary {
  background: var(--accent-green);
}

/* 分段控件推到最右 */
.seg-pill {
  display: flex;
  margin-left: auto;
  padding: 3px;
  background: var(--surface-subtle);
  border-radius: var(--radius-control);
}

.seg-pill button {
  height: 26px;
  padding: 0 13px;
  border-radius: var(--radius-small);
  font-size: var(--fs-small);
  color: var(--text-tertiary);
  transition: background 0.12s ease, color 0.12s ease, box-shadow 0.12s ease;
}

.seg-pill button:hover:not(.active) {
  color: var(--text-secondary);
}

.seg-pill button.active {
  background: var(--bg-container);
  color: var(--text-primary);
  font-weight: 500;
  box-shadow: var(--shadow-seg);
}

/* 让 TrendChart 的虚线用绿色，与图例一致 */
.chart-card .trend {
  --red: var(--accent-green);
  --red-text: var(--success-text);
  --red-soft: color-mix(in srgb, var(--accent-green) 11%, transparent);
}

.line-chart {
  display: flex;
  gap: 12px;
}

.plot {
  flex: 1;
  min-width: 0;
}

/* ── 类型分布 ─────────────────────────────────────────────── */
.type-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.type-row {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 9px 10px;
  border-radius: var(--radius-control);
  transition: background 0.12s ease;
}

.type-row:hover {
  background: var(--bg-hover);
}

.type-rank {
  width: 21px;
  height: 21px;
  flex: none;
  display: grid;
  place-items: center;
  border-radius: var(--radius-small);
  background: var(--primary);
  color: var(--btn-primary-text);
  font-size: 11px;
  font-weight: 600;
}

.type-info {
  flex: 1;
  min-width: 0;
}

.type-name {
  font-size: 13px;
  font-weight: 500;
}

.type-sub {
  font-size: 10.5px;
  color: var(--text-tertiary);
}

.type-value {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 1px;
}

.type-count {
  font-size: 13px;
  font-weight: 600;
}

.type-pct {
  font-size: 10.5px;
  color: var(--text-tertiary);
}

/* 类型分布底部快览：填补卡片留白 */
.type-summary {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--border-subtle);
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.summary-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: var(--fs-caption);
}

.summary-label {
  color: var(--text-tertiary);
}

.summary-value {
  font-weight: 500;
  color: var(--text-primary);
}

@media (max-width: 1300px) {
  .hero,
  .charts {
    grid-template-columns: 1fr;
  }
  .stats {
    grid-template-columns: repeat(2, 1fr);
  }
}

/* ── 窄屏适配 ─────────────────────────────────────────────── */
@media (max-width: 900px) {
  .charts {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 640px) {
  .stats {
    grid-template-columns: repeat(2, 1fr);
  }
}

@media (max-width: 480px) {
  .stats {
    grid-template-columns: 1fr;
  }

  .chart-head {
    flex-direction: column;
    align-items: flex-start;
    gap: 8px;
  }

  .chart-controls {
    flex-wrap: wrap;
    gap: 8px;
  }

  .seg-pill {
    margin-left: 0;
  }

  .balance-meta {
    grid-template-columns: 1fr;
    gap: 10px;
  }
}
</style>