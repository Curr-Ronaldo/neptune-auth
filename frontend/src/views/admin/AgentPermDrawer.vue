<script setup lang="ts">
/**
 * 分配代理权限（左侧抽屉）
 *
 * 结构与交互对齐参考稿：分组可折叠 → 页面（复选=整页开关）→ 操作（chip 单独开关）。
 * 语义：一个操作都没选 = 显式无权限；"恢复默认"= 未配置（服务端默认全部允许）。
 */
import { computed, ref, watch } from 'vue'
import { adminApi } from '../../api/admin'

interface PermAction { name: string; key: string }
interface PermPage { name: string; key: string; desc: string; actions: PermAction[] }
interface PermGroup { name: string; key: string; icon: string; pages: PermPage[] }
interface AgentLite { id: number; username: string }

const props = defineProps<{ open: boolean; agent: AgentLite | null }>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'saved'): void }>()

const groups = ref<PermGroup[]>([])
const selected = ref<Set<string>>(new Set())
const collapsed = ref<Set<string>>(new Set())
const isDefault = ref(true)
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const toast = ref('')

/** 页面 key → 该页所有操作 key */
function keysOfPage(p: PermPage): string[] {
  return p.actions.map((a) => `${p.key}:${a.key}`)
}

const allKeysOfCatalog = computed(() =>
  groups.value.flatMap((g) => g.pages.flatMap((p) => keysOfPage(p))),
)

const pickedCount = computed(() => selected.value.size)

function isPageAll(p: PermPage): boolean {
  const ks = keysOfPage(p)
  return ks.length > 0 && ks.every((k) => selected.value.has(k))
}

function isPageSome(p: PermPage): boolean {
  const ks = keysOfPage(p)
  const n = ks.filter((k) => selected.value.has(k)).length
  return n > 0 && n < ks.length
}

function togglePage(p: PermPage) {
  const ks = keysOfPage(p)
  const all = isPageAll(p)
  const next = new Set(selected.value)
  for (const k of ks) {
    if (all) next.delete(k)
    else next.add(k)
  }
  selected.value = next
}

function toggleAction(p: PermPage, a: PermAction) {
  const k = `${p.key}:${a.key}`
  const next = new Set(selected.value)
  if (next.has(k)) next.delete(k)
  else next.add(k)
  selected.value = next
}

function toggleGroup(g: PermGroup) {
  const next = new Set(collapsed.value)
  if (next.has(g.key)) next.delete(g.key)
  else next.add(g.key)
  collapsed.value = next
}

function selectAll() {
  selected.value = new Set(allKeysOfCatalog.value)
}

function selectNone() {
  selected.value = new Set()
}

async function load() {
  if (!props.agent) return
  loading.value = true
  error.value = ''
  try {
    const res = await adminApi.get<{ catalog: PermGroup[]; granted: string[]; is_default: boolean }>(
      `/agents/${props.agent.id}/permissions`,
    )
    groups.value = res.catalog || []
    selected.value = new Set(res.granted || [])
    isDefault.value = !!res.is_default
  } catch (e: any) {
    error.value = e?.message || '加载权限失败'
  } finally {
    loading.value = false
  }
}

async function save() {
  if (!props.agent) return
  saving.value = true
  error.value = ''
  try {
    const perms = Array.from(selected.value)
    const res = await adminApi.post<{ ok: boolean; saved: number; none: boolean }>(
      `/agents/${props.agent.id}/permissions`,
      { perms },
    )
    toast.value = res.none ? '已保存：该代理无任何权限' : `已保存 ${res.saved} 项权限`
    setTimeout(() => (toast.value = ''), 2200)
    isDefault.value = false
    emit('saved')
  } catch (e: any) {
    error.value = e?.message || '保存失败'
  } finally {
    saving.value = false
  }
}

async function resetDefault() {
  if (!props.agent) return
  saving.value = true
  error.value = ''
  try {
    await adminApi.post(`/agents/${props.agent.id}/permissions/reset`, {})
    toast.value = '已恢复默认（全部允许）'
    setTimeout(() => (toast.value = ''), 2200)
    await load()
    emit('saved')
  } catch (e: any) {
    error.value = e?.message || '恢复失败'
  } finally {
    saving.value = false
  }
}

watch(
  () => props.open,
  (v) => {
    if (v) {
      selected.value = new Set()
      collapsed.value = new Set()
      load()
    }
  },
)
</script>

