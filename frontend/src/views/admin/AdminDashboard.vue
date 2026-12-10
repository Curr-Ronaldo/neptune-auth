<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { adminApi } from '../../api/admin'

interface Overview {
  revenue_total: number
  revenue_today: number
  revenue_month: number
  agents_total: number
  agents_active: number
  agents_banned: number
  balance_pool: number
  cards_total: number
  cards_unused: number
  cards_activated: number
  cards_expired: number
  terminals_total: number
  terminals_active: number
  today_new_terminals: number
}

const data = ref<Overview | null>(null)
const loading = ref(true)
const error = ref('')
const lastUpdate = ref('')

/* 最近动态 */
const recentExtends = ref<any[]>([])
const recentBatches = ref<any[]>([])

const timeline = computed(() => {
  const out: any[] = []
  for (const e of recentExtends.value.slice(0, 4)) {
    out.push({
      kind: 'extend',
      at: e.create_time,
      title: `批量加时 ${e.add_mode === 'percent' ? e.add_percent + '%' : '+' + e.add_days + ' 天'}`,
      desc: `${e.affected_cards} 张卡 · ${e.reason}`,
    })
  }
  for (const b of recentBatches.value.slice(0, 4)) {
    out.push({
      kind: 'batch',
      at: b.create_time,
      title: `${b.agent_name} 生成 ${b.count} 张`,
      desc: `${b.duration_days} 天 · ¥${Number(b.total_cost || 0).toFixed(2)}`,
    })
  }
  return out
    .filter((x) => x.at)
    .sort((a, b) => new Date(b.at).getTime() - new Date(a.at).getTime())
    .slice(0, 6)
})

function ago(s?: string) {
  if (!s) return ''
  const diff = Date.now() - new Date(s).getTime()
  const m = Math.floor(diff / 60000)
  if (m < 1) return '刚刚'
  if (m < 60) return m + ' 分钟前'
  const h = Math.floor(m / 60)
  if (h < 24) return h + ' 小时前'
  return Math.floor(h / 24) + ' 天前'
}

/* 数字滚动动画 */
const displayed = ref<Record<string, number>>({
  revenue_total: 0, revenue_today: 0, revenue_month: 0, balance_pool: 0,
  agents_total: 0, cards_total: 0, terminals_active: 0,
})

function animateNumber(key: string, target: number, dur = 620) {
  const from = displayed.value[key] || 0
  if (from === target || !Number.isFinite(target)) {
    displayed.value[key] = target
    return
  }
  // Codex：不做数字滚动动画
  displayed.value[key] = target
  return
  /* eslint-disable no-unreachable */
  const t0 = performance.now()
  const tick = (t: number) => {
    const p = Math.min(1, (t - t0) / dur)
    const eased = 1 - Math.pow(1 - p, 3)
    displayed.value[key] = from + (target - from) * eased
    if (p < 1) requestAnimationFrame(tick)
    else displayed.value[key] = target
  }
  requestAnimationFrame(tick)
}

const todayGrowth = computed(() => {
  if (!data.value || !data.value.today_new_terminals) return null
  return data.value.today_new_terminals
})

const stockRate = computed(() => {
  if (!data.value || !data.value.cards_total) return 0
  return Math.round((data.value.cards_unused / data.value.cards_total) * 100)
})

