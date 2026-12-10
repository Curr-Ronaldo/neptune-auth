<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { adminApi, clearAdminToken, type AdminInfo } from '../api/admin'
import BrandLogo from '../components/BrandLogo.vue'

const route = useRoute()
const router = useRouter()

const admin = ref<AdminInfo | null>(null)
const collapsed = ref(false)
/** 折叠的分组标题 */
const collapsedGroups = ref<string[]>([])
function toggleGroup(title: string) {
  const i = collapsedGroups.value.indexOf(title)
  if (i >= 0) collapsedGroups.value.splice(i, 1)
  else collapsedGroups.value.push(title)
}
const mobileOpen = ref(false)
const showUserMenu = ref(false)
const loading = ref(true)

/* ══ 外观设置 ══ */
const themeMode = ref<'system' | 'light' | 'dark'>('system')
const accent = ref('default')
const bgTone = ref('default')
const showThemePanel = ref(false)
const themePanelRef = ref<HTMLElement | null>(null)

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

function applyTheme() {
  const html = document.documentElement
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
    'neptune-admin-theme',
    JSON.stringify({ themeMode: themeMode.value, accent: accent.value, bgTone: bgTone.value }),
  )
}

function loadTheme() {
  try {
    const raw = localStorage.getItem('neptune-admin-theme')
    if (!raw) return
    const t = JSON.parse(raw)
    if (t.themeMode) themeMode.value = t.themeMode
    if (t.accent) accent.value = t.accent
    if (t.bgTone) bgTone.value = t.bgTone
  } catch { /* ignore */ }
}

function pickAccent(k: string) { accent.value = k; applyTheme() }
function pickBg(k: string) { bgTone.value = k; applyTheme() }
function pickThemeMode(m: 'system' | 'light' | 'dark') { themeMode.value = m; applyTheme() }

function toggleThemePanel() {
  showThemePanel.value = !showThemePanel.value
  showUserMenu.value = false
}

/**
 * 菜单：目前只开放三个模块，其余页面文件与路由保留，逐个完善后再挂上来。
 *
 * 待启用（路由已存在，加回 items 即可）：
 *   用户管理：在线会话 adminSessions / 用户日志 adminAuthLogs / 黑名单 adminBans / 风控预警 adminRisk
 *   代理管理：adminAgents / adminAgentTiers / adminAgentBalance
 *   卡密与库存：adminCards / adminCardTypes / adminBatches / adminRedeems
 *   加时与补偿：adminExtend / adminCompensation / adminExtendLogs
 *   定价与营销：adminPricing / adminCampaigns / adminRechargeCodes / adminRechargeOrders
 *   资金：adminLedger / adminSettlement
 *   系统：adminAdmins / adminAudit / adminSettings / adminNotices
 */
const navGroups = [
  {
    title: '运营概览',
    items: [{ name: 'adminDashboard', label: '平台总览', icon: 'grid', status: '' }],
  },
  {
    title: '用户管理',
    items: [
      { name: 'adminUsers', label: '终端用户', icon: 'users', status: '' },
      { name: 'adminCardLogs', label: '卡密日志', icon: 'file', status: '' },
    ],
  },
  {
    title: '卡密管理',
    items: [
      { name: 'adminCardsGenerate', label: '生成卡密', icon: 'plus', status: '' },
      { name: 'adminCardsAll', label: '全部卡密', icon: 'ticket', status: '' },
      { name: 'adminCardTypes', label: '卡密类型', icon: 'tag', status: '' },
      { name: 'adminBatches', label: '生成批次', icon: 'stack', status: '' },
      { name: 'adminCardRedeemOrders', label: '领取记录', icon: 'clipboard', status: '' },
    ],
  },
  {
    title: '充值与财务',
    items: [
      { name: 'adminRechargeCodes', label: '充值卡密', icon: 'ticket', status: '' },
      { name: 'adminLedger', label: '余额流水', icon: 'flow', status: '' },
      { name: 'adminSettlement', label: '财务结算', icon: 'receipt', status: '' },
    ],
  },
  {
    title: '定价管理',
    items: [
      { name: 'adminPricing', label: '平台基准单价', icon: 'price', status: '' },
    ],
  },
  {
    title: '代理管理',
    items: [
      { name: 'adminAgents', label: '代理列表', icon: 'user', status: '' },
      { name: 'adminAgentTiers', label: '代理等级', icon: 'layers', status: '' },
    ],
  },
  {
    title: '资料与设置',
    items: [
      { name: 'adminConfig', label: '配置', icon: 'gear', status: '' },
      { name: 'adminApiDocs', label: 'API 文档', icon: 'book', status: '' },
    ],
  },
]

