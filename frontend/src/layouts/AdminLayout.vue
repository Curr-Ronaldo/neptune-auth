<script setup lang="ts">
import DialogHost from '../components/DialogHost.vue'
import Toast from '../components/Toast.vue'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { adminApi, clearAdminToken, type AdminInfo } from '../api/admin'
import { validateAdminPassword } from '../utils/passwordPolicy'
import SideNav from '../components/SideNav.vue'

const route = useRoute()
const router = useRouter()

const admin = ref<AdminInfo | null>(null)
const collapsed = ref(false)
/** 折叠的分组标题 */
const mobileOpen = ref(false)
const showUserMenu = ref(false)
const loading = ref(true)
const passwordDialog = ref<HTMLDialogElement | null>(null)
const passwordForm = ref({ oldPassword: '', newPassword: '', confirmPassword: '' })
const passwordSubmitting = ref(false)
const passwordError = ref('')
const passwordSaved = ref(false)

function openPasswordDialog() {
  showUserMenu.value = false
  passwordForm.value = { oldPassword: '', newPassword: '', confirmPassword: '' }
  passwordError.value = ''
  passwordSaved.value = false
  passwordDialog.value?.showModal()
}

function closePasswordDialog() {
  if (!passwordSubmitting.value) passwordDialog.value?.close()
}

function onPasswordClosed() {
  passwordForm.value = { oldPassword: '', newPassword: '', confirmPassword: '' }
  passwordError.value = ''
  if (passwordSaved.value) logout()
}

