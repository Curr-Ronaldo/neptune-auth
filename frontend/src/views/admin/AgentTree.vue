<script setup lang="ts">
/**
 * 代理总览（组织架构画布）
 *
 * 移植自 scaffold 的 OrgCanvas 布局：叶子按游标铺开、父节点取首尾子节点中点，
 * 连线走「竖干 + 圆角拐弯 + 横总线 + 圆角 + 竖落」，四角留给浮动信息卡。
 * 交互：拖拽平移、Ctrl/⌘+滚轮以指针为中心缩放、双击聚焦、节点折叠下级。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { adminApi as api } from '../../api/admin'

interface TreeNode {
  id: number
  username: string
  enabled: number
  discount: number
  unit_price: number
  balance: number
  total_recharge?: number
  max_batch?: number
  create_time?: string
  last_login_time?: string
  manual_tier: number
  parent_id: number | null
  is_super_admin: boolean
  is_top_agent: boolean
  cards: number
  cards_total?: number
  cards_unused?: number
  cards_activated?: number
  cards_expired?: number
  cards_disabled?: number
  children: TreeNode[]
}

const NODE_W = 196
const NODE_H = 72
const GAP_X = 26
const GAP_Y = 64

const roots = ref<TreeNode[]>([])
const total = ref(0)
const maxDepth = ref(0)
const loading = ref(false)
const error = ref('')
const selectedId = ref<number | null>(null)
const collapsed = ref<Set<number>>(new Set())
const detailCollapsed = ref(true)
const DETAIL_AUTO_COLLAPSE_MS = 10_000
let detailCollapseTimer: ReturnType<typeof setTimeout> | null = null
const resetTarget = ref<TreeNode | null>(null)
const resetPassword = ref('')
const resetPasswordBusy = ref(false)
const resetPasswordDone = ref(false)
const resetPasswordError = ref('')

const viewport = ref<HTMLElement | null>(null)
const layer = ref<HTMLElement | null>(null)
const view = ref({ x: 0, y: 0, k: 1 })
const dragging = ref(false)
const zoomText = ref('100%')

interface LaidNode {
  n: TreeNode
  x: number
  y: number
  depth: number
  branch: number
  parentId: number | null
  hasChildren: boolean
}

const layout = computed(() => {
  const nodes: LaidNode[] = []
  let cursor = 0
  const place = (n: TreeNode, depth: number, branch: number, parentId: number | null): number => {
    const kids = collapsed.value.has(n.id) ? [] : n.children || []
    let x: number
    if (!kids.length) {
      x = cursor
      cursor += NODE_W + GAP_X
    } else {
      const xs = kids.map((c, i) => place(c, depth + 1, depth === 0 ? i : branch, n.id))
      x = (xs[0] + xs[xs.length - 1]) / 2
    }
    nodes.push({ n, x, y: depth * (NODE_H + GAP_Y), depth, branch, parentId, hasChildren: Boolean(n.children?.length) })
    return x
  }
  roots.value.forEach((r, i) => place(r, 0, i, null))
  nodes.sort((a, b) => a.depth - b.depth || a.x - b.x)

  const byId = new Map(nodes.map((x) => [x.n.id, x]))
  const links = nodes
    .filter((x) => x.parentId !== null && byId.has(x.parentId))
    .map((x) => {
      const p = byId.get(x.parentId!)!
      const px = p.x + NODE_W / 2
      const py = p.y + NODE_H
      const cx = x.x + NODE_W / 2
      const cy = x.y
      const midY = py + GAP_Y / 2
      const r = Math.min(10, Math.abs(cx - px) / 2)
      const dir = cx > px ? 1 : -1
      const d =
        Math.abs(cx - px) < 1
          ? `M${px},${py} V${cy}`
          : `M${px},${py} V${midY - r} Q${px},${midY} ${px + dir * r},${midY} H${cx - dir * r} Q${cx},${midY} ${cx},${midY + r} V${cy}`
      return { id: x.n.id, d, depth: x.depth, branch: x.branch }
    })

  const width = nodes.length ? Math.max(...nodes.map((n) => n.x)) + NODE_W : 0
  const height = nodes.length ? Math.max(...nodes.map((n) => n.y)) + NODE_H : 0
  return { nodes, links, width, height }
})

const flatNodes = computed(() => layout.value.nodes)
const current = computed(() => flatNodes.value.find((x) => x.n.id === selectedId.value) || flatNodes.value[0] || null)
const superAdmin = computed(() => roots.value.find((node) => node.is_super_admin) || null)
function roleLabel(node: TreeNode) {
  return node.is_super_admin ? '超级管理员' : node.is_top_agent ? '总代理' : '下级代理'
}

const pathLabel = computed(() => {
  const cur = current.value
  if (!cur) return '超级管理员'
  const chain: string[] = []
  let id: number | null = cur.n.id
  const byId = new Map(flatNodes.value.map((x) => [x.n.id, x]))
  let guard = 0
  while (id != null && guard++ < 16) {
    const node = byId.get(id)
    if (!node) break
    chain.unshift(node.n.is_super_admin ? '超级管理员' : node.n.username)
    id = node.parentId
  }
  return chain.join(' / ') || '超级管理员'
})

const childrenOfCurrent = computed(() => current.value?.n.children || [])

function formatDateTime(value?: string) {
  if (!value) return '暂无记录'
  const date = new Date(value.replace(' ', 'T'))
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleString('zh-CN', { hour12: false, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })
}

function applyView(animate = true) {
  if (!layer.value) return
  layer.value.style.transition = animate && !dragging.value ? 'transform .28s cubic-bezier(.22,.61,.36,1)' : 'none'
  layer.value.style.transform = `translate(${view.value.x}px, ${view.value.y}px) scale(${view.value.k})`
  zoomText.value = `${Math.round(view.value.k * 100)}%`
}

function fit(animate = true) {
  const box = viewport.value
  const { width, height } = layout.value
  if (!box || !width) return
  const pad = 96
  const k = Math.min(1.2, Math.max(0.35, Math.min((box.clientWidth - pad * 2) / width, (box.clientHeight - pad * 2.4) / height)))
  view.value.k = k
  view.value.x = (box.clientWidth - width * k) / 2
  view.value.y = Math.max(pad * 0.6, (box.clientHeight - height * k) / 2)
  applyView(animate)
}

function zoomAt(factor: number, cx?: number, cy?: number, animate = true) {
  const box = viewport.value
  if (!box) return
  const px = cx ?? box.clientWidth / 2
  const py = cy ?? box.clientHeight / 2
  const k0 = view.value.k
  const k = Math.min(2, Math.max(0.3, k0 * factor))
  // 以指针为中心缩放
  view.value.x = px - ((px - view.value.x) * k) / k0
  view.value.y = py - ((py - view.value.y) * k) / k0
  view.value.k = k
  applyView(animate)
}

function focusNode(id: number) {
  const node = flatNodes.value.find((x) => x.n.id === id)
  const box = viewport.value
  if (!node || !box) return
  view.value.k = Math.max(view.value.k, 0.9)
  view.value.x = box.clientWidth / 2 - (node.x + NODE_W / 2) * view.value.k
  view.value.y = box.clientHeight / 2 - (node.y + NODE_H / 2) * view.value.k
  applyView()
}

/* ── 拖拽平移 / 滚轮缩放 ── */
let startX = 0
let startY = 0
function onPointerDown(e: PointerEvent) {
  const el = e.target as HTMLElement
  if (el.closest('.org-node, .org-controls, .org-panel')) return
  dragging.value = true
  startX = e.clientX - view.value.x
  startY = e.clientY - view.value.y
  ;(e.currentTarget as HTMLElement).setPointerCapture?.(e.pointerId)
}
function onPointerMove(e: PointerEvent) {
  if (!dragging.value) return
  view.value.x = e.clientX - startX
  view.value.y = e.clientY - startY
  applyView(false)
}
function onPointerUp() {
  if (!dragging.value) return
  dragging.value = false
  applyView(false)
}
function onWheel(e: WheelEvent) {
  e.preventDefault()
  const rect = viewport.value?.getBoundingClientRect()
  const px = e.clientX - (rect?.left || 0)
  const py = e.clientY - (rect?.top || 0)
  // 以鼠标位置为焦点缩放：指针下的节点保持不动
  zoomAt(e.deltaY < 0 ? 1.12 : 1 / 1.12, px, py, false)
}

