<script setup lang="ts">
import { computed, defineComponent, h, onBeforeUnmount, onMounted, ref } from 'vue'
import { RouterView, useRoute, useRouter } from 'vue-router'
import { api, clearToken, type AgentInfo } from '../api'
import BrandLogo from '../components/BrandLogo.vue'
import Toast from '../components/Toast.vue'

const route = useRoute()
const router = useRouter()

const agent = ref<AgentInfo | null>(null)
const collapsed = ref(false)
const mobileOpen = ref(false)
/** 分组折叠状态 */
const collapsedGroups = ref<string[]>([])

// ── 底部菜单与外观面板 ──────────────────────────────────────────
const showUserMenu = ref(false)
const showThemePanel = ref(false)
const userMenuRef = ref<HTMLElement | null>(null)
const themePanelRef = ref<HTMLElement | null>(null)

/** 明暗外观：system / light / dark */
const themeMode = ref<'system' | 'light' | 'dark'>('light')
/** 主题色：default / blue / sky / teal / emerald / amber */
const accent = ref('default')
/** 背景色调：default / cool / olive / moss / sand */
const bgTone = ref('default')

const accentOptions = [
  { key: 'default', label: '默认', color: '#222222' },
  { key: 'blue', label: '科技蓝', color: '#2563eb' },
  { key: 'sky', label: '晴空蓝', color: '#0ea5e9' },
  { key: 'teal', label: '青绿色', color: '#14b8a6' },
  { key: 'emerald', label: '翡翠绿', color: '#10b981' },
  { key: 'amber', label: '琥珀橙', color: '#f59e0b' },
]

const bgOptions = [
  { key: 'default', label: '标准', color: '#f8f8f8' },
  { key: 'cool', label: '冷青灰', color: '#f4f7f9' },
  { key: 'olive', label: '橄榄灰', color: '#f7f7f3' },
  { key: 'moss', label: '青苔灰', color: '#f4f7f5' },
  { key: 'sand', label: '暖米灰', color: '#faf8f4' },
]

/** 把外观设置写进 <html> 的 data-* 属性 */
function applyTheme() {
  const html = document.documentElement
  // 明暗：system 跟随系统
  let mode = themeMode.value
  if (mode === 'system') {
    mode = window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'
  }
  html.dataset.theme = mode

  if (accent.value === 'default') html.removeAttribute('data-accent')
  else html.dataset.accent = accent.value

  if (bgTone.value === 'default') html.removeAttribute('data-bg')
  else html.dataset.bg = bgTone.value

  localStorage.setItem(
    'neptune-theme',
    JSON.stringify({ themeMode: themeMode.value, accent: accent.value, bgTone: bgTone.value }),
  )
}

function loadTheme() {
  try {
    const raw = localStorage.getItem('neptune-theme')
    if (!raw) return
    const t = JSON.parse(raw)
    if (t.themeMode) themeMode.value = t.themeMode
    if (t.accent) accent.value = t.accent
    if (t.bgTone) bgTone.value = t.bgTone
  } catch {
    /* ignore */
  }
}

function pickAccent(k: string) {
  accent.value = k
  applyTheme()
}

function pickBg(k: string) {
  bgTone.value = k
  applyTheme()
}

function pickThemeMode(m: 'system' | 'light' | 'dark') {
  themeMode.value = m
  applyTheme()
}

/** 整卡点击切换用户菜单 */
function toggleUserMenu() {
  showUserMenu.value = !showUserMenu.value
  showThemePanel.value = false
}

/** 外观面板切换（不触发用户菜单） */
function toggleThemePanel() {
  showThemePanel.value = !showThemePanel.value
  showUserMenu.value = false
}

/** 点击面板外部时收起 */
function onDocClick(e: MouseEvent) {
  const t = e.target as Node
  if (userMenuRef.value && !userMenuRef.value.contains(t)) showUserMenu.value = false
  if (themePanelRef.value && !themePanelRef.value.contains(t)) showThemePanel.value = false
}