const visibleGroups = computed(() =>
  navGroups
    .map((g) => ({ ...g, items: g.items.filter((i) => router.hasRoute(i.name)) }))
    .filter((g) => g.items.length > 0)
)

const currentTitle = computed(() => (route.meta.title as string) || '平台总览')
const currentGroup = computed(() => (route.meta.group as string) || '运营概览')

const roleLabel = computed(() => {
  const r = admin.value?.role
  if (r === 'superadmin') return '超级管理员'
  if (r === 'operator') return '运营'
  if (r === 'support') return '客服'
  return '管理员'
})

/** 图标路径表（Lucide 风格） */
const ICONS: Record<string, string[]> = {
  grid: ['M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z'],
  users: ['M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2', 'M9 3a4 4 0 1 0 0 8 4 4 0 0 0 0-8', 'M22 21v-2a4 4 0 0 0-3-3.87', 'M16 3.13a4 4 0 0 1 0 7.75'],
  user: ['M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2', 'M12 3a4 4 0 1 0 0 8 4 4 0 0 0 0-8'],
  pulse: ['M22 12h-4l-3 9L9 3l-3 9H2'],
  file: ['M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z', 'M14 2v6h6', 'M8 13h8M8 17h5'],
  book: ['M4 4h6a2 2 0 0 1 2 2v14a2 2 0 0 0-2-2H4z', 'M20 4h-6a2 2 0 0 0-2 2v14a2 2 0 0 1 2-2h6z'],
  ban: ['M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18', 'm5.6 5.6 12.8 12.8'],
  shield: ['M12 2 4 6v6c0 5 3.5 8.5 8 10 4.5-1.5 8-5 8-10V6l-8-4z'],
  layers: ['m12 2 9 5-9 5-9-5 9-5z', 'm3 12 9 5 9-5', 'm3 17 9 5 9-5'],
  wallet: ['M20 8H4a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-8a2 2 0 0 0-2-2z', 'M18 12h.01', 'M2 10V7a2 2 0 0 1 2-2h12'],
  card: ['M2 7a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2z', 'M2 10h20'],
  tag: ['M20.6 13.4 12 22l-9-9 8.6-8.6a2 2 0 0 1 1.4-.6h6a2 2 0 0 1 2 2v6a2 2 0 0 1-.4 1.2z', 'M7.5 7.5h.01'],
  stack: ['m12 2 9 5-9 5-9-5 9-5z', 'm3 12 9 5 9-5', 'm3 17 9 5 9-5'],
  clipboard: ['M16 4h2a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h2', 'M9 2h6v4H9z'],
  clock: ['M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18', 'M12 7v5l3 2'],
  gift: ['M20 12v9H4v-9', 'M2 7h20v5H2z', 'M12 22V7', 'M12 7H7.5a2.5 2.5 0 0 1 0-5C11 2 12 7 12 7z', 'M12 7h4.5a2.5 2.5 0 0 0 0-5C13 2 12 7 12 7z'],
  price: ['M12 2v20', 'M17 6H9.5a3.5 3.5 0 0 0 0 7h5a3.5 3.5 0 0 1 0 7H6'],
  plus: ['M12 5v14M5 12h14'],
  flow: ['M3 12h4l3-9 4 18 3-9h4'],
  spark: ['m12 3 1.9 5.8L20 11l-6.1 2.2L12 19l-1.9-5.8L4 11l6.1-2.2z'],
  ticket: ['M3 8a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2 2 2 0 0 0 0 4 2 2 0 0 0 0 4 2 2 0 0 1-2 2H5a2 2 0 0 1-2-2 2 2 0 0 0 0-4 2 2 0 0 0 0-4z', 'M13 6v2M13 11v2M13 16v2'],
  key: ['M14 2a5 5 0 1 1-4.9 6H7v3H4v3H2v-4l7.1-7.1A5 5 0 0 1 14 2z', 'M17 6h.01'],
  history: ['M3 12a9 9 0 1 0 3-6.7L3 8', 'M3 3v5h5', 'M12 7v5l4 2'],
  check: ['M20 6 9 17l-5-5'],
  receipt: ['M4 2v20l2-1 2 1 2-1 2 1 2-1 2 1 2-1 2 1V2l-2 1-2-1-2 1-2-1-2 1-2-1-2 1z', 'M8 7h8M8 11h8M8 15h5'],
  trend: ['M3 17l6-6 4 4 8-8', 'M17 7h4v4'],
  calc: ['M4 2h16v20H4z', 'M8 6h8M8 11h.01M12 11h.01M16 11h.01M8 15h.01M12 15h.01M16 15h.01M8 19h8'],
  bell: ['M18 8a6 6 0 1 0-12 0c0 7-3 9-3 9h18s-3-2-3-9', 'M13.7 21a2 2 0 0 1-3.4 0'],
  gear: ['M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6z', 'M19.4 15a1.7 1.7 0 0 0 .3 1.9l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.9-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1-1.5 1.7 1.7 0 0 0-1.9.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.9 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1 1.7 1.7 0 0 0-.3-1.9l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.9.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.9-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.9V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z'],
}