<template>
  <Teleport to="body">
    <Transition name="perm-slide">
      <div v-if="open" class="perm-mask" @click.self="emit('close')">
        <aside class="perm-drawer" role="dialog" aria-modal="true">
          <!-- 头部 -->
          <header class="pd-head">
            <div class="pd-head-main">
              <h2 class="pd-title">分配权限 · {{ agent?.username || '—' }}</h2>
              <p class="pd-sub">
                已选 <b>{{ pickedCount }}</b> 个操作
                <span class="pd-badge" :class="isDefault ? 'is-default' : 'is-custom'">
                  {{ isDefault ? '默认全部允许' : '已自定义' }}
                </span>
              </p>
            </div>
            <button class="pd-close" title="关闭" @click="emit('close')">
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                   stroke-width="2" stroke-linecap="round"><path d="M18 6L6 18M6 6l12 12" /></svg>
            </button>
          </header>

          <!-- 快捷操作 -->
          <div class="pd-quick">
            <button class="q-btn" @click="selectAll">全选</button>
            <button class="q-btn" @click="selectNone">全不选</button>
            <button class="q-btn is-ghost" :disabled="saving" @click="resetDefault">恢复默认</button>
          </div>

          <div v-if="error" class="pd-error">{{ error }}</div>

          <!-- 树 -->
          <div class="pd-body">
            <div v-if="loading" class="pd-loading">加载中…</div>
            <div v-for="g in groups" :key="g.key" class="pd-group">
              <button class="pd-group-head" @click="toggleGroup(g)">
                <svg class="pd-chevron" :class="{ collapsed: collapsed.has(g.key) }" width="11" height="11"
                     viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2"
                     stroke-linecap="round" stroke-linejoin="round"><path d="m6 9 6 6 6-6" /></svg>
                <span class="pd-group-name">{{ g.name }}</span>
                <span class="pd-group-count">{{ g.pages.length }}</span>
              </button>

              <div v-show="!collapsed.has(g.key)" class="pd-group-body">
                <div v-for="p in g.pages" :key="p.key" class="pd-page">
                  <label class="pd-page-row">
                    <input
                      type="checkbox"
                      :checked="isPageAll(p)"
                      :indeterminate.prop="isPageSome(p)"
                      @change="togglePage(p)"
                    />
                    <span class="pd-page-name">{{ p.name }}</span>
                    <span class="pd-page-desc">{{ p.desc }}</span>
                  </label>

                  <div class="pd-actions">
                    <button
                      v-for="a in p.actions"
                      :key="a.key"
                      class="pd-chip"
                      :class="{ on: selected.has(`${p.key}:${a.key}`) }"
                      @click.prevent="toggleAction(p, a)"
                    >
                      <svg v-if="selected.has(`${p.key}:${a.key}`)" width="10" height="10" viewBox="0 0 24 24"
                           fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round"
                           stroke-linejoin="round"><path d="M20 6 9 17l-5-5" /></svg>
                      {{ a.name }}
                    </button>
                  </div>
                </div>
              </div>
            </div>
          </div>

          <!-- 底部 -->
          <footer class="pd-foot">
            <span v-if="toast" class="pd-toast">{{ toast }}</span>
            <div class="pd-foot-actions">
              <button class="pd-btn is-ghost" @click="emit('close')">取消</button>
              <button class="btn btn-primary btn-sm" :disabled="saving" @click="save">
                {{ saving ? '保存中…' : '保存权限' }}
              </button>
            </div>
          </footer>
        </aside>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.perm-mask {
  position: fixed;
  inset: 0;
  z-index: 1200;
  background: rgba(24, 24, 27, 0.28);
  display: flex;
  justify-content: flex-end;
}

/* 左侧抽屉 */
.perm-drawer {
  width: 460px;
  max-width: 92vw;
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--bg-container);
  border-left: 1px solid var(--border);
  box-shadow: -8px 0 32px rgba(24, 24, 27, 0.10);
}

.perm-slide-enter-active,
.perm-slide-leave-active {
  transition: opacity 0.18s ease;
}
.perm-slide-enter-active .perm-drawer,
.perm-slide-leave-active .perm-drawer {
  transition: transform 0.22s cubic-bezier(0.22, 0.61, 0.36, 1);
}
.perm-slide-enter-from,
.perm-slide-leave-to {
  opacity: 0;
}
.perm-slide-enter-from .perm-drawer,
.perm-slide-leave-to .perm-drawer {
  transform: translateX(100%);
}