function clearDetailTimer() {
  if (detailCollapseTimer !== null) {
    clearTimeout(detailCollapseTimer)
    detailCollapseTimer = null
  }
}

function openDetailTemporarily() {
  detailCollapsed.value = false
  clearDetailTimer()
  detailCollapseTimer = setTimeout(() => {
    detailCollapsed.value = true
    detailCollapseTimer = null
  }, DETAIL_AUTO_COLLAPSE_MS)
}

function toggleDetail() {
  if (detailCollapsed.value) {
    openDetailTemporarily()
  } else {
    clearDetailTimer()
    detailCollapsed.value = true
  }
}

function selectNode(id: number) {
  selectedId.value = id
  openDetailTemporarily()
}

function toggle(id: number) {
  const next = new Set(collapsed.value)
  if (next.has(id)) next.delete(id)
  else next.add(id)
  collapsed.value = next
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const res = await api.get<{ total: number; roots: TreeNode[]; max_depth: number }>('/agents/tree')
    roots.value = res.roots || []
    total.value = res.total || 0
    maxDepth.value = res.max_depth || 0
    if (!selectedId.value && flatNodes.value.length) {
      selectedId.value = superAdmin.value?.children[0]?.id ?? flatNodes.value[0].n.id
    }
    await nextTick()
    fit(false)
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

watch(
  () => layout.value.nodes.length,
  async (n) => {
    if (!n) return
    await nextTick()
    fit(true)
  },
)

function money(v: number | string): string {
  return `¥${Number(v || 0).toFixed(2)}`
}

function makeTemporaryPassword() {
  const chars = 'ABCDEFGHJKMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789'
  const bytes = new Uint8Array(16)
  crypto.getRandomValues(bytes)
  return Array.from(bytes, (value) => chars[value % chars.length]).join('')
}

function openResetPassword() {
  const node = current.value?.n
  if (!node || node.is_super_admin) return
  resetTarget.value = node
  resetPassword.value = makeTemporaryPassword()
  resetPasswordError.value = ''
  resetPasswordDone.value = false
}

function closeResetPassword() {
  if (resetPasswordBusy.value) return
  resetTarget.value = null
  resetPasswordError.value = ''
}

async function doResetPassword() {
  if (!resetTarget.value || resetPasswordBusy.value) return
  if (resetPassword.value.length < 6) {
    resetPasswordError.value = '密码至少 6 位'
    return
  }
  resetPasswordBusy.value = true
  resetPasswordError.value = ''
  try {
    const result = await api.post<{ password?: string }>(`/agents/${resetTarget.value.id}/reset-pwd`, {
      password: resetPassword.value,
    })
    if (result?.password) resetPassword.value = result.password
    resetPasswordDone.value = true
    await load()
  } catch (e: any) {
    resetPasswordError.value = e?.message || '重置失败'
  } finally {
    resetPasswordBusy.value = false
  }
}

async function copyResetPassword() {
  try {
    await navigator.clipboard.writeText(resetPassword.value)
  } catch {
    resetPasswordError.value = '复制失败，请手动复制临时密码'
  }
}

onMounted(load)
onBeforeUnmount(() => {
  clearDetailTimer()
  if (layer.value) layer.value.style.transition = ''
})
</script>

<template>
  <div class="admin-page org-page">
    <header class="a-head a-rise">
      <div class="hero-copy">
        <div class="hero-eyebrow"><span class="hero-pulse"></span> SUPER ADMIN · AGENT TREE</div>
        <h1 class="a-title">代理总览</h1>
        <p class="hero-sub">超级管理员、总代理与下级代理关系 · 点击节点查看资料，展开或收起下级</p>
      </div>
      <div class="a-head-actions">
        <button class="a-btn is-ghost is-sm" :disabled="loading" @click="load()">刷新</button>
      </div>
    </header>

    <div v-if="error" class="err-note">{{ error }}</div>

    <div
      ref="viewport"
      class="org-canvas"
      @pointerdown="onPointerDown"
      @pointermove="onPointerMove"
      @pointerup="onPointerUp"
      @pointercancel="onPointerUp"
      @wheel="onWheel"
    >
      <div class="org-dots" aria-hidden="true" />

      <div
        ref="layer"
        class="org-layer"
        :style="{ width: layout.width + 'px', height: layout.height + 'px' }"
      >
        <svg class="org-links" :width="layout.width" :height="layout.height" aria-hidden="true">
          <path
            v-for="l in layout.links"
            :key="l.id"
            :d="l.d"
            :class="['org-link', `cat-${(l.branch % 5) + 1}`]"
          />
        </svg>

        <button
          v-for="x in flatNodes"
          :key="x.n.id"
          class="org-node"
          :class="[
            `cat-${(x.branch % 5) + 1}`,
            { 'is-root': x.depth === 0, 'is-selected': x.n.id === selectedId, 'is-off': x.n.enabled === 0 },
          ]"
          :style="{ left: x.x + 'px', top: x.y + 'px', width: NODE_W + 'px', height: NODE_H + 'px' }"
          @click="selectNode(x.n.id)"
          @dblclick="focusNode(x.n.id)"
        >
          <span class="org-strip" aria-hidden="true" />
          <span class="org-name">{{ x.n.username }}</span>
          <span class="org-meta">
            <span class="org-leader">{{ roleLabel(x.n) }}</span>
            <span v-if="x.n.is_super_admin" class="org-count">{{ x.n.children.length }} 个总代理</span>
            <span v-else class="org-count">余卡 {{ x.n.cards_unused ?? 0 }}</span>
          </span>
          <span
            v-if="x.hasChildren"
            class="org-toggle"
            role="button"
            :aria-label="collapsed.has(x.n.id) ? '展开下级' : '收起下级'"
            @click.stop="toggle(x.n.id)"
          >{{ collapsed.has(x.n.id) ? x.n.children.length : '−' }}</span>
        </button>
      </div>

      <!-- 左上：当前节点详细资料 -->
      <div v-if="current" class="org-panel is-tl org-detail-drawer" :class="{ 'is-collapsed': detailCollapsed }">
        <button
          class="detail-drawer-toggle"
          type="button"
          :aria-expanded="!detailCollapsed"
          :aria-label="detailCollapsed ? '展开详情' : '收起详情'"
          :title="detailCollapsed ? '展开详情' : '收起详情'"
          @click.stop="toggleDetail"
        >
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path :d="detailCollapsed ? 'm9 18 6-6-6-6' : 'm15 18-6-6 6-6'" />
          </svg>
          <span v-if="detailCollapsed" class="detail-drawer-caption">详情</span>
        </button>
        <section v-if="!detailCollapsed" class="org-card glass org-detail-card">
          <span class="eyebrow">{{ pathLabel }}</span>
          <div class="detail-identity">
            <div><h2 class="org-card-title">{{ current.n.username }}</h2><span class="detail-id">{{ current.n.is_super_admin ? '管理层级根节点' : `代理 ID · ${current.n.id}` }}</span></div>
            <span class="detail-role">{{ roleLabel(current.n) }}</span>
          </div>
          <div v-if="!current.n.is_super_admin" class="detail-status-row">
            <span class="chip" :class="current.n.enabled === 1 ? 'chip-success' : 'chip-neutral'">
              {{ current.n.enabled === 1 ? '启用中' : '已停用' }}
            </span>
            <span class="detail-price">{{ current.n.is_top_agent ? '总代理提卡价' : '提卡价' }} {{ money(current.n.unit_price) }}/小时</span>
          </div>
          <div v-if="current.n.is_super_admin" class="detail-status-row">
            <span class="detail-role">管理总览</span>
            <span class="detail-price">管理全部总代理及下级代理</span>
          </div>
          <div v-if="!current.n.is_super_admin" class="detail-stat-grid">
            <div class="detail-stat"><span>账户余额</span><strong>{{ money(current.n.balance) }}</strong></div>
            <div class="detail-stat is-blue"><span>剩余卡密</span><strong>{{ current.n.cards_unused ?? 0 }}<small>张</small></strong></div>
            <div class="detail-stat"><span>累计制卡</span><strong>{{ current.n.cards_total ?? current.n.cards }}<small>张</small></strong></div>
            <div class="detail-stat"><span>已激活</span><strong>{{ current.n.cards_activated ?? 0 }}<small>张</small></strong></div>
            <div class="detail-stat is-blue"><span>日卡（24 小时）</span><strong>{{ money(Number(current.n.unit_price) * 24) }}</strong></div>
            <div class="detail-stat is-blue"><span>月卡（30 天）</span><strong>{{ money(Number(current.n.unit_price) * 720) }}</strong></div>
          </div>
          <dl class="org-card-rows detail-meta-rows">
            <template v-if="current.n.is_super_admin">
              <dt>总代理数</dt><dd>{{ current.n.children.length }} 个</dd>
              <dt>代理总数</dt><dd>{{ total }} 个</dd>
              <dt>层级深度</dt><dd>{{ maxDepth + 1 }} 层</dd>
            </template>
            <template v-else>
              <dt>档位折扣</dt><dd>{{ (Number(current.n.discount || 0) * 10).toFixed(1) }} 折</dd>
              <dt>累计充值</dt><dd>{{ money(current.n.total_recharge || 0) }}</dd>
              <dt>直属下级</dt><dd>{{ (current.n.children || []).length }} 个</dd>
              <dt>单批上限</dt><dd>{{ current.n.max_batch ?? '—' }} 张</dd>
              <dt>已过期 / 停用</dt><dd>{{ current.n.cards_expired ?? 0 }} / {{ current.n.cards_disabled ?? 0 }} 张</dd>
              <dt>创建时间</dt><dd :title="formatDateTime(current.n.create_time)">{{ formatDateTime(current.n.create_time) }}</dd>
              <dt>最近登录</dt><dd :title="formatDateTime(current.n.last_login_time)">{{ formatDateTime(current.n.last_login_time) }}</dd>
            </template>
          </dl>
        </section>
      </div>

      <!-- 底部：当前节点的下级 + 操作 -->
      <div class="org-bottom">
        <div v-if="current" class="org-panel is-bl">
          <section class="org-card glass">
            <span class="eyebrow">{{ current.n.is_super_admin ? '总代理' : '下级' }} · {{ childrenOfCurrent.length }} 个</span>
            <ul class="org-members">
              <li v-for="c in childrenOfCurrent.slice(0, 6)" :key="c.id">
                <span class="dot" />
                <span class="ellipsis">{{ c.username }}</span>
                <span class="faint ellipsis">余卡 {{ c.cards_unused ?? 0 }} 张</span>
              </li>
              <li v-if="!childrenOfCurrent.length" class="faint">暂无下级</li>
            </ul>
          </section>
        </div>

        <div class="org-panel is-br">
          <section class="org-card glass org-actions">
            <button v-if="current && !current.n.is_super_admin" class="a-btn is-ghost is-sm" @click="openResetPassword">重置密码</button>
            <button class="a-btn is-ghost is-sm" @click="fit()">适应画布</button>
            <button class="a-btn is-ghost is-sm" :disabled="loading" @click="load()">刷新</button>
          </section>
        </div>
      </div>

      <!-- 底部缩放 -->
      <div class="org-controls glass">
        <button class="oc-btn" title="放大" @click="zoomAt(1.2)">+</button>
        <button class="oc-btn" title="缩小" @click="zoomAt(1 / 1.2)">−</button>
        <button class="oc-fit" title="适应画布" @click="fit()">{{ zoomText }}</button>
      </div>

      <div v-if="loading" class="org-loading">加载中…</div>
      <div v-else-if="!flatNodes.length" class="org-loading">还没有代理</div>
    </div>

    <Teleport to="body">
      <div v-if="resetTarget" class="tree-reset-mask">
        <section class="tree-reset-dialog" role="dialog" aria-modal="true" aria-labelledby="tree-reset-title">
          <header class="tree-reset-head">
            <div>
              <span class="tree-reset-eyebrow">AGENT ACCOUNT</span>
              <h2 id="tree-reset-title">重置代理密码</h2>
              <p>账号：{{ resetTarget.username }}</p>
            </div>
            <button type="button" class="tree-reset-close" :disabled="resetPasswordBusy" aria-label="关闭" @click="closeResetPassword">×</button>
          </header>
          <div class="tree-reset-body">
            <p v-if="!resetPasswordDone" class="tree-reset-note">重置后该代理下次登录时必须设置新密码。</p>
            <label class="tree-reset-label">{{ resetPasswordDone ? '临时密码' : '新临时密码' }}</label>
            <div class="tree-reset-password-line">
              <input v-model="resetPassword" :readonly="resetPasswordDone" autocomplete="new-password" />
              <button v-if="!resetPasswordDone" type="button" @click="resetPassword = makeTemporaryPassword()">随机</button>
              <button v-else type="button" @click="copyResetPassword">复制</button>
            </div>
            <p v-if="resetPasswordError" class="tree-reset-error" role="alert">{{ resetPasswordError }}</p>
            <p v-if="resetPasswordDone" class="tree-reset-success">密码已重置，临时密码仅在此处显示，请复制并交给代理。</p>
          </div>
          <footer class="tree-reset-actions">
            <button v-if="!resetPasswordDone" type="button" class="a-btn is-ghost is-sm" :disabled="resetPasswordBusy" @click="closeResetPassword">取消</button>
            <button v-if="!resetPasswordDone" type="button" class="a-btn is-primary is-sm" :disabled="resetPasswordBusy" @click="doResetPassword">
              {{ resetPasswordBusy ? '重置中…' : '确认重置' }}
            </button>
            <button v-else type="button" class="a-btn is-primary is-sm" @click="closeResetPassword">完成</button>
          </footer>
        </section>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.org-page { padding-bottom: 16px; }