/** Esc：先关弹出层，再关窄屏侧栏 */
function onKeydown(e: KeyboardEvent) {
  if (e.key !== 'Escape') return
  if (showUserMenu.value) {
    showUserMenu.value = false
    return
  }
  if (showThemePanel.value) {
    showThemePanel.value = false
    return
  }
  if (mobileOpen.value) {
    mobileOpen.value = false
  }
}

function toggleGroup(title: string) {
  const i = collapsedGroups.value.indexOf(title)
  if (i >= 0) {
    collapsedGroups.value.splice(i, 1)
  } else {
    collapsedGroups.value.push(title)
  }
}

const groups = [
  {
    title: '业务概览',
    items: [{ name: 'dashboard', label: '数据概览', icon: 'grid' }],
  },
  {
    title: '卡密管理',
    items: [
      { name: 'generate', label: '生成卡密', icon: 'plus' },
      { name: 'cards', label: '我的卡密', icon: 'card' },
      { name: 'cardTypes', label: '卡密类型', icon: 'tag' },
      { name: 'batches', label: '生成批次', icon: 'layers' },
      { name: 'redeemOrders', label: '领取记录', icon: 'list' },
    ],
  },
  {
    title: '资金与日志',
    items: [
      { name: 'recharge', label: '账户充值', icon: 'wallet' },
      { name: 'ledger', label: '余额流水', icon: 'flow' },
      { name: 'logs', label: '操作日志', icon: 'file' },
    ],
  },
]

/** 图标路径表（Lucide 风格，17×17，stroke 1.7） */
const ICON_PATHS: Record<string, string[]> = {
  // layout-dashboard：四个圆角方块，左上/右下高，右上/左下矮
  grid: [
    'M4 3h5a1 1 0 0 1 1 1v7a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z',
    'M15 3h5a1 1 0 0 1 1 1v3a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z',
    'M15 12h5a1 1 0 0 1 1 1v7a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1v-7a1 1 0 0 1 1-1z',
    'M4 16h5a1 1 0 0 1 1 1v3a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1v-3a1 1 0 0 1 1-1z',
  ],
  // circle-plus：外圆 + 横 + 竖
  plus: ['M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20', 'M8 12h8', 'M12 8v8'],
  // ticket：票券外框（上下缺口）+ 中缝虚线
  card: [
    'M2 9a3 3 0 0 1 0 6v2a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-2a3 3 0 0 1 0-6V7a2 2 0 0 0-2-2H4a2 2 0 0 0-2 2Z',
    'M13 5v2',
    'M13 17v2',
    'M13 11v2',
  ],
  tag: ['M20.6 13.4L12 22l-9-9V4h9l8.6 8.6z', 'M7.5 7.5h.01'],
  layers: ['M12 2L2 7l10 5 10-5-10-5z', 'M2 17l10 5 10-5', 'M2 12l10 5 10-5'],
  // clipboard-list：夹子(rect 转 path) + 板体 + 两行两点的清单
  list: [
    'M9 2h6a1 1 0 0 1 1 1v2a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V3a1 1 0 0 1 1-1z',
    'M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2',
    'M12 11h4',
    'M12 16h4',
    'M8 11h.01',
    'M8 16h.01',
  ],
  flow: ['M3 12h4l3-8 4 16 3-8h4'],
  file: ['M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z', 'M14 2v6h6'],
  wallet: ['M2 7h20v12H2z', 'M2 11h20', 'M16 15h2'],
}

/** 导航图标组件 */
const NavIcon = defineComponent({
  props: { name: { type: String, required: true } },
  setup(props) {
    return () => {
      const paths = ICON_PATHS[props.name] || ICON_PATHS.grid
      return h(
        'svg',
        {
          class: 'nav-icon',
          width: 17,
          height: 17,
          viewBox: '0 0 24 24',
          fill: 'transparent',
          stroke: 'currentColor',
          'stroke-width': 1.7,
          'stroke-linecap': 'round',
          'stroke-linejoin': 'round',
        },
        paths.map((d) => h('path', { d })),
      )
    }
  },
})

const currentTitle = computed(() => (route.meta.title as string) || '')
const currentGroup = computed(() => (route.meta.group as string) || '')

