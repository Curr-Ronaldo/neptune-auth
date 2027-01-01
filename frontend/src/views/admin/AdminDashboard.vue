<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { adminApi } from '../../api/admin'
import TrendChart from '../../components/charts/TrendChart.vue'

interface DailyPoint {
  date: string
  revenue: number
  recharge: number
  registrations: number
  activations: number
  online_peak: number
  online_avg: number
  logins: number
}
interface AgentRank {
  id: number
  username: string
  revenue: number
  cards: number
  users: number
}
interface Overview {
  revenue_total: number
  revenue_today: number
  revenue_yesterday: number
  revenue_month: number
  recharge_total: number
  recharge_today: number
  recharge_month: number
  refund_total: number
  refund_today: number
  refund_month: number
  net_spend_total: number
  net_spend_today: number
  net_spend_month: number
  agents_total: number
  agents_active: number
  agents_banned: number
  agents_today: number
  agents_month: number
  agents_trading_month: number
  balance_pool: number
  cards_total: number
  cards_unused: number
  cards_activated: number
  cards_expired: number
  cards_disabled: number
  cards_today: number
  cards_activated_today: number
  cards_expiring_7d: number
  terminals_total: number
  terminals_active: number
  today_new_terminals: number
  users_total: number
  users_today: number
  users_yesterday: number
  users_month: number
  users_online: number
  users_active: number
  users_expired: number
  users_banned: number
  users_unfunded: number
  users_expiring_7d: number
  users_logged_in_today: number
  online_window_seconds: number
  generated_at: string
  trend: DailyPoint[]
  top_agents: AgentRank[]
  recent_registrations: Array<{ id: number; username: string; create_time: string }>
  recent_batches: Array<{ id: number; agent_name: string; count: number; total_cost: number; create_time: string }>
}

const data = ref<Overview | null>(null)
const loading = ref(true)
const error = ref('')
const lastUpdate = ref('')
const trendRange = ref<'7' | '30'>('30')

const points = computed(() => (data.value?.trend || []).slice(-Number(trendRange.value)))
const labels = computed(() => points.value.map((p) => p.date.slice(5)))
const revenueSeries = computed(() => points.value.map((p) => Number(p.revenue || 0)))
const registrationSeries = computed(() => points.value.map((p) => Number(p.registrations || 0)))
const activationSeries = computed(() => points.value.map((p) => Number(p.activations || 0)))
const cardTotal = computed(() => Number(data.value?.cards_total || 0))
const onlineRate = computed(() => data.value?.users_total ? Math.round((data.value.users_online / data.value.users_total) * 100) : 0)
const registrationTotal = computed(() => points.value.reduce((sum, point) => sum + Number(point.registrations || 0), 0))
const revenueTrendTotal = computed(() => points.value.reduce((sum, point) => sum + Number(point.revenue || 0), 0))
const maxRegistration = computed(() => Math.max(1, ...registrationSeries.value, ...activationSeries.value))
const onlinePeakSeries = computed(() => points.value.map((p) => Number(p.online_peak || 0)))
const onlineAvgSeries = computed(() => points.value.map((p) => Number(p.online_avg || 0)))
const loginSeries = computed(() => points.value.map((p) => Number(p.logins || 0)))
const onlineTrendPeak = computed(() => Math.max(0, ...onlinePeakSeries.value))
const onlineTrendAvg = computed(() => {
  const days = points.value.filter((p) => Number(p.online_peak || 0) > 0)
  return days.length ? Math.round(days.reduce((sum, p) => sum + Number(p.online_avg || 0), 0) / days.length) : 0
})
const onlineExtraRows = computed(() => [{ label: '登录次数', values: loginSeries.value, unit: ' 次' }])

const cardStates = computed(() => [
  { key: 'unused', label: '待售库存', value: data.value?.cards_unused || 0, tone: 'green' },
  { key: 'activated', label: '使用中', value: data.value?.cards_activated || 0, tone: 'blue' },
  { key: 'expired', label: '已到期', value: data.value?.cards_expired || 0, tone: 'gray' },
  { key: 'disabled', label: '已停用', value: data.value?.cards_disabled || 0, tone: 'red' },
])