.err-note { margin: 8px 0; padding: 8px 12px; border-radius: var(--radius-control); background: var(--surface-tint-danger); color: var(--danger-text); font-size: var(--fs-caption); }

.org-detail-drawer { left: 0; top: 8px; width: 360px; max-width: none; }
.detail-drawer-toggle { position: absolute; z-index: 2; top: 14px; right: -40px; display: grid; width: 40px; height: 56px; align-content: center; justify-items: center; gap: 3px; border: 1px solid var(--border); border-left: 0; border-radius: 0 12px 12px 0; background: color-mix(in srgb, var(--bg-container) 96%, transparent); color: var(--text-secondary); box-shadow: 4px 4px 14px rgba(24,24,27,.10); cursor: pointer; backdrop-filter: blur(10px); transition: color .16s ease, background .16s ease, box-shadow .16s ease; }
.detail-drawer-caption { color: var(--text-tertiary); font-size: 9px; line-height: 1; letter-spacing: .06em; writing-mode: vertical-rl; }
.detail-drawer-toggle:hover { color: var(--primary); background: var(--bg-container); box-shadow: 6px 5px 16px rgba(24,24,27,.14); }
.detail-drawer-toggle:hover .detail-drawer-caption { color: var(--primary); }

.tree-reset-mask { position: fixed; inset: 0; z-index: 1500; display: grid; place-items: center; padding: 18px; background: rgba(15,23,42,.48); backdrop-filter: blur(5px); }
.tree-reset-dialog { width: min(440px,100%); overflow: hidden; border: 1px solid var(--border-card); border-radius: 16px; background: var(--bg-container); box-shadow: 0 28px 90px rgba(15,23,42,.25); }
.tree-reset-head { display: flex; justify-content: space-between; gap: 16px; padding: 20px 22px 16px; border-bottom: 1px solid var(--border-subtle); }
.tree-reset-eyebrow { color: var(--text-tertiary); font: 650 9px/1.4 var(--font-mono,monospace); letter-spacing: .12em; }
.tree-reset-head h2 { margin: 5px 0 3px; color: var(--text-primary); font-size: 18px; font-weight: 650; }
.tree-reset-head p { margin: 0; color: var(--text-secondary); font-size: 12px; }
.tree-reset-close { width: 30px; height: 30px; flex: none; border-radius: 8px; color: var(--text-tertiary); font-size: 22px; }
.tree-reset-close:hover { background: var(--bg-layout); color: var(--text-primary); }
.tree-reset-body { display: grid; gap: 8px; padding: 18px 22px; }
.tree-reset-note, .tree-reset-success { margin: 0 0 3px; color: var(--text-secondary); font-size: 11px; line-height: 1.5; }
.tree-reset-success { color: var(--success-text); }
.tree-reset-label { color: var(--text-secondary); font-size: 11px; font-weight: 600; }
.tree-reset-password-line { display: flex; gap: 8px; }
.tree-reset-password-line input { flex: 1; min-width: 0; height: 38px; padding: 0 10px; border: 1px solid var(--border); border-radius: 8px; background: var(--bg-container); color: var(--text-primary); font: 12px var(--font-mono,monospace); }
.tree-reset-password-line button { flex: none; min-width: 56px; padding: 0 10px; border: 1px solid var(--border); border-radius: 8px; color: var(--text-secondary); font-size: 11px; }
.tree-reset-password-line button:hover { background: var(--bg-layout); color: var(--text-primary); }
.tree-reset-error { margin: 0; color: var(--danger-text); font-size: 11px; }
.tree-reset-actions { display: flex; justify-content: flex-end; gap: 8px; padding: 0 22px 20px; }

