import { createRouter, createWebHistory } from 'vue-router'
import { getToken } from '../api'
import { getAdminToken } from '../api/admin'

/** 管理端路由（全部预建，未实现的是占位页） */
const adminChildren = [
  { path: '', redirect: '/admin_panel/dashboard' },

  // ── 运营概览 ──
  { path: 'dashboard', name: 'adminDashboard', component: () => import('../views/admin/AdminDashboard.vue'),
    meta: { title: '平台总览', group: '运营概览', admin: true } },

  // ── 用户管理 ──
  { path: 'users', name: 'adminUsers', component: () => import('../views/admin/AdminUsers.vue'),
    meta: { title: '终端用户', group: '用户管理', admin: true } },
  { path: 'logs-system', name: 'adminLogsSystem', component: () => import('../views/admin/AdminLogs.vue'),
    meta: { title: '系统日志', group: '日志中心', logType: 'system', admin: true } },
  { path: 'logs-agent', name: 'adminLogsAgent', component: () => import('../views/admin/AdminLogs.vue'),
    meta: { title: '代理日志', group: '日志中心', logType: 'agent', admin: true } },
  { path: 'logs-pin', name: 'adminLogsPin', component: () => import('../views/admin/AdminLogs.vue'),
    meta: { title: '证书 Pin', group: '日志中心', logType: 'pin', admin: true } },
  { path: 'logs-backup', name: 'adminLogsBackup', component: () => import('../views/admin/AdminLogs.vue'),
    meta: { title: '备份日志', group: '日志中心', logType: 'backup', admin: true } },
  { path: 'card-logs', name: 'adminCardLogs', component: () => import('../views/admin/AdminCardLogs.vue'),
    meta: { title: '登录日志', group: '日志中心', logType: 'card', admin: true } },

  // ── 卡密管理（这 5 页与代理端共用同一份组件，靠 meta.scope 决定接口前缀与列）──
  { path: 'cards-generate', name: 'adminCardsGenerate', component: () => import('../views/Generate.vue'),
    meta: { title: '生成卡密', group: '卡密管理', admin: true, scope: 'admin' } },
  { path: 'cards', name: 'adminCardsAll', component: () => import('../views/Cards.vue'),
    meta: { title: '全部卡密', group: '卡密管理', admin: true, scope: 'admin' } },
  { path: 'card-types', name: 'adminCardTypes', component: () => import('../views/CardTypes.vue'),
    meta: { title: '卡密类型', group: '卡密管理', admin: true, scope: 'admin' } },
  { path: 'batches', name: 'adminBatches', component: () => import('../views/Batches.vue'),
    meta: { title: '生成批次', group: '卡密管理', admin: true, scope: 'admin' } },
  { path: 'redeem-orders', name: 'adminCardRedeemOrders', component: () => import('../views/RedeemOrders.vue'),
    meta: { title: '领取记录', group: '卡密管理', admin: true, scope: 'admin' } },

  // ── 充值与财务 ──
  { path: 'recharge-codes', name: 'adminRechargeCodes', component: () => import('../views/admin/AdminRechargeCodes.vue'),
    meta: { title: '充值卡密', group: '充值与财务', admin: true } },
  { path: 'ledger', name: 'adminLedger', component: () => import('../views/admin/AdminLedger.vue'),
    meta: { title: '余额流水', group: '充值与财务', admin: true } },
  { path: 'settlement', name: 'adminSettlement', component: () => import('../views/admin/AdminSettlement.vue'),
    meta: { title: '财务结算', group: '充值与财务', admin: true } },

  // ── 定价管理 ──
  { path: 'pricing', name: 'adminPricing', component: () => import('../views/admin/AdminPricing.vue'),
    meta: { title: '平台基准单价', group: '定价管理', admin: true } },

  // ── 代理管理 ──
  { path: 'agent-tree', name: 'adminAgentTree', component: () => import('../views/admin/AgentTree.vue'),
    meta: { title: '代理总览', group: '代理管理', admin: true } },
  { path: 'agent-tiers', name: 'adminAgentTiers', component: () => import('../views/admin/AdminAgentTiers.vue'),
    meta: { title: '代理等级', group: '代理管理', admin: true } },
  { path: 'agents', name: 'adminAgents', component: () => import('../views/admin/AdminAgents.vue'),
    meta: { title: '代理列表', group: '代理管理', admin: true } },

  // ── 资料与设置 ──
  { path: 'releases', name: 'adminReleases', component: () => import('../views/admin/AdminReleases.vue'),
    meta: { title: '版本发布', group: '资料与设置', admin: true } },
  { path: 'kernel-layouts', name: 'adminKernelLayouts', component: () => import('../views/admin/AdminKernelLayouts.vue'),
    meta: { title: '内核布局', group: '资料与设置', admin: true } },
  { path: 'integrity', name: 'adminIntegrity', component: () => import('../views/admin/AdminIntegrity.vue'),
    meta: { title: '完整性校验', group: '资料与设置', admin: true } },
  { path: 'env-guard', name: 'adminEnvGuard', component: () => import('../views/admin/AdminEnvGuard.vue'),
    meta: { title: '环境检测', group: '资料与设置', admin: true } },
  { path: 'config', name: 'adminConfig', component: () => import('../views/admin/AdminConfig.vue'),
    meta: { title: '配置', group: '资料与设置', admin: true } },
  { path: 'api-docs', name: 'adminApiDocs', component: () => import('../views/admin/AdminApiDocs.vue'),
    meta: { title: 'API 文档', group: '资料与设置', admin: true } },
]

