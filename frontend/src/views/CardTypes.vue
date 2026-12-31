<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type { AgentInfo } from '../api'
import { useScope, normalizeCardType, type SharedCardType } from '../api/scope'
import { toastError, toastSuccess } from '../composables/useToast'
import { money } from '../utils/money'

const props = defineProps<{ agent?: AgentInfo | null }>()

/** 共享组件：作用域由路由 meta.scope 决定（代理端 / 作者端） */
const { api, isAdmin, link } = useScope()
const emit = defineEmits<{ (e: 'refresh-agent'): void }>()

const loading = ref(true)
const items = ref<SharedCardType[]>([])
const keyword = ref('')
const sortBy = ref<'default' | 'priceAsc' | 'priceDesc' | 'stockDesc'>('default')
const statusFilter = ref<'all' | 'on' | 'off'>('all')
const viewMode = ref<'card' | 'list'>('card')
const showDrawer = ref(false)
/** 当前编辑的类型 id，null = 新建 */
const editingId = ref<number | null>(null)
/** 编辑对象是否为平台公共类型（不可改） */
const editingReadonly = ref(false)
const submitting = ref(false)
const showSortMenu = ref(false)
const page = ref(1)
const pageSize = ref(10)
const showPageSize = ref(false)
/** 无 cardTypes 权限时代理只读沿用平台卡种 */
const platformFallback = ref(false)


/** 天数/小时文案：支持按天、按小时和组合时长 */
const daysText = (days: number, hours = 0) => {
  const d = Number(days) || 0
  const h = Number(hours) || 0
  if (d <= 0 && h <= 0) return '永久有效'
  if (d > 0 && h <= 0) {
    if (d >= 365 && d % 365 === 0) return `${d / 365} 年`
    if (d >= 30 && d % 30 === 0) return `${d / 30} 个月`
    return `${d} 天`
  }
  if (d <= 0) return `${h} 小时`
  return `${d} 天 ${h} 小时`
}

/** 卡片头部的大数字与单位 */
const durationParts = (days?: number, hours?: number) => {
  const d = Number(days) || 0
  const h = Number(hours) || 0
  if (d > 0 && h > 0) return { value: d * 24 + h, unit: '小时' }
  if (d > 0) return { value: d, unit: '天' }
  if (h > 0) return { value: h, unit: '小时' }
  return { value: 0, unit: '天' }
}

/** 筛选 + 排序 */
const filtered = computed(() => {
  let list = items.value.slice()
  const kw = keyword.value.trim().toLowerCase()
  if (kw) {
    list = list.filter(
      (t) =>
        t.name.toLowerCase().includes(kw) ||
        t.prefix.toLowerCase().includes(kw) ||
        String(t.id).includes(kw),
    )
  }
  if (statusFilter.value === 'on') list = list.filter((t) => t.enabled === 1)
  if (statusFilter.value === 'off') list = list.filter((t) => t.enabled !== 1)

  switch (sortBy.value) {
    case 'priceAsc':
      list.sort((a, b) => Number(a.price) - Number(b.price))
      break
    case 'priceDesc':
      list.sort((a, b) => Number(b.price) - Number(a.price))
      break
    case 'stockDesc':
      list.sort((a, b) => (b.stock ?? 0) - (a.stock ?? 0))
      break
    default:
      list.sort((a, b) => (a.sort_order ?? 0) - (b.sort_order ?? 0))
  }
  return list
})

const enabledCount = computed(() => items.value.filter((t) => t.enabled === 1).length)

/** 分页切片 */
const totalPages = computed(() => Math.max(1, Math.ceil(filtered.value.length / pageSize.value)))
const paged = computed(() => {
  const start = (page.value - 1) * pageSize.value
  return filtered.value.slice(start, start + pageSize.value)
})

const pageNumbers = computed(() => {
  const arr: (number | '...')[] = []
  const tp = totalPages.value
  const cur = page.value
  if (tp <= 7) {
    for (let i = 1; i <= tp; i++) arr.push(i)
    return arr
  }
  arr.push(1)
  if (cur > 3) arr.push('...')
  for (let i = Math.max(2, cur - 1); i <= Math.min(tp - 1, cur + 1); i++) arr.push(i)
  if (cur < tp - 2) arr.push('...')
  arr.push(tp)
  return arr
})

function goPage(p: number) {
  if (p < 1 || p > totalPages.value) return
  page.value = p
}

function setPageSize(n: number) {
  pageSize.value = n
  showPageSize.value = false
  page.value = 1
}

/** 新建表单 */
const form = ref({
  name: '',
  prefix: '',
  duration_value: 30,
  duration_unit: 'day' as 'day' | 'hour',
  points_per_day: 1,
  unit_price: 1.4,
  remarkTemplate: '',
  enabled: true,
  oncePerMachine: false,
})

/** 表单换算为总小时数（永久有效按 30 天试算展示） */
const formTotalHours = computed(() => {
  const v = Number(form.value.duration_value) || 0
  const total = form.value.duration_unit === 'hour' ? v : v * 24
  return total > 0 ? total : 30 * 24
})

const formPrice = computed(() => {
  const u = Number(form.value.unit_price) || 0
  return formTotalHours.value * u
})

const formPoints = computed(() => {
  const p = Number(form.value.points_per_day) || 0
  return formTotalHours.value * p
})

const formDurationLabel = computed(() => {
  const v = Number(form.value.duration_value) || 0
  return form.value.duration_unit === 'hour' ? daysText(0, v) : daysText(v, 0)
})

/** 日期选择：选定到期日 → 反算天数 */
const expireDate = ref('')
function syncDaysFromDate() {
  if (!expireDate.value) return
  const target = new Date(expireDate.value + 'T23:59:59')
  const days = Math.ceil((target.getTime() - Date.now()) / 86400000)
  form.value.duration_unit = 'day'
  form.value.duration_value = Math.max(1, days)
}

async function load() {
  loading.value = true
  try {
    const res = await api.get<{ items: any[]; platform_fallback?: boolean }>(
      isAdmin.value ? '/card-types?scope=own' : '/card-types',
    )
    platformFallback.value = res.platform_fallback === true
    let list = (res.items || []).map(normalizeCardType)
    // 管理端只显示平台自有类型；代理端显示自有类型，无权限时改用平台类型（只读）
    if (isAdmin.value) {
      list = list.filter((t) => Number(t.agent_id || 0) === 0)
    } else if (!platformFallback.value && props.agent?.id != null) {
      list = list.filter((t) => Number(t.agent_id) === Number(props.agent?.id))
    }
    items.value = list
  } catch (e: any) {
    toastError(e?.message || '加载失败')
  } finally {
    loading.value = false
  }
}