function money(n: number | undefined | null) {
  if (n === undefined || n === null) return '—'
  return '¥' + Number(n).toFixed(2)
}
function int(n: number | undefined | null) {
  if (n === undefined || n === null) return '—'
  return Math.round(Number(n)).toLocaleString('zh-CN')
}
function anim(key: string, n?: number | null) {
  const v = displayed.value[key]
  if (key.includes('revenue') || key === 'balance_pool') return '¥' + (v || 0).toFixed(2)
  return Math.round(v || 0).toLocaleString('zh-CN')
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const r = await adminApi.get<Overview>('/dashboard')
    data.value = r
    lastUpdate.value = new Date().toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
    ;['revenue_total', 'revenue_today', 'revenue_month', 'balance_pool',
      'agents_total', 'cards_total', 'terminals_active'].forEach((k) => {
      animateNumber(k, Number((r as any)[k] || 0))
    })
    // 最近动态（失败不影响主数据）
    try {
      const [ext, bat] = await Promise.all([
        adminApi.get<any>('/extend/logs?page=1&page_size=5'),
        adminApi.get<any>('/batches?page=1&page_size=5'),
      ])
      recentExtends.value = ext.items || []
      recentBatches.value = bat.items || []
    } catch {
      recentExtends.value = []
      recentBatches.value = []
    }
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="admin-page">
    <!-- 页头 -->
    <header class="a-head a-rise">
      <div class="a-head-main">
        <h1 class="a-title">平台总览</h1>
        <p class="a-sub">
          全平台经营数据
          <span v-if="lastUpdate" class="sync-tag">· 更新于 {{ lastUpdate }}</span>
        </p>
      </div>
      <div class="a-head-actions">
        <button class="a-btn is-ghost is-sm" :disabled="loading" @click="load">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 12a9 9 0 1 1-3-6.7L21 8" /><path d="M21 3v5h-5" />
          </svg>
          刷新
        </button>
      </div>
    </header>

    <div v-if="error" class="a-note is-bad a-rise">
      <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
           stroke-width="2" stroke-linecap="round" style="flex-shrink:0;margin-top:1px">
        <circle cx="12" cy="12" r="9" /><path d="M12 8v4M12 16h.01" />
      </svg>
      {{ error }}
    </div>

    <!-- 收入区 -->
    <section class="rev-grid a-rise">
      <div class="a-stat is-accent">
        <div class="a-stat-label">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 2v20M17 6H9.5a3.5 3.5 0 0 0 0 7h5a3.5 3.5 0 0 1 0 7H6" />
          </svg>
          累计收入
        </div>
        <div class="a-stat-value">
          <span v-if="loading" class="a-skeleton" style="display:inline-block;width:110px;height:26px"></span>
          <template v-else>{{ anim('revenue_total', data?.revenue_total) }}</template>
        </div>
        <div class="a-stat-foot">全平台历史总计</div>
      </div>

      <div class="a-stat">
        <div class="a-stat-label">今日收入</div>
        <div class="a-stat-value">
          <span v-if="loading" class="a-skeleton" style="display:inline-block;width:90px;height:26px"></span>
          <template v-else>{{ anim('revenue_today', data?.revenue_today) }}</template>
        </div>
        <div class="a-stat-foot">
          <span v-if="todayGrowth" class="a-stat-trend up">
            <svg width="10" height="10" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round">
              <path d="m6 15 6-6 6 6" />
            </svg>
            +{{ todayGrowth }} 新终端
          </span>
          <span v-else>今日暂无新增</span>
        </div>
      </div>

      <div class="a-stat">
        <div class="a-stat-label">本月收入</div>
        <div class="a-stat-value">
          <span v-if="loading" class="a-skeleton" style="display:inline-block;width:90px;height:26px"></span>
          <template v-else>{{ anim('revenue_month', data?.revenue_month) }}</template>
        </div>
        <div class="a-stat-foot">自然月累计</div>
      </div>

      <div class="a-stat">
        <div class="a-stat-label">
          代理余额总池
          <span class="pool-hint">平台待兑付</span>
        </div>
        <div class="a-stat-value">
          <span v-if="loading" class="a-skeleton" style="display:inline-block;width:90px;height:26px"></span>
          <template v-else>{{ anim('balance_pool', data?.balance_pool) }}</template>
        </div>
        <div class="a-stat-foot">所有代理余额之和</div>
      </div>
    </section>

    <!-- 主体两栏 -->
    <div class="main-grid">
      <!-- 左：库存水位 -->
      <section class="a-panel a-rise">
        <div class="a-panel-head">
          <div>
            <h2 class="a-panel-title">卡密库存水位</h2>
            <p class="a-panel-sub">未使用占比 {{ stockRate }}%</p>
          </div>
          <span class="a-badge" :class="stockRate > 30 ? 'is-ok' : 'is-warn'">
            {{ stockRate > 30 ? '库存充足' : '库存偏低' }}
          </span>
        </div>
        <div class="a-panel-body">
          <!-- 水位条 -->
          <div class="gauge">
            <div class="gauge-bar">
              <div class="gauge-seg is-unused" :style="{ width: (data?.cards_unused || 0) / Math.max(1, data?.cards_total || 1) * 100 + '%' }"></div>
              <div class="gauge-seg is-active" :style="{ width: (data?.cards_activated || 0) / Math.max(1, data?.cards_total || 1) * 100 + '%' }"></div>
              <div class="gauge-seg is-expired" :style="{ width: (data?.cards_expired || 0) / Math.max(1, data?.cards_total || 1) * 100 + '%' }"></div>
            </div>
            <div class="gauge-legend">
              <span><i class="dot is-unused"></i>未使用 {{ int(data?.cards_unused) }}</span>
              <span><i class="dot is-active"></i>生效中 {{ int(data?.cards_activated) }}</span>
              <span><i class="dot is-expired"></i>已过期 {{ int(data?.cards_expired) }}</span>
            </div>
          </div>

          <!-- 三格数字 -->
          <div class="mini-grid">
            <div class="mini-cell">
              <div class="mini-label">代理总数</div>
              <div class="mini-value">{{ int(data?.agents_total) }}</div>
              <div class="mini-foot">
                <span class="ok">{{ int(data?.agents_active) }} 启用</span>
                <span v-if="data?.agents_banned" class="bad">/ {{ int(data.agents_banned) }} 停用</span>
              </div>
            </div>
            <div class="mini-cell">
              <div class="mini-label">卡密总量</div>
              <div class="mini-value">{{ int(data?.cards_total) }}</div>
              <div class="mini-foot">全平台</div>
            </div>
            <div class="mini-cell">
              <div class="mini-label">有效终端</div>
              <div class="mini-value">{{ int(data?.terminals_active) }}</div>
              <div class="mini-foot">累计 {{ int(data?.terminals_total) }}</div>
            </div>
          </div>
        </div>
      </section>

      <!-- 右：快捷入口 -->
      <section class="a-panel a-rise">
        <div class="a-panel-head">
          <div>
            <h2 class="a-panel-title">快捷操作</h2>
            <p class="a-panel-sub">高频动作一键直达</p>
          </div>
        </div>
        <div class="a-panel-body">
          <div class="quick-grid">
            <router-link to="/admin_panel/agents" class="quick-card">
              <span class="quick-icon is-ink">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                     stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2" />
                  <circle cx="12" cy="7" r="4" />
                </svg>
              </span>
              <span class="quick-text">
                <b>新增代理</b>
                <small>创建账号 + 设折扣</small>
              </span>
            </router-link>

            <router-link to="/admin_panel/extend" class="quick-card">
              <span class="quick-icon is-blue">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                     stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <circle cx="12" cy="12" r="9" /><path d="M12 7v5l3 2" />
                </svg>
              </span>
              <span class="quick-text">
                <b>批量加时</b>
                <small>补偿 / 延时</small>
              </span>
            </router-link>

            <router-link to="/admin_panel/recharge-codes" class="quick-card">
              <span class="quick-icon is-green">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                     stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M3 8a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2 2 2 0 0 0 0 4 2 2 0 0 0 0 4 2 2 0 0 1-2 2H5a2 2 0 0 1-2-2 2 2 0 0 0 0-4 2 2 0 0 0 0-4z" />
                  <path d="M13 6v2M13 11v2M13 16v2" />
                </svg>
              </span>
              <span class="quick-text">
                <b>生成充值码</b>
                <small>批量导出</small>
              </span>
            </router-link>

            <router-link to="/admin_panel/pricing" class="quick-card">
              <span class="quick-icon is-amber">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                     stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M12 2v20M17 6H9.5a3.5 3.5 0 0 0 0 7h5a3.5 3.5 0 0 1 0 7H6" />
                </svg>
              </span>
              <span class="quick-text">
                <b>调整单价</b>
                <small>平台基准价</small>
              </span>
            </router-link>
          </div>

          <div class="tips">
            <div class="tips-title">提示</div>
            <ul class="tips-list">
              <li>加时由平台承担，不扣代理余额</li>
              <li>批量加时 24 小时内可在「加时记录」撤销</li>
              <li>调整基准价前会预览所有代理的到手价变化</li>
            </ul>
          </div>
        </div>
      </section>
    </div>

    <!-- 最近动态 -->
    <section class="a-panel a-rise" style="margin-top: 12px">
      <div class="a-panel-head">
        <div>
          <h2 class="a-panel-title">最近动态</h2>
          <p class="a-panel-sub">加时与制卡的最新记录</p>
        </div>
      </div>
      <div class="a-panel-body" style="padding-top: 6px">
        <div v-if="!timeline.length" class="a-empty" style="padding: 32px 20px">
          <div class="a-empty-art">
            <svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round">
              <path d="M3 12a9 9 0 1 0 3-6.7L3 8" /><path d="M3 3v5h5" />
              <path d="M12 7v5l4 2" />
            </svg>
          </div>
          <p class="a-empty-title">暂无动态</p>
          <p class="a-empty-desc">生成卡密或执行批量加时后，这里会显示最新记录</p>
        </div>

        <div v-else class="timeline a-stagger">
          <div v-for="(t, i) in timeline" :key="i" class="tl-item">
            <span class="tl-dot" :class="t.kind === 'extend' ? 'is-blue' : 'is-ink'">
              <svg v-if="t.kind === 'extend'" width="11" height="11" viewBox="0 0 24 24" fill="none"
                   stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                <circle cx="12" cy="12" r="9" /><path d="M12 7v5l3 2" />
              </svg>
              <svg v-else width="11" height="11" viewBox="0 0 24 24" fill="none"
                   stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M2 7a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2z" />
                <path d="M2 10h20" />
              </svg>
            </span>
            <div class="tl-body">
              <div class="tl-title">{{ t.title }}</div>
              <div class="tl-desc">{{ t.desc }}</div>
            </div>
            <span class="tl-time">{{ ago(t.at) }}</span>
          </div>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.sync-tag { color: var(--a-ink-4); }

/* ── 收入四卡 ── */
.rev-grid {
  display: grid;
  grid-template-columns: 1.15fr 1fr 1fr 1fr;
  gap: 12px;
  margin-bottom: 16px;
}
.pool-hint {
  margin-left: auto;
  padding: 1px 6px;
  border-radius: 4px;
  background: var(--a-warning-soft);
  box-shadow: inset 0 0 0 1px var(--a-warning-line);
  font-size: 9.5px;
  font-weight: 500;
  color: var(--a-warning);
}

/* ── 主体两栏 ── */
.main-grid {
  display: grid;
  grid-template-columns: 1.35fr 1fr;
  gap: 12px;
}

/* ── 水位条 ── */
.gauge { margin-bottom: 20px; }
.gauge-bar {
  display: flex;
  height: 10px;
  border-radius: var(--radius-small);
  overflow: hidden;
  background: var(--a-bg-subtle);
  box-shadow: inset 0 0 0 1px var(--a-line-faint);
}
.gauge-seg {
  height: 100%;
  transition: width 0.6s cubic-bezier(0.16, 1, 0.3, 1);
}
.gauge-seg.is-unused { background: var(--success); }
.gauge-seg.is-active { background: var(--info); }
.gauge-seg.is-expired { background: var(--border-strong); }

.gauge-legend {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  margin-top: 10px;
  font-size: 11px;
  color: var(--a-ink-3);
}
.gauge-legend span { display: inline-flex; align-items: center; gap: 5px; }
.gauge-legend .dot {
  width: 6px;
  height: 6px;
  border-radius: 2px;
}
.gauge-legend .dot.is-unused { background: var(--success); }
.gauge-legend .dot.is-active { background: var(--info); }
.gauge-legend .dot.is-expired { background: var(--border-strong); }

/* ── 三格 ── */
.mini-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 1px;
  border-radius: var(--radius-card);
  overflow: hidden;
  background: var(--a-line-faint);
  box-shadow: inset 0 0 0 1px var(--a-line-faint);
}
.mini-cell {
  padding: 13px 14px;
  background: var(--a-surface);
}
.mini-label {
  font-size: 10.5px;
  font-weight: 500;
  color: var(--a-ink-4);
  margin-bottom: 7px;
}
.mini-value {
  font-size: 19px;
  font-weight: 620;
  letter-spacing: -0.5px;
  color: var(--a-ink);
  font-variant-numeric: tabular-nums;
}
.mini-foot {
  margin-top: 5px;
  font-size: 10.5px;
  color: var(--a-ink-4);
}
.mini-foot .ok { color: var(--a-success); }
.mini-foot .bad { color: var(--a-danger); }