const money = (v: number | undefined) => `¥${(Number(v) || 0).toFixed(2)}`

async function loadAgent() {
  try {
    agent.value = await api.get<AgentInfo>('/api/v1/agent/me')
  } catch {
    // 401 已由全局处理器跳转
  }
}

function logout() {
  clearToken()
  router.push({ name: 'login' })
}

function go(name: string) {
  router.push({ name })
  mobileOpen.value = false
}

defineExpose({ loadAgent })
onMounted(async () => {
  loadTheme()
  applyTheme()
  document.addEventListener('click', onDocClick)
  document.addEventListener('keydown', onKeydown)
  await loadAgent()
})

onBeforeUnmount(() => {
  document.removeEventListener('click', onDocClick)
  document.removeEventListener('keydown', onKeydown)
})
</script>

<template>
  <div class="shell" :class="{ 'is-collapsed': collapsed }">
    <!-- ── 侧栏 ─────────────────────────────────────────────── -->
    <aside class="sidebar" :class="{ 'is-mobile-open': mobileOpen }">
      <div class="brand">
        <div class="brand-logo">
          <BrandLogo :size="20" label="Neptune" />
          <span class="brand-name">Neptune</span>
        </div>
        <span class="brand-tag">代理门户</span>
        <button v-if="false" class="collapse-btn" @click="collapsed = !collapsed">
          <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6">
            <rect x="3" y="4" width="18" height="16" rx="2" />
            <path d="M9 4v16" />
          </svg>
        </button>
      </div>

      <nav class="nav">
        <div v-for="g in groups" :key="g.title" class="nav-group">
          <div class="nav-group-title" @click="toggleGroup(g.title)">
            <span>{{ g.title }}</span>
            <span class="nav-group-count">{{ g.items.length }}</span>
            <svg
              class="group-chevron"
              :class="{ collapsed: collapsedGroups.includes(g.title) }"
              width="12"
              height="12"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
              stroke-linecap="round"
              stroke-linejoin="round"
            >
              <path d="m6 9 6 6 6-6" />
            </svg>
          </div>

          <div v-show="!collapsedGroups.includes(g.title)" class="nav-group-body">
            <button
              v-for="it in g.items"
              :key="it.name"
              class="nav-item"
              :class="{ active: route.name === it.name }"
              @click="go(it.name)"
            >
              <NavIcon :name="it.icon" />
              <span class="nav-label">{{ it.label }}</span>
            </button>
          </div>
        </div>
      </nav>

      <div class="sidebar-footer">
        <div
          class="agent-card"
          ref="userMenuRef"
          role="button"
          tabindex="0"
          aria-haspopup="menu"
          :aria-expanded="showUserMenu"
          @click="toggleUserMenu"
          @keydown.enter.prevent="toggleUserMenu"
          @keydown.space.prevent="toggleUserMenu"
        >
          <div class="agent-avatar">
            {{ (agent?.username || '?').slice(0, 1).toUpperCase() }}
          </div>
          <div class="agent-meta">
            <div class="agent-name">{{ agent?.username || '—' }}</div>
            <div class="agent-balance">余额 {{ money(agent?.balance) }} · v1.0.0</div>
          </div>

          <!-- ⇅ 纯视觉提示：整卡都可点 -->
          <span class="foot-icon chevron-hint" aria-hidden="true">
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
              <path d="m7 15 5 5 5-5M7 9l5-5 5 5" />
            </svg>
          </span>

          <div class="menu-anchor">
            <Transition name="pop">
              <div v-if="showUserMenu" class="user-menu">
                <div class="user-menu-head">代理商：{{ agent?.username || '—' }}</div>
                <div class="user-menu-sep"></div>

                <router-link to="/recharge" class="user-menu-item" @click="showUserMenu = false">
                  <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                    <rect x="2" y="6" width="20" height="13" rx="2" />
                    <path d="M2 10h20" />
                  </svg>
                  账户充值
                </router-link>

                <button class="user-menu-item" @click="showUserMenu = false">
                  <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                    <circle cx="8" cy="15" r="4" />
                    <path d="m10.8 12.2 7.2-7.2 2 2-2 2 2 2-2 2-2-2-1.5 1.5" />
                  </svg>
                  修改登录密码
                </button>

                <div class="user-menu-sep"></div>

                <button class="user-menu-item is-danger" @click="showUserMenu = false; logout()">
                  <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4" />
                    <path d="M16 17l5-5-5-5M21 12H9" />
                  </svg>
                  退出登录
                </button>
              </div>
            </Transition>
          </div>

        </div>
          <!-- 外观设置：独立在卡片右侧 -->
          <div class="menu-anchor" ref="themePanelRef">
            <button class="foot-icon" title="外观设置" @click.stop="toggleThemePanel">
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <rect x="2" y="4" width="20" height="13" rx="2" />
                <path d="M8 21h8M12 17v4" />
              </svg>
            </button>

            <Transition name="pop">
              <div v-if="showThemePanel" class="theme-panel">
                <div class="panel-title">明暗外观</div>
                <div class="seg-group">
                  <button
                    v-for="m in [{ k: 'system', l: '跟随系统' }, { k: 'light', l: '浅色' }, { k: 'dark', l: '深色' }]"
                    :key="m.k"
                    class="seg-btn"
                    :class="{ active: themeMode === m.k }"
                    @click="pickThemeMode(m.k as any)"
                  >
                    {{ m.l }}
                  </button>
                </div>

                <div class="panel-title">主题色</div>
                <div class="swatch-grid">
                  <button
                    v-for="o in accentOptions"
                    :key="o.key"
                    class="swatch"
                    :class="{ active: accent === o.key }"
                    @click="pickAccent(o.key)"
                  >
                    <i class="swatch-dot" :style="{ background: o.color }"></i>
                    {{ o.label }}
                  </button>
                </div>

                <div class="panel-title">背景色调</div>
                <div class="swatch-grid">
                  <button
                    v-for="o in bgOptions"
                    :key="o.key"
                    class="swatch"
                    :class="{ active: bgTone === o.key }"
                    @click="pickBg(o.key)"
                  >
                    <i class="swatch-dot" :style="{ background: o.color }"></i>
                    {{ o.label }}
                  </button>
                </div>
              </div>
            </Transition>
          </div>
      </div>
    </aside>

    <!-- ── 主区 ─────────────────────────────────────────────── -->
    <div class="main">
      <header class="topbar">
        <!-- 桌面：收起/展开侧栏 -->
        <button
          class="side-toggle"
          :title="collapsed ? '展开侧栏' : '收起侧栏'"
          :aria-label="collapsed ? '展开侧栏' : '收起侧栏'"
          @click="collapsed = !collapsed"
        >
          <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
            <rect x="3" y="4" width="18" height="16" rx="2" />
            <path d="M9 4v16" />
          </svg>
        </button>

        <!-- 窄屏才显示：打开侧栏 -->
        <button class="hamburger" aria-label="打开导航菜单" @click="mobileOpen = true">
          <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
            <path d="M4 6h16M4 12h16M4 18h16" />
          </svg>
        </button>

        <div class="crumbs">
          <span class="crumb-group">{{ currentGroup }}</span>
          <span class="crumb-sep">/</span>
          <span class="crumb-current">{{ currentTitle }}</span>
        </div>
        <div class="topbar-actions">
          <div class="balance-pill">
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
              <rect x="2" y="6" width="20" height="13" rx="2" />
              <path d="M2 10h20" />
            </svg>
            <span>{{ money(agent?.balance) }}</span>
          </div>
          <button class="btn btn-primary btn-sm" @click="go('generate')">
            <span class="plus-circle">
              <svg width="9" height="9" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3">
                <path d="M12 5v14M5 12h14" />
              </svg>
            </span>
            生成卡密
          </button>
        </div>
      </header>

      <main class="content">
        <RouterView :agent="agent" @refresh-agent="loadAgent" />
      </main>
    </div>

    <!-- 窄屏侧栏遮罩：点空白处收起 -->
    <Transition name="mask-fade">
      <div v-if="mobileOpen" class="sidebar-mask" @click="mobileOpen = false"></div>
    </Transition>

    <Toast />
  </div>