async function loadMe() {
  try {
    admin.value = await adminApi.get<AdminInfo>('/auth/me')
  } catch {
    // 401 已由 api 层处理跳转
  } finally {
    loading.value = false
  }
}

function go(name: string) {
  if (!router.hasRoute(name)) return
  router.push({ name })
  mobileOpen.value = false
}

function logout() {
  clearAdminToken()
  router.replace('/admin_panel/login')
}

function onKeydown(e: KeyboardEvent) {
  if (e.key !== 'Escape') return
  if (showUserMenu.value) {
    showUserMenu.value = false
    return
  }
  if (mobileOpen.value) {
    mobileOpen.value = false
  }
}

function onDocClick(e: MouseEvent) {
  if (!showUserMenu.value) return
  const t = e.target as HTMLElement
  if (!t.closest('.admin-card')) {
    showUserMenu.value = false
  }
}

onMounted(() => {
  loadTheme()
  applyTheme()
  loadMe()
  document.addEventListener('keydown', onKeydown)
  document.addEventListener('click', onDocClick)
})

onBeforeUnmount(() => {
  document.removeEventListener('keydown', onKeydown)
  document.removeEventListener('click', onDocClick)
})
</script>

<template>
  <div class="admin-shell" :class="{ 'is-collapsed': collapsed }">
    <!-- ── 侧栏 ─────────────────────────────────────────────── -->
    <aside class="admin-sidebar" :class="{ 'is-mobile-open': mobileOpen }">
      <div class="brand">
        <div class="brand-logo">
          <BrandLogo :size="20" label="Neptune" />
          <span v-show="!collapsed" class="brand-name">Neptune</span>
        </div>
        <span v-show="!collapsed" class="brand-tag">管理端</span>
        <button v-if="false" class="collapse-btn" @click="collapsed = !collapsed">
          <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6">
            <rect x="3" y="4" width="18" height="16" rx="2" />
            <path d="M9 4v16" />
          </svg>
        </button>
      </div>

      <nav class="sidebar-nav">
        <div v-for="g in visibleGroups" :key="g.title" class="nav-group">
          <div
            v-show="!collapsed"
            class="nav-group-title"
            role="button"
            tabindex="0"
            @click="toggleGroup(g.title)"
            @keydown.enter.prevent="toggleGroup(g.title)"
          >
            <span class="ngt-name">{{ g.title }}</span>
            <span class="ngt-count">{{ g.items.length }}</span>
            <svg class="group-chevron" :class="{ collapsed: collapsedGroups.includes(g.title) }"
                 width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="m6 9 6 6 6-6" />
            </svg>
          </div>
          <div v-show="collapsed || !collapsedGroups.includes(g.title)" class="nav-group-body">
            <button
              v-for="it in g.items"
              :key="it.name"
              class="nav-item"
              :class="{ active: route.name === it.name, soon: it.status === 'soon' }"
              :title="collapsed ? it.label : ''"
              @click="go(it.name)"
            >
              <svg class="nav-icon" width="16" height="16" viewBox="0 0 24 24" fill="none"
                   stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <path v-for="(d, i) in ICONS[it.icon] || []" :key="i" :d="d" />
              </svg>
              <span v-show="!collapsed" class="nav-label">{{ it.label }}</span>
            </button>
          </div>
        </div>
      </nav>

      <!-- 底部管理员卡片 -->
      <div class="sidebar-footer">
        <div
          class="admin-card"
          ref="userMenuRef"
          role="button"
          tabindex="0"
          aria-haspopup="menu"
          :aria-expanded="showUserMenu"
          @click="showUserMenu = !showUserMenu"
          @keydown.enter.prevent="showUserMenu = !showUserMenu"
        >
          <div class="admin-avatar">{{ (admin?.username || '?').slice(0, 1).toUpperCase() }}</div>
          <div v-show="!collapsed" class="admin-meta">
            <div class="admin-name">{{ admin?.username || '—' }}</div>
            <div class="admin-role">{{ roleLabel }}</div>
          </div>

          <!-- ⇅ 纯视觉提示：整卡可点 -->
          <span v-show="!collapsed" class="chevron-hint" aria-hidden="true">
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
              <path d="m7 15 5 5 5-5M7 9l5-5 5 5" />
            </svg>
          </span>

          <!-- 外观设置（独立按钮，不触发用户菜单） -->
          <div v-show="!collapsed" ref="themePanelRef" class="theme-anchor">
            <button class="foot-icon" title="外观设置" @click.stop="toggleThemePanel">
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                   stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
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

          <div class="menu-anchor">
            <Transition name="pop">
              <div v-if="showUserMenu" class="user-menu">
                <div class="user-menu-head">{{ roleLabel }}：{{ admin?.username || "—" }}</div>
                <div class="user-menu-sep"></div>
                <button class="user-menu-item" @click="showUserMenu = false">
                  <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                    <circle cx="8" cy="15" r="4" />
                    <path d="m10.8 12.2 7.2-7.2 2 2-2 2 2 2-2 2-2-2-1.5 1.5" />
                  </svg>
                  修改登录密码
                </button>
                <div class="user-menu-sep"></div>
                <button class="user-menu-item is-danger" @click="logout">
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
      </div>
    </aside>

    <Transition name="mask-fade">
      <div v-if="mobileOpen" class="sidebar-mask" @click="mobileOpen = false" />
    </Transition>

    <!-- ── 主区 ─────────────────────────────────────────────── -->
    <div class="admin-main">
      <header class="admin-topbar">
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

        <button class="hamburger" aria-label="打开导航菜单" @click="mobileOpen = true">
          <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="1.8" stroke-linecap="round">
            <path d="M4 6h16M4 12h16M4 18h16" />
          </svg>
        </button>

        <div class="crumb">
          <span class="crumb-group">{{ currentGroup }}</span>
          <span class="crumb-sep">/</span>
          <span class="crumb-current">{{ currentTitle }}</span>
        </div>

      </header>

      <main class="admin-content">
        <router-view v-slot="{ Component }">
          <Transition name="page-fade" mode="out-in">
            <component :is="Component" :key="route.path" />
          </Transition>
        </router-view>
      </main>
    </div>
  </div>