function openDrawer(t?: CardType) {
  if (t) {
    // 编辑：把选中类型的数据填进表单
    editingId.value = t.id
    editingReadonly.value = t.readonly === true || Number(t.agent_id) === 0
    const days = Number(t.duration_days) || 0
    const hours = Number(t.duration_hours) || 0
    let durationValue = days
    let durationUnit: 'day' | 'hour' = 'day'
    if (days > 0 && hours > 0) {
      durationUnit = 'hour'
      durationValue = days * 24 + hours
    } else if (days <= 0 && hours > 0) {
      durationUnit = 'hour'
      durationValue = hours
    }
    form.value = {
      name: t.name || '',
      prefix: t.prefix || '',
      duration_value: durationValue,
      duration_unit: durationUnit,
      points_per_day: Number(t.points_per_day) || 1,
      unit_price: Number(t.unit_price) || Number(props.agent?.agent_unit_price) || 1.4,
      remarkTemplate: t.remark || '',
      enabled: t.enabled === 1,
      oncePerMachine: t.once_per_machine === 1,
    }
    expireDate.value = ''
  } else {
    // 新建
    editingId.value = null
    editingReadonly.value = false
    form.value = {
      name: '',
      prefix: '',
      duration_value: 30,
      duration_unit: 'day',
      points_per_day: 1,
      unit_price: Number(props.agent?.agent_unit_price) || 1.4,
      remarkTemplate: '',
      enabled: true,
      oncePerMachine: false,
    }
    expireDate.value = ''
  }
  showDrawer.value = true
}

async function submit() {
  if (!form.value.name.trim()) {
    toastError('请填写卡种名称')
    return
  }
  if (!form.value.prefix.trim()) {
    toastError('请填写卡密前缀')
    return
  }
  if (Number(form.value.duration_value) < 0) {
    toastError('有效期不能为负')
    return
  }
  submitting.value = true
  const isHour = form.value.duration_unit === 'hour'
  const payload = {
    name: form.value.name.trim(),
    prefix: form.value.prefix.trim().toUpperCase(),
    duration_days: isHour ? 0 : (Number(form.value.duration_value) || 0),
    duration_hours: isHour ? (Number(form.value.duration_value) || 0) : 0,
    points_per_day: Number(form.value.points_per_day) || 1,
    unit_price: Number(form.value.unit_price) || 1.4,
    remark: form.value.remarkTemplate.trim() || null,
    enabled: form.value.enabled,
    once_per_machine: form.value.oncePerMachine,
  }
  try {
    if (editingId.value != null) {
      await api.post('/card-types/update', { ...payload, id: editingId.value })
      toastSuccess('已保存修改')
    } else {
      await api.post('/card-types', payload)
      toastSuccess('卡密类型已创建')
    }
    showDrawer.value = false
    await load()
  } catch (e: any) {
    toastError(e?.message || (editingId.value != null ? '保存失败' : '创建失败'))
  } finally {
    submitting.value = false
  }
}

async function toggleEnabled(t: CardType) {
  try {
    await api.post('/card-types/toggle', { id: t.id, enabled: t.enabled === 1 ? 0 : 1 })
    toastSuccess(t.enabled === 1 ? '已停用' : '已启用')
    await load()
  } catch (e: any) {
    toastError(e?.message || '操作失败')
  }
}

function goGenerate(t: CardType) {
  window.location.href = `/agent_panel/generate?type=${t.id}`
}

const sortOptions = [
  { key: 'default', label: '默认顺序' },
  { key: 'priceAsc', label: '价格从低到高' },
  { key: 'priceDesc', label: '价格从高到低' },
  { key: 'stockDesc', label: '库存从高到低' },
] as const

/** 筛选/排序变化时回到第一页 */
watch([keyword, sortBy, statusFilter, pageSize], () => {
  page.value = 1
})

/** Esc 关闭抽屉 */
function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape' && showDrawer.value) {
    showDrawer.value = false
  }
}

onMounted(() => {
  document.addEventListener('keydown', onKeydown)
  load()
})

onBeforeUnmount(() => document.removeEventListener('keydown', onKeydown))
</script>

