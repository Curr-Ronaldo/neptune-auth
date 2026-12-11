<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import type { AgentInfo } from '../api'
import { useScope, normalizeCardType, type SharedCardType } from '../api/scope'
import { toastError, toastSuccess } from '../composables/useToast'

const props = defineProps<{ agent?: AgentInfo | null }>()
const emit = defineEmits<{ (e: 'refresh-agent'): void }>()

/** 共享组件：作用域由路由 meta.scope 决定（代理端 / 作者端） */
const { api, isAdmin, link } = useScope()

/* ══ 作者端：代哪个代理生成（代理端不显示）══ */
interface AgentOpt {
  id: number
  username: string
  discount: number
  balance: number
  max_batch: number
}
const agentList = ref<AgentOpt[]>([])
const selectedAgentId = ref<number | null>(null)

/** 统一数据源：作者端用下拉选中的代理，代理端用父组件传入的 agent */
const agent = computed<AgentInfo | AgentOpt | null>(() => {
  if (!isAdmin.value) return props.agent ?? null
  const picked = agentList.value.find((a) => a.id === selectedAgentId.value)
  if (picked) {
    return { ...picked, agent_unit_price: 0, unit_price: 0 } as unknown as AgentInfo
  }
  return props.agent ?? null
})

async function loadAgents() {
  if (!isAdmin.value) return
  try {
    const r = await api.get<{ items: any[] }>('/agents?page=1&page_size=200')
    agentList.value = (r.items || []).map((a) => ({
      id: a.id,
      username: a.username,
      discount: Number(a.discount) || 1,
      balance: Number(a.balance) || 0,
      max_batch: Number(a.max_batch) || 500,
    }))
    if (!selectedAgentId.value && agentList.value.length) {
      selectedAgentId.value = agentList.value[0].id
    }
  } catch {
    /* 忽略：拿不到代理列表时保持"请先选择代理"提示 */
  }
}

const types = ref<SharedCardType[]>([])
const loading = ref(true)
const selected = ref<SharedCardType | null>(null)
const count = ref(1)
const batchRemark = ref('')
const submitting = ref(false)
const generated = ref<string[]>([])
const lastBatch = ref('')

const money = (v: number | undefined) => `¥${(Number(v) || 0).toFixed(2)}`

/** 余额可买的最大张数 */
const maxAffordable = computed(() => {
  const t = selected.value
  if (!t || !t.price) return 0
  const balance = Number(agent.value?.balance) || 0
  return Math.max(0, Math.floor(balance / Number(t.price)))
})

/** 快捷数量 */
const quickCounts = [1, 10, 50, 100]

/** 天数文案：1 天 / 7 天 / 1 个月 / 3 个月 / 1 年 */
const daysText = (t: CardType) => {
  const d = t.duration_days
  if (d >= 365 && d % 365 === 0) return `${d / 365} 年`
  if (d >= 30 && d % 30 === 0) return `${d / 30} 个月`
  return `${d} 天`
}

/** 结算单 */
const settle = computed(() => {
  const t = selected.value
  if (!t) return null
  const n = Math.max(1, count.value || 1)
  const perCard = Number(t.price)
  const total = perCard * n
  const balance = Number(agent.value?.balance) || 0
  const diff = total - balance
  // 作者端（超级管理员）生成不扣代理余额，因此永远"够"
  const unbilled = isAdmin.value
  return {
    perCard,
    total,
    balance,
    unbilled,
    enough: unbilled || balance >= total,
    short: unbilled || diff <= 0 ? 0 : diff,
    points: Number(t.points_cost) * n,
    count: n,
  }
})

async function load() {
  loading.value = true
  try {
    const res = await api.get<{ items: any[] }>('/card-types')
    // 只列启用中的卡种：停用的卡种后端会拒绝生成，列出来只会让人点空
    types.value = (res.items || []).map(normalizeCardType).filter((t: any) => Number(t.enabled) === 1)
  } catch (e: any) {
    toastError(e?.message || '加载卡密类型失败')
  } finally {
    loading.value = false
  }
}