</template>

<style scoped>
.shell {
  display: flex;
  height: 100vh;
  overflow: hidden;
  background: var(--bg-layout);
}

/* ── 侧栏 ───────────────────────────────────────────────────────────── */
.sidebar {
  width: var(--sidebar-width);
  flex: none;
  display: flex;
  flex-direction: column;
  padding: 16px 14px 14px;
  background: var(--bg-layout);
  border-right: 1px solid var(--border);
  transition: width 0.18s ease;
  /* 不能 hidden：底部弹出层要能溢出侧栏边界，否则会被裁切 */
  overflow: visible;
}

.brand {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 32px;
  margin-bottom: 20px;
  padding: 0 4px;
}

.brand-logo {
  display: flex;
  align-items: center;
  gap: 7px;
  font-weight: 600;
  font-size: 15px;
  letter-spacing: -0.2px;
  white-space: nowrap;
}

.brand-name {
  color: var(--text-primary);
}

.brand-tag {
  padding: 2px 7px;
  border-radius: var(--radius-small);
  background: var(--bg-muted);
  font-size: 11px;
  font-weight: 500;
  color: var(--text-secondary);
  white-space: nowrap;
}

.collapse-btn {
  cursor: pointer;
  margin-left: auto;
  width: 26px;
  height: 26px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
}