<template>
  <div class="page">
    <!-- ── 页头 ──────────────────────────────────────────────── -->
    <header class="page-head">
      <div class="hero-copy">
        <div class="hero-eyebrow"><span class="hero-pulse"></span> CARD TYPES</div>
        <h1 class="a-title">卡密类型</h1>
        <p class="hero-sub">
          自定义专属卡密的有效期与激活后时长，支持按天或按小时创建；点数按小时计价（1 点/小时）
          <span class="chip chip-plain">共 {{ items.length }} 个卡种（启用 {{ enabledCount }}）</span>
          <span class="chip chip-plain">折后单价 {{ money(agent?.agent_unit_price) }}/小时（{{ ((agent?.discount ?? 1) * 10).toFixed(0) }} 折）</span>
          <span class="chip chip-plain">平台基准单价 {{ money(agent?.unit_price) }}/小时</span>
        </p>
      </div>
    </header>

    <!-- ── 工具栏 ────────────────────────────────────────────── -->
    <div v-if="platformFallback" class="fallback-bar">
      <span class="fallback-dot"></span>
      当前未开启「卡密类型」权限，已沿用平台卡密类型（只读），仍可正常制卡
    </div>

    <div class="toolbar">
      <div class="view-toggle">
        <button :class="{ active: viewMode === 'card' }" @click="viewMode = 'card'">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <rect x="3" y="3" width="7" height="7" rx="1" />
            <rect x="14" y="3" width="7" height="7" rx="1" />
            <rect x="3" y="14" width="7" height="7" rx="1" />
            <rect x="14" y="14" width="7" height="7" rx="1" />
          </svg>
          卡片视图
        </button>
        <button :class="{ active: viewMode === 'list' }" @click="viewMode = 'list'">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01" />
          </svg>
          列表视图
        </button>
      </div>

      <button v-if="!platformFallback" class="btn btn-primary btn-sm" @click="openDrawer">
        <span class="plus-circle">
          <svg width="9" height="9" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round">
            <path d="M12 5v14M5 12h14" />
          </svg>
        </span>
        新建卡密类型
      </button>

      <button class="btn btn-outline btn-icon" title="刷新" @click="load">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
          <path d="M21 12a9 9 0 1 1-3-6.7M21 3v6h-6" />
        </svg>
      </button>
    </div>

    <!-- ── 筛选栏 ────────────────────────────────────────────── -->
    <div class="filter-bar">
      <!-- 搜索 + 排序 合成一个容器 -->
      <div class="filter-group">
        <div class="filter-field">
          <svg class="search-icon" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
            <circle cx="11" cy="11" r="7" />
            <path d="m20 20-3.5-3.5" />
          </svg>
          <input v-model="keyword" class="filter-input" placeholder="搜索卡种名称、前缀、面值标签或编号…" />

          <button v-if="keyword" class="clear-btn" title="清空" @click.stop="keyword = ''">
            <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round">
              <path d="M18 6L6 18M6 6l12 12" />
            </svg>
          </button>
        </div>

        <span class="filter-sep"></span>

        <div class="sort-select filter-field">
          <button class="sort-trigger" @click.stop="showSortMenu = !showSortMenu">
            {{ sortOptions.find((o) => o.key === sortBy)?.label }}
            <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" :style="{ transform: showSortMenu ? 'rotate(180deg)' : 'none', transition: 'transform .16s' }">
              <path d="m6 9 6 6 6-6" />
            </svg>
          </button>
          <div v-if="showSortMenu" class="sort-menu">
            <button
              v-for="o in sortOptions"
              :key="o.key"
              class="sort-item"
              :class="{ active: sortBy === o.key }"
              @click="sortBy = o.key; showSortMenu = false"
            >
              {{ o.label }}
            </button>
          </div>
        </div>

        <!-- 有输入才显示查询按钮 -->
        <button v-if="keyword" class="search-submit-btn" title="查询" @click.stop>
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M9 10 4 15l5 5" />
            <path d="M4 15h11a5 5 0 0 0 0-10h-3" />
          </svg>
          查询
        </button>
      </div>

      <div class="status-tabs">
        <button
          v-for="s in [{ k: 'all', l: '全部状态' }, { k: 'on', l: '启用中' }, { k: 'off', l: '已停用' }]"
          :key="s.k"
          class="status-tab"
          :class="{ active: statusFilter === s.k }"
          @click="statusFilter = s.k as any"
        >
          {{ s.l }}
        </button>
      </div>
    </div>

    <!-- ── 卡片视图 ──────────────────────────────────────────── -->
    <div v-if="viewMode === 'card'" class="card-grid">
      <template v-if="loading">
        <div v-for="i in 3" :key="i" class="skeleton" style="height: 400px"></div>
      </template>

      <div v-else-if="!filtered.length" class="empty card" style="grid-column: 1 / -1">
        <div>没有符合条件的卡种</div>
      </div>

      <article v-for="t in paged" v-else :key="t.id" class="type-card">
        <!-- 深色头部：类型标签 + 大数字 -->
        <div class="type-hero">
          <div class="hero-top">
            <span class="hero-label">{{ t.agent_id === 0 ? '平台卡密类型' : '专属卡密类型' }}</span>
            <!-- 卡密格式示意：前缀 + 系统补的随机串，如 VIC-1E2B1C54… -->
            <span class="hero-badge" :title="`该类型生成的卡密格式：${t.prefix}-XXXXXXXX…`">{{ t.prefix }}-*</span>
          </div>
          <div class="hero-main">
            <div class="hero-count">{{ durationParts(t.duration_days, t.duration_hours).value }}<span class="hero-unit">{{ durationParts(t.duration_days, t.duration_hours).unit }}</span></div>
            <div class="hero-meta">
              <div>{{ t.points_cost }} 点（{{ t.points_per_day }} 点/小时）</div>
              <div>有效期：{{ daysText(t.duration_days, t.duration_hours) }}</div>
            </div>
          </div>
        </div>

        <!-- 白色主体 -->
        <div class="type-body">
          <div class="body-head">
            <div>
              <div class="body-name">{{ t.name }}</div>
              <div class="body-sub">可分 {{ daysText(t.duration_days, t.duration_hours) }} 使用 · #{{ t.id }}
                <span v-if="t.once_per_machine === 1">· 每机限 1 次</span>
              </div>
            </div>
            <span class="chip" :class="t.enabled === 1 ? 'chip-success' : 'chip-neutral'">
              <span class="chip-dot"></span>
              {{ t.enabled === 1 ? '启用中' : '已停用' }}
            </span>
          </div>

          <div class="price-block">
            <div class="price-row">
              <span class="price-label">整卡价 / 单价</span>
              <span class="price-origin">{{ money(t.original_total) }}</span>
            </div>
            <div class="price-main">{{ money(t.price) }}</div>
            <div class="price-unit">（{{ money(t.unit_price) }}/小时 · {{ t.points_per_day }} 点/小时）</div>
          </div>

          <div class="meta-row">
            <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <circle cx="12" cy="12" r="9" />
              <path d="M12 11v5M12 8h.01" />
            </svg>
            激活后有效期
            <span class="meta-value">{{ daysText(t.duration_days, t.duration_hours) }}</span>
          </div>

          <div class="stock-box">
            <span class="stock-label">当前可用库存</span>
            <span class="stock-value">
              {{ t.stock ?? 0 }} 张
              <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M7 17L17 7M17 7H8M17 7v9" />
              </svg>
            </span>
          </div>
        </div>

        <!-- 底部操作 -->
        <div class="type-foot">
          <button class="btn btn-primary btn-sm" @click="goGenerate(t)">
            <span class="plus-circle">
              <svg width="9" height="9" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round">
                <path d="M12 5v14M5 12h14" />
              </svg>
            </span>
            立即制卡
          </button>
          <router-link :to="link('/cards')" class="btn btn-outline btn-sm">
            <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01" />
            </svg>
            查看卡密
          </router-link>
          <button v-if="!platformFallback && !t.readonly" class="foot-icon" title="编辑" @click.stop="openDrawer(t)">
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 20h9M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4 12.5-12.5z" />
            </svg>
          </button>
          <button v-if="!platformFallback && !t.readonly" class="foot-icon" :title="t.enabled === 1 ? '停用' : '启用'" @click="toggleEnabled(t)">
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
              <path d="M18.36 6.64A9 9 0 0 1 20.77 15" />
              <path d="M6.16 6.16a9 9 0 1 0 12.68 12.68" />
              <path d="M12 2v4" />
              <path d="m2 2 20 20" />
            </svg>
          </button>
        </div>
      </article>
    </div>

    <!-- ── 列表视图 ──────────────────────────────────────────── -->
    <div v-else class="table-wrap">
      <table class="table">
        <thead>
          <tr>
            <th style="width: 220px">卡种名称 / 前缀</th>
            <th style="width: 180px">有效时长与点数</th>
            <th style="width: 200px">整卡价 / 单价</th>
            <th style="width: 140px">激活后有效期</th>
            <th style="width: 110px">状态</th>
            <th style="width: 110px">名下库存</th>
            <th v-if="isAdmin" style="width: 130px">创建者</th>
            <th style="width: 160px"></th>
          </tr>
        </thead>
        <tbody>
          <tr v-if="loading">
            <td :colspan="isAdmin ? 8 : 7"><div class="skeleton" style="height: 44px; margin: 6px 0"></div></td>
          </tr>
          <tr v-else-if="!filtered.length">
            <td :colspan="isAdmin ? 8 : 7"><div class="table-empty">没有符合条件的卡种</div></td>
          </tr>
          <tr v-for="t in paged" :key="t.id">
            <td>
              <div class="list-name">{{ t.name }}</div>
              <div class="list-sub mono">{{ t.prefix }}-*<span v-if="t.once_per_machine === 1"> · 每机限 1 次</span></div>
            </td>
            <td>
              <div class="list-strong">{{ daysText(t.duration_days, t.duration_hours) }} · {{ t.points_cost }} 点</div>
              <div class="list-sub">标准 {{ t.points_per_day }} 点/小时</div>
            </td>
            <td>
              <div class="list-origin">{{ money(t.original_total) }}</div>
              <div class="list-strong">{{ money(t.price) }}</div>
              <div class="list-sub">单价 {{ money(t.unit_price) }}/小时</div>
            </td>
            <td>
              <div class="list-strong">{{ daysText(t.duration_days, t.duration_hours) }}</div>
              <div class="list-sub">{{ (t.duration_days || t.duration_hours) ? '按时长倒计时' : '不设到期期限' }}</div>
            </td>
            <td>
              <span class="chip" :class="t.enabled === 1 ? 'chip-success' : 'chip-neutral'">
                <span class="chip-dot"></span>
                {{ t.enabled === 1 ? '启用中' : '已停用' }}
              </span>
            </td>
            <td>
              <span class="stock-inline">
                {{ t.stock ?? 0 }} 张
                <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M7 17L17 7M17 7H8M17 7v9" />
                </svg>
              </span>
            </td>
            <!-- 创建者（仅作者端返回 creator） -->
            <td v-if="isAdmin">
              <div class="list-strong">{{ t.creator || '—' }}</div>
            </td>
            <td>
              <div class="row-actions">
                <button class="row-icon-btn" title="立即制卡" @click="goGenerate(t)">
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                    <circle cx="12" cy="12" r="9" />
                    <path d="M12 8v8M8 12h8" />
                  </svg>
                </button>
                <router-link :to="link('/cards')" class="row-icon-btn" title="查看卡密">
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01" />
                  </svg>
                </router-link>
                <button v-if="!platformFallback && !t.readonly" class="row-icon-btn" title="编辑" @click.stop="openDrawer(t)">
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M12 20h9M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4 12.5-12.5z" />
                  </svg>
                </button>
                <button v-if="!platformFallback && !t.readonly" class="row-icon-btn" :title="t.enabled === 1 ? '停用' : '启用'" @click="toggleEnabled(t)">
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M18.36 6.64A9 9 0 0 1 20.77 15" />
                    <path d="M6.16 6.16a9 9 0 1 0 12.68 12.68" />
                    <path d="M12 2v4" />
                    <path d="m2 2 20 20" />
                  </svg>
                </button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <!-- ── 分页（卡片/列表视图共用）────────────────────────── -->
    <div class="pager">
      <span class="pager-total">共 {{ filtered.length }} 个卡种</span>
      <div class="pager-right">
        <button class="pager-arrow" :disabled="page === 1" @click="goPage(page - 1)">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="m15 18-6-6 6-6" />
          </svg>
        </button>
        <button
          v-for="(p, i) in pageNumbers"
          :key="i"
          class="pager-num"
          :class="{ active: p === page }"
          :disabled="p === '...'"
          @click="typeof p === 'number' && goPage(p)"
        >
          {{ p }}
        </button>
        <button class="pager-arrow" :disabled="page === totalPages" @click="goPage(page + 1)">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="m9 18 6-6-6-6" />
          </svg>
        </button>

        <div class="page-size">
          <button class="page-size-btn" @click="showPageSize = !showPageSize">
            {{ pageSize }} / page
            <svg
              width="11" height="11" viewBox="0 0 24 24"
              fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"
              :style="{ transform: showPageSize ? 'rotate(180deg)' : 'none', transition: 'transform .16s ease' }"
            >
              <path d="m6 9 6 6 6-6" />
            </svg>
          </button>
          <div v-if="showPageSize" class="page-size-menu">
            <button
              v-for="n in [10, 20, 50, 100]"
              :key="n"
              class="page-size-item"
              :class="{ active: pageSize === n }"
              @click="setPageSize(n)"
            >
              {{ n }} / page
              <svg v-if="pageSize === n" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round">
                <path d="M20 6 9 17l-5-5" />
              </svg>
            </button>
          </div>
        </div>
      </div>
    </div>

    <!-- ── 右侧抽屉：新建 ────────────────────────────────────── -->
    <Transition name="drawer">
      <div v-if="showDrawer" class="drawer-mask">
        <aside class="drawer" role="dialog" aria-modal="true">
          <header class="drawer-head">
            <h2 class="drawer-title">
            {{ editingId != null ? `编辑专属卡种 · #${editingId}` : '新建专属卡密类型' }}
          </h2>
            <button class="drawer-close" @click="showDrawer = false">
              <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
                <path d="M18 6L6 18M6 6l12 12" />
              </svg>
            </button>
          </header>

          <div class="drawer-body">
            <!-- 深色试算卡 -->
            <div class="preview-card">
              <div class="preview-head">
                <span>专属卡密类型 · 实时价格试算</span>
                <span class="preview-new">NEW</span>
              </div>
              <div class="preview-main">
                <div class="preview-price">
                  {{ money(formPrice) }}
                  <span class="preview-per">/ 张折后扣款</span>
                </div>
                <div class="preview-meta">
                  <div>{{ formDurationLabel }} · {{ formPoints.toFixed(0) }} 点</div>
                  <div>有效期：{{ formDurationLabel }}</div>
                </div>
              </div>
              <div class="preview-formula">
                <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <rect x="8" y="2" width="8" height="4" rx="1" />
                  <path d="M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2" />
                </svg>
                平台基准单价 {{ money(agent?.unit_price) }} × 折扣（{{ ((agent?.discount ?? 1) * 10).toFixed(0) }} 折）= 折后单价 {{ money(form.unit_price) }}/小时
              </div>
            </div>

            <!-- 表单 -->
            <div class="field">
              <div class="field-head">
                <label class="field-label">卡种名称 <i>*</i></label>
                <span class="field-hint">方便日常管理与对账识别</span>
              </div>
              <input v-model="form.name" class="input" placeholder="例如：月卡-30天" />
            </div>

            <div class="field">
              <div class="field-head">
                <label class="field-label">卡密前缀 <i>*</i></label>
                <span class="field-hint">1-8 位字母或数字，全局唯一</span>
              </div>
              <input v-model="form.prefix" class="input mono" placeholder="例如：D30" maxlength="8" style="text-transform: uppercase" />
            </div>

            <div class="field">
              <div class="field-head">
                <label class="field-label">单卡有效期 <i>*</i></label>
                <span class="field-hint">支持按天或按小时创建，如 1 小时、2 小时</span>
              </div>
              <div class="quick-row">
                <button
                  v-for="n in [1, 7, 30, 90, 365]"
                  :key="'d' + n"
                  class="quick-btn"
                  :class="{ active: form.duration_unit === 'day' && form.duration_value === n }"
                  @click="form.duration_unit = 'day'; form.duration_value = n; expireDate = ''"
                >
                  {{ n }} 天
                </button>
                <button
                  v-for="n in [1, 2, 6, 12, 24]"
                  :key="'h' + n"
                  class="quick-btn"
                  :class="{ active: form.duration_unit === 'hour' && form.duration_value === n }"
                  @click="form.duration_unit = 'hour'; form.duration_value = n; expireDate = ''"
                >
                  {{ n }} 小时
                </button>
              </div>
              <div class="days-row">
                <select v-model="form.duration_unit" class="input unit-select" @change="expireDate = ''">
                  <option value="day">天</option>
                  <option value="hour">小时</option>
                </select>
                <input v-model.number="form.duration_value" type="number" min="1" class="input"
                       :placeholder="form.duration_unit === 'hour' ? '小时数' : '天数'" />
                <!-- 日期选择：选定到期日自动算天数 -->
                <input
                  v-if="form.duration_unit === 'day'"
                  v-model="expireDate"
                  type="date"
                  class="input date-input"
                  :min="new Date().toISOString().slice(0, 10)"
                  @change="syncDaysFromDate"
                />
              </div>
              <p class="field-tip">
                当前有效期：{{ formDurationLabel }}（共 {{ formTotalHours }} 小时 = {{ formPoints.toFixed(0) }} 点）。
                修改有效期仅影响保存后新生成的卡密，已生成的卡密不受影响。
              </p>
            </div>

            <div class="field">
              <div class="field-head">
                <label class="field-label">每小时消耗点数</label>
              </div>
              <input v-model.number="form.points_per_day" type="number" step="0.01" min="0" class="input" />
            </div>

            <div class="field">
              <div class="field-head">
                <label class="field-label">默认制卡备注模板</label>
              </div>
              <input v-model="form.remarkTemplate" class="input" placeholder="例如：渠道分销标准卡" />
            </div>

            <div class="switch-row">
              <div>
                <div class="switch-label">启用该卡密类型</div>
                <p class="switch-desc">停用后不可继续用此卡种制卡，名下未激活卡密也将暂停激活（不会自动退回余额）</p>
              </div>
              <button class="switch" :class="{ on: form.enabled }" @click="form.enabled = !form.enabled">
                <span class="switch-knob"></span>
              </button>
            </div>

            <div class="switch-row">
              <div>
                <div class="switch-label">每台机器仅激活一次</div>
                <p class="switch-desc">开启后，同一台机器（机器码）只能激活一次该类型的卡密；换账号或新注册账号也不能再次激活。适合测试卡，防止用户多拍测试卡。</p>
              </div>
              <button class="switch" :class="{ on: form.oncePerMachine }" @click="form.oncePerMachine = !form.oncePerMachine">
                <span class="switch-knob"></span>
              </button>
            </div>
          </div>

          <footer class="drawer-foot">
            <button class="btn btn-outline" @click="showDrawer = false">取消</button>
            <button class="btn btn-primary" :disabled="submitting" @click="submit">
              {{ submitting ? '保存中…' : (editingId != null ? '保存卡种修改' : '创建卡密类型') }}
            </button>
          </footer>
        </aside>
      </div>
    </Transition>
  </div>