function pick(t: SharedCardType) {
  selected.value = t
  generated.value = []
  lastBatch.value = ''
}

async function generate() {
  if (isAdmin.value && !selectedAgentId.value) {
    toastError('请先选择要代生成的代理')
    return
  }
  if (!selected.value) {
    toastError('请先选择卡种')
    return
  }
  if (!isAdmin.value && settle.value && !settle.value.enough) {
    toastError('余额不足，请先充值')
    return
  }
  const n = Math.max(1, count.value || 1)
  submitting.value = true
  try {
    const res = await api.post<{
      batch_id: string
      cards: number
      days_each: number
      unit_price: number
      amount: number
      balance: number
      codes: string[]
    }>('/generate', {
      ...(isAdmin.value ? { agent_id: selectedAgentId.value } : {}),
      card_type_id: selected.value.id,
      count: n,
      remark: batchRemark.value.trim() || null,
    })
    generated.value = res.codes || []
    lastBatch.value = res.batch_id
    batchRemark.value = ''
    toastSuccess(`已生成 ${res.cards} 张，扣款 ${money(res.amount)}`)
    emit('refresh-agent')
    if (isAdmin.value) {
      await Promise.all([load(), loadAgents()])
    } else {
      await load()
    }
  } catch (e: any) {
    toastError(e?.message || '生成失败')
  } finally {
    submitting.value = false
  }
}

/** 复制文本：优先 Clipboard API，失败则退回 textarea + execCommand */
async function copyText(text: string): Promise<boolean> {
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(text)
      return true
    }
  } catch {
    /* 落到下面的兜底 */
  }
  try {
    const ta = document.createElement('textarea')
    ta.value = text
    ta.style.position = 'fixed'
    ta.style.left = '-9999px'
    document.body.appendChild(ta)
    ta.select()
    const ok = document.execCommand('copy')
    document.body.removeChild(ta)
    return ok
  } catch {
    return false
  }
}

const copied = ref(false)
let copiedTimer: number | undefined

async function copyAll() {
  if (!generated.value.length) {
    toastError('当前没有可复制的卡密')
    return
  }
  const ok = await copyText(generated.value.join('\n'))
  if (ok) {
    toastSuccess(`已复制 ${generated.value.length} 条卡密`)
    copied.value = true
    if (copiedTimer) window.clearTimeout(copiedTimer)
    copiedTimer = window.setTimeout(() => (copied.value = false), 1800)
  } else {
    toastError('复制失败，请手动选中卡密复制')
  }
}

onMounted(() => {
  load()
  loadAgents()
})
</script>

