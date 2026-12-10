<script setup lang="ts">
/**
 * 代理总览（组织架构风格画布）
 *
 * 布局：经典 tidy tree —— 每个子树先量宽度，子节点按顺序铺开，父节点居中于子节点之上，
 * 兄弟子树互不重叠。连接线走「竖干 + 横总线 + 竖落」，与参考图一致。
 */
import { computed, onMounted, ref } from 'vue'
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
  _w?: number
  _x?: number
  _y?: number
  _depth?: number
}

const NODE_W = 150
const NODE_H = 58
const GAP_X = 26
const GAP_Y = 104
const PAD = 56

const roots = ref<TreeNode[]>([])
const total = ref(0)
const maxDepth = ref(0)
const loading = ref(false)
const error = ref('')
const selectedId = ref<number | null>(null)
const zoom = ref(1)

const flat = ref<TreeNode[]>([])
const links = ref<{ d: string; depth: number }[]>([])
const box = ref({ w: 800, h: 400 })

const selected = computed(() => flat.value.find((n) => n.id === selectedId.value) || null)
const self = computed(() => selected.value || flat.value[0] || null)

const parentName = computed(() => {
  const n = self.value
  if (!n) return '—'
  if (n.parent_id == null) return '总代理（根节点）'
  return flat.value.find((x) => x.id === n.parent_id)?.username || `#${n.parent_id}`
})

function measure(n: TreeNode): number {
  const kids = n.children || []
  if (!kids.length) {
    n._w = NODE_W
    return NODE_W
  }
  let sum = 0
  kids.forEach((k, i) => {
    sum += measure(k) + (i ? GAP_X : 0)
  })
  n._w = Math.max(sum, NODE_W)
  return n._w
}

function place(n: TreeNode, left: number, depth: number) {
  n._depth = depth
  n._y = depth * (NODE_H + GAP_Y)
  const kids = n.children || []
  if (!kids.length) {
    n._x = left + (NODE_W - NODE_W) / 2 + (n._w! - NODE_W) / 2
    return
  }
  let cursor = left
  kids.forEach((k) => {
    place(k, cursor, depth + 1)
    cursor += k._w! + GAP_X
  })
  const first = kids[0]._x!
  const last = kids[kids.length - 1]._x!
  n._x = (first + last) / 2
}