</template>

<style scoped>
.page {
  display: flex;
  flex-direction: column;
  gap: 12px;
  max-width: 1500px;
  margin: 0 auto;
}

/* 无卡密类型权限时代理只读沿用平台卡种 */
.fallback-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 9px 12px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  font-size: var(--fs-caption);
  color: var(--text-secondary);
}

.fallback-dot {
  flex: none;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--warning, #d97706);
}

/* ── 页头 ─────────────────────────────────────────────────── */
.page-head {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.page-title {
  margin: 0;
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

/* ── 工具栏 ───────────────────────────────────────────────── */
.toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
}

.view-toggle {
  display: flex;
  gap: 1px;
  padding: 3px;
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}

.view-toggle button {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 12px;
  border-radius: var(--radius-small);
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  transition: all 0.12s ease;
}

.view-toggle button:hover:not(.active) {
  color: var(--text-secondary);
}

.view-toggle button.active {
  background: var(--bg-container);
  color: var(--text-primary);
  font-weight: 500;
  box-shadow: var(--shadow-seg);
}

.btn-icon {
  width: 32px;
  height: 32px;
  padding: 0;
}

/* ── 筛选栏 ───────────────────────────────────────────────── */
.filter-bar {
  display: flex;
  align-items: center;
  gap: 10px;
}

/* 搜索 + 排序 合并容器 */
.filter-group {
  display: flex;
  align-items: center;
  flex: 1;
  min-width: 380px;
  height: 38px;
  padding: 0 6px 0 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  transition: border-color 0.12s ease;
}

.filter-group:focus-within {
  border-color: var(--border-strong);
}

/* 每个筛选项各自成块，桌面横排、窄屏纵排都不再互相挤压 */
.filter-field {
  display: flex;
  align-items: center;
  flex: 1 1 0;
  min-width: 0;
}

.sort-select.filter-field { flex: 0 0 auto; display: flex; }

.search-icon {
  flex: none;
  color: var(--text-tertiary);
  margin-right: 7px;
}

.filter-input {
  flex: 1;
  min-width: 0;
  height: 100%;
  border: none;
  outline: none;
  background: transparent;
  font-size: var(--fs-caption);
  color: var(--text-primary);
}

.filter-input::placeholder {
  color: var(--text-tertiary);
}

.filter-sep {
  width: 1px;
  height: 16px;
  margin: 0 8px;
  background: var(--border);
  flex: none;
}

/* 清除按钮 */
.clear-btn {
  flex: none;
  width: 18px;
  height: 18px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  color: var(--text-tertiary);
  background: var(--surface-subtle);
  cursor: pointer;
  transition: background var(--dur-fast) ease, color var(--dur-fast) ease;
}

.clear-btn:hover {
  background: var(--surface-sunken);
  color: var(--text-primary);
}

/* 查询按钮 */
.search-submit-btn {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 30px;
  margin-left: 6px;
  padding: 0 12px;
  border-radius: var(--radius-small);
  background: var(--primary);
  color: var(--btn-primary-text);
  font-size: var(--fs-caption);
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
  transition: background var(--dur-fast) ease;
}

.search-submit-btn:hover {
  background: var(--primary-hover);
}

/* 排序下拉 */
.sort-select {
  position: relative;
  flex: 0 0 auto;
  height: 100%;
  display: flex;
  align-items: center;
}

.sort-trigger {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 100%;
  padding: 0 8px 0 4px;
  border: none;
  background: transparent;
  font-size: var(--fs-caption);
  color: var(--text-primary);
  white-space: nowrap;
  cursor: pointer;
  border-radius: var(--radius-small);
  transition: background var(--dur-fast) ease;
}

.sort-trigger:hover {
  background: var(--fill-hover);
}

.sort-menu {
  position: absolute;
  top: calc(100% + 6px);
  right: 0;
  z-index: 40;
  min-width: 150px;
  padding: 5px;
  border-radius: var(--radius-card);
  border: 1px solid var(--border);
  background: var(--bg-container);
  box-shadow: var(--shadow-pop);
}

.sort-item {
  width: 100%;
  height: 30px;
  padding: 0 10px;
  border-radius: var(--radius-small);
  font-size: var(--fs-caption);
  color: var(--text-secondary);
  text-align: left;
}

.sort-item:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

.sort-item.active {
  background: var(--surface-tint-blue);
  color: var(--accent-blue);
  font-weight: 500;
}

/* 状态标签 */
.status-tabs {
  display: flex;
  gap: 1px;
  padding: 3px;
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
  flex: none;
}

.status-tab {
  height: 26px;
  padding: 0 11px;
  border-radius: var(--radius-small);
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  white-space: nowrap;
}

.status-tab:hover:not(.active) {
  color: var(--text-secondary);
}

.status-tab.active {
  background: var(--bg-container);
  color: var(--text-primary);
  font-weight: 500;
  box-shadow: var(--shadow-seg);
}

/* ── 卡片视图 ─────────────────────────────────────────────── */
.card-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 14px;
}