<template>
  <div class="page">
    <!-- ── 页头 ──────────────────────────────────────────────── -->
    <header class="page-head">
      <div class="head-main">
        <h1 class="page-title">生成卡密</h1>
        <p class="page-desc">
          选择卡种与数量，右侧实时试算扣款明细，价格变动时自动提醒确认
          <span class="chip chip-plain">单批上限 {{ agent?.max_batch ?? 500 }} 张</span>
          <span class="chip chip-plain">专属折扣 {{ ((agent?.discount ?? 1) * 10).toFixed(0) }} 折</span>
          <span class="chip chip-plain">单卡按有效期天数计价</span>
        </p>
      </div>
      <div class="head-actions">
        <!-- 作者端：选择代哪个代理生成 -->
        <div v-if="isAdmin" class="agent-pick">
          <span class="ap-label">代代理生成</span>
          <select v-model.number="selectedAgentId" class="ap-select">
            <option v-for="a in agentList" :key="a.id" :value="a.id">
              {{ a.username }} · {{ (a.discount * 10).toFixed(1) }} 折 · 余额 {{ money(a.balance) }}
            </option>
          </select>
        </div>
        <router-link :to="link('/batches')" class="btn btn-outline btn-sm">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 2L2 7l10 5 10-5-10-5z" />
            <path d="M2 17l10 5 10-5M2 12l10 5 10-5" />
          </svg>
          生成批次记录
        </router-link>
        <button class="btn btn-outline btn-icon" title="刷新" @click="load">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 12a9 9 0 1 1-3-6.7M21 3v6h-6" />
          </svg>
        </button>
      </div>
    </header>

    <div class="layout">
      <!-- ── 左：卡种网格 ────────────────────────────────────── -->
      <div class="left">
        <div class="section-head">
          <div>
            <h2 class="section-title">1. 选择卡密类型</h2>
            <p class="section-desc">仅展示已启用卡种，按有效期天数自动折算面额</p>
          </div>
          <span class="chip" :class="selected ? 'chip-success' : 'chip-plain'">
            <span v-if="selected" class="chip-dot"></span>
            {{ selected ? `已选：${selected.name}` : '请选择一款卡种' }}
          </span>
        </div>

        <div v-if="loading" class="grid">
          <div v-for="i in 4" :key="i" class="card-skeleton skeleton"></div>
        </div>

        <div v-else-if="!types.length" class="empty card">
          <div>还没有可用的卡密类型</div>
          <router-link :to="link('/card-types')" class="btn btn-primary btn-sm">去添加类型</router-link>
        </div>

        <div v-else class="grid">
          <button
            v-for="t in types"
            :key="t.id"
            class="type-card"
            :class="{ active: selected?.id === t.id }"
            @click="pick(t)"
          >
            <!-- 深色头部：前缀 + 有效期 / 天数·点数 -->
            <div class="type-top">
              <span class="type-meta">前缀 {{ t.prefix }} · {{ daysText(t) }}有效</span>
              <span class="type-badge">{{ t.duration_days }} 天 · {{ t.points_cost }} 点</span>
            </div>

            <!-- 价格 -->
            <div class="type-price">
              <span class="price-main">{{ money(t.price) }}</span>
              <span class="price-origin">{{ money(t.original_total) }} / 张</span>
            </div>

            <!-- 白色中部 -->
            <div class="type-body">
              <div class="type-name">{{ t.name }}</div>
              <div class="type-tags">
                <span class="chip chip-plain">有效期 {{ daysText(t) }}</span>
                <span class="type-hint">激活后开始计时</span>
              </div>
            </div>

            <!-- 底部 -->
            <div class="type-foot">
              <span class="type-unit">单价 {{ money(t.unit_price) }} / 小时</span>
              <span class="pick-btn" :class="{ picked: selected?.id === t.id }">
                <svg v-if="selected?.id === t.id" width="12" height="12" viewBox="0 0 24 24"
                     fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M20 6 9 17l-5-5" />
                </svg>
                {{ selected?.id === t.id ? '当前已选' : '选择此卡种' }}
              </span>
            </div>
          </button>
        </div>

        <!-- ── 2. 设置制卡数量与备注 ──────────────────────── -->
        <section class="card qty-card">
          <div class="qty-head">
            <h2 class="section-title">2. 设置制卡数量与备注</h2>
            <p class="section-desc">快捷数量已根据当前余额自动计算最大可购张数</p>
          </div>

          <div class="qty-row">
            <label class="qty-label">生成数量</label>
            <div class="qty-controls">
              <input
                v-model.number="count"
                type="number"
                min="1"
                :max="agent?.max_batch ?? 500"
                class="qty-input"
              />
              <button
                v-for="n in quickCounts"
                :key="n"
                class="qty-quick"
                :class="{ active: count === n }"
                @click="count = n"
              >
                {{ n }} 张
              </button>
              <button
                class="qty-quick is-max"
                :disabled="!selected || maxAffordable === 0"
                @click="count = Math.max(1, maxAffordable)"
              >
                <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M13 2 3 14h8l-1 8 10-12h-8l1-8z" />
                </svg>
                最大可购 {{ maxAffordable }} 张
              </button>
            </div>
          </div>

          <p class="qty-hint">支持手填 1 - {{ agent?.max_batch ?? 500 }} 的正整数</p>

          <div class="remark-row">
            <label class="qty-label">批次备注（可选）</label>
            <input
              v-model="batchRemark"
              class="remark-input"
              maxlength="200"
              placeholder="仅对您本人可见，例如：渠道客户订单号或活动标记"
            />
          </div>
        </section>
      </div>

      <!-- ── 右：实时结算单 ──────────────────────────────────── -->
      <aside class="right">
        <div class="card settle">
          <div class="settle-head">
            <span class="settle-title">实时结算单</span>
            <span class="chip chip-info">{{ ((agent?.discount ?? 1) * 10).toFixed(0) }} 折</span>
          </div>

          <div class="settle-total-label">本次预计扣款总额</div>
          <div class="settle-total" :class="{ 'is-short': settle && !settle.enough }">
            {{ settle ? money(settle.total) : '—' }}
          </div>
          <div v-if="settle" class="settle-detail">
            计算明细：{{ money(settle.perCard) }} × {{ settle.count }} 张
          </div>
          <div v-else class="settle-detail">选择卡种并输入张数后自动计算</div>

          <div class="settle-rows">
            <div class="settle-row">
              <span>所选卡种</span>
              <span class="settle-value">{{ selected?.name || '未选择' }}</span>
            </div>
            <div class="settle-row">
              <span>单卡包含额度</span>
              <span class="settle-value">
                {{ selected ? `${selected.duration_days} 天（${selected.points_cost} 点）` : '—' }}
              </span>
            </div>
            <div class="settle-row">
              <span>激活后有效期</span>
              <span class="settle-value">{{ selected ? daysText(selected) : '—' }}</span>
            </div>
            <div class="settle-row">
              <span>折后单价</span>
              <span class="settle-value">{{ selected ? money(selected.unit_price) + ' / 小时' : '—' }}</span>
            </div>
            <div class="settle-row">
              <span>折后整卡价</span>
              <span class="settle-value">{{ selected ? money(selected.price) : '—' }}</span>
            </div>
            <div class="settle-row">
              <span>生成数量</span>
              <span class="settle-value">{{ settle?.count ?? 1 }} 张</span>
            </div>
          </div>

          <div class="divider"></div>

          <!-- 作者端：不扣余额，直接说明 -->
          <div v-if="isAdmin" class="settle-row balance-row">
            <span class="with-icon">
              <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <path d="M12 2 4 6v6c0 5 3.5 8.5 8 10 4.5-1.5 8-5 8-10V6l-8-4z" />
              </svg>
              作者端生成
            </span>
            <span class="settle-value is-rest">不扣代理余额</span>
          </div>

          <template v-else>
          <div class="settle-row balance-row">
            <span class="with-icon">
              <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <rect x="2" y="6" width="20" height="13" rx="2" />
                <path d="M2 10h20" />
              </svg>
              当前实时可用余额
            </span>
            <span class="settle-value">{{ money(agent?.balance) }}</span>
          </div>

          <!-- 余额充足时显示扣款后剩余 -->
          <div v-if="settle && settle.enough" class="settle-row">
            <span>预计扣款后剩余</span>
            <span class="settle-value is-rest">{{ money(settle.balance - settle.total) }}</span>
          </div>

          <p v-if="settle && !settle.enough" class="short-line">
            当前余额还差 <b>{{ money(settle.short) }}</b>
          </p>

          <!-- 余额不足警示 -->
          <div v-if="settle && !settle.enough" class="alert-box">
            <div class="alert-icon">
              <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <circle cx="12" cy="12" r="10" />
                <path d="M15 9l-6 6M9 9l6 6" />
              </svg>
            </div>
            <div class="alert-body">
              <b class="alert-title">账户可用余额不足</b>
              <p class="alert-desc">
                本次生成还差 {{ money(settle.short) }}，余额不足时整批不会扣款，请先充值后再提交。
              </p>
            </div>
            <router-link :to="link('/recharge')" class="alert-action">
              <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <rect x="2" y="6" width="20" height="13" rx="2" />
                <path d="M2 10h20" />
              </svg>
              去账户充值
              <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M7 17L17 7M17 7H8M17 7v9" />
              </svg>
            </router-link>
          </div>

          <p v-else class="settle-note">
            <svg
              class="note-icon"
              width="14"
              height="14"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <path d="M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z" />
              <path d="m9 12 2 2 4-4" />
            </svg>
            <span>下单前自动核对最新单价，网络超时重试不会重复扣款</span>
          </p>
          </template>

          <button
            class="submit-btn"
            :class="{ disabled: !selected || submitting || (!isAdmin && settle ? !settle.enough : false) }"
            :disabled="!selected || submitting || (!isAdmin && settle ? !settle.enough : false)"
            @click="generate"
          >
            <span class="plus-circle">
              <svg width="9" height="9" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round">
                <path d="M12 5v14M5 12h14" />
              </svg>
            </span>
            {{ submitting ? '生成中…' : '生成卡密' }}
          </button>
        </div>

        <!-- 生成结果 -->
        <div v-if="generated.length" class="card result">
          <div class="card-header">
            <div class="card-title">
              生成成功
              <span class="hint mono">{{ lastBatch }}</span>
            </div>
            <button class="btn btn-outline btn-sm" :class="{ 'is-copied': copied }" @click="copyAll">{{ copied ? '已复制 ✓' : '复制全部' }}</button>
          </div>
          <div class="code-list">
            <div v-for="c in generated" :key="c" class="code-item mono">{{ c }}</div>
          </div>
        </div>
      </aside>
    </div>
  </div>