/* ── 快捷卡 ── */
.quick-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
  margin-bottom: 18px;
}
.quick-card {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 13px;
  border-radius: var(--radius-card);
  background: var(--a-surface);
  border: 1px solid var(--a-line);
  box-shadow: none;
  text-decoration: none;
  transition: border-color var(--a-dur-2) var(--a-ease),
              box-shadow var(--a-dur-2) var(--a-ease),
              transform var(--a-dur-2) var(--a-ease);
}
.quick-card:hover {
  border-color: var(--a-line-strong);
  box-shadow: none;
  transform: translateY(-1px);
}
.quick-icon {
  flex: none;
  width: 32px;
  height: 32px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-control);
}
.quick-icon.is-ink {
  background: var(--primary);
  color: var(--btn-primary-text);
}
.quick-icon.is-blue { background: var(--surface-tint-info); color: var(--info-text); }
.quick-icon.is-green { background: var(--surface-tint-success); color: var(--success-text); }
.quick-icon.is-amber { background: var(--surface-tint-warning); color: var(--warning-text); }

.quick-text { min-width: 0; }
.quick-text b {
  display: block;
  font-size: 12.5px;
  font-weight: 550;
  color: var(--a-ink);
  line-height: 1.4;
}
.quick-text small {
  display: block;
  font-size: 10.5px;
  color: var(--a-ink-4);
  margin-top: 1px;
}