.type-card {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--border-card);
  border-radius: var(--radius-card);
  overflow: hidden;
  background: var(--bg-container);
  transition: box-shadow 0.15s ease;
}

.type-card:hover {
  box-shadow: var(--shadow-float);
}

/* 深色头部 */
.type-hero {
  padding: 12px 16px 14px;
  background: var(--surface-inverse);
  color: var(--on-dark-strong);
}

.hero-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.hero-label {
  font-size: 11px;
  color: var(--on-dark-faint);
}

/* 金色角标 */
.hero-badge {
  padding: 3px 9px;
  border-radius: var(--radius-small);
  /* 深底 + 金色细边 + 金字：在黑色卡片头上更立体 */
  border: 1px solid rgba(232, 192, 96, 0.42);
  background: #2a2721;
  color: #f0c862;
  font-family: var(--font-mono);
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.2px;
}

.hero-main {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
}

.hero-count {
  font-size: 26px;
  font-weight: 700;
  letter-spacing: -0.8px;
  line-height: 1.1;
}

.hero-unit {
  font-size: 13px;
  font-weight: 500;
  margin-left: 3px;
  color: var(--on-dark-faint);
}

.hero-meta {
  text-align: right;
  font-size: 11px;
  line-height: 1.7;
  color: var(--on-dark-faint);
}

