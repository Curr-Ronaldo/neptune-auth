<script setup lang="ts">
/**
 * 代理总览（树状画布）
 *
 * 数据源：GET /api/v1/admin/agents/tree（按 agent.parent_id 组装）
 * 布局：叶子按 DFS 顺序占位，父节点取首尾子节点的中点；连接线用不包边的折线（M/V/H/V）。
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
  // 布局计算字段
  _x?: number
  _y?: number
  _px?: number
  _py?: number
  _depth?: number
  _parentName?: string
}

const NODE_W = 136
const NODE_H = 56
const GAP_X = 26
const GAP_Y = 96
const PAD = 48

const roots = ref<TreeNode[]>([])
const total = ref(0)
const maxDepth = ref(0)
const loading = ref(false)
const error = ref('')
const selectedId = ref<number | null>(null)

const flat = ref<TreeNode[]>([])
const edges = ref<{ d: string; depth: number }[]>([])
const canvasSize = ref({ w: 800, h: 400 })

const selected = computed(() => flat.value.find((n) => n.id === selectedId.value) || null)

/** 父名查找（详情面板显示"上级"） */
function nodeName(id: number | null): string {
  if (id == null) return '—（根代理）'
  return flat.value.find((n) => n.id === id)?.username || `#${id}`
}