</template>

<style scoped>
/* 作者端：代代理生成下拉（代理端不渲染，样式留着不占位） */
.agent-pick {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 4px 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
}
.ap-label {
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  white-space: nowrap;
}
.ap-select {
  border: none;
  outline: none;
  background: transparent;
  font-size: var(--fs-sm);
  color: var(--text-primary);
  cursor: pointer;
  max-width: 280px;
}

.page {
  display: flex;
  flex-direction: column;
  gap: var(--card-gap);
  max-width: 1400px;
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

.layout {
  display: grid;
  grid-template-columns: 1fr 400px;
  gap: var(--card-gap);
  align-items: start;
}

.left {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.section-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.section-title {
  margin: 0 0 3px;
  font-size: 15px;
  font-weight: 600;
}

.section-desc {
  margin: 0;
  font-size: var(--fs-small);
  color: var(--text-tertiary);
}

.grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 14px;
}

.card-skeleton {
  height: 190px;
}

/* ── 卡种卡片 ─────────────────────────────────────────────── */
.type-card {
  display: flex;
  flex-direction: column;
  text-align: left;
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  overflow: hidden;
  background: var(--bg-container);
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}

.type-card:hover {
  border-color: var(--border-strong);
  box-shadow: var(--shadow-card);
}

/* 选中态：黑色描边 + 淡淡外扩（浅色主题） */
.type-card.active {
  border-color: var(--primary);
  box-shadow: 0 0 0 1px var(--primary), 0 2px 10px rgba(0, 0, 0, 0.08);
}

.type-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 14px;
  background: var(--surface-inverse);
  color: var(--on-dark-soft);
  font-size: 11.5px;
}