.collapse-btn:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

/* 折叠态：72px 宽，图标居中，分组分隔线保留 */
.is-collapsed .sidebar {
  width: 72px;
  padding-left: 12px;
  padding-right: 12px;
}

.is-collapsed .brand {
  justify-content: center;
  padding: 0;
}

.is-collapsed .brand-logo {
  gap: 0;
}

.is-collapsed .brand-name,
.is-collapsed .brand-tag,
.is-collapsed .collapse-btn {
  cursor: pointer;
  display: none;
}

/* 折叠时标题收成 0 高，但分隔线保留 —— 靠 nav-group 自己的 border */
.is-collapsed .nav-group {
  padding-bottom: 10px;
  margin-bottom: 10px;
}

.is-collapsed .nav-group-title {
  opacity: 0;
  height: 0;
  padding: 0;
  margin: 0;
  overflow: hidden;
  pointer-events: none;
}

.is-collapsed .nav-label {
  display: none;
}

.is-collapsed .nav-item {
  justify-content: center;
  padding: 0;
  height: 40px;
}

.is-collapsed .nav-item.active::before {
  display: none;
}

/* 折叠时图标略微放大，单图标更好认 */
.is-collapsed .nav-icon {
  width: 19px;
  height: 19px;
  opacity: 0.7;
}

.is-collapsed .nav-item.active .nav-icon {
  opacity: 1;
}

.nav {
  flex: 1;
  overflow-y: auto;
  overflow-x: hidden;
  padding-right: 2px;
  /* 折叠动画时靠自身裁切，不依赖 sidebar */
  scrollbar-width: thin;
}

/* 分组之间有分隔线，边界更清楚 */
.nav-group {
  padding-bottom: 12px;
  margin-bottom: 12px;
  border-bottom: 1px solid var(--border);
}

.nav-group:last-child {
  border-bottom: none;
  margin-bottom: 0;
}

/* 分组标题：可点击折叠，右侧 chevron */
.nav-group-title {
  display: flex;
  align-items: center;
  gap: 6px;
  height: 26px;
  cursor: pointer;
  padding: 0 12px;
  margin-bottom: 4px;
  font-size: var(--fs-small);
  font-weight: 500;
  color: var(--text-tertiary);
  white-space: nowrap;
  cursor: pointer;
  border-radius: var(--radius-small);
  transition: color 0.12s ease;
}

.nav-group-title:hover {
  color: var(--text-secondary);
}

.nav-group-count {
  font-weight: 400;
  opacity: 0.7;
}

.group-chevron {
  margin-left: auto;
  opacity: 0.55;
  transition: transform 0.16s ease;
}