</template>

<style scoped>
/* ═══ 布局基座（视觉变量由 admin-ui.css 的 .admin-shell 提供）═════ */
.admin-shell {
  display: flex;
  min-height: 100vh;
  background: var(--a-bg);
  color: var(--a-ink);
}

/* ═══ 侧栏 ═══════════════════════════════════════════════════════ */
.admin-sidebar {
  position: fixed;
  top: 0;
  left: 0;
  bottom: 0;
  z-index: 30;
  display: flex;
  flex-direction: column;
  width: var(--sidebar-width);
  padding: 12px 8px 8px;
  background: var(--a-surface);
  border-right: 1px solid var(--a-line);
  transition: width var(--a-dur-2) var(--a-ease), transform var(--a-dur-3) var(--a-ease);
}

.admin-shell.is-collapsed .admin-sidebar {
  width: 52px;
  padding-left: 10px;
  padding-right: 10px;
}

/* ── 品牌区 ── */
.brand {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 32px;
  margin-bottom: 12px;
  padding: 0 6px;
}
.brand-logo {
  display: flex;
  align-items: center;
  gap: 6px;
  font-weight: 600;
  font-size: var(--fs-body);
  letter-spacing: -0.2px;
  white-space: nowrap;
  color: var(--text-primary);
}
.brand-tag {
  padding: 2.5px 7px;
  border-radius: 5px;
  background: var(--a-bg-subtle);
  box-shadow: inset 0 0 0 1px var(--a-line);
  font-size: 10.5px;
  font-weight: 500;
  color: var(--a-ink-3);
  white-space: nowrap;
}
.collapse-btn {
  margin-left: auto;
  width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  border-radius: 6px;
  color: var(--a-ink-4);
  cursor: pointer;
  transition: background var(--a-dur-1) var(--a-ease),
              color var(--a-dur-1) var(--a-ease);
}
.collapse-btn:hover {
  background: var(--a-bg-subtle);
  color: var(--a-ink);
}
.is-collapsed .brand { justify-content: center; padding: 0; }
.is-collapsed .brand-logo { gap: 0; }