.type-meta {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* 右上角规格徽章：深底浅字 + 细边框 */
.type-badge {
  flex: none;
  padding: 3px 9px;
  border-radius: var(--radius-small);
  /* 与卡密类型页的 hero-badge 同一套视觉：深底 + 金边 + 金字 */
  border: 1px solid rgba(232, 192, 96, 0.42);
  background: #2a2721;
  color: #f0c862;
  font-weight: 600;
  letter-spacing: 0.2px;
  white-space: nowrap;
}

.type-price {
  display: flex;
  align-items: baseline;
  gap: 8px;
  padding: 10px 14px 12px;
  background: var(--surface-inverse);
}

.price-main {
  font-size: 25px;
  font-weight: 700;
  letter-spacing: -0.6px;
  color: var(--on-dark-strong);
}

.price-origin {
  font-size: var(--fs-small);
  color: var(--on-dark-ghost);
  text-decoration: line-through;
}

.type-body {
  padding: 12px 14px 14px;
  flex: 1;
}

.type-name {
  font-size: 14px;
  font-weight: 600;
  margin-bottom: 8px;
}

.type-tags {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-wrap: wrap;
}

.type-hint {
  font-size: 11px;
  color: var(--text-tertiary);
}

.type-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 14px;
  border-top: 1px solid var(--border-subtle);
}