function buildLayout(list: TreeNode[]) {
  const flatNodes: TreeNode[] = []
  let leafSeq = 0

  const walk = (n: TreeNode, depth: number) => {
    n._depth = depth
    const kids = n.children || []
    if (kids.length === 0) {
      n._x = leafSeq++
    } else {
      kids.forEach((k) => walk(k, depth + 1))
      n._x = (kids[0]._x! + kids[kids.length - 1]._x!) / 2
    }
    flatNodes.push(n)
  }
  list.forEach((r) => walk(r, 0))

  let maxX = 0
  let maxY = 0
  flatNodes.forEach((n) => {
    n._px = PAD + n._x! * (NODE_W + GAP_X)
    n._py = PAD + n._depth! * (NODE_H + GAP_Y)
    maxX = Math.max(maxX, n._px + NODE_W)
    maxY = Math.max(maxY, n._py + NODE_H)
  })

  const lines: { d: string; depth: number }[] = []
  const connect = (parent: TreeNode) => {
    ;(parent.children || []).forEach((c) => {
      const x1 = parent._px! + NODE_W / 2
      const y1 = parent._py! + NODE_H
      const x2 = c._px! + NODE_W / 2
      const y2 = c._py!
      const mid = y1 + (y2 - y1) / 2
      lines.push({ d: `M ${x1} ${y1} V ${mid} H ${x2} V ${y2}`, depth: c._depth || 0 })
      connect(c)
    })
  }
  list.forEach(connect)

  flat.value = flatNodes
  edges.value = lines
  canvasSize.value = { w: Math.max(maxX + PAD, 640), h: Math.max(maxY + PAD, 320) }
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const res = await api.get<{ total: number; roots: TreeNode[]; max_depth: number }>('/agents/tree')
    roots.value = res.roots || []
    total.value = res.total || 0
    maxDepth.value = res.max_depth || 0
    buildLayout(roots.value)
    if (selectedId.value == null && flat.value.length) {
      selectedId.value = flat.value[0].id
    }
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

function select(n: TreeNode) {
  selectedId.value = n.id
}

function tierText(n: TreeNode): string {
  const t = n.manual_tier || 0
  return t > 0 ? `L${t}` : '默认'
}

onMounted(() => load())
</script>

<template>
  <div class="admin-page tree-page">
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

    <!-- 统计 -->
    <div class="stats">
      <div class="stat"><span class="stat-k">代理总数</span><span class="stat-v">{{ total }}</span></div>
      <div class="stat"><span class="stat-k">根代理</span><span class="stat-v">{{ roots.length }}</span></div>
      <div class="stat"><span class="stat-k">最深层级</span><span class="stat-v">{{ maxDepth + 1 }}</span></div>
    </div>

    <div class="canvas-wrap" :style="{ minHeight: canvasSize.h + 'px' }">
      <div v-if="loading" class="canvas-loading">加载中…</div>
      <div v-else-if="!flat.length" class="canvas-loading">还没有代理</div>

      <div v-else class="canvas" :style="{ width: canvasSize.w + 'px', height: canvasSize.h + 'px' }">
        <svg class="links" :width="canvasSize.w" :height="canvasSize.h">
          <path v-for="(e, i) in edges" :key="i" :d="e.d" :class="['link', 'd' + e.depth]" />
        </svg>

        <button
          v-for="n in flat"
          :key="n.id"
          class="node"
          :class="[{ 'is-root': n._depth === 0, 'is-selected': n.id === selectedId, 'is-off': n.enabled === 0 }, 'd' + n._depth]"
          :style="{ left: n._px + 'px', top: n._py + 'px', width: NODE_W + 'px', height: NODE_H + 'px' }"
          @click="select(n)"
        >
          <span class="node-name">{{ n.username }}</span>
          <span class="node-meta">
            <em class="tier">{{ tierText(n) }}</em>
            <em class="cards">{{ n.cards }} 张</em>
          </span>
        </button>
      </div>
    </div>

    <!-- 详情 -->
    <section v-if="selected" class="detail a-rise">
      <div class="detail-head">
        <strong>{{ selected.username }}</strong>
        <span class="chip" :class="selected.enabled === 1 ? 'chip-success' : 'chip-neutral'">
          {{ selected.enabled === 1 ? '启用中' : '已封禁' }}
        </span>
      </div>
      <dl class="detail-grid">
        <div><dt>上级代理</dt><dd>{{ nodeName(selected.parent_id) }}</dd></div>
        <div><dt>下级数量</dt><dd>{{ (selected.children || []).length }}</dd></div>
        <div><dt>等级</dt><dd>{{ tierText(selected) }}</dd></div>
        <div><dt>折扣</dt><dd>{{ selected.discount }} 折</dd></div>
        <div><dt>余额</dt><dd>¥{{ Number(selected.balance).toFixed(2) }}</dd></div>
        <div><dt>制卡数</dt><dd>{{ selected.cards }}</dd></div>
      </dl>
    </section>
  </div>
</template>

<style scoped>
.tree-page { padding-bottom: 24px; }
.err-note { margin: 8px 0; padding: 8px 12px; border-radius: var(--radius-control); background: #fdecea; color: #b3261e; font-size: var(--fs-caption); }

.stats { display: flex; gap: 10px; margin: 10px 0 12px; }
.stat {
  display: flex; flex-direction: column; gap: 2px;
  padding: 10px 14px; min-width: 120px;
  background: var(--bg-container); border: 1px solid var(--border); border-radius: var(--radius-card);
}
.stat-k { font-size: var(--fs-caption); color: var(--text-tertiary); }
.stat-v { font-size: 18px; font-weight: 600; color: var(--text-primary); }

.canvas-wrap {
  position: relative;
  overflow: auto;
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  background:
    radial-gradient(circle, var(--border-subtle) 1px, transparent 1px) 0 0 / 18px 18px,
    var(--bg-container);
}
.canvas-loading { padding: 60px 0; text-align: center; color: var(--text-tertiary); font-size: var(--fs-caption); }
.canvas { position: relative; }

.links { position: absolute; inset: 0; pointer-events: none; }
.link { fill: none; stroke: var(--border-strong); stroke-width: 1.4; }
.link.d1 { stroke: #c7b9a6; }
.link.d2 { stroke: #b8c4d6; }
.link.d3 { stroke: #c0b8d8; }

.node {
  position: absolute;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 4px;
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
  position: absolute;
  left: 0; top: 8px; bottom: 8px;
  width: 3px;
  border-radius: 3px;
  background: var(--border-strong);
}
.node.d0 { background: #18181b; border-color: #18181b; color: #fff; }
.node.d0::before { background: #9ae6b4; }
.node.d1::before { background: #e3c9a1; }
.node.d2::before { background: #a9bfe0; }
.node.d3::before { background: #c3b1e1; }
.node:hover { transform: translateY(-1px); box-shadow: 0 4px 14px rgba(24, 24, 27, 0.10); }
.node.is-selected { border-color: #1d4ed8; box-shadow: 0 0 0 2px rgba(29, 78, 216, 0.18); }
.node.is-off { opacity: 0.55; }

.node-name { font-size: var(--fs-body); font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.node-meta { display: flex; align-items: center; gap: 6px; }
.node-meta em {
  font-style: normal;
  font-size: 10.5px;
  padding: 0 6px;
  border-radius: var(--radius-pill);
  background: var(--bg-muted);
  color: var(--text-secondary);
  line-height: 16px;
}
.node.d0 .node-meta em { background: rgba(255, 255, 255, 0.14); color: #e9e9ec; }

.detail {
  margin-top: 12px;
  padding: 14px 16px;
  background: var(--bg-container);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
}
.detail-head { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; font-size: var(--fs-body); }
.detail-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 10px 16px; margin: 0; }
.detail-grid div { display: flex; flex-direction: column; gap: 2px; }
.detail-grid dt { font-size: var(--fs-caption); color: var(--text-tertiary); }
.detail-grid dd { margin: 0; font-size: var(--fs-body); color: var(--text-primary); }
</style>