/* 头部 */
.pd-head {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 18px 18px 14px;
  border-bottom: 1px solid var(--border-subtle);
}
.pd-head-main { flex: 1; min-width: 0; }
.pd-title { font-size: var(--fs-subtitle); font-weight: 600; color: var(--text-primary); margin: 0; }
.pd-sub {
  margin: 6px 0 0;
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  display: flex;
  align-items: center;
  gap: 8px;
}
.pd-sub b { color: var(--text-primary); }
.pd-badge {
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  font-size: 11px;
  font-weight: 500;
}
.pd-badge.is-default { background: var(--bg-muted); color: var(--text-secondary); }
.pd-badge.is-custom { background: #eef4ff; color: #1d4ed8; }
.pd-close {
  width: 26px; height: 26px; flex: none;
  display: grid; place-items: center;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
  cursor: pointer;
}
.pd-close:hover { background: var(--bg-hover); color: var(--text-primary); }

/* 快捷操作 */
.pd-quick {
  display: flex;
  gap: 8px;
  padding: 12px 18px;
  border-bottom: 1px solid var(--border-subtle);
}
.q-btn {
  height: 26px;
  padding: 0 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: var(--fs-caption);
  color: var(--text-secondary);
  cursor: pointer;
}
.q-btn:hover { background: var(--bg-hover); color: var(--text-primary); }
.q-btn.is-ghost { border-style: dashed; }

.pd-error {
  margin: 10px 18px 0;
  padding: 8px 10px;
  border-radius: var(--radius-control);
  background: #fdecea;
  color: #b3261e;
  font-size: var(--fs-caption);
}

/* 树 */
.pd-body {
  flex: 1;
  overflow-y: auto;
  padding: 8px 12px 12px;
}
.pd-loading { padding: 24px; text-align: center; color: var(--text-tertiary); font-size: var(--fs-caption); }

.pd-group { margin-bottom: 4px; }
.pd-group-head {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 34px;
  padding: 0 8px;
  border: 0;
  background: none;
  border-radius: var(--radius-control);
  cursor: pointer;
  font-size: var(--fs-caption);
  font-weight: 600;
  color: var(--text-secondary);
}
.pd-group-head:hover { background: var(--bg-hover); color: var(--text-primary); }
.pd-chevron { opacity: 0.7; transition: transform 0.16s ease; }
.pd-chevron.collapsed { transform: rotate(-90deg); }
.pd-group-name { flex: 1; text-align: left; }
.pd-group-count {
  padding: 0 6px;
  border-radius: var(--radius-pill);
  background: var(--bg-muted);
  font-size: 11px;
  font-weight: 500;
  color: var(--text-tertiary);
}

.pd-group-body { padding: 2px 0 6px 8px; }
.pd-page { padding: 6px 0; }
.pd-page-row {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  padding: 4px 6px;
  border-radius: var(--radius-small);
}
.pd-page-row:hover { background: var(--bg-hover); }
.pd-page-row input { width: 15px; height: 15px; flex: none; cursor: pointer; }
.pd-page-name { font-size: var(--fs-body); font-weight: 500; color: var(--text-primary); white-space: nowrap; }
.pd-page-desc {
  font-size: 11px;
  color: var(--text-tertiary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pd-actions { display: flex; flex-wrap: wrap; gap: 6px; padding: 6px 0 0 29px; }
.pd-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding: 0 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-pill);
  background: var(--bg-container);
  font-size: 11.5px;
  color: var(--text-secondary);
  cursor: pointer;
  transition: background 0.12s ease, border-color 0.12s ease, color 0.12s ease;
}
.pd-chip:hover { border-color: var(--border-strong); color: var(--text-primary); }
.pd-chip.on {
  border-color: #bfd4ff;
  background: #eef4ff;
  color: #1d4ed8;
  font-weight: 500;
}

/* 底部 */
.pd-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 12px 18px;
  border-top: 1px solid var(--border-subtle);
}
.pd-toast { font-size: var(--fs-caption); color: #16a34a; }
.pd-foot-actions { display: flex; align-items: center; gap: 8px; margin-left: auto; }
.pd-btn {
  height: 28px;
  padding: 0 12px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border);
  background: var(--bg-container);
  font-size: var(--fs-caption);
  color: var(--text-secondary);
  cursor: pointer;
}
.pd-btn:hover { background: var(--bg-hover); color: var(--text-primary); }
</style>