.group-chevron.collapsed {
  transform: rotate(-90deg);
}

.nav-group-body {
  display: flex;
  flex-direction: column;
  gap: 1px;
  padding: 0 2px;
}

/* 菜单项：左右留 2px 空隙，卡片不贴满，选中态更透气 */
.nav-item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 11px;
  width: 100%;
  height: 37px;
  cursor: pointer;
  padding: 0 12px 0 14px;
  border-radius: var(--radius-card);
  font-size: var(--fs-body);
  font-weight: 400;
  color: var(--text-secondary);
  text-align: left;
  white-space: nowrap;
  transition: background 0.12s ease, color 0.12s ease, box-shadow 0.12s ease;
}

.nav-item:hover:not(.active) {
  background: var(--fill-hover);
  color: var(--text-primary);
}

/* 选中态：白底 + 双层柔和阴影 + 左边缘 3px 深色竖线 */
.nav-item.active {
  background: var(--bg-container);
  color: var(--text-primary);
  font-weight: 500;
  box-shadow: var(--shadow-nav-active);
}

.nav-item.active::before {
  content: '';
  position: absolute;
  left: 0;
  top: 50%;
  transform: translateY(-50%);
  width: 3px;
  height: 17px;
  border-radius: 0 2px 2px 0;
  background: var(--text-primary);
}

.nav-icon {
  flex: none;
  width: 17px;
  height: 17px;
  opacity: 0.55;
  transition: opacity 0.12s ease;
}

.nav-item:hover .nav-icon {
  opacity: 0.8;
}

.nav-item.active .nav-icon {
  opacity: 1;
}

/* ── 侧栏底部 ──────────────────────────────────────────────────────── */
.sidebar-footer {
  margin-top: auto;
  padding-top: 10px;
  border-top: 1px solid var(--border);
  display: flex;
  align-items: center;
  gap: 2px;
}

.agent-card {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 8px;
  /* 按内容收窄，只包住头像+账号+余额+提示箭头 */
  flex: 0 1 auto;
  min-width: 0;
  max-width: calc(100% - 30px);
  /* 整卡可点 */
  cursor: pointer;
  border-radius: var(--radius-small);
  transition: background var(--dur-fast) ease;
}

/* 账号名过长时截断，不撑破卡片 */
.agent-meta {
  min-width: 0;
  overflow: hidden;
}

.agent-name {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.agent-balance {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.agent-card:hover {
  background: var(--fill-hover);
}

.agent-card:focus-visible {
  outline: var(--focus-ring-width) solid var(--focus-ring);
  outline-offset: 2px;
}

/* 展开时保持高亮，提示当前选中的是这张卡 */
.agent-card[aria-expanded='true'] {
  background: var(--fill-hover);
}

/* ⇅ 只是视觉提示，不单独响应点击 */
.chevron-hint {
  pointer-events: none;
  opacity: 0.6;
}

.agent-avatar {
  width: 26px;
  height: 26px;
  flex: none;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--bg-muted);
  font-size: 12px;
  font-weight: 600;
  color: var(--text-secondary);
}

.agent-meta {
  min-width: 0;
  flex: 1;
}

.agent-name {
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.agent-balance {
  font-size: 11px;
  color: var(--text-tertiary);
  white-space: nowrap;
}

.logout-btn,
.foot-icon {
  width: 26px;
  height: 26px;
  cursor: pointer;
  flex: none;
  display: grid;
  place-items: center;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
  transition: background 0.12s ease, color 0.12s ease;
}

.logout-btn:hover,
.foot-icon:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

.is-collapsed .agent-meta,
.is-collapsed .logout-btn,
.is-collapsed .foot-icon {
  display: none;
}

.is-collapsed .agent-card {
  justify-content: center;
}

/* ── 主区 ──────────────────────────────────────────────────────────── */
.main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: var(--bg-layout);
}

.topbar {
  height: 56px;
  flex: none;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 24px;
  border-bottom: 1px solid var(--border);
  background: var(--bg-layout);
}

.crumbs {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: var(--fs-body);
  min-width: 0;
}

.crumb-group {
  color: var(--text-tertiary);
}

.crumb-sep {
  color: var(--border-strong);
}

.crumb-current {
  color: var(--text-primary);
  font-weight: 500;
}

.topbar-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-left: auto;
}