/* ── 导航 ── */
.sidebar-nav {
  flex: 1;
  overflow-y: auto;
  overflow-x: hidden;
  scrollbar-width: thin;
  scrollbar-color: var(--a-line-strong) transparent;
  padding-right: 2px;
}
.sidebar-nav::-webkit-scrollbar { width: 5px; }
.sidebar-nav::-webkit-scrollbar-thumb {
  background: var(--a-line-strong);
  border-radius: 3px;
}

/* ══ 侧边栏（与代理端 1:1 一致）══ */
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

.nav-label {
  flex: 1;
  text-align: left;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  min-width: 0;
}
.soon-tag {
  flex: none;
  padding: 1px 5px;
  border-radius: 4px;
  background: var(--a-bg-subtle);
  font-size: 9.5px;
  font-weight: 500;
  color: var(--a-ink-4);
}
.is-collapsed .nav-group-title {
  opacity: 0;
  height: 0;
  padding: 0;
  margin: 0;
  overflow: hidden;
  pointer-events: none;
}
.is-collapsed .nav-item {
  justify-content: center;
  padding: 0;
  height: 40px;
}
.is-collapsed .nav-item.active::before { display: none; }
.is-collapsed .nav-icon { width: 19px; height: 19px; opacity: 0.7; }
.is-collapsed .nav-label { display: none; }
.is-collapsed .nav-group-body { padding: 0 6px; }
.is-collapsed .nav-group {
  border-top: none;
  padding-top: 0;
  padding-bottom: 4px;
  margin-bottom: 4px;
}

/* ── 底部账号卡 ── */
.sidebar-footer {
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px solid var(--a-line-faint);
  display: flex;
  align-items: center;
}
.admin-card {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 6px 8px;
  flex: 0 1 auto;
  min-width: 0;
  max-width: 100%;
  border-radius: 9px;
  cursor: pointer;
  transition: background var(--a-dur-1) var(--a-ease);
}
.admin-card:hover,
.admin-card[aria-expanded='true'] {
  background: var(--a-bg-subtle);
}
.admin-avatar {
  flex: none;
  width: 26px;
  height: 26px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--bg-muted);
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 600;
}
/* ══ 外观设置 ══ */
.theme-anchor { position: relative; flex: none; }
.foot-icon {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
  cursor: pointer;
  transition: background var(--dur) var(--ease-standard), color var(--dur) var(--ease-standard);
}
.foot-icon:hover { background: var(--bg-muted); color: var(--text-primary); }