function layout(list: TreeNode[]) {
  const out: TreeNode[] = []
  list.forEach((r) => {
    measure(r)
  })
  let cursor = 0
  list.forEach((r) => {
    place(r, cursor, 0)
    cursor += r._w! + GAP_X * 2
  })

  const paths: { d: string; depth: number }[] = []
  const walk = (n: TreeNode) => {
    n._x = PAD + n._x!
    n._y = PAD + n._y!
    out.push(n)
    const kids = n.children || []
    if (kids.length) {
      const px = n._x + NODE_W / 2
      const py = n._y + NODE_H
      const busY = py + GAP_Y / 2
      // 竖干
      paths.push({ d: `M ${px} ${py} V ${busY}`, depth: n._depth || 0 })
      const xs = kids.map((k) => k._x! + NODE_W / 2)
      // 横总线（多于一个子节点时才需要）
      if (kids.length > 1) {
        paths.push({ d: `M ${Math.min(...xs)} ${busY} H ${Math.max(...xs)}`, depth: n._depth || 0 })
      }
      // 竖落
      kids.forEach((k) => {
        const cx = k._x!
        paths.push({ d: `M ${cx + NODE_W / 2} ${busY} V ${k._y!}`, depth: k._depth || 0 })
      })
    }
    kids.forEach(walk)
  }
  list.forEach(walk)

  flat.value = out
  links.value = paths
  const maxX = Math.max(...out.map((n) => n._x! + NODE_W), 0)
  const maxY = Math.max(...out.map((n) => n._y! + NODE_H), 0)
  box.value = { w: Math.max(maxX + PAD, 720), h: Math.max(maxY + PAD, 340) }
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const res = await api.get<{ total: number; roots: TreeNode[]; max_depth: number }>('/agents/tree')
    roots.value = res.roots || []
    total.value = res.total || 0
    maxDepth.value = res.max_depth || 0
    layout(roots.value)
    if (!selectedId.value && flat.value.length) selectedId.value = flat.value[0].id
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

function zoomIn() {
  zoom.value = Math.min(1.6, +(zoom.value + 0.1).toFixed(2))
}
function zoomOut() {
  zoom.value = Math.max(0.5, +(zoom.value - 0.1).toFixed(2))
}
function zoomReset() {
  zoom.value = 1
}

function money(v: number | string): string {
  return `¥${Number(v || 0).toFixed(2)}`
}

onMounted(load)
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

    <div class="stage" :style="{ minHeight: Math.max(box.h * zoom, 420) + 'px' }">
      <!-- 左上：选中节点信息 -->
      <aside v-if="self" class="float float-info">
        <div class="fi-label">{{ self.parent_id == null ? '总代理' : '分代理' }}</div>
        <div class="fi-name">{{ self.username }}</div>
        <dl class="fi-list">
          <div><dt>上级</dt><dd>{{ parentName }}</dd></div>
          <div><dt>提卡价</dt><dd>{{ money(self.unit_price) }}/h</dd></div>
          <div><dt>余额</dt><dd>{{ money(self.balance) }}</dd></div>
          <div><dt>卡密</dt><dd>{{ self.cards }} 张</dd></div>
          <div><dt>状态</dt><dd>
            <span class="chip" :class="self.enabled === 1 ? 'chip-success' : 'chip-neutral'">
              {{ self.enabled === 1 ? '正常' : '已停用' }}
            </span>
          </dd></div>
        </dl>
      </aside>

      <!-- 右上：读数 -->
      <aside class="float float-stat">
        <div class="fs-title">层级读数</div>
        <div class="fs-row"><span>代理总数</span><b>{{ total }}</b></div>
        <div class="fs-row"><span>根代理</span><b>{{ roots.length }}</b></div>
        <div class="fs-row"><span>最深层级</span><b>{{ maxDepth + 1 }}</b></div>
      </aside>

      <div v-if="loading" class="stage-loading">加载中…</div>
      <div v-else-if="!flat.length" class="stage-loading">还没有代理</div>

      <!-- 画布 -->
      <div v-else class="canvas-scroll">
        <div
          class="canvas"
          :style="{ width: box.w + 'px', height: box.h + 'px', transform: `scale(${zoom})`, transformOrigin: 'top left' }"
        >
          <svg class="links" :width="box.w" :height="box.h">
            <path v-for="(l, i) in links" :key="i" :d="l.d" :class="['link', 'd' + l.depth]" />
          </svg>

          <button
            v-for="n in flat"
            :key="n.id"
            class="node"
            :class="[{ 'is-root': n._depth === 0, 'is-sel': n.id === selectedId, 'is-off': n.enabled === 0 }, 'd' + n._depth]"
            :style="{ left: n._x + 'px', top: n._y + 'px', width: NODE_W + 'px', height: NODE_H + 'px' }"
            @click="selectedId = n.id"
          >
            <span class="node-main">
              <span class="node-name">{{ n.username }}</span>
              <span class="node-sub">{{ n.parent_id == null ? '总代理' : '分代理' }} · {{ (n.children || []).length }} 个下级</span>
            </span>
            <span class="node-badge">{{ n.cards }} 张</span>
          </button>
        </div>
      </div>

      <!-- 底部缩放 -->
      <div class="float float-zoom">
        <button class="z-btn" title="缩小" @click="zoomOut">−</button>
        <span class="z-val">{{ Math.round(zoom * 100) }}%</span>
        <button class="z-btn" title="放大" @click="zoomIn">+</button>
        <button class="z-btn" title="还原" @click="zoomReset">⤾</button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.org-page { padding-bottom: 16px; }
.err-note { margin: 8px 0; padding: 8px 12px; border-radius: var(--radius-control); background: #fdecea; color: #b3261e; font-size: var(--fs-caption); }

/* ── 舞台 ── */
.stage {
  position: relative;
  margin-top: 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  background:
    radial-gradient(circle, var(--border-subtle) 1px, transparent 1px) 0 0 / 20px 20px,
    var(--bg-container);
  overflow: hidden;
}
.stage-loading { padding: 90px 0; text-align: center; color: var(--text-tertiary); font-size: var(--fs-caption); }
.canvas-scroll { overflow: auto; max-height: 640px; padding: 0; }
.canvas { position: relative; }

.links { position: absolute; inset: 0; pointer-events: none; }
.link { fill: none; stroke: var(--border-strong); stroke-width: 1.3; stroke-linejoin: round; }
.link.d1 { stroke: #cbb89d; }
.link.d2 { stroke: #b7c6db; }
.link.d3 { stroke: #bfb4d9; }

/* ── 节点卡 ── */
.node {
  position: absolute;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 10px 0 14px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: var(--bg-container);
  color: var(--text-primary);
  text-align: left;
  cursor: pointer;
  transition: box-shadow 0.14s ease, border-color 0.14s ease, transform 0.14s ease;
}
.node::before {
  content: '';
  position: absolute; left: 0; top: 9px; bottom: 9px; width: 3px;
  border-radius: 3px; background: var(--border-strong);
}
.node.d1::before { background: #e0c295; }
.node.d2::before { background: #9fb8dd; }
.node.d3::before { background: #b9a7dc; }
.node:hover { transform: translateY(-1px); box-shadow: 0 6px 16px rgba(24, 24, 27, 0.10); }
.node.is-sel { border-color: #1d4ed8; box-shadow: 0 0 0 2px rgba(29, 78, 216, 0.16); }
.node.is-off { opacity: 0.55; }

.node.is-root {
  background: #18181b;
  border-color: #18181b;
  color: #fff;
}
.node.is-root::before { background: #9ae6b4; }

.node-main { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.node-name {
  font-size: 13px; font-weight: 600;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.node-sub { font-size: 10.5px; color: var(--text-tertiary); }
.node.is-root .node-sub { color: rgba(255, 255, 255, 0.62); }
.node-badge {
  flex: none;
  font-size: 10.5px;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--bg-muted);
  color: var(--text-secondary);
  line-height: 15px;
}
.node.is-root .node-badge { background: rgba(255, 255, 255, 0.16); color: #eaeaee; }

/* ── 悬浮卡 ── */
.float { position: absolute; z-index: 3; }
.float-info {
  left: 16px; top: 16px;
  width: 214px;
  padding: 12px 14px;
  background: rgba(255, 255, 255, 0.94);
  border: 1px solid var(--border);
  border-radius: 12px;
  box-shadow: 0 6px 20px rgba(24, 24, 27, 0.06);
  backdrop-filter: blur(6px);
}
.fi-label { font-size: 10.5px; color: var(--text-tertiary); }
.fi-name { font-size: 15px; font-weight: 600; margin: 2px 0 8px; color: var(--text-primary); }
.fi-list { margin: 0; display: flex; flex-direction: column; gap: 5px; }
.fi-list div { display: flex; align-items: baseline; justify-content: space-between; gap: 10px; }
.fi-list dt { font-size: 11px; color: var(--text-tertiary); flex: none; }
.fi-list dd { margin: 0; font-size: 11.5px; color: var(--text-primary); text-align: right; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.float-stat {
  right: 16px; top: 16px;
  width: 168px;
  padding: 11px 13px;
  border-radius: 12px;
  background: #18181b;
  color: #fff;
  box-shadow: 0 8px 22px rgba(24, 24, 27, 0.18);
}
.fs-title { font-size: 10.5px; color: rgba(255, 255, 255, 0.55); margin-bottom: 6px; }
.fs-row { display: flex; align-items: center; justify-content: space-between; font-size: 11.5px; padding: 2px 0; color: rgba(255, 255, 255, 0.78); }
.fs-row b { color: #fff; font-weight: 600; }

.float-zoom {
  left: 50%; bottom: 14px;
  transform: translateX(-50%);
  display: flex; align-items: center; gap: 2px;
  padding: 4px 6px;
  background: rgba(255, 255, 255, 0.95);
  border: 1px solid var(--border);
  border-radius: var(--radius-pill);
  box-shadow: 0 4px 14px rgba(24, 24, 27, 0.08);
}
.z-btn {
  width: 24px; height: 24px;
  display: grid; place-items: center;
  border-radius: 50%;
  border: none;
  background: transparent;
  color: var(--text-secondary);
  font-size: 14px;
  cursor: pointer;
}
.z-btn:hover { background: var(--bg-hover); color: var(--text-primary); }
.z-val { font-size: 11px; color: var(--text-tertiary); min-width: 34px; text-align: center; }
</style>