.balance-pill {
  display: flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: var(--fs-caption);
  font-weight: 500;
  color: var(--text-primary);
}

/* 主按钮里的「+」：白色描边空心圆（Vento 同款） */
.plus-circle {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
  flex: none;
  border-radius: 50%;
  border: 1.5px solid currentColor;
  background: transparent;
}

.content {
  flex: 1;
  overflow-y: auto;
  padding: 24px;
}

/* ── 汉堡按钮（仅窄屏可见）─────────────────────────────────── */
/* ── 折叠/展开侧栏（桌面常驻）── */
.side-toggle {
  display: grid;
  flex: none;
  place-items: center;
  width: 30px;
  height: 30px;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
  cursor: pointer;
  transition: background var(--dur-fast) ease, color var(--dur-fast) ease;
}
.side-toggle:hover {
  background: var(--bg-muted);
  color: var(--text-primary);
}

.hamburger {
  display: none;
  flex: none;
  width: 34px;
  height: 34px;
  margin-right: 4px;
  place-items: center;
  border-radius: var(--radius-small);
  color: var(--text-secondary);
  cursor: pointer;
  transition: background var(--dur-fast) ease, color var(--dur-fast) ease;
}

.hamburger:hover {
  background: var(--fill-hover);
  color: var(--text-primary);
}

/* ── 窄屏侧栏遮罩 ─────────────────────────────────────────── */
.sidebar-mask {
  display: none;
  position: fixed;
  inset: 0;
  z-index: 99;
  background: var(--overlay);
  backdrop-filter: none;
}

.mask-fade-enter-active,
.mask-fade-leave-active {
  transition: opacity var(--dur-base) ease;
}

.mask-fade-enter-from,
.mask-fade-leave-to {
  opacity: 0;
}

/* ── 1024：内容区左右留白收窄 ─────────────────────────────── */
@media (max-width: 1024px) {
  .topbar {
    padding: 0 var(--space-4);
  }
  .content {
    padding: var(--space-4);
  }
}

/* ── 900：侧栏转抽屉 ──────────────────────────────────────── */
@media (max-width: 900px) {
  .hamburger {
    display: grid;
  }

  .sidebar {
    position: fixed;
    z-index: 100;
    top: 0;
    left: 0;
    height: 100vh;
    transform: translateX(-100%);
    transition: transform var(--dur-base) var(--ease-standard);
    background: var(--bg-container);
  }

  .sidebar.is-mobile-open {
    transform: translateX(0);
    box-shadow: var(--shadow-dialog);
  }

  .sidebar-mask {
    display: block;
  }

  /* 抽屉态下不需要折叠按钮 */
  .collapse-btn {
  cursor: pointer;
    display: none;
  }

  /* 抽屉里恢复完整文字，避免沿用 collapsed 的隐藏 */
  .sidebar .nav-label,
  .sidebar .agent-meta {
    display: block;
  }

  .sidebar .nav-item {
    justify-content: flex-start;
    padding: 0 var(--space-3) 0 14px;
  }

  .content {
    padding: var(--space-3);
  }
}

/* ── 768：面包屑只留末级，顶栏压紧 ────────────────────────── */
@media (max-width: 768px) {
  .topbar {
    height: 52px;
    padding: 0 var(--space-3);
    gap: var(--space-2);
  }

  .crumb-group,
  .crumb-sep {
    display: none;
  }

  .crumbs {
    min-width: 0;
    overflow: hidden;
  }

  .crumb-current {
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    font-size: var(--fs-caption);
  }

  .topbar-actions {
    gap: 6px;
    flex: none;
  }

  /* 余额胶囊只留数字，收窄内边距 */
  .balance-pill {
    padding: 0 8px;
    font-size: var(--fs-small);
  }

  .balance-pill svg {
    display: none;
  }
}