.theme-panel {
  position: absolute;
  left: 0;
  right: auto;
  bottom: calc(100% + 12px);
  z-index: 80;
  width: 336px;
  padding: 14px 16px 16px;
  border-radius: var(--radius-card);
  background: var(--bg-container);
  border: 1px solid var(--border);
  box-shadow: 0 12px 32px rgba(24, 24, 27, 0.12), 0 2px 8px rgba(24, 24, 27, 0.06);
}

.panel-title {
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  margin: 0 0 8px;
}
.panel-title:not(:first-child) { margin-top: 16px; }

.seg-group {
  display: flex;
  gap: 1px;
  padding: 3px;
  border-radius: var(--radius-control);
  background: var(--bg-muted);
}
.seg-btn {
  flex: 1;
  height: 28px;
  cursor: pointer;
  border-radius: var(--radius-small);
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  white-space: nowrap;
  transition: background 0.12s ease, color 0.12s ease, box-shadow 0.12s ease;
}
.seg-btn:hover:not(.active) { color: var(--text-secondary); }
.seg-btn.active {
  background: var(--bg-container);
  color: var(--text-primary);
  font-weight: 500;
  box-shadow: 0 1px 2px rgba(24, 24, 27, 0.08);
}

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
  font-size: var(--fs-2xs, 10px);
  color: var(--text-secondary);
  white-space: nowrap;
  transition: border-color 0.12s ease, background 0.12s ease;
}
.swatch:hover { background: var(--bg-layout); }
.swatch.active {
  border-color: var(--text-primary);
  box-shadow: inset 0 0 0 1px var(--text-primary);
  color: var(--text-primary);
  font-weight: 500;
}
.swatch-dot {
  flex: none;
  width: 11px;
  height: 11px;
  border-radius: 50%;
  box-shadow: inset 0 0 0 1px rgba(0, 0, 0, 0.12);
}

