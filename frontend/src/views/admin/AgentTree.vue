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
  manual_tier: number
  parent_id: number | null
  cards: number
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

const pathLabel = computed(() => {
  const cur = current.value
  if (!cur) return '总代理'
  const chain: string[] = []
  let id: number | null = cur.n.id
  const byId = new Map(flatNodes.value.map((x) => [x.n.id, x]))
  let guard = 0
  while (id != null && guard++ < 16) {
    const node = byId.get(id)
    if (!node) break
    chain.unshift(node.n.username)
    id = node.parentId
  }
  return chain.slice(0, -1).join(' / ') || '总代理'
})

const childrenOfCurrent = computed(() => current.value?.n.children || [])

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

function zoomAt(factor: number, cx?: number, cy?: number) {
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
  applyView()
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
  if (e.ctrlKey || e.metaKey) {
    e.preventDefault()
    const box = viewport.value
    const rect = box?.getBoundingClientRect()
    zoomAt(e.deltaY < 0 ? 1.12 : 1 / 1.12, e.clientX - (rect?.left || 0), e.clientY - (rect?.top || 0))
  } else {
    e.preventDefault()
    view.value.x -= e.deltaX
    view.value.y -= e.deltaY
    applyView(false)
  }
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
    if (!selectedId.value && flatNodes.value.length) selectedId.value = flatNodes.value[0].n.id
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

onMounted(load)
onBeforeUnmount(() => {
  if (layer.value) layer.value.style.transition = ''
})
</script>

<template>
  <div class="admin-page org-page">
    <header class="a-head a-rise">
      <div>
        <h1 class="a-title">代理总览</h1>
        <p class="a-sub">按上级关系展示代理层级 · 一眼看清谁在谁下面</p>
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
          @click="selectedId = x.n.id"
          @dblclick="focusNode(x.n.id)"
        >
          <span class="org-strip" aria-hidden="true" />
          <span class="org-name">{{ x.n.username }}</span>
          <span class="org-meta">
            <span class="org-leader">{{ x.n.parent_id == null ? '总代理' : '分代理' }}</span>
            <span class="org-count">{{ x.n.cards }} 张</span>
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

      <!-- 左上：当前节点 -->
      <div v-if="current" class="org-panel is-tl">
        <section class="org-card glass">
          <span class="eyebrow">{{ pathLabel }}</span>
          <h2 class="org-card-title">{{ current.n.username }}</h2>
          <dl class="org-card-rows">
            <dt>类型</dt>
            <dd>{{ current.n.parent_id == null ? '总代理' : '分代理' }}</dd>
            <dt>提卡价</dt>
            <dd>{{ money(current.n.unit_price) }}/小时</dd>
            <dt>余额</dt>
            <dd>{{ money(current.n.balance) }}</dd>
            <dt>下级</dt>
            <dd>{{ (current.n.children || []).length }} 个</dd>
            <dt>状态</dt>
            <dd>
              <span class="chip" :class="current.n.enabled === 1 ? 'chip-success' : 'chip-neutral'">
                {{ current.n.enabled === 1 ? '正常' : '已停用' }}
              </span>
            </dd>
          </dl>
        </section>
      </div>

      <!-- 右上：层级读数 -->
      <div class="org-panel is-tr">
        <section class="org-card plate">
          <span class="eyebrow is-plate">层级读数</span>
          <dl class="org-card-rows is-plate">
            <dt>代理总数</dt><dd>{{ total }}</dd>
            <dt>根代理</dt><dd>{{ roots.length }}</dd>
            <dt>最深层级</dt><dd>{{ maxDepth + 1 }}</dd>
          </dl>
        </section>
      </div>

      <!-- 左下：当前节点的下级 -->
      <div v-if="current" class="org-panel is-bl">
        <section class="org-card glass">
          <span class="eyebrow">下级 · {{ childrenOfCurrent.length }} 个</span>
          <ul class="org-members">
            <li v-for="c in childrenOfCurrent.slice(0, 6)" :key="c.id">
              <span class="dot" />
              <span class="ellipsis">{{ c.username }}</span>
              <span class="faint ellipsis">{{ money(c.unit_price) }}/h · {{ c.cards }} 张</span>
            </li>
            <li v-if="!childrenOfCurrent.length" class="faint">暂无下级</li>
          </ul>
        </section>
      </div>

      <!-- 右下：操作 -->
      <div class="org-panel is-br">
        <section class="org-card glass org-actions">
          <button class="a-btn is-ghost is-sm" @click="fit()">适应画布</button>
          <button class="a-btn is-ghost is-sm" :disabled="loading" @click="load()">刷新</button>
        </section>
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
  </div>
</template>

<style scoped>
.org-page { padding-bottom: 16px; }
.err-note { margin: 8px 0; padding: 8px 12px; border-radius: var(--radius-control); background: #fdecea; color: #b3261e; font-size: var(--fs-caption); }

/* ── 画布 ── */
.org-canvas {
  position: relative;
  margin-top: 12px;
  height: max(560px, calc(100vh - 250px));
  overflow: hidden;
  border-radius: 18px;
  border: 1px solid var(--border);
  background:
    radial-gradient(60% 50% at 18% 10%, rgba(154, 230, 180, 0.10), transparent 70%),
    radial-gradient(50% 45% at 86% 92%, rgba(147, 178, 231, 0.12), transparent 70%),
    var(--bg-container);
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
.org-toggle:hover { color: #1d4ed8; border-color: rgba(29, 78, 216, 0.4); }

/* ── 四角面板 ── */
.org-panel { position: absolute; z-index: 4; max-width: min(320px, calc(50% - 32px)); cursor: default; }
.org-panel.is-tl { left: 16px; top: 16px; }
.org-panel.is-tr { right: 16px; top: 16px; }
.org-panel.is-bl { left: 16px; bottom: 16px; }
.org-panel.is-br { right: 16px; bottom: 16px; }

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
.plate { background: #18181b; border: 1px solid #18181b; color: #fff; box-shadow: 0 10px 26px rgba(24, 24, 27, 0.18); }

.eyebrow { font-size: 10.5px; letter-spacing: 0.02em; color: var(--text-tertiary); }
.eyebrow.is-plate { color: rgba(255, 255, 255, 0.55); }
.org-card-title { margin: 0; font-size: 17px; font-weight: 700; letter-spacing: -0.02em; }
.org-card-rows { margin: 6px 0 0; display: grid; grid-template-columns: auto minmax(0, 1fr); gap: 6px 14px; font-size: 12.5px; }
.org-card-rows dt { color: var(--text-tertiary); }
.org-card-rows dd { margin: 0; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.org-card-rows.is-plate dt { color: rgba(255, 255, 255, 0.55); }
.org-card-rows.is-plate dd { color: #fff; text-align: right; }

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
</style>