const routes = [
  { path: '/', redirect: '/agent_panel/dashboard' },

  // ══ 代理端 ══════════════════════════════════════════════════════
  {
    path: '/agent_panel/login',
    name: 'login',
    component: () => import('../views/Login.vue'),
    meta: { public: true },
  },
  {
    path: '/agent_panel',
    component: () => import('../layouts/AppLayout.vue'),
    children: [
      { path: '', redirect: '/agent_panel/dashboard' },
      { path: 'dashboard', name: 'dashboard', component: () => import('../views/Dashboard.vue'),
        meta: { title: '数据概览', group: '业务概览', scope: 'agent' } },
      { path: 'generate', name: 'generate', component: () => import('../views/Generate.vue'),
        meta: { title: '生成卡密', group: '卡密管理', scope: 'agent' } },
      { path: 'cards', name: 'cards', component: () => import('../views/Cards.vue'),
        meta: { title: '我的卡密', group: '卡密管理', scope: 'agent' } },
      { path: 'card-types', name: 'cardTypes', component: () => import('../views/CardTypes.vue'),
        meta: { title: '卡密类型', group: '卡密管理', scope: 'agent' } },
      { path: 'batches', name: 'batches', component: () => import('../views/Batches.vue'),
        meta: { title: '生成批次', group: '卡密管理', scope: 'agent' } },
      { path: 'redeem-orders', name: 'redeemOrders', component: () => import('../views/RedeemOrders.vue'),
        meta: { title: '领取记录', group: '卡密管理', scope: 'agent' } },
      { path: 'sub-agents', name: 'subAgents', component: () => import('../views/AgentSubAgents.vue'),
      meta: { title: '下级代理', group: '代理管理' } },
    { path: 'recharge', name: 'recharge', component: () => import('../views/Recharge.vue'),
        meta: { title: '账户充值', group: '资金与日志', scope: 'agent' } },
      { path: 'reconciliation', name: 'reconciliation', component: () => import('../views/AgentReconciliation.vue'),
        meta: { title: '代理对账', group: '资金与日志', scope: 'agent' } },
      { path: 'ledger', name: 'ledger', component: () => import('../views/Ledger.vue'),
        meta: { title: '代理流水', group: '资金与日志', scope: 'agent' } },
      { path: 'logs', name: 'logs', component: () => import('../views/Logs.vue'),
        meta: { title: '操作日志', group: '资金与日志', scope: 'agent' } },
    ],
  },

  // ══ 管理端 ══════════════════════════════════════════════════════
  {
    path: '/admin_panel/login',
    name: 'adminLogin',
    component: () => import('../views/admin/AdminLogin.vue'),
    meta: { public: true, admin: true },
  },
  {
    path: '/admin_panel',
    component: () => import('../layouts/AdminLayout.vue'),
    meta: { admin: true },
    children: adminChildren,
  },

  { path: '/:pathMatch(.*)*', redirect: '/agent_panel/dashboard' },
]

const router = createRouter({
  history: createWebHistory('/'),
  routes,
})

router.beforeEach((to) => {
  // 管理端
  if (to.meta.admin) {
    const adminToken = getAdminToken()
    if (!to.meta.public && !adminToken) {
      return { name: 'adminLogin', query: { redirect: to.fullPath } }
    }
    if (to.name === 'adminLogin' && adminToken) {
      return { path: '/admin_panel/dashboard' }
    }
    return true
  }

  // 代理端
  const token = getToken()
  if (!to.meta.public && !token) {
    return { name: 'login', query: { redirect: to.fullPath } }
  }
  if (to.name === 'login' && token) {
    return { path: '/agent_panel/dashboard' }
  }
  return true
})

// 标题跟着路由走：标签栏能直接看出当前在哪一页
router.afterEach((to) => {
  const title = (to.meta?.title as string) || ''
  document.title = title ? `${title} · Neptune` : 'Neptune'
})

export default router