.type-unit {
  font-size: var(--fs-small);
  color: var(--text-tertiary);
}

.pick-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 5px 11px;
  border-radius: var(--radius-small);
  border: 1px solid var(--border);
  font-size: var(--fs-small);
  color: var(--text-secondary);
  white-space: nowrap;
  transition: all 0.12s ease;
}

.pick-btn.picked {
  background: var(--primary);
  border-color: var(--primary);
  color: var(--btn-primary-text);
  font-weight: 500;
}

/* ── 结算单 ───────────────────────────────────────────────── */
.right {
  display: flex;
  flex-direction: column;
  gap: var(--card-gap);
  position: sticky;
  top: 0;
}

.settle-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 18px;
}

.settle-title {
  font-size: 15px;
  font-weight: 600;
}

.settle-total-label {
  font-size: var(--fs-small);
  color: var(--text-tertiary);
}

/* 总额：默认黑色，余额不足时变红（对齐 Vento） */
.settle-total {
  font-size: 30px;
  font-weight: 700;
  letter-spacing: -0.9px;
  margin: 4px 0 6px;
  color: var(--text-primary);
  transition: color 0.15s ease;
}

.settle-total.is-short {
  color: var(--danger-text-bright);
}

.settle-detail {
  font-size: var(--fs-small);
  color: var(--text-tertiary);
  margin-bottom: 4px;
}

.settle-rows {
  margin-top: 14px;
  padding-top: 14px;
  border-top: 1px solid var(--border-subtle);
}

.settle-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 9px 0;
  font-size: var(--fs-caption);
  color: var(--text-secondary);
}

.settle-value {
  font-weight: 500;
  color: var(--text-primary);
  text-align: right;
}

.balance-row {
  padding-top: 0;
}

.with-icon {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--text-secondary);
}

/* 余额还差：红色小字 */
.short-line {
  margin: 2px 0 10px;
  font-size: var(--fs-caption);
  color: var(--text-secondary);
}

.short-line b {
  color: var(--danger-text-bright);
  font-weight: 600;
}

/* 余额不足警示框 */
.alert-box {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 12px 12px 12px 12px;
  margin: 6px 0 14px;
  border-radius: var(--radius-card);
  background: var(--surface-tint-danger);
  border: 1px solid var(--border-danger);
}

.alert-icon {
  flex: none;
  margin-top: 1px;
  color: var(--danger-text-bright);
}

.alert-body {
  flex: 1;
  min-width: 0;
}

.alert-title {
  display: block;
  font-size: var(--fs-caption);
  font-weight: 600;
  color: var(--danger-text);
  margin-bottom: 3px;
}

.alert-desc {
  margin: 0;
  font-size: 11.5px;
  line-height: 1.6;
  color: var(--danger-text);
}

/* 「去账户充值」蓝色小按钮 */
.alert-action {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  align-self: center;
  height: 28px;
  padding: 0 10px;
  border-radius: var(--radius-small);
  background: var(--accent-blue);
  color: var(--on-dark-strong);
  font-size: 11.5px;
  font-weight: 500;
  white-space: nowrap;
  transition: background 0.12s ease;
}

.alert-action:hover {
  background: var(--info-text);
}

.settle-note {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin: 6px 0 14px;
  font-size: 11px;
  color: var(--text-tertiary);
  line-height: 1.6;
}

.note-icon {
  flex-shrink: 0;
  color: var(--success-text);
  margin-top: 1px;
}

/* 生成按钮：可用=蓝（对齐 Vento），禁用=浅蓝 */
.submit-btn {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  width: 100%;
  height: 40px;
  border-radius: var(--radius-control);
  background: var(--primary);
  color: var(--btn-primary-text);
  font-size: var(--fs-body);
  font-weight: 500;
  cursor: pointer;
  transition: background 0.12s ease;
}