async function savePassword() {
  if (passwordSubmitting.value) return
  passwordError.value = ''
  const { oldPassword, newPassword, confirmPassword } = passwordForm.value
  if (!oldPassword) { passwordError.value = '请输入当前密码'; return }
  const weak = validateAdminPassword(newPassword, admin.value?.username)
  if (weak) { passwordError.value = weak; return }
  if (newPassword === oldPassword) { passwordError.value = '新密码需与当前密码不同'; return }
  if (newPassword !== confirmPassword) { passwordError.value = '两次输入的新密码不一致'; return }
  passwordSubmitting.value = true
  try {
    await adminApi.post('/auth/password', { old_password: oldPassword, new_password: newPassword })
    passwordSaved.value = true
    passwordForm.value = { oldPassword: '', newPassword: '', confirmPassword: '' }
    clearAdminToken()
  } catch (e: any) {
    passwordError.value = e?.message || '密码修改失败，请重试'
  } finally {
    passwordSubmitting.value = false
  }
}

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
      { name: 'adminAgentTree', label: '代理总览', icon: 'tree', status: '' },
      { name: 'adminAgents', label: '代理列表', icon: 'user', status: '' },
      { name: 'adminAgentTiers', label: '代理等级', icon: 'layers', status: '' },
    ],
  },
  {
    title: '日志中心',
    items: [
      { name: 'adminLogsSystem', label: '系统日志', icon: 'shield', status: '' },
      { name: 'adminLogsAgent', label: '代理日志', icon: 'user', status: '' },
      { name: 'adminCardLogs', label: '登录日志', icon: 'ticket', status: '' },
      { name: 'adminLogsBackup', label: '备份日志', icon: 'database', status: '' },
    ],
  },
  {
    title: '资料与设置',
    items: [
      { name: 'adminReleases', label: '版本发布', icon: 'upload', status: '' },
      { name: 'adminKernelLayouts', label: '内核布局', icon: 'chip', status: '' },
      { name: 'adminIntegrity', label: '完整性校验', icon: 'shield', status: '' },
      { name: 'adminEnvGuard', label: '环境检测', icon: 'scan', status: '' },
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
  if (passwordDialog.value?.open) return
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
      <SideNav badge="内部系统" :groups="visibleGroups" :collapsed="collapsed" @navigate="go">
        <template #footer>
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
          @keydown.space.prevent="showUserMenu = !showUserMenu"
        >
          <div class="admin-avatar">{{ (admin?.username || '?').slice(0, 1).toUpperCase() }}</div>
          <div v-show="!collapsed" class="admin-meta">
            <div class="admin-name">{{ admin?.username || '—' }}</div>
            <div class="admin-role">{{ roleLabel }}</div>
          </div>

          <!-- ⇅ 纯视觉提示：整卡可点 -->
          <span v-show="!collapsed" class="foot-icon chevron-hint" aria-hidden="true">
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
              <path d="m7 15 5 5 5-5M7 9l5-5 5 5" />
            </svg>
          </span>

          <div class="menu-anchor">
            <Transition name="pop">
              <div v-if="showUserMenu" class="user-menu">
                <div class="user-menu-head">{{ roleLabel }}：{{ admin?.username || "—" }}</div>
                <div class="user-menu-sep"></div>
                <button class="user-menu-item" type="button" @click.stop="openPasswordDialog">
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
          <!-- 外观设置（独立按钮，不触发用户菜单） -->
          <div v-show="!collapsed" ref="themePanelRef" class="menu-anchor">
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

      </div>
            <Toast />
    <DialogHost />
</template>
      </SideNav>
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
    <Teleport to="body">
      <dialog ref="passwordDialog" class="admin-password-dialog" aria-labelledby="admin-password-title"
              @close="onPasswordClosed" @cancel="passwordSubmitting && $event.preventDefault()">
        <header class="admin-password-head">
          <h2 id="admin-password-title">修改登录密码</h2>
          <button type="button" class="admin-password-close" aria-label="关闭" :disabled="passwordSubmitting" @click="closePasswordDialog">×</button>
        </header>
        <div v-if="passwordSaved" class="admin-password-success" role="status">
          <p>登录密码已修改，请使用新密码重新登录。</p>
          <button type="button" class="admin-password-primary" @click="closePasswordDialog">重新登录</button>
        </div>
        <form v-else class="admin-password-form" @submit.prevent="savePassword">
          <label>
            <span>当前密码</span>
            <input v-model="passwordForm.oldPassword" name="current-password" type="password" autocomplete="current-password" required autofocus :disabled="passwordSubmitting" />
          </label>
          <label>
            <span>新密码</span>
            <input v-model="passwordForm.newPassword" name="new-password" type="password" autocomplete="new-password" minlength="6" required :disabled="passwordSubmitting" />
          </label>
          <label>
            <span>确认新密码</span>
            <input v-model="passwordForm.confirmPassword" name="confirm-password" type="password" autocomplete="new-password" minlength="6" required :disabled="passwordSubmitting" />
          </label>
          <p class="admin-password-hint">至少 12 位，含大写、小写、数字、符号，且与当前密码不同。</p>
          <p v-if="passwordError" class="admin-password-error" role="alert">{{ passwordError }}</p>
          <footer class="admin-password-actions">
            <button type="button" class="admin-password-secondary" :disabled="passwordSubmitting" @click="closePasswordDialog">取消</button>
            <button type="submit" class="admin-password-primary" :disabled="passwordSubmitting">{{ passwordSubmitting ? '保存中…' : '确认修改' }}</button>
          </footer>
        </form>
      </dialog>
    </Teleport>
  </div>
</template>

<style scoped>
.admin-password-dialog { width: min(420px, calc(100% - 32px)); max-height: calc(100dvh - 32px); margin: auto; padding: 0; overflow-y: auto; border: 1px solid var(--border); border-radius: var(--radius-card); background: var(--bg-container); color: var(--text-primary); box-shadow: var(--shadow-dialog); }
.admin-password-dialog::backdrop { background: rgba(0, 0, 0, .4); }
.admin-password-head { display: flex; align-items: center; justify-content: space-between; gap: 16px; padding: 16px 20px; border-bottom: 1px solid var(--border-subtle); }
.admin-password-head h2 { margin: 0; font-size: 15px; font-weight: 600; }
.admin-password-close { width: 28px; height: 28px; border-radius: var(--radius-small); color: var(--text-tertiary); font-size: 22px; cursor: pointer; }
.admin-password-close:hover { background: var(--fill-hover); }
.admin-password-form { display: grid; gap: 14px; padding: 20px; }
.admin-password-form label { display: grid; gap: 6px; color: var(--text-secondary); font-size: 12px; }
.admin-password-form input { width: 100%; height: 40px; padding: 0 11px; border: 1px solid var(--border); border-radius: var(--radius-control); background: var(--bg-container); color: var(--text-primary); font-size: 16px; }
.admin-password-form input:focus-visible { outline: 2px solid var(--focus-ring); outline-offset: 2px; }
.admin-password-hint, .admin-password-error { margin: 0; font-size: 12px; line-height: 1.5; }
.admin-password-hint { color: var(--text-tertiary); }
.admin-password-error { color: var(--danger-text); }
.admin-password-actions { display: flex; justify-content: flex-end; gap: 8px; padding-top: 4px; }
.admin-password-primary, .admin-password-secondary { min-height: 36px; padding: 0 14px; border: 1px solid var(--border); border-radius: var(--radius-control); font-size: 12px; cursor: pointer; }
.admin-password-primary { border-color: var(--primary); background: var(--primary); color: var(--btn-primary-text); }
.admin-password-secondary { background: var(--bg-container); color: var(--text-secondary); }
.admin-password-dialog button:disabled { opacity: .5; cursor: wait; }
.admin-password-success { display: grid; justify-items: start; gap: 16px; padding: 20px; font-size: 13px; }
.admin-password-success p { margin: 0; line-height: 1.6; }

/* ═══ 布局基座（视觉变量由 admin-ui.css 的 .admin-shell 提供）═════ */
.admin-shell {
  display: flex;
  min-height: 100vh;
  min-height: 100dvh;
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
  /* 与代理端统一：浅灰底 + 标准描边（原来是 --a-surface 的纯白） */
  background: var(--bg-layout);
  border-right: 1px solid var(--border);
  transition: width var(--a-dur-2) var(--a-ease), transform var(--a-dur-3) var(--a-ease);
}

.admin-shell.is-collapsed .admin-sidebar {
  width: 64px;
  padding-left: 8px;
  padding-right: 8px;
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
  /* 与代理端统一：吸底、标准描边、2px 间距 */
  margin-top: auto;
  padding-top: 10px;
  border-top: 1px solid var(--border);
  display: flex;
  align-items: center;
  gap: 2px;
}
.admin-card {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 8px;
  flex: 0 1 auto;
  min-width: 0;
  max-width: calc(100% - 30px);
  border-radius: var(--radius-small);
  cursor: pointer;
  transition: background var(--a-dur-1) var(--a-ease);
}
.admin-card:hover,
.admin-card[aria-expanded='true'] {
  background: var(--fill-hover);
}
.admin-card:focus-visible {
  outline: var(--focus-ring-width) solid var(--focus-ring);
  outline-offset: 2px;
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
  width: 26px;
  height: 26px;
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
  bottom: calc(100% + 10px);
  z-index: 80;
  width: 336px;
  padding: 14px 16px 16px;
  border-radius: var(--radius-card);
  background: var(--bg-container);
  box-shadow: var(--shadow-pop-lg);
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
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.admin-role {
  font-size: 11px;
  color: var(--text-tertiary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.menu-anchor { position: relative; flex: none; display: flex; }

/* ── 账号菜单 ── */
.user-menu {
  position: absolute;
  left: 0;
  bottom: calc(100% + 10px);
  z-index: 80;
  min-width: 190px;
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
.admin-shell.is-collapsed .admin-main { margin-left: 64px; }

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
  .side-toggle {
    display: none;
  }

  .admin-sidebar {
    transform: translateX(-100%);
    width: var(--sidebar-width) !important;
    padding: max(12px, env(safe-area-inset-top)) 8px max(8px, env(safe-area-inset-bottom));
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
  .admin-topbar { height: 52px; padding: 0 max(13px, env(safe-area-inset-right)) 0 max(13px, env(safe-area-inset-left)); gap: 8px; }
  .admin-content { padding: 16px max(16px, env(safe-area-inset-right)) 16px max(16px, env(safe-area-inset-left)); }
}

@media (max-width: 480px) {
  .admin-content { padding: 13px max(13px, env(safe-area-inset-right)) 13px max(13px, env(safe-area-inset-left)); }
  .admin-topbar { padding: 0 max(10px, env(safe-area-inset-right)) 0 max(10px, env(safe-area-inset-left)); }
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