/* ── 画布 ── */
.org-canvas {
  position: relative;
  margin-top: 12px;
  height: max(560px, calc(100vh - 250px));
  overflow: hidden;
  border-radius: 18px;
  border: 1px solid var(--border);
  background: var(--bg-container);
  box-shadow: 0 1px 2px rgba(24, 24, 27, 0.04);
  cursor: grab;
  touch-action: none;
  user-select: none;
}
.org-canvas:active { cursor: grabbing; }
.org-dots {
  position: absolute;
  inset: 0;
  pointer-events: none;
  background-image: radial-gradient(rgba(24, 24, 27, 0.14) 1px, transparent 1.2px);
  background-size: 22px 22px;
  mask-image: radial-gradient(80% 80% at 50% 50%, #000 40%, transparent 100%);
}
.org-layer { position: absolute; left: 0; top: 0; transform-origin: 0 0; will-change: transform; }
.org-links { position: absolute; inset: 0; overflow: visible; pointer-events: none; }
.org-link { fill: none; stroke-width: 1.6; stroke-linecap: round; }
.org-link.cat-1 { stroke: rgba(160, 140, 90, 0.45); }
.org-link.cat-2 { stroke: rgba(90, 130, 190, 0.45); }
.org-link.cat-3 { stroke: rgba(140, 110, 190, 0.45); }
.org-link.cat-4 { stroke: rgba(90, 160, 130, 0.45); }
.org-link.cat-5 { stroke: rgba(190, 120, 110, 0.45); }

/* ── 节点 ── */
.org-node {
  position: absolute;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 6px;
  padding: 0 16px 0 20px;
  border-radius: 10px;
  border: 1px solid var(--border);
  background: var(--bg-container);
  box-shadow: 0 1px 2px rgba(24, 24, 27, 0.05);
  cursor: pointer;
  text-align: left;
  transition: box-shadow 0.28s ease, border-color 0.28s ease, translate 0.3s var(--ease, cubic-bezier(0.22, 0.61, 0.36, 1));
}
.org-node:hover { box-shadow: 0 6px 18px rgba(24, 24, 27, 0.09); translate: 0 -2px; }
.org-node.is-selected {
  border-color: rgba(29, 78, 216, 0.5);
  box-shadow: 0 10px 26px rgba(29, 78, 216, 0.14), 0 0 0 4px rgba(29, 78, 216, 0.10);
  translate: 0 -3px;
}
.org-node.is-root { background: #18181b; border-color: #18181b; color: #fff; }
.org-node.is-root .org-meta { color: rgba(255, 255, 255, 0.6); }
.org-node.is-off { opacity: 0.55; }

.org-strip {
  position: absolute;
  left: 8px; top: 14px; bottom: 14px;
  width: 4px;
  border-radius: 4px;
  background: #d8d8dd;
}
.org-node.cat-1 .org-strip { background: #e6cfa6; }
.org-node.cat-2 .org-strip { background: #b6c9e4; }
.org-node.cat-3 .org-strip { background: #c8b7e6; }
.org-node.cat-4 .org-strip { background: #b4dcc4; }
.org-node.cat-5 .org-strip { background: #e6bcb6; }
.org-node.is-root .org-strip { background: #9ae6b4; box-shadow: 0 0 10px rgba(154, 230, 180, 0.5); }

.org-name {
  font-size: 14px;
  font-weight: 650;
  letter-spacing: -0.01em;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.org-meta { display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: 11.5px; color: var(--text-tertiary); }
.org-leader { overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.org-count {
  flex: none;
  font-size: 10.5px;
  padding: 1px 7px;
  border-radius: 999px;
  background: var(--bg-muted);
  color: var(--text-secondary);
  line-height: 15px;
}
.org-node.is-root .org-count { background: rgba(255, 255, 255, 0.16); color: #eaeaee; }

.org-toggle {
  position: absolute;
  left: 50%;
  bottom: -11px;
  translate: -50% 0;
  min-width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  padding: 0 6px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 700;
  color: var(--text-secondary);
  border: 1px solid var(--border);
  background: var(--bg-container);
  box-shadow: 0 1px 2px rgba(24, 24, 27, 0.08);
  cursor: pointer;
}
.org-toggle:hover { color: var(--info-text); border-color: rgba(29, 78, 216, 0.4); }

/* ── 四角面板 ── */
.org-panel { position: absolute; z-index: 4; max-width: min(390px, calc(50% - 32px)); cursor: default; }
.org-panel.is-tl { left: 16px; top: 16px; }
.org-panel.is-tl.org-detail-drawer { left: 0; top: 8px; width: 360px; max-width: none; transition: transform .26s cubic-bezier(.22,.61,.36,1); }
.org-panel.is-tl.org-detail-drawer.is-collapsed { transform: translateX(-100%); }

/* 底部两块面板并排，窄屏改纵向堆叠，避免互相重叠 */
.org-bottom {
  position: absolute;
  left: 16px;
  right: 16px;
  bottom: 16px;
  z-index: 4;
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  pointer-events: none;
}
.org-bottom > .org-panel {
  position: static;
  pointer-events: auto;
}

.org-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  width: 280px;
  max-width: 100%;
  padding: 14px 16px;
  border-radius: 14px;
}
.glass {
  background: rgba(255, 255, 255, 0.92);
  border: 1px solid var(--border);
  box-shadow: 0 8px 24px rgba(24, 24, 27, 0.07);
  backdrop-filter: blur(8px);
}
.eyebrow { font-size: 10.5px; letter-spacing: 0.02em; color: var(--text-tertiary); }
.org-card-title { margin: 0; font-size: 17px; font-weight: 700; letter-spacing: -0.02em; }
.org-card-rows { margin: 6px 0 0; display: grid; grid-template-columns: auto minmax(0, 1fr); gap: 6px 14px; font-size: 12.5px; }
.org-card-rows dt { color: var(--text-tertiary); }
.org-card-rows dd { margin: 0; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.org-members { list-style: none; margin: 4px 0 0; padding: 0; display: flex; flex-direction: column; gap: 6px; }
.org-members li { display: grid; grid-template-columns: 8px minmax(0, auto) minmax(0, 1fr); align-items: center; gap: 9px; font-size: 12.5px; }
.org-members li.faint { display: block; color: var(--text-tertiary); }
.org-members .dot { width: 6px; height: 6px; border-radius: 50%; background: #bfd4ff; }
.ellipsis { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.faint { color: var(--text-tertiary); font-size: 11.5px; text-align: right; }

.org-actions { flex-direction: row; flex-wrap: wrap; width: auto; gap: 8px; padding: 8px 10px; }

/* ── 缩放控件 ── */
.org-controls {
  position: absolute;
  left: 50%;
  bottom: 16px;
  z-index: 4;
  display: flex;
  align-items: center;
  gap: 2px;
  padding: 4px;
  border-radius: 999px;
  translate: -50% 0;
  cursor: default;
}
.oc-btn {
  width: 26px; height: 26px;
  display: grid; place-items: center;
  border: none; border-radius: 50%;
  background: transparent;
  color: var(--text-secondary);
  font-size: 14px;
  cursor: pointer;
}
.oc-btn:hover { background: var(--bg-hover); color: var(--text-primary); }
.oc-fit {
  height: 26px;
  padding: 0 10px;
  border: none; border-radius: 999px;
  background: transparent;
  color: var(--text-tertiary);
  font-size: 11px;
  cursor: pointer;
}
.oc-fit:hover { background: var(--bg-hover); color: var(--text-primary); }

.org-loading {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  color: var(--text-tertiary);
  font-size: var(--fs-caption);
  pointer-events: none;
}


/* ── 节点详情：账户与卡密库存 ── */
.org-detail-card { width: 360px; max-height: min(62vh, 520px); overflow-y: auto; overscroll-behavior: contain; gap: 8px; }
.detail-identity { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.detail-identity > div { min-width: 0; }
.detail-identity .org-card-title { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.detail-id { display: block; margin-top: 3px; color: var(--text-tertiary); font: 9px var(--font-mono, monospace); }
.detail-role { flex: none; padding: 4px 8px; border: 1px solid var(--border-subtle); border-radius: 999px; background: var(--bg-layout); color: var(--text-secondary); font-size: 9px; font-weight: 600; }
.detail-status-row { display: flex; align-items: center; justify-content: space-between; gap: 8px; min-height: 22px; }
.detail-price { overflow: hidden; color: var(--text-secondary); font-size: 9px; text-overflow: ellipsis; white-space: nowrap; }
.detail-stat-grid { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: 7px; margin: 3px 0; }
.detail-stat { display: flex; align-items: center; justify-content: space-between; gap: 6px; min-width: 0; padding: 8px 9px; border: 1px solid var(--border-subtle); border-radius: 9px; background: var(--bg-layout); }
.detail-stat > span { color: var(--text-tertiary); font-size: 9px; white-space: nowrap; }
.detail-stat > strong { color: var(--text-primary); font-size: 12px; font-weight: 700; font-variant-numeric: tabular-nums; white-space: nowrap; }
.detail-stat > strong small { margin-left: 3px; color: var(--text-tertiary); font-size: 9px; font-weight: 450; }
.detail-stat.is-blue { border-color: color-mix(in srgb, var(--primary) 18%, var(--border)); background: color-mix(in srgb, var(--primary) 5%, var(--bg-container)); }
.detail-stat.is-blue > strong { color: var(--primary); }
.detail-meta-rows { grid-template-columns: minmax(85px,auto) minmax(0,1fr); gap: 6px 10px; padding-top: 8px; border-top: 1px solid var(--border-subtle); font-size: 10px; }
.detail-meta-rows dt { color: var(--text-tertiary); white-space: nowrap; }
.detail-meta-rows dd { color: var(--text-primary); text-align: right; font-variant-numeric: tabular-nums; }
@media (max-width: 760px) {
  .org-panel { max-width: calc(100% - 32px); }
  .org-panel.is-tl .org-detail-card { width: min(360px, calc(100vw - 64px)); max-height: 48vh; }

  .org-bottom {
    left: 12px;
    right: 12px;
    bottom: 56px;
    flex-direction: column;
    align-items: stretch;
    gap: 8px;
  }

  .org-bottom > .org-panel { max-width: 100%; }
  .org-bottom .org-card { width: 100%; }
  .org-bottom .org-actions { width: auto; }
}
</style>