/* ── 提示 ── */
.tips {
  padding: 13px 15px;
  border-radius: var(--radius-card);
  background: var(--a-bg-subtle);
  box-shadow: inset 0 0 0 1px var(--a-line-faint);
}
.tips-title {
  font-size: 10.5px;
  font-weight: 600;
  letter-spacing: 0.3px;
  text-transform: uppercase;
  color: var(--a-ink-4);
  margin-bottom: 8px;
}
.tips-list {
  margin: 0;
  padding-left: 15px;
  display: flex;
  flex-direction: column;
  gap: 5px;
  font-size: 11.5px;
  line-height: 1.65;
  color: var(--a-ink-3);
}

/* ── 时间轴 ── */
.timeline {
  display: flex;
  flex-direction: column;
}
.tl-item {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 10px 0;
  border-bottom: 1px solid var(--a-line-faint);
}
.tl-item:last-child { border-bottom: none; }
.tl-dot {
  flex: none;
  width: 26px;
  height: 26px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-control);
}
.tl-dot.is-blue { background: var(--surface-tint-info); color: var(--info-text); }
.tl-dot.is-ink { background: var(--a-bg-subtle); color: var(--a-ink-3); box-shadow: inset 0 0 0 1px var(--a-line); }
.tl-body { flex: 1; min-width: 0; }
.tl-title {
  font-size: 12.5px;
  font-weight: 500;
  color: var(--a-ink);
  line-height: 1.4;
}
.tl-desc {
  font-size: 11px;
  color: var(--a-ink-4);
  margin-top: 2px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tl-time {
  flex: none;
  font-size: 10.5px;
  color: var(--a-ink-4);
}

/* ── 响应式 ── */
@media (max-width: 1280px) {
  .rev-grid { grid-template-columns: 1fr 1fr; }
  .main-grid { grid-template-columns: 1fr; }
}
@media (max-width: 720px) {
  .rev-grid { grid-template-columns: 1fr; }
  .mini-grid { grid-template-columns: 1fr; }
  .quick-grid { grid-template-columns: 1fr; }
}
</style>