/* 白色主体 */
.type-body {
  padding: 14px 16px 16px;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.body-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.body-name {
  font-size: 14px;
  font-weight: 600;
  margin-bottom: 2px;
}

.body-sub {
  font-size: 11px;
  color: var(--text-tertiary);
}

.price-block {
  padding-bottom: 4px;
}

.price-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 2px;
}

.price-label {
  font-size: 11.5px;
  color: var(--text-tertiary);
}

.price-origin {
  font-size: 11.5px;
  color: var(--text-tertiary);
  text-decoration: line-through;
}

.price-main {
  font-size: 24px;
  font-weight: 700;
  letter-spacing: -0.6px;
  text-align: right;
  line-height: 1.2;
}

.price-unit {
  text-align: right;
  font-size: 10.5px;
  color: var(--text-tertiary);
}

.meta-row {
  display: flex;
  align-items: center;
  gap: 5px;
  padding-top: 8px;
  border-top: 1px solid var(--border-subtle);
  font-size: 11.5px;
  color: var(--text-tertiary);
}

.meta-value {
  margin-left: auto;
  font-weight: 500;
  color: var(--text-primary);
}

.stock-box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 9px 11px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-control);
  background: var(--surface-soft);
}

.stock-label {
  font-size: 11.5px;
  color: var(--text-tertiary);
}

