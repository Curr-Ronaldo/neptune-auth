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
      <div v-if="open" class="perm-mask">
        <section class="perm-dialog" role="dialog" aria-modal="true" aria-labelledby="perm-title">
          <header class="pd-head">
            <div class="pd-head-main">
              <span class="pd-eyebrow">SUPER ADMIN · ACCESS CONTROL</span>
              <h2 id="perm-title" class="pd-title">分配权限</h2>
              <p class="pd-sub">
                {{ agent?.username || '—' }} · 已选 <b>{{ pickedCount }}</b> 个操作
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
        </section>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.perm-mask {
  position: fixed;
  inset: 0;
  z-index: 1200;
  display: grid;
  place-items: center;
  padding: 20px;
  background: color-mix(in srgb, #0f172a 46%, transparent);
  backdrop-filter: blur(5px);
}

.perm-dialog {
  width: min(820px, calc(100vw - 32px));
  max-height: min(88vh, 900px);
  max-height: min(88dvh, 900px);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid color-mix(in srgb, var(--border) 72%, transparent);
  border-radius: 18px;
  background: var(--bg-container);
  box-shadow: 0 28px 90px rgba(15, 23, 42, .25);
}

.perm-slide-enter-active,
.perm-slide-leave-active { transition: opacity 0.18s ease; }
.perm-slide-enter-active .perm-dialog,
.perm-slide-leave-active .perm-dialog { transition: transform 0.22s cubic-bezier(0.22, 0.61, 0.36, 1); }
.perm-slide-enter-from,
.perm-slide-leave-to { opacity: 0; }
.perm-slide-enter-from .perm-dialog,
.perm-slide-leave-to .perm-dialog { transform: translateY(10px) scale(.99); }

.pd-head {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 21px 25px;
  border-bottom: 1px solid var(--border-subtle);
  background: linear-gradient(115deg, var(--bg-container), color-mix(in srgb, var(--primary) 5%, var(--bg-container)));
}
.pd-head-main { flex: 1; min-width: 0; }
.pd-eyebrow { color: var(--text-tertiary); font: 650 9px/1.4 var(--font-mono, monospace); letter-spacing: .12em; }
.pd-title { margin: 3px 0 2px; color: var(--text-primary); font-size: 19px; font-weight: 650; letter-spacing: -.25px; }
.pd-sub { margin: 0; color: var(--text-tertiary); font-size: 11.5px; display: flex; align-items: center; gap: 8px; }
.pd-sub b { color: var(--text-primary); }
.pd-badge { padding: 2px 8px; border-radius: var(--radius-pill); font-size: 10px; font-weight: 550; }
.pd-badge.is-default { background: var(--bg-muted); color: var(--text-secondary); }
.pd-badge.is-custom { background: var(--surface-tint-info); color: var(--info-text); }
.pd-close {
  display: grid;
  flex: none;
  width: 30px;
  height: 30px;
  margin-left: auto;
  place-items: center;
  border: 1px solid var(--border-subtle);
  border-radius: 9px;
  color: var(--text-tertiary);
  cursor: pointer;
}
.pd-close:hover { background: var(--bg-layout); color: var(--text-primary); }

.pd-quick {
  display: flex;
  gap: 8px;
  padding: 12px 25px;
  border-bottom: 1px solid var(--border-subtle);
}
.q-btn {
  height: 28px;
  padding: 0 11px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--bg-container);
  font-size: 11px;
  color: var(--text-secondary);
  cursor: pointer;
}
.q-btn:hover { background: var(--bg-hover); color: var(--text-primary); }
.q-btn.is-ghost { border-style: dashed; }
.q-btn:disabled { opacity: .5; cursor: not-allowed; }

.pd-error {
  margin: 10px 25px 0;
  padding: 9px 12px;
  border: 1px solid var(--border-danger);
  border-radius: 9px;
  background: var(--surface-tint-danger);
  color: var(--danger-text);
  font-size: var(--fs-caption);
}

.pd-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  align-content: start;
  gap: 10px;
  padding: 16px 25px 20px;
}
.pd-loading { grid-column: 1 / -1; padding: 28px; text-align: center; color: var(--text-tertiary); font-size: var(--fs-caption); }
.pd-group { min-width: 0; margin: 0; padding: 9px 11px 11px; border: 1px solid var(--border-subtle); border-radius: 11px; background: var(--bg-container); }
.pd-group-head {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 31px;
  padding: 0 2px;
  border: 0;
  background: none;
  border-radius: var(--radius-control);
  cursor: pointer;
  font-size: var(--fs-caption);
  font-weight: 650;
  color: var(--text-secondary);
}
.pd-group-head:hover { color: var(--text-primary); }
.pd-chevron { opacity: .7; transition: transform .16s ease; }
.pd-chevron.collapsed { transform: rotate(-90deg); }
.pd-group-name { flex: 1; text-align: left; }
.pd-group-count { padding: 1px 7px; border-radius: var(--radius-pill); background: var(--bg-muted); font-size: 10px; font-weight: 550; color: var(--text-tertiary); }
.pd-group-body { padding: 4px 0 0; }
.pd-page { padding: 7px 0; border-top: 1px solid var(--border-subtle); }
.pd-page-row { display: flex; align-items: center; gap: 8px; cursor: pointer; padding: 3px 2px; border-radius: var(--radius-small); }
.pd-page-row:hover { background: var(--bg-hover); }
.pd-page-row input { width: 14px; height: 14px; flex: none; cursor: pointer; accent-color: var(--primary); }
.pd-page-name { font-size: 11.5px; font-weight: 600; color: var(--text-primary); white-space: nowrap; }
.pd-page-desc { font-size: 10px; color: var(--text-tertiary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.pd-actions { display: flex; flex-wrap: wrap; gap: 5px; padding: 5px 0 0 22px; }
.pd-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 24px;
  padding: 0 8px;
  border: 1px solid var(--border);
  border-radius: 7px;
  background: var(--bg-container);
  font-size: 10px;
  color: var(--text-secondary);
  cursor: pointer;
  transition: background .12s ease, border-color .12s ease, color .12s ease;
}
.pd-chip:hover { border-color: var(--border-strong); color: var(--text-primary); }
.pd-chip.on { border-color: color-mix(in srgb, var(--primary) 28%, var(--border)); background: color-mix(in srgb, var(--primary) 8%, var(--bg-container)); color: var(--primary); font-weight: 600; }

.pd-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 13px 25px 17px;
  border-top: 1px solid var(--border-subtle);
}
.pd-toast { font-size: var(--fs-caption); color: var(--success-text); }
.pd-foot-actions { display: flex; align-items: center; gap: 8px; margin-left: auto; }
.pd-btn { min-height: 36px; padding: 0 14px; border-radius: 8px; border: 1px solid var(--border); background: var(--bg-container); font-size: 11px; color: var(--text-secondary); cursor: pointer; }
.pd-btn:hover { background: var(--bg-hover); color: var(--text-primary); }

@media (max-width: 720px) {
  .perm-mask { padding: 12px; }
  .perm-dialog { width: min(560px, calc(100vw - 24px)); max-height: calc(100vh - 24px); max-height: calc(100dvh - 24px); }
  .pd-head { padding: 17px; }
  .pd-quick { padding: 10px 17px; flex-wrap: wrap; }
  .pd-body { grid-template-columns: 1fr; gap: 8px; padding: 13px 17px 17px; }
  .pd-foot { padding: 12px 17px 15px; }
}
</style>