.submit-btn:hover:not(.disabled) {
  background: var(--primary-hover);
}

.submit-btn.disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

/* ── 2. 设置制卡数量与备注 ─────────────────────────────────── */
.qty-card {
  padding: 18px 22px 20px;
}

.qty-head {
  margin-bottom: 16px;
}

.qty-row {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
}

.qty-label {
  flex: none;
  width: 70px;
  font-size: var(--fs-caption);
  color: var(--text-secondary);
}

.qty-controls {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.qty-input {
  width: 96px;
  height: 36px;
  padding: 0 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: var(--fs-body);
  font-weight: 500;
  text-align: left;
  outline: none;
  transition: border-color 0.12s ease;
  /* 去掉 number input 原生的上下调节箭头 */
  -moz-appearance: textfield;
  appearance: textfield;
}

.qty-input::-webkit-outer-spin-button,
.qty-input::-webkit-inner-spin-button {
  -webkit-appearance: none;
  margin: 0;
}

.qty-input:focus {
  border-color: var(--accent-blue);
  box-shadow: 0 0 0 3px var(--focus-halo);
}

.qty-quick {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 32px;
  padding: 0 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: var(--fs-caption);
  color: var(--text-secondary);
  transition: all 0.12s ease;
}

.qty-quick:hover:not(:disabled) {
  border-color: var(--border-strong);
  color: var(--text-primary);
}

/* 选中：蓝边 + 浅蓝底 */
.qty-quick.active {
  border-color: var(--accent-blue);
  background: var(--surface-tint-blue);
  color: var(--accent-blue);
  font-weight: 500;
}

.qty-quick.is-max {
  border-style: dashed;
}

.qty-quick:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.qty-hint {
  margin: 10px 0 0 84px;
  font-size: 11.5px;
  color: var(--text-tertiary);
}

.remark-row {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-top: 16px;
}

.remark-row .qty-label {
  width: 70px;
}

.remark-input {
  flex: 1;
  height: 36px;
  padding: 0 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: var(--fs-caption);
  color: var(--text-primary);
  outline: none;
  transition: border-color 0.12s ease;
}

.remark-input::placeholder {
  color: var(--text-tertiary);
}

.remark-input:focus {
  border-color: var(--accent-blue);
  box-shadow: 0 0 0 3px var(--focus-halo);
}

/* 扣款后剩余：绿色 */
.is-rest {
  color: var(--success-text);
  font-weight: 600;
}

/* ── 生成结果 ─────────────────────────────────────────────── */
.result .card-header {
  margin-bottom: 10px;
}

.code-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: 240px;
  overflow-y: auto;
}

.code-item {
  padding: 7px 10px;
  background: var(--bg-muted);
  border-radius: var(--radius-small);
  font-size: 11.5px;
  letter-spacing: 0.2px;
  word-break: break-all;
}

@media (max-width: 1200px) {
  .layout {
    grid-template-columns: 1fr;
  }
  .right {
    position: static;
  }
  .grid {
    grid-template-columns: 1fr;
  }
}

/* ── 窄屏适配 ─────────────────────────────────────────────── */
@media (max-width: 900px) {
  .layout {
    grid-template-columns: 1fr;
  }

  .grid {
    grid-template-columns: 1fr;
  }

  .right {
    position: static;
  }
}

@media (max-width: 480px) {
  .page-head {
    flex-direction: column;
    align-items: stretch;
    gap: 10px;
  }

  .head-actions {
    justify-content: flex-end;
  }

  .qty-row {
    flex-direction: column;
    align-items: stretch;
    gap: 8px;
  }

  .qty-label {
    width: auto;
  }

  .qty-hint {
    margin-left: 0;
  }

  .remark-row {
    flex-direction: column;
    align-items: stretch;
    gap: 8px;
  }

  .settle-total {
    font-size: 26px;
  }
}
/* 复制成功后按钮短暂变绿 */
.btn.is-copied {
  border-color: #1a7f3c !important;
  color: #1a7f3c !important;
  background: #e8f5ec !important;
}
</style>