.stock-value {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 13px;
  font-weight: 600;
}

/* 底部操作 */
.type-foot {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 16px;
  border-top: 1px solid var(--border-subtle);
}

.foot-icon {
  width: 26px;
  height: 26px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
  margin-left: auto;
}

.foot-icon + .foot-icon {
  margin-left: 0;
}

.foot-icon:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

/* ── 列表视图 ─────────────────────────────────────────────── */
.table-wrap {
  background: var(--bg-container);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-card);
  overflow: hidden;
}

.table {
  width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
  font-size: var(--fs-caption);
}

.table thead th {
  height: 44px;
  padding: 0 16px;
  text-align: left;
  font-size: var(--fs-small);
  font-weight: 500;
  color: var(--text-tertiary);
  background: var(--surface-soft);
  border-bottom: 1px solid var(--border-subtle);
}

.table tbody td {
  padding: 14px 16px;
  border-bottom: 1px solid var(--border-subtle);
  vertical-align: middle;
  overflow: hidden;
  text-overflow: ellipsis;
}

.table tbody tr:last-child td {
  border-bottom: none;
}

.table tbody tr:hover {
  background: var(--surface-row-hover);
}

.list-name {
  font-size: 13px;
  font-weight: 500;
  margin-bottom: 2px;
}

.list-sub {
  font-size: 11px;
  color: var(--text-tertiary);
}

.list-strong {
  font-size: 13px;
  font-weight: 600;
}

.list-origin {
  font-size: 11px;
  color: var(--text-tertiary);
  text-decoration: line-through;
}

.stock-inline {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 13px;
  font-weight: 600;
}

.row-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.row-icon-btn {
  width: 24px;
  height: 24px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-tiny);
  color: var(--text-tertiary);
}

.row-icon-btn:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

/* ── 分页 ─────────────────────────────────────────────────── */
.pager {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 6px 2px 2px;
}

.pager-total {
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
}

.pager-right {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-left: auto;
}

.pager-arrow,
.pager-num {
  min-width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  padding: 0 6px;
  border: none;
  border-radius: var(--radius-control);
  background: transparent;
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  transition: background 0.12s ease, color 0.12s ease;
}

/* 箭头纯图标：悬停才出浅灰底 */
.pager-arrow:hover:not(:disabled),
.pager-num:hover:not(:disabled):not(.active) {
  background: var(--surface-subtle);
  color: var(--text-primary);
}

.pager-arrow:disabled {
  opacity: 0.3;
  cursor: not-allowed;
}

/* 当前页：浅灰底 + 黑字（对齐 Vento，不用黑底反白） */
.pager-num.active {
  background: var(--surface-sunken);
  color: var(--text-primary);
  font-weight: 500;
}

.pager-num:disabled {
  cursor: default;
  opacity: 0.45;
}

/* 每页条数 */
.page-size {
  position: relative;
  margin-left: 8px;
}

.page-size-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 34px;
  padding: 0 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: 13px;
  color: var(--text-secondary);
  transition: background 0.12s ease, border-color 0.12s ease;
}

.page-size-btn:hover {
  background: var(--surface-soft);
  border-color: var(--border-strong);
}

/* 浮层：用极细描边阴影代替 border，视觉更干净 */
.page-size-menu {
  position: absolute;
  right: 0;
  bottom: calc(100% + 8px);
  z-index: 30;
  width: 108px;
  padding: 5px;
  border-radius: var(--radius-card);
  background: var(--bg-container);
  box-shadow: var(--shadow-pop);
  animation: sizeMenuIn 0.14s ease;
}

@keyframes sizeMenuIn {
  from { opacity: 0; transform: translateY(6px); }
  to   { opacity: 1; transform: translateY(0); }
}

/* 选项：无边框无描边，选中项淡蓝底 + 蓝字 */
.page-size-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 4px;
  width: 100%;
  height: 36px;
  padding: 0 5px;
  border: 0;
  outline: 0;
  border-radius: var(--radius-control);
  background: transparent;
  font-size: 13px;
  color: var(--text-primary);
  text-align: left;
  transition: background 0.1s ease, color 0.1s ease;
}

.page-size-item:hover {
  background: var(--surface-hover);
}

.page-size-item:focus-visible {
  background: var(--surface-hover);
  outline: 2px solid var(--focus-ring);
  outline-offset: -2px;
}

.page-size-item.active {
  background: transparent;
  color: var(--info-text);
  font-weight: 500;
}

.page-size-item.active:hover {
  background: var(--surface-hover);
}

.page-size-item.active svg {
  color: var(--accent-blue);
  flex: none;
}

/* ── 右侧抽屉 ─────────────────────────────────────────────── */
.drawer-mask {
  position: fixed;
  inset: 0;
  z-index: 100;
  background: var(--overlay);
  display: flex;
  justify-content: flex-end;
}

.drawer {
  width: min(560px, 100vw);
  max-width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--bg-container);
  box-shadow: var(--shadow-dialog);
}

.drawer-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 18px 24px;
  border-bottom: 1px solid var(--border-subtle);
}

.drawer-title {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
}

.drawer-close {
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
}

.drawer-close:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

.drawer-body {
  flex: 1;
  overflow-y: auto;
  padding: 20px 24px;
  display: flex;
  flex-direction: column;
  gap: 18px;
}

/* 深色试算卡 */
.preview-card {
  padding: 14px 16px;
  border-radius: var(--radius-card);
  background: var(--surface-inverse);
  color: var(--on-dark-strong);
}

.preview-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 11px;
  color: var(--on-dark-faint);
  margin-bottom: 10px;
}

.preview-new {
  padding: 1px 7px;
  border-radius: var(--radius-tiny);
  border: 1px solid var(--border-warning);
  color: var(--accent-gold);
  font-size: 10px;
  font-weight: 600;
}

.preview-main {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}

.preview-price {
  font-size: 26px;
  font-weight: 700;
  letter-spacing: -0.8px;
}