.chevron-hint {
  flex: none;
  display: grid;
  place-items: center;
  color: var(--text-tertiary);
  pointer-events: none;
  opacity: 0.6;
}
.admin-meta { flex: 1; min-width: 0; overflow: hidden; }
.admin-name {
  font-size: var(--fs-body);
  font-weight: 500;
  color: var(--text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  line-height: 1.4;
}
.admin-role {
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  line-height: 1.4;
}
.menu-anchor { position: relative; flex: none; }

/* ── 账号菜单 ── */
.user-menu {
  position: absolute;
  left: 0;
  bottom: calc(100% + 10px);
  z-index: 80;
  min-width: 196px;
  padding: 6px;
  border-radius: var(--radius-card);
  background: var(--a-surface);
  border: 1px solid var(--a-line);
  box-shadow: var(--a-shadow-pop);
}
.user-menu-head {
  padding: 8px 10px 10px;
  font-size: 11.5px;
  color: var(--a-ink-4);
}
.user-menu-sep {
  height: 1px;
  margin: 2px 4px 6px;
  background: var(--a-line-faint);
}
.user-menu-item {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 30px;
  padding: 0 8px;
  border-radius: 7px;
  font-size: 12.5px;
  color: var(--a-ink-2);
  cursor: pointer;
  transition: background var(--a-dur-1) var(--a-ease),
              color var(--a-dur-1) var(--a-ease);
}
.user-menu-item:hover {
  background: var(--a-bg-subtle);
  color: var(--a-ink);
}
.user-menu-item.is-danger { color: var(--a-danger); }
.user-menu-item.is-danger:hover { background: var(--a-danger-soft); }

/* ═══ 主区 ═══════════════════════════════════════════════════════ */
.admin-main {
  flex: 1;
  min-width: 0;
  margin-left: var(--sidebar-width);
  display: flex;
  flex-direction: column;
  transition: margin-left var(--a-dur-2) var(--a-ease);
}
.admin-shell.is-collapsed .admin-main { margin-left: 52px; }

/* 玻璃顶栏 */
.admin-topbar {
  position: sticky;
  top: 0;
  z-index: 20;
  display: flex;
  align-items: center;
  gap: 12px;
  height: var(--h-topbar, 44px);
  padding: 0 16px;
  background: var(--bg-container);
  border-bottom: 1px solid var(--border);
}
.side-toggle {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  flex: none;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
  cursor: pointer;
  transition: background var(--dur) var(--ease-standard), color var(--dur) var(--ease-standard);
}
.side-toggle:hover {
  background: var(--bg-muted);
  color: var(--text-primary);
}

.hamburger {
  display: none;
  width: 32px;
  height: 32px;
  place-items: center;
  border-radius: 7px;
  color: var(--a-ink-3);
  cursor: pointer;
  transition: background var(--a-dur-1) var(--a-ease);
}
.hamburger:hover { background: var(--a-bg-subtle); color: var(--a-ink); }

.crumb {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-sm);
  min-width: 0;
  flex: 1;
}
.crumb-group { color: var(--a-ink-4); white-space: nowrap; }
.crumb-sep { color: var(--a-line-strong); }
.crumb-current {
  color: var(--a-ink);
  font-weight: 550;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.admin-content {
  flex: 1;
  padding: 16px;
  min-width: 0;
}

/* ═══ 转场 ═══════════════════════════════════════════════════════ */
.pop-enter-active,
.pop-leave-active {
  transition: opacity var(--a-dur-1) var(--a-ease),
              transform var(--a-dur-1) var(--a-ease);
}
.pop-enter-from,
.pop-leave-to {
  opacity: 0;
  transform: translateY(5px) scale(0.985);
}

.page-fade-enter-active {
  transition: opacity var(--a-dur-2) var(--a-ease-out),
              transform var(--a-dur-2) var(--a-ease-out);
}
.page-fade-leave-active {
  transition: opacity 0.1s var(--a-ease);
}
.page-fade-enter-from { opacity: 0; }
.page-fade-leave-to {
  opacity: 0;
}

.mask-fade-enter-active,
.mask-fade-leave-active {
  transition: opacity var(--a-dur-2) var(--a-ease);
}
.mask-fade-enter-from,
.mask-fade-leave-to { opacity: 0; }

.sidebar-mask {
  position: fixed;
  inset: 0;
  z-index: 25;
  background: rgba(16, 18, 24, 0.36);
  backdrop-filter: none;
}

/* ═══ 响应式 ═════════════════════════════════════════════════════ */
@media (max-width: 1100px) {
  .admin-content { padding: 14px; }
}

@media (max-width: 900px) {
  .admin-sidebar {
    transform: translateX(-100%);
    width: var(--sidebar-width) !important;
    padding: 12px 8px 8px;
    z-index: 100;
    box-shadow: 12px 0 40px rgba(16, 18, 24, 0.14);
  }
  .admin-sidebar.is-mobile-open { transform: translateX(0); }
  .admin-main,
  .admin-shell.is-collapsed .admin-main { margin-left: 0; }
  .hamburger { display: grid; }
  .collapse-btn { display: none; }
  .is-collapsed .nav-item { justify-content: flex-start; padding: 0 10px; }
  .is-collapsed .brand-logo { gap: 7px; }
  .nav-label,
  .nav-group-title,
  .admin-meta,
  .brand-name,
  .brand-tag { display: block !important; }
  .admin-topbar { padding: 0 16px; }
}

@media (max-width: 768px) {
  .crumb-group, .crumb-sep { display: none; }
  .admin-topbar { height: 52px; padding: 0 13px; gap: 8px; }
  .admin-content { padding: 16px; }
}

@media (max-width: 480px) {
  .admin-content { padding: 13px; }
  .admin-topbar { padding: 0 10px; }
}

@media (prefers-reduced-motion: reduce) {
  .admin-sidebar,
  .admin-main,
  .collapse-btn,
  .nav-item,
  .nav-icon,
  .admin-card,
  .user-menu-item,
  .pop-enter-active,
  .pop-leave-active,
  .page-fade-enter-active,
  .page-fade-leave-active,
  .mask-fade-enter-active,
  .mask-fade-leave-active {
    transition: none !important;
  }
}
</style>