/* ── 375：顶栏只留核心动作 ────────────────────────────────── */
@media (max-width: 480px) {
  .topbar {
    padding: 0 var(--space-2);
  }

  .balance-pill {
    display: none;
  }

  /* 「生成卡密」按钮收成纯图标 */
  .topbar-actions .btn-primary {
    width: 32px;
    height: 32px;
    padding: 0;
    font-size: 0;
    gap: 0;
  }

  .topbar-actions .btn-primary .plus-circle {
    width: 16px;
    height: 16px;
  }

  .content {
    padding: var(--space-2);
  }
}

/* ── 底部弹出层（账户菜单 / 外观面板）──────────────────────── */
.menu-anchor {
  position: relative;
  flex: none;
  display: flex;
}

/* 账户菜单 */
.user-menu {
  position: absolute;
  left: 0;
  bottom: calc(100% + 10px);
  z-index: 80;
  min-width: 190px;
  padding: 6px;
  border-radius: var(--radius-card);
  background: var(--bg-container);
  box-shadow: var(--shadow-pop);
}

.user-menu-head {
  padding: 8px 10px 10px;
  font-size: 12px;
  color: var(--text-tertiary);
}

.user-menu-sep {
  height: 1px;
  margin: 2px 4px 6px;
  background: var(--border-subtle);
}

.user-menu-item {
  display: flex;
  align-items: center;
  gap: 9px;
  width: 100%;
  height: 36px;
  cursor: pointer;
  padding: 0 10px;
  border-radius: var(--radius-control);
  font-size: 13px;
  color: var(--text-primary);
  text-align: left;
  transition: background 0.1s ease;
}

.user-menu-item:hover {
  background: var(--fill-hover);
}

.user-menu-item.is-danger {
  color: var(--danger-text-bright);
}

.user-menu-item.is-danger:hover {
  background: var(--surface-tint-danger);
}

/* 外观面板 */
.theme-panel {
  position: absolute;
  left: 0;
  right: auto;
  bottom: calc(100% + 10px);
  z-index: 80;
  width: 336px;
  max-width: calc(100vw - 32px);
  padding: 14px 16px 16px;
  border-radius: var(--radius-card);
  background: var(--bg-container);
  box-shadow: var(--shadow-pop-lg);
}

.panel-title {
  font-size: 12px;
  color: var(--text-tertiary);
  margin: 0 0 8px;
}

.panel-title:not(:first-child) {
  margin-top: 16px;
}

/* 明暗分段 */
.seg-group {
  display: flex;
  gap: 1px;
  padding: 3px;
  border-radius: var(--radius-control);
  background: var(--surface-subtle);
}

.seg-btn {
  flex: 1;
  height: 28px;
  cursor: pointer;
  border-radius: var(--radius-small);
  font-size: 12px;
  color: var(--text-tertiary);
  white-space: nowrap;
  transition: background 0.12s ease, color 0.12s ease, box-shadow 0.12s ease;
}

.seg-btn:hover:not(.active) {
  color: var(--text-secondary);
}

.seg-btn.active {
  background: var(--bg-container);
  color: var(--text-primary);
  font-weight: 500;
  box-shadow: var(--shadow-seg);
}

/* 色板网格 */
.swatch-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 6px;
}

.swatch {
  display: flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  cursor: pointer;
  padding: 0 9px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: 11.5px;
  color: var(--text-secondary);
  white-space: nowrap;
  transition: border-color 0.12s ease, background 0.12s ease;
}

.swatch:hover {
  border-color: var(--border-strong);
}

/* 选中：蓝边（对齐原版） */
.swatch.active {
  border-color: var(--accent-blue);
  box-shadow: 0 0 0 1px var(--accent-blue);
  color: var(--text-primary);
}

.swatch-dot {
  width: 11px;
  height: 11px;
  flex: none;
  border-radius: 50%;
  border: 1px solid var(--border-card);
}

/* 弹出动画 */
.pop-enter-active,
.pop-leave-active {
  transition: opacity 0.14s ease, transform 0.14s ease;
}

.pop-enter-from,
.pop-leave-to {
  opacity: 0;
  transform: translateY(6px);
}

</style>