function money(value?: number | null) {
  if (value === undefined || value === null) return '—'
  return `¥${Number(value).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`
}
function number(value?: number | null) {
  if (value === undefined || value === null) return '—'
  return Math.round(Number(value)).toLocaleString('zh-CN')
}
function ago(value?: string) {
  if (!value) return '—'
  const minutes = Math.max(0, Math.floor((Date.now() - new Date(value).getTime()) / 60000))
  if (minutes < 1) return '刚刚'
  if (minutes < 60) return `${minutes} 分钟前`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return `${hours} 小时前`
  return `${Math.floor(hours / 24)} 天前`
}
function shortDate(value?: string) {
  if (!value) return '—'
  return value.replace('T', ' ').slice(0, 16)
}
function progress(value: number, total: number) {
  return `${total ? Math.min(100, (value / total) * 100) : 0}%`
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    data.value = await adminApi.get<Overview>('/dashboard')
    lastUpdate.value = new Date().toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit', second: '2-digit' })
  } catch (e: any) {
    error.value = e?.message || '读取平台数据失败'
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="admin-page overview-page">
    <header class="a-head overview-head a-rise">
      <div class="a-head-main hero-copy">
        <div class="hero-eyebrow"><span class="hero-pulse"></span> NEPTUNE · OPERATIONS</div>
        <h1 class="a-title">平台总览</h1>
        <p class="hero-sub">经营、增长与服务状态一屏掌握 <span v-if="lastUpdate" class="sync-tag">· 更新于 {{ lastUpdate }}</span></p>
      </div>
      <div class="a-head-actions">
        <span class="window-note">在线口径：{{ data?.online_window_seconds || 90 }} 秒心跳</span>
        <button class="a-btn is-ghost is-sm refresh-button" :disabled="loading" @click="load">
          <svg :class="{ spinning: loading }" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M21 12a9 9 0 1 1-3-6.7L21 8"/><path d="M21 3v5h-5"/></svg>
          刷新数据
        </button>
      </div>
    </header>

    <div v-if="error" class="a-note is-bad a-rise">{{ error }} <button class="retry-link" @click="load">重试</button></div>

    <section class="overview-kpis a-rise" aria-label="核心经营指标">
      <article class="kpi-card kpi-primary">
        <div class="kpi-heading"><span class="kpi-mark mark-blue"></span>本月制卡消耗<span class="kpi-period">自然月</span></div>
        <div v-if="loading" class="a-skeleton kpi-skeleton"></div><strong v-else>{{ money(data?.revenue_month) }}</strong>
        <div class="kpi-foot"><span>累计 {{ money(data?.revenue_total) }}</span><span class="kpi-inline">今日 {{ money(data?.revenue_today) }}</span></div>
        <div class="kpi-accent-line"></div>
      </article>
      <article class="kpi-card">
        <div class="kpi-heading"><span class="kpi-mark mark-green"></span>本月额度发放<span class="kpi-period">充值流水</span></div>
        <div v-if="loading" class="a-skeleton kpi-skeleton"></div><strong v-else>{{ money(data?.recharge_month) }}</strong>
        <div class="kpi-foot"><span>累计 {{ money(data?.recharge_total) }}</span><span class="kpi-inline">今日 {{ money(data?.recharge_today) }}</span></div>
      </article>
      <article class="kpi-card">
        <div class="kpi-heading"><span class="kpi-mark mark-amber"></span>本月作废退回<span class="kpi-period">退款流水</span></div>
        <div v-if="loading" class="a-skeleton kpi-skeleton"></div><strong v-else>{{ money(data?.refund_month) }}</strong>
        <div class="kpi-foot"><span>累计 {{ money(data?.refund_total) }}</span><span class="kpi-inline">今日 {{ money(data?.refund_today) }}</span></div>
      </article>
      <article class="kpi-card">
        <div class="kpi-heading"><span class="kpi-mark mark-violet"></span>代理余额池<span class="kpi-period">当前余额</span></div>
        <div v-if="loading" class="a-skeleton kpi-skeleton"></div><strong v-else>{{ money(data?.balance_pool) }}</strong>
        <div class="kpi-foot"><span>本月净消耗</span><span class="kpi-inline">{{ money(data?.net_spend_month) }}</span></div>
      </article>
    </section>

    <section class="growth-strip a-rise" aria-label="注册及代理增长">
      <div class="growth-intro"><div class="section-kicker">GROWTH</div><h2>增长概况</h2><p>注册、激活与代理拓展</p></div>
      <div class="growth-metric"><span class="growth-icon icon-blue">＋</span><div><span class="metric-label">终端用户</span><strong>{{ number(data?.users_total) }}</strong><small>累计注册</small></div></div>
      <div class="growth-metric"><span class="growth-icon icon-green">↗</span><div><span class="metric-label">今日新增用户</span><strong>{{ number(data?.users_today) }}</strong><small>昨日 {{ number(data?.users_yesterday) }} 人</small></div></div>
      <div class="growth-metric"><span class="growth-icon icon-violet">◎</span><div><span class="metric-label">本月新增用户</span><strong>{{ number(data?.users_month) }}</strong><small>今日激活 {{ number(data?.cards_activated_today) }} 张卡</small></div></div>
      <div class="growth-metric"><span class="growth-icon icon-amber">♙</span><div><span class="metric-label">代理拓展</span><strong>{{ number(data?.agents_month) }}</strong><small>本月新增 · 活跃交易 {{ number(data?.agents_trading_month) }}</small></div></div>
    </section>

    <div class="overview-grid trend-grid-layout">
      <section class="a-panel a-rise chart-panel">
        <div class="a-panel-head chart-head"><div><div class="section-kicker">REVENUE</div><h2 class="a-panel-title">制卡消耗趋势</h2><p class="a-panel-sub">按每日 generate 流水汇总，扣除作废退回前的制卡金额</p></div>
          <div class="segmented"><button v-for="days in ['7','30']" :key="days" :class="{ selected: trendRange === days }" @click="trendRange = days as '7' | '30'">{{ days }} 天</button></div>
        </div>
        <div class="chart-summary"><strong>{{ money(revenueTrendTotal) }}</strong><span>近 {{ trendRange }} 天制卡消耗</span><i></i><span>峰值 {{ money(Math.max(0, ...revenueSeries)) }} / 日</span></div>
        <div v-if="loading" class="chart-placeholder a-skeleton"></div>
        <TrendChart v-else :values="revenueSeries" :labels="labels" :height="206" unit=" 元" primary-label="制卡消耗" tone="blue" force-line />
      </section>
      <section class="a-panel a-rise chart-panel registration-panel">
        <div class="a-panel-head chart-head"><div><div class="section-kicker">ACTIVATION</div><h2 class="a-panel-title">用户注册与激活</h2><p class="a-panel-sub">注册账号数与卡密激活数逐日对照</p></div><router-link to="/admin_panel/users" class="panel-link">用户管理 ↗</router-link></div>
        <div class="chart-summary"><strong>{{ number(registrationTotal) }}</strong><span>近 {{ trendRange }} 天注册</span><i></i><span>本月注册 {{ number(data?.users_month) }}</span></div>
        <div class="bar-chart" role="img" aria-label="每日注册与激活数量">
          <div class="bar-guides"><i></i><i></i><i></i></div>
          <div v-for="(label, index) in labels" :key="label + index" class="bar-column" :title="`${label} 注册 ${registrationSeries[index]} · 激活 ${activationSeries[index]}`">
            <div class="bar-pair"><span class="bar is-registration" :style="{ height: `${Math.max(registrationSeries[index] ? 4 : 0, registrationSeries[index] / maxRegistration * 100)}%` }"></span><span class="bar is-activation" :style="{ height: `${Math.max(activationSeries[index] ? 4 : 0, activationSeries[index] / maxRegistration * 100)}%` }"></span></div>
            <span v-if="index === 0 || index === labels.length - 1 || index % (trendRange === '7' ? 2 : 6) === 0" class="bar-label">{{ label }}</span>
          </div>
        </div>
        <div class="bar-legend"><span><i class="legend-square is-registration"></i>新注册账号</span><span><i class="legend-square is-activation"></i>卡密激活</span></div>
      </section>
    </div>

    <section class="a-panel a-rise chart-panel online-trend-panel">
      <div class="a-panel-head chart-head"><div><div class="section-kicker">ONLINE HISTORY</div><h2 class="a-panel-title">用户在线趋势</h2><p class="a-panel-sub">每 5 分钟采样在线人数，按天统计峰值与平均在线；历史日期由会话活跃与登录记录估算</p></div>
        <div class="segmented"><button v-for="days in ['7','30']" :key="days" :class="{ selected: trendRange === days }" @click="trendRange = days as '7' | '30'">{{ days }} 天</button></div>
      </div>
      <div class="chart-summary"><strong>{{ number(data?.users_online) }}</strong><span>当前在线</span><i></i><span>近 {{ trendRange }} 天峰值 {{ number(onlineTrendPeak) }} 人</span><i></i><span>平均在线 {{ number(onlineTrendAvg) }} 人</span></div>
      <div v-if="loading" class="chart-placeholder a-skeleton"></div>
      <TrendChart v-else :values="onlinePeakSeries" :labels="labels" :secondary="onlineAvgSeries" :extra-rows="onlineExtraRows" :height="206" unit=" 人" primary-label="峰值在线" secondary-label="平均在线" tone="blue" />
    </section>

    <div class="overview-grid operations-grid">
      <section class="a-panel a-rise online-panel">
        <div class="a-panel-head"><div><div class="section-kicker">LIVE USERS</div><h2 class="a-panel-title">在线与用户状态</h2><p class="a-panel-sub">心跳窗口内的活跃账号及服务健康度</p></div><span class="online-pill"><i></i>{{ number(data?.users_online) }} 在线</span></div>
        <div class="online-feature"><div class="online-donut" :style="{ '--online-rate': `${onlineRate}%` }"><div><strong>{{ onlineRate }}<small>%</small></strong><span>在线率</span></div></div><div class="online-stats"><div><span class="legend-square is-online"></span><span>当前在线</span><strong>{{ number(data?.users_online) }}</strong></div><div><span class="legend-square is-away"></span><span>其他账号</span><strong>{{ number(Math.max(0, (data?.users_total || 0) - (data?.users_online || 0))) }}</strong></div><div><span class="online-caption">心跳窗口</span><strong>{{ data?.online_window_seconds || 90 }} 秒</strong></div></div></div>
        <div class="status-list">
          <div class="status-row"><span class="status-dot is-green"></span><span>有效账号</span><strong>{{ number(data?.users_active) }}</strong><div class="status-track"><i class="is-green" :style="{ width: progress(data?.users_active || 0, data?.users_total || 0) }"></i></div></div>
          <div class="status-row"><span class="status-dot is-amber"></span><span>7 天内到期</span><strong>{{ number(data?.users_expiring_7d) }}</strong><router-link to="/admin_panel/users" class="inline-link">查看</router-link></div>
          <div class="status-row"><span class="status-dot is-gray"></span><span>已过期</span><strong>{{ number(data?.users_expired) }}</strong><div class="status-track"><i class="is-gray" :style="{ width: progress(data?.users_expired || 0, data?.users_total || 0) }"></i></div></div>
          <div class="status-row"><span class="status-dot is-red"></span><span>已封停 / 无有效期</span><strong>{{ number((data?.users_banned || 0) + (data?.users_unfunded || 0)) }}</strong><small>封停 {{ number(data?.users_banned) }} · 未开通 {{ number(data?.users_unfunded) }}</small></div>
        </div>
        <div class="online-footer"><span>今日登录 {{ number(data?.users_logged_in_today) }}</span><span>今日激活终端 {{ number(data?.today_new_terminals) }}</span><span>有效终端 {{ number(data?.terminals_active) }}</span></div>
      </section>

      <section class="a-panel a-rise agent-panel">
        <div class="a-panel-head"><div><div class="section-kicker">AGENT NETWORK</div><h2 class="a-panel-title">代理网络</h2><p class="a-panel-sub">交易贡献与代理状态一览</p></div><router-link to="/admin_panel/agents" class="panel-link">管理代理 ↗</router-link></div>
        <div class="agent-summary"><div><span>代理总数</span><strong>{{ number(data?.agents_total) }}</strong></div><div><span>已启用</span><strong class="text-green">{{ number(data?.agents_active) }}</strong></div><div><span>本月有交易</span><strong>{{ number(data?.agents_trading_month) }}</strong></div><div><span>余额池</span><strong>{{ money(data?.balance_pool) }}</strong></div></div>
        <div class="rank-heading"><span>本月消耗排行</span><span>制卡消耗 / 张数</span></div>
        <div v-if="!data?.top_agents?.length" class="rank-empty">本月暂无制卡流水</div>
        <div v-else class="agent-ranking"><div v-for="(agent, index) in data.top_agents" :key="agent.id" class="rank-row"><span class="rank-index" :class="{ 'is-top': index < 3 }">{{ String(index + 1).padStart(2, '0') }}</span><span class="rank-name">{{ agent.username }}</span><span class="rank-detail">{{ number(agent.cards) }} 张 · {{ number(agent.users) }} 用户</span><strong>{{ money(agent.revenue) }}</strong></div></div>
        <div class="agent-footer"><span>本月新增代理 {{ number(data?.agents_month) }}</span><span>今日新增 {{ number(data?.agents_today) }}</span><span>停用 {{ number(data?.agents_banned) }}</span></div>
      </section>

      <section class="a-panel a-rise inventory-panel">
        <div class="a-panel-head"><div><div class="section-kicker">CARD INVENTORY</div><h2 class="a-panel-title">卡密与库存</h2><p class="a-panel-sub">制卡供给、激活转化与临期预警</p></div><router-link to="/admin_panel/cards" class="panel-link">查看卡密 ↗</router-link></div>
        <div class="inventory-total"><strong>{{ number(cardTotal) }}</strong><span>卡密总量</span><span class="inventory-month">今日新增 {{ number(data?.cards_today) }} 张</span></div>
        <div class="inventory-bar"><i v-for="state in cardStates" :key="state.key" :class="`tone-${state.tone}`" :style="{ width: progress(state.value, cardTotal) }"></i></div>
        <div class="inventory-legend"><div v-for="state in cardStates" :key="state.key"><i :class="`tone-${state.tone}`"></i><span>{{ state.label }}</span><strong>{{ number(state.value) }}</strong></div></div>
        <div class="inventory-alert"><span class="alert-icon">!</span><span><strong>{{ number(data?.cards_expiring_7d) }}</strong> 张卡密将在 7 天内到期</span><router-link to="/admin_panel/cards" class="inline-link">检查库存</router-link></div>
      </section>
    </div>

    <div class="overview-grid activity-grid">
      <section class="a-panel a-rise activity-panel">
        <div class="a-panel-head"><div><div class="section-kicker">LATEST SIGNUPS</div><h2 class="a-panel-title">最近注册</h2></div><router-link to="/admin_panel/users" class="panel-link">全部用户 ↗</router-link></div>
        <div v-if="!data?.recent_registrations?.length" class="activity-empty">暂无新注册用户</div>
        <div v-else class="activity-list"><div v-for="user in data.recent_registrations" :key="user.id" class="activity-row"><span class="activity-avatar">{{ user.username.slice(0, 1).toUpperCase() }}</span><span class="activity-name">{{ user.username }}<small>用户 #{{ user.id }}</small></span><span class="activity-time">{{ ago(user.create_time) }}<small>{{ shortDate(user.create_time) }}</small></span></div></div>
      </section>
      <section class="a-panel a-rise activity-panel">
        <div class="a-panel-head"><div><div class="section-kicker">LATEST BATCHES</div><h2 class="a-panel-title">最近制卡</h2></div><router-link to="/admin_panel/batches" class="panel-link">全部批次 ↗</router-link></div>
        <div v-if="!data?.recent_batches?.length" class="activity-empty">暂无制卡批次</div>
        <div v-else class="activity-list"><div v-for="batch in data.recent_batches" :key="batch.id" class="activity-row"><span class="batch-icon">▤</span><span class="activity-name">{{ batch.agent_name || '平台' }}<small>批次 #{{ batch.id }} · {{ number(batch.count) }} 张</small></span><span class="activity-time">{{ money(batch.total_cost) }}<small>{{ ago(batch.create_time) }}</small></span></div></div>
      </section>
    </div>

    <footer class="overview-footnote"><span>数据更新于 {{ lastUpdate || '—' }}</span><span>金额按代理余额流水汇总 · 用户在线状态依据最近心跳判定</span></footer>
  </div>
</template>

<style scoped>
.overview-page { --ov-blue: var(--info); --ov-green: var(--success-text); --ov-amber: var(--warning-text); }
.overview-head { align-items: flex-end; margin-bottom: 20px; }
.eyebrow, .section-kicker { color: var(--a-ink-4); font: 600 9px/1.4 var(--font-mono); letter-spacing: .13em; }
.eyebrow { display: flex; align-items: center; gap: 7px; margin-bottom: 5px; color: var(--info-text); }
.live-dot, .online-pill i { width: 6px; height: 6px; border-radius: 50%; background: var(--success); box-shadow: 0 0 0 3px var(--surface-tint-success); }
.overview-head .a-title { font-size: 24px; letter-spacing: -.5px; }
.overview-head .a-sub { margin-top: 3px; }
.window-note { color: var(--a-ink-4); font-size: 10.5px; }
.refresh-button { height: 31px; padding: 0 11px; border-color: var(--a-line); }
.spinning { animation: spin 1s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }
.retry-link { margin-left: 8px; color: var(--info-text); text-decoration: underline; }

.overview-kpis { display: grid; grid-template-columns: repeat(4,minmax(0,1fr)); gap: 11px; margin-bottom: 12px; }
.kpi-card { position: relative; overflow: hidden; min-width: 0; padding: 15px 16px 13px; border: 1px solid var(--a-line); border-radius: var(--radius-card); background: var(--a-surface); transition: border-color var(--a-dur-2) var(--a-ease), transform var(--a-dur-2) var(--a-ease); }
.kpi-card:hover { border-color: var(--a-line-strong); transform: translateY(-1px); }
.kpi-primary { border-color: var(--border-info); background: linear-gradient(135deg,var(--surface-tint-info),var(--a-surface) 68%); }
.kpi-heading { display: flex; align-items: center; gap: 7px; color: var(--a-ink-3); font-size: 11px; font-weight: 550; }
.kpi-mark { width: 7px; height: 7px; border-radius: 2px; }
.mark-blue { background: var(--info); }.mark-green { background: var(--success); }.mark-amber { background: var(--warning); }.mark-violet { background: #8b78d6; }
.kpi-period { margin-left: auto; padding: 2px 6px; border: 1px solid var(--a-line-faint); border-radius: 4px; color: var(--a-ink-4); font-size: 9px; font-weight: 450; }
.kpi-card > strong { display: block; margin-top: 10px; color: var(--a-ink); font-size: clamp(20px,2vw,27px); font-weight: 640; line-height: 1.2; letter-spacing: -.8px; font-variant-numeric: tabular-nums; }
.kpi-skeleton { width: 145px; height: 25px; margin-top: 10px; }
.kpi-foot { display: flex; justify-content: space-between; gap: 6px; margin-top: 10px; color: var(--a-ink-4); font-size: 10px; }
.kpi-inline { color: var(--a-ink-2); font-variant-numeric: tabular-nums; }
.kpi-accent-line { position: absolute; right: 0; bottom: 0; left: 0; height: 2px; background: linear-gradient(90deg,var(--info),transparent 85%); opacity: .7; }

.growth-strip { display: grid; grid-template-columns: 1.05fr repeat(4,minmax(0,1fr)); align-items: center; gap: 8px; margin-bottom: 13px; padding: 14px 16px; border: 1px solid var(--a-line); border-radius: var(--radius-card); background: var(--a-surface); }
.growth-intro h2 { margin: 2px 0 1px; font-size: 14px; font-weight: 600; }
.growth-intro p { margin: 0; color: var(--a-ink-4); font-size: 10px; }
.growth-metric { display: flex; align-items: center; gap: 9px; min-width: 0; padding-left: 14px; border-left: 1px solid var(--a-line-faint); }
.growth-icon { display: grid; flex: none; width: 30px; height: 30px; place-items: center; border-radius: 8px; font-size: 16px; font-weight: 600; }
.icon-blue { background: var(--surface-tint-info); color: var(--info-text); }.icon-green { background: var(--surface-tint-success); color: var(--success-text); }.icon-violet { background: rgba(139,120,214,.12); color: #826ccf; }.icon-amber { background: var(--surface-tint-warning); color: var(--warning-text); }
.growth-metric > div { display: grid; min-width: 0; grid-template-columns: 1fr auto; align-items: baseline; column-gap: 7px; }
.metric-label { grid-column: 1/-1; overflow: hidden; color: var(--a-ink-4); font-size: 10px; text-overflow: ellipsis; white-space: nowrap; }
.growth-metric strong { font-size: 18px; line-height: 1.35; font-weight: 620; font-variant-numeric: tabular-nums; }
.growth-metric small { grid-column: 1/-1; overflow: hidden; color: var(--a-ink-4); font-size: 9px; text-overflow: ellipsis; white-space: nowrap; }

.overview-grid { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: 12px; margin-bottom: 12px; }
.trend-grid-layout { grid-template-columns: 1.08fr .92fr; }
.chart-panel { min-width: 0; overflow: hidden; }
.online-trend-panel { margin-bottom: 12px; }
.chart-head { align-items: flex-start; min-height: 68px; }
.chart-head .a-panel-title, .a-panel-head .a-panel-title { margin-top: 2px; }
.chart-head .a-panel-sub { font-size: 10px; }
.segmented { display: inline-flex; flex: none; padding: 2px; border: 1px solid var(--a-line-faint); border-radius: 6px; background: var(--a-bg-subtle); }
.segmented button { padding: 4px 8px; border-radius: 4px; color: var(--a-ink-4); font-size: 10px; }
.segmented button.selected { background: var(--a-surface); color: var(--a-ink); box-shadow: 0 1px 2px rgba(0,0,0,.08); }
.chart-summary { display: flex; align-items: baseline; gap: 8px; padding: 12px 18px 0; color: var(--a-ink-4); font-size: 10px; }
.chart-summary strong { color: var(--a-ink); font-size: 18px; font-weight: 620; letter-spacing: -.4px; font-variant-numeric: tabular-nums; }
.chart-summary i { width: 3px; height: 3px; margin: 0 2px; border-radius: 50%; background: var(--a-ink-4); }
.chart-panel :deep(.trend-stop) { stop-color: #fff; stop-opacity: 0; }
.chart-panel :deep(.trend) { padding: 0 12px 8px; background: transparent; }
.chart-placeholder { height: 205px; margin: 8px 18px 16px; }
.panel-link { flex: none; color: var(--info-text); font-size: 10.5px; }
.panel-link:hover, .inline-link:hover { text-decoration: underline; }
.bar-chart { position: relative; display: flex; align-items: stretch; height: 160px; margin: 7px 18px 0; padding-bottom: 20px; }
.bar-guides { position: absolute; inset: 0 0 20px; display: flex; flex-direction: column; justify-content: space-between; pointer-events: none; }
.bar-guides i { border-top: 1px dashed var(--a-line-faint); }
.bar-column { position: relative; z-index: 1; display: flex; flex: 1; min-width: 0; align-items: stretch; justify-content: center; }
.bar-pair { display: flex; align-items: flex-end; justify-content: center; gap: 2px; width: 100%; padding: 0 1px 20px; }
.bar { width: min(7px,35%); min-height: 0; border-radius: 2px 2px 0 0; opacity: .88; align-self: flex-end; }
.bar.is-registration { background: var(--info); }.bar.is-activation { background: var(--success); }
.bar-label { position: absolute; bottom: 0; color: var(--a-ink-4); font-size: 8.5px; white-space: nowrap; }
.bar-legend { display: flex; gap: 16px; padding: 1px 18px 15px; color: var(--a-ink-3); font-size: 10px; }
.bar-legend span { display: inline-flex; align-items: center; gap: 6px; }
.legend-square { width: 7px; height: 7px; border-radius: 2px; background: var(--info); }.legend-square.is-registration { background: var(--info); }.legend-square.is-activation { background: var(--success); }

.operations-grid { grid-template-columns: 1.05fr 1fr .95fr; align-items: stretch; }
.operations-grid > .a-panel { min-width: 0; }
.online-pill { display: inline-flex; flex: none; align-items: center; gap: 7px; padding: 5px 8px; border: 1px solid var(--border-success); border-radius: 99px; background: var(--surface-tint-success); color: var(--success-text); font-size: 10px; font-weight: 550; }
.online-pill i { width: 5px; height: 5px; box-shadow: none; }
.online-feature { display: flex; align-items: center; gap: clamp(15px,3vw,30px); padding: 18px; border-bottom: 1px solid var(--a-line-faint); }
.online-donut { display: grid; flex: none; width: 104px; height: 104px; place-items: center; border-radius: 50%; background: conic-gradient(var(--success) var(--online-rate),var(--a-bg-subtle) 0); }
.online-donut > div { display: grid; width: 80px; height: 80px; align-content: center; justify-items: center; border: 1px solid var(--a-line-faint); border-radius: 50%; background: var(--a-surface); }
.online-donut strong { font-size: 23px; font-weight: 650; line-height: 1.2; letter-spacing: -1px; }.online-donut strong small { font-size: 11px; letter-spacing: 0; }.online-donut span { color: var(--a-ink-4); font-size: 9px; }
.online-stats { display: grid; flex: 1; gap: 9px; min-width: 0; }
.online-stats > div { display: grid; grid-template-columns: 8px 1fr auto; align-items: center; gap: 7px; color: var(--a-ink-3); font-size: 10px; }
.online-stats strong { color: var(--a-ink); font-size: 11px; font-weight: 600; font-variant-numeric: tabular-nums; }.online-stats .is-online { background: var(--success); }.online-stats .is-away { background: var(--border-strong); }.online-caption { grid-column: 1/3; padding-left: 15px; }
.status-list { padding: 7px 18px 9px; }
.status-row { display: grid; grid-template-columns: 8px minmax(78px,1fr) auto minmax(28px,.65fr); align-items: center; gap: 7px; min-height: 30px; color: var(--a-ink-3); font-size: 10px; }
.status-row strong { color: var(--a-ink); font-size: 10.5px; font-weight: 600; font-variant-numeric: tabular-nums; }.status-row small { grid-column: 4; color: var(--a-ink-4); font-size: 8px; text-align: right; white-space: nowrap; }
.status-dot { width: 6px; height: 6px; border-radius: 50%; }.status-dot.is-green { background: var(--success); }.status-dot.is-amber { background: var(--warning); }.status-dot.is-gray { background: var(--neutral); }.status-dot.is-red { background: var(--danger); }
.status-track { height: 4px; overflow: hidden; border-radius: 99px; background: var(--a-bg-subtle); }.status-track i { display: block; height: 100%; border-radius: inherit; }.status-track i.is-green { background: var(--success); }.status-track i.is-gray { background: var(--neutral); }
.inline-link { color: var(--info-text); font-size: 9px; text-align: right; }
.online-footer, .agent-footer { display: flex; flex-wrap: wrap; justify-content: space-between; gap: 5px 10px; padding: 10px 14px; border-top: 1px solid var(--a-line-faint); color: var(--a-ink-4); font-size: 9px; }
.agent-summary { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: 0; margin: 12px 15px 15px; overflow: hidden; border: 1px solid var(--a-line-faint); border-radius: 7px; background: var(--a-line-faint); }
.agent-summary > div { display: flex; align-items: baseline; justify-content: space-between; gap: 6px; padding: 8px 10px; background: var(--a-surface); }.agent-summary > div:nth-child(odd) { border-right: 1px solid var(--a-line-faint); }.agent-summary > div:nth-child(-n+2) { border-bottom: 1px solid var(--a-line-faint); }
.agent-summary span { overflow: hidden; color: var(--a-ink-4); font-size: 9px; text-overflow: ellipsis; white-space: nowrap; }.agent-summary strong { color: var(--a-ink); font-size: 11px; font-weight: 600; white-space: nowrap; font-variant-numeric: tabular-nums; }.agent-summary .text-green { color: var(--success-text); }
.rank-heading { display: flex; justify-content: space-between; padding: 0 15px 7px; color: var(--a-ink-4); font-size: 9px; }.agent-ranking { padding: 0 15px 7px; }.rank-row { display: grid; grid-template-columns: 25px minmax(65px,1fr) minmax(90px,1.1fr) auto; align-items: center; gap: 7px; min-height: 34px; border-top: 1px solid var(--a-line-faint); }.rank-index { color: var(--a-ink-4); font: 500 9px var(--font-mono); }.rank-index.is-top { color: var(--info-text); }.rank-name { overflow: hidden; color: var(--a-ink-2); font-size: 10px; text-overflow: ellipsis; white-space: nowrap; }.rank-detail { color: var(--a-ink-4); font-size: 8.5px; white-space: nowrap; }.rank-row > strong { color: var(--a-ink); font-size: 10px; font-weight: 600; text-align: right; white-space: nowrap; font-variant-numeric: tabular-nums; }.rank-empty { padding: 18px 15px; color: var(--a-ink-4); font-size: 10px; text-align: center; }
.inventory-total { display: flex; align-items: baseline; gap: 7px; padding: 16px 16px 11px; }.inventory-total strong { font-size: 24px; font-weight: 630; letter-spacing: -.6px; }.inventory-total > span { color: var(--a-ink-4); font-size: 10px; }.inventory-total .inventory-month { margin-left: auto; color: var(--info-text); font-size: 9px; }
.inventory-bar { display: flex; gap: 2px; height: 7px; margin: 0 16px; overflow: hidden; border-radius: 99px; background: var(--a-bg-subtle); }.inventory-bar i { min-width: 0; border-radius: inherit; }.tone-green { background: var(--success); }.tone-blue { background: var(--info); }.tone-gray { background: var(--neutral); }.tone-red { background: var(--danger); }
.inventory-legend { display: grid; grid-template-columns: 1fr 1fr; gap: 13px 8px; padding: 17px 16px 16px; }.inventory-legend > div { display: grid; grid-template-columns: 7px 1fr auto; align-items: center; gap: 7px; }.inventory-legend i { width: 7px; height: 7px; border-radius: 2px; }.inventory-legend span { color: var(--a-ink-3); font-size: 9px; }.inventory-legend strong { color: var(--a-ink); font-size: 10px; font-weight: 600; }
.inventory-alert { display: flex; align-items: center; gap: 8px; margin: 0 14px 13px; padding: 9px; border: 1px solid var(--border-warning); border-radius: 6px; background: var(--surface-tint-warning); color: var(--a-ink-3); font-size: 9px; }.inventory-alert strong { color: var(--warning-text); }.inventory-alert .inline-link { margin-left: auto; white-space: nowrap; }.alert-icon { display: grid; flex: none; width: 16px; height: 16px; place-items: center; border: 1px solid var(--border-warning); border-radius: 50%; color: var(--warning-text); font-size: 10px; font-weight: 700; }

.activity-grid { grid-template-columns: 1fr 1fr; }.activity-panel { min-width: 0; }.activity-list { padding: 1px 16px 6px; }.activity-row { display: flex; align-items: center; gap: 9px; min-height: 48px; border-bottom: 1px solid var(--a-line-faint); }.activity-row:last-child { border-bottom: 0; }.activity-avatar, .batch-icon { display: grid; flex: none; width: 28px; height: 28px; place-items: center; border: 1px solid var(--border-info); border-radius: 8px; background: var(--surface-tint-info); color: var(--info-text); font-size: 11px; font-weight: 600; }.batch-icon { border-color: var(--a-line-faint); background: var(--a-bg-subtle); color: var(--a-ink-3); font-size: 14px; }
.activity-name { display: grid; flex: 1; min-width: 0; color: var(--a-ink-2); font-size: 10.5px; font-weight: 550; }.activity-name small, .activity-time small { margin-top: 2px; color: var(--a-ink-4); font-size: 9px; font-weight: 400; }.activity-time { display: grid; flex: none; color: var(--a-ink-3); font-size: 9px; text-align: right; }.activity-empty { padding: 26px 14px; color: var(--a-ink-4); font-size: 10px; text-align: center; }.overview-footnote { display: flex; justify-content: space-between; gap: 10px; padding: 0 2px 7px; color: var(--a-ink-4); font-size: 9px; }

@media (max-width: 1180px) { .operations-grid { grid-template-columns: repeat(2,minmax(0,1fr)); }.inventory-panel { grid-column: 1/-1; }.inventory-legend { grid-template-columns: repeat(4,minmax(0,1fr)); }.growth-strip { grid-template-columns: repeat(4,minmax(0,1fr)); }.growth-intro { grid-column: 1/-1; padding-bottom: 7px; border-bottom: 1px solid var(--a-line-faint); }.growth-intro p { display: inline; margin-left: 8px; } }
@media (max-width: 820px) { .overview-kpis { grid-template-columns: repeat(2,minmax(0,1fr)); }.trend-grid-layout { grid-template-columns: 1fr; }.growth-strip { grid-template-columns: repeat(2,minmax(0,1fr)); }.growth-metric:nth-child(4) { border-left: 0; }.overview-head { align-items: flex-start; }.overview-head .a-head-actions { flex-direction: column-reverse; align-items: flex-end; } }
@media (max-width: 600px) { .overview-kpis { gap: 7px; }.kpi-card { padding: 12px 11px; }.kpi-card > strong { font-size: 20px; }.kpi-foot { flex-direction: column; gap: 2px; }.growth-strip { gap: 10px 4px; padding: 12px 10px; }.growth-metric { padding-left: 8px; gap: 6px; }.growth-icon { width: 25px; height: 25px; }.growth-metric strong { font-size: 15px; }.operations-grid, .activity-grid { grid-template-columns: 1fr; }.inventory-panel { grid-column: auto; }.inventory-legend { grid-template-columns: 1fr 1fr; }.overview-head .a-head-actions { gap: 5px; }.window-note { display: none; }.overview-footnote { flex-direction: column; gap: 3px; }.rank-row { grid-template-columns: 22px minmax(55px,1fr) minmax(75px,1fr) auto; gap: 5px; }.rank-detail { font-size: 8px; } }
</style>