.preview-per {
  font-size: 12px;
  font-weight: 400;
  color: var(--on-dark-faint);
  margin-left: 4px;
}

.preview-meta {
  text-align: right;
  font-size: 11px;
  line-height: 1.7;
  color: var(--on-dark-faint);
}

.preview-formula {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 10px;
  border-radius: var(--radius-small);
  background: var(--on-dark-surface);
  font-size: 11px;
  color: var(--on-dark-soft);
}

/* 表单 */
.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.field-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
}

.field-label {
  font-size: 12.5px;
  color: var(--text-secondary);
}

.field-label i {
  color: var(--danger-text-bright);
  font-style: normal;
}

.field-hint {
  font-size: 11px;
  color: var(--text-tertiary);
}

.field-row {
  display: flex;
  gap: 14px;
}

.field-row .field {
  flex: 1;
}

.field-tip {
  margin: 2px 0 0;
  font-size: 11px;
  line-height: 1.6;
  color: var(--text-tertiary);
}

/* 抽屉内输入框 */
.input {
  width: 100%;
  height: 38px;
  padding: 0 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: var(--fs-caption);
  color: var(--text-primary);
  outline: none;
  transition: border-color 0.12s ease, box-shadow 0.12s ease;
}

.input::placeholder {
  color: var(--text-tertiary);
}

.input:focus {
  border-color: var(--accent-blue);
  box-shadow: 0 0 0 3px var(--focus-halo);
}

.quick-row {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

/* 天数输入 + 日期选择并排 */
.days-row {
  display: flex;
  gap: 10px;
}

.days-row .input {
  flex: 1;
}

.unit-select {
  flex: 0 0 86px !important;
}

.date-input {
  flex: 0 0 168px;
  font-family: var(--font-mono);
  color: var(--text-secondary);
}

.quick-btn {
  height: 28px;
  padding: 0 11px;
  border: 1px solid var(--border);
  border-radius: var(--radius-small);
  background: var(--bg-container);
  font-size: 11.5px;
  color: var(--text-secondary);
  transition: all 0.12s ease;
}

.quick-btn:hover {
  border-color: var(--border-strong);
}

.quick-btn.active {
  border-color: var(--accent-blue);
  background: var(--surface-tint-blue);
  color: var(--accent-blue);
  font-weight: 500;
}

/* 开关行 */
.switch-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: 14px 16px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-card);
  background: var(--surface-soft);
}

.switch-label {
  font-size: 12.5px;
  font-weight: 500;
  margin-bottom: 3px;
}

.switch-desc {
  margin: 0;
  font-size: 11px;
  line-height: 1.6;
  color: var(--text-tertiary);
}

.switch {
  flex: none;
  position: relative;
  width: 40px;
  height: 22px;
  border-radius: 999px;
  background: var(--border-strong);
  transition: all var(--dur) var(--ease-standard);
}

.switch.on {
  background: var(--accent-blue);
}

.switch-knob {
  position: absolute;
  top: 2px;
  left: 2px;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: var(--bg-container);
  box-shadow: var(--shadow-seg);
  transition: all var(--dur) var(--ease-standard);
}

.switch.on .switch-knob {
  transform: translateX(18px);
}

.drawer-foot {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding: 14px 24px;
  border-top: 1px solid var(--border-subtle);
}

/* 抽屉滑入 */
.drawer-enter-active,
.drawer-leave-active {
  transition: all var(--dur) var(--ease-standard);
}

.drawer-enter-active .drawer,
.drawer-leave-active .drawer {
  transition: all var(--dur) var(--ease-standard);
}

.drawer-enter-from,
.drawer-leave-to {
  opacity: 0;
}

.drawer-enter-from .drawer,
.drawer-leave-to .drawer {
  transform: translateX(100%);
}

@media (max-width: 1400px) {
  .card-grid {
    grid-template-columns: repeat(2, 1fr);
  }
}

@media (max-width: 900px) {
  .card-grid {
    grid-template-columns: 1fr;
  }
}

/* ── 窄屏适配 ─────────────────────────────────────────────── */
@media (max-width: 768px) {
  .filter-bar {
    flex-direction: column;
    align-items: stretch;
  }

  .filter-group {
    min-width: 0;
  }

  .cat-tabs,
  .range-tabs,
  .status-tabs {
    margin-left: 0;
    flex-wrap: wrap;
  }
}

/* ── 移动端：筛选项各自成块，整行宽度 ─────────────────────── */
@media (max-width: 640px) {
  .filter-group {
    flex: none;
    flex-wrap: wrap;
    gap: 8px;
    height: auto;
    padding: 0;
    border: 0;
    background: transparent;
  }
  .filter-group:focus-within { border-color: transparent; }
  .filter-group .filter-sep { display: none; }
  .filter-field {
    flex: 1 1 100%;
    height: 38px;
    padding: 0 10px;
    border: 1px solid var(--border);
    border-radius: var(--radius-control);
    background: var(--bg-container);
  }
  .filter-field:focus-within { border-color: var(--border-strong); }
  .sort-select.filter-field { flex: 1 1 100%; }
  .filter-field .sort-trigger { flex: 1; justify-content: space-between; }
  .filter-field .search-icon { margin-right: 8px; }
  .filter-field .filter-input { font-size: 16px; }
  .filter-group > .search-submit-btn { flex: 1 1 100%; height: 38px; margin-left: 0; justify-content: center; }

  .status-tabs { width: 100%; margin-left: 0; height: 36px; }
  .status-tab { flex: 1; height: 28px; }

  /* 工具条：视图切换独占一行，新建 + 刷新并排，不再挤成两行 */
  .toolbar { flex-wrap: wrap; }
  .view-toggle { flex: 1 1 100%; }
  .view-toggle button { flex: 1; justify-content: center; height: 32px; }
  .toolbar > .btn-primary { flex: 1 1 auto; justify-content: center; }

  /* 触控目标放大：卡片脚部的图标按钮在手机上不再只有 26px */
  .foot-icon,
  .row-icon-btn { width: 34px; height: 34px; }
}

@media (max-width: 480px) {
  .drawer-head {
    padding: 14px 16px;
  }

  .drawer-body {
    padding: 14px 16px;
  }

  .drawer-foot {
    padding: 12px 16px;
    flex-wrap: wrap;
  }

  .pager {
    flex-wrap: wrap;
    padding: 12px;
  }
}
</style>