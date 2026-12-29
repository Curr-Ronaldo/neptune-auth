<script setup lang="ts">
/**
 * 内核布局（Kernel Layout Atlas）
 *
 * 管理端维护表 kernel_layout：按 ntkrnlmp.pdb 的 GUID+Age 索引的 _EPROCESS 偏移表。
 * 客户端内置表未命中时按 GUID+Age 向服务器取单条记录（GET /api/v1/client/kernel-layout）。
 *
 * 排版思路：
 *   左列 = 记录索引（GUID 分组成 8 位十六进制，像符号签名一样可扫读）；
 *   右列 = 选中记录的内存图谱：一根按 eprocess_size 标定的纵向标尺，
 *          把 Pid / Vm / SectionBase / CreateTime / WorkingSet 按偏移钉在尺上，
 *          下面再给十进制 + 十六进制对照的原始字段表。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { adminApi } from '../../api/admin'
import { toastError, toastSuccess } from '../../composables/useToast'
import { confirmDialog } from '../../composables/useDialog'

interface KernelRow {
  id: number
  guid: string
  imageAge: number
  pdbName: string
  eprocessSize: number
  pid: number
  vm: number
  sectionBase: number
  createTime: number
  fullSize: number
  instance: number
  instanceSize: number
  workingSet: number
  workingSetWidth: number
  supportKind: string
  enabled: number
  createdAt?: string
  updatedAt?: string
}

const items = ref<KernelRow[]>([])
const loading = ref(false)
const selectedId = ref<number | null>(null)
const query = ref('')
const kindFilter = ref<'all' | 'full' | 'legacy' | 'off'>('all')
const limit = ref(40)

const PAGE_STEP = 40
const RULER_HEIGHT = 440

const filtered = computed(() => {
  const q = query.value.trim().toUpperCase()
  return items.value.filter((r) => {
    if (kindFilter.value === 'full' && r.supportKind !== 'full') return false
    if (kindFilter.value === 'legacy' && r.supportKind === 'full') return false
    if (kindFilter.value === 'off' && r.enabled !== 0) return false
    if (!q) return true
    return r.guid.includes(q) || (r.pdbName || '').toUpperCase().includes(q)
  })
})

const visible = computed(() => filtered.value.slice(0, limit.value))
const selected = computed(() => items.value.find((r) => r.id === selectedId.value) || null)

const stats = computed(() => {
  const all = items.value
  return {
    total: all.length,
    full: all.filter((r) => r.supportKind === 'full').length,
    legacy: all.filter((r) => r.supportKind !== 'full').length,
    off: all.filter((r) => r.enabled === 0).length,
  }
})

function hex(n: number): string {
  return '0x' + (Number(n) || 0).toString(16).toUpperCase().padStart(4, '0')
}

function grouped(guid: string): string {
  return (guid || '').replace(/(.{8})/g, '$1 ').trim()
}

function shortGuid(guid: string): string {
  return (guid || '').slice(0, 8) + '…' + (guid || '').slice(-4)
}

async function load() {
  loading.value = true
  try {
    const res = await adminApi.get<{ items: KernelRow[]; total: number }>('/kernel-layouts')
    items.value = res.items || []
    if (selectedId.value != null && !items.value.some((r) => r.id === selectedId.value)) {
      selectedId.value = null
    }
    if (selectedId.value == null && visible.value.length) {
      selectedId.value = visible.value[0].id
    }
  } catch (e: any) {
    toastError(e?.message || '内核布局加载失败')
  } finally {
    loading.value = false
  }
}

function resetFilter() {
  limit.value = PAGE_STEP
}

// 过滤后当前选中项不在结果里时，自动落到第一条可见记录
watch(filtered, (list) => {
  if (!list.length) return
  if (selectedId.value != null && list.some((r) => r.id === selectedId.value)) return
  selectedId.value = list[0].id
})

function select(row: KernelRow) {
  selectedId.value = row.id
}

function more() {
  limit.value += PAGE_STEP
}

function copyGuid() {
  const row = selected.value
  if (!row) return
  navigator.clipboard?.writeText(row.guid).then(
    () => toastSuccess('GUID 已复制'),
    () => toastError('复制失败'),
  )
}

/* ── 内存图谱：把偏移按 eprocess_size 标定到纵向标尺上 ─────────────── */
interface Marker {
  key: string
  label: string
  offset: number
  width: number
  tone: 'accent' | 'success' | 'muted'
  top: number
  height: number
  labelTop: number
}

const markers = computed<Marker[]>(() => {
  const row = selected.value
  if (!row || row.eprocessSize <= 0) return []
  const size = row.eprocessSize
  const wsOffset = row.instance + row.workingSet
  const raw = [
    { key: 'pid', label: 'Pid', offset: row.pid, width: 8, tone: 'muted' as const },
    { key: 'createTime', label: 'CreateTime', offset: row.createTime, width: 8, tone: 'muted' as const },
    { key: 'sectionBase', label: 'SectionBase', offset: row.sectionBase, width: 8, tone: 'muted' as const },
    { key: 'vm', label: 'Vm', offset: row.vm, width: 8, tone: 'accent' as const },
    { key: 'workingSet', label: 'WorkingSet', offset: wsOffset, width: row.workingSetWidth || 8, tone: 'success' as const },
  ]
  const sorted = raw
    .filter((m) => m.offset >= 0 && m.offset < size)
    .sort((a, b) => a.offset - b.offset)

  // 标签碰撞：按 34px 最小间距往下推，保证刻度文字不叠
  const minGap = 34
  let lastTop = -minGap
  return sorted.map((m) => {
    const top = (m.offset / size) * RULER_HEIGHT
    const height = Math.max(3, (m.width / size) * RULER_HEIGHT)
    const labelTop = Math.max(top - 8, lastTop + minGap)
    lastTop = labelTop
    return { ...m, top, height, labelTop }
  })
})

const ticks = computed(() => {
  const row = selected.value
  if (!row || row.eprocessSize <= 0) return []
  const step = row.eprocessSize <= 2048 ? 256 : 512
  const out: { label: string; top: number }[] = []
  for (let off = 0; off <= row.eprocessSize; off += step) {
    out.push({ label: off.toString(16).toUpperCase(), top: (off / row.eprocessSize) * RULER_HEIGHT })
  }
  return out
})

/* ── 原始字段表 ─────────────────────────────────────────────────── */
const fieldRows = computed(() => {
  const r = selected.value
  if (!r) return []
  return [
    { name: 'EPROCESS 大小', key: 'eprocessSize', dec: r.eprocessSize },
    { name: 'Pid 偏移', key: 'pid', dec: r.pid },
    { name: 'Vm 偏移', key: 'vm', dec: r.vm },
    { name: 'SectionBase 偏移', key: 'sectionBase', dec: r.sectionBase },
    { name: 'CreateTime 偏移', key: 'createTime', dec: r.createTime },
    { name: 'FullSize', key: 'fullSize', dec: r.fullSize },
    { name: 'Instance 偏移', key: 'instance', dec: r.instance },
    { name: 'InstanceSize', key: 'instanceSize', dec: r.instanceSize },
    { name: 'WorkingSet 偏移（相对 Instance）', key: 'workingSet', dec: r.workingSet },
    { name: 'WorkingSet 宽度', key: 'workingSetWidth', dec: r.workingSetWidth },
    { name: 'WorkingSet 组合（下发值）', key: 'workingSetCombined', dec: r.instance + r.workingSet },
  ]
})

/* ── 编辑 / 新增 ─────────────────────────────────────────────────── */
const showEdit = ref(false)
const editingId = ref<number | null>(null)
const saving = ref(false)

function blankForm() {
  return {
    guid: '',
    imageAge: 1,
    pdbName: 'ntkrnlmp.pdb',
    eprocessSize: 0,
    pid: 0,
    vm: 0,
    sectionBase: 0,
    createTime: 0,
    fullSize: 0,
    instance: 0,
    instanceSize: 0,
    workingSet: 0,
    workingSetWidth: 8,
    supportKind: 'full',
    enabled: 1,
  }
}

const form = ref(blankForm())

function openAdd() {
  editingId.value = null
  form.value = blankForm()
  showEdit.value = true
}

function openEdit(row: KernelRow) {
  editingId.value = row.id
  form.value = {
    guid: row.guid,
    imageAge: row.imageAge,
    pdbName: row.pdbName || 'ntkrnlmp.pdb',
    eprocessSize: row.eprocessSize,
    pid: row.pid,
    vm: row.vm,
    sectionBase: row.sectionBase,
    createTime: row.createTime,
    fullSize: row.fullSize,
    instance: row.instance,
    instanceSize: row.instanceSize,
    workingSet: row.workingSet,
    workingSetWidth: row.workingSetWidth,
    supportKind: row.supportKind || 'full',
    enabled: row.enabled,
  }
  showEdit.value = true
}

function closeEdit() {
  showEdit.value = false
  editingId.value = null
}

async function submitEdit() {
  const f = form.value
  const guid = (f.guid || '').trim().toUpperCase()
  if (!/^[0-9A-F]{32}$/.test(guid)) {
    toastError('GUID 必须是 32 位十六进制（不含连字符）')
    return
  }
  if (!f.imageAge || f.imageAge <= 0) {
    toastError('image_age 必须大于 0')
    return
  }
  if (!f.eprocessSize || !f.vm || !f.workingSet) {
    toastError('EPROCESS 大小 / Vm / WorkingSet 必须大于 0')
    return
  }
  if (f.vm + f.workingSet + 8 > f.eprocessSize) {
    toastError('偏移越界：Vm + WorkingSet + 8 超出 EPROCESS 大小')
    return
  }
  saving.value = true
  try {
    const res = await adminApi.post<{ ok: boolean; item: KernelRow }>('/kernel-layouts', {
      ...f,
      guid,
    })
    toastSuccess(editingId.value == null ? '记录已新增' : '记录已更新')
    closeEdit()
    await load()
    if (res?.item?.id) selectedId.value = res.item.id
  } catch (e: any) {
    toastError(e?.message || '保存失败')
  } finally {
    saving.value = false
  }
}

async function remove(row: KernelRow) {
  const ok = await confirmDialog(
    `删除 ${shortGuid(row.guid)}（Age ${row.imageAge}）？客户端将不再能查到这条布局。`,
    { title: '删除内核布局', okText: '删除', danger: true },
  )
  if (!ok) return
  try {
    await adminApi.del(`/kernel-layouts/${row.id}`)
    toastSuccess('记录已删除')
    if (selectedId.value === row.id) selectedId.value = null
    await load()
  } catch (e: any) {
    toastError(e?.message || '删除失败')
  }
}

async function toggleEnabled(row: KernelRow) {
  try {
    const next = row.enabled === 0 ? 1 : 0
    await adminApi.post('/kernel-layouts', {
      guid: row.guid,
      imageAge: row.imageAge,
      pdbName: row.pdbName,
      eprocessSize: row.eprocessSize,
      pid: row.pid,
      vm: row.vm,
      sectionBase: row.sectionBase,
      createTime: row.createTime,
      fullSize: row.fullSize,
      instance: row.instance,
      instanceSize: row.instanceSize,
      workingSet: row.workingSet,
      workingSetWidth: row.workingSetWidth,
      supportKind: row.supportKind,
      enabled: next,
    })
    row.enabled = next
    toastSuccess(next === 1 ? '已启用' : '已停用')
  } catch (e: any) {
    toastError(e?.message || '操作失败')
  }
}

/* ── 批量导入 ───────────────────────────────────────────────────── */
const showImport = ref(false)
const importText = ref('')
const importing = ref(false)

function openImport() {
  importText.value = ''
  showImport.value = true
}

function closeImport() {
  showImport.value = false
}

async function submitImport() {
  let parsed: any
  try {
    parsed = JSON.parse(importText.value)
  } catch {
    toastError('不是合法的 JSON')
    return
  }
  const records = Array.isArray(parsed) ? parsed : parsed?.records
  if (!Array.isArray(records) || !records.length) {
    toastError('需要数组，或 {"records":[...]}')
    return
  }
  importing.value = true
  try {
    const res = await adminApi.post<{ ok: boolean; imported: number }>('/kernel-layouts/import', {
      records,
    })
    toastSuccess(`已导入 ${res.imported} 条`)
    closeImport()
    await load()
  } catch (e: any) {
    toastError(e?.message || '导入失败')
  } finally {
    importing.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="admin-page kl-page">
    <header class="a-head">
      <div class="a-head-main hero-copy">
        <div class="hero-eyebrow"><span class="hero-pulse"></span> SUPER ADMIN · KERNEL LAYOUTS</div>
        <h1 class="a-title">内核布局</h1>
        <p class="hero-sub">
          按 ntkrnlmp.pdb 的 GUID + Age 索引 <code>_EPROCESS</code> 偏移表；客户端内置表未命中时按需取单条记录，
          无需随内核更新重编客户端。
        </p>
      </div>
      <div class="a-head-actions">
        <button class="a-btn is-ghost" @click="load" :disabled="loading">刷新</button>
        <button class="a-btn is-ghost" @click="openImport">批量导入</button>
        <button class="a-btn is-primary" @click="openAdd">新增记录</button>
      </div>
    </header>

    <!-- 签名条：计数 + 搜索 + 过滤 -->
    <section class="kl-bar">
      <div class="kl-stats">
        <div class="kl-stat">
          <span class="kl-stat-label">记录总数</span>
          <span class="kl-stat-value mono">{{ stats.total }}</span>
        </div>
        <div class="kl-stat">
          <span class="kl-stat-label">full 支持</span>
          <span class="kl-stat-value mono">{{ stats.full }}</span>
        </div>
        <div class="kl-stat">
          <span class="kl-stat-label">legacy</span>
          <span class="kl-stat-value mono">{{ stats.legacy }}</span>
        </div>
        <div class="kl-stat">
          <span class="kl-stat-label">已停用</span>
          <span class="kl-stat-value mono">{{ stats.off }}</span>
        </div>
      </div>
      <div class="kl-tools">
        <div class="a-filter kl-search">
          <svg class="a-filter-icon" width="13" height="13" viewBox="0 0 24 24" fill="none"
               stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <circle cx="11" cy="11" r="7" />
            <path d="m20 20-3.2-3.2" />
          </svg>
          <input
            v-model="query"
            class="a-filter-input"
            placeholder="搜索 GUID 或 pdb 名称"
            @input="resetFilter"
          />
        </div>
        <div class="a-seg">
          <button class="a-seg-btn" :class="{ 'is-active': kindFilter === 'all' }" @click="kindFilter = 'all'; resetFilter()">全部</button>
          <button class="a-seg-btn" :class="{ 'is-active': kindFilter === 'full' }" @click="kindFilter = 'full'; resetFilter()">full</button>
          <button class="a-seg-btn" :class="{ 'is-active': kindFilter === 'legacy' }" @click="kindFilter = 'legacy'; resetFilter()">legacy</button>
          <button class="a-seg-btn" :class="{ 'is-active': kindFilter === 'off' }" @click="kindFilter = 'off'; resetFilter()">停用</button>
        </div>
      </div>
    </section>

    <div class="kl-grid">
      <!-- 左：记录索引 -->
      <aside class="kl-list a-panel">
        <div class="kl-list-head">
          <span>匹配 <b class="mono">{{ filtered.length }}</b> 条</span>
          <span class="a-faint">显示前 {{ visible.length }}</span>
        </div>
        <div class="kl-list-body">
          <button
            v-for="row in visible"
            :key="row.id"
            class="kl-row"
            :class="{ 'is-active': row.id === selectedId, 'is-off': row.enabled === 0 }"
            @click="select(row)"
          >
            <span class="kl-row-guid mono">{{ grouped(row.guid) }}</span>
            <span class="kl-row-meta">
              <span class="kl-age mono">Age {{ row.imageAge }}</span>
              <span class="kl-kind" :class="row.supportKind === 'full' ? 'is-full' : 'is-legacy'">{{ row.supportKind }}</span>
              <span v-if="row.enabled === 0" class="kl-kind is-off">停用</span>
              <span class="kl-row-pdb">{{ row.pdbName }}</span>
            </span>
          </button>
          <div v-if="!loading && !visible.length" class="a-empty">
            <p class="a-empty-title">没有匹配的记录</p>
            <p class="a-empty-desc">换个 GUID 片段，或清除过滤条件。</p>
          </div>
          <button v-if="visible.length < filtered.length" class="kl-more" @click="more">
            加载更多（还有 {{ filtered.length - visible.length }} 条）
          </button>
        </div>
      </aside>

      <!-- 右：详情 + 内存图谱 -->
      <section class="kl-detail a-panel">
        <template v-if="selected">
          <div class="kl-detail-head">
            <div class="kl-detail-id">
              <span class="kl-detail-label">PDB 签名</span>
              <span class="kl-detail-guid mono">{{ grouped(selected.guid) }}</span>
              <span class="kl-age mono">Age {{ selected.imageAge }}</span>
            </div>
            <div class="kl-detail-actions">
              <button class="a-btn is-ghost is-sm" @click="copyGuid">复制 GUID</button>
              <button class="a-btn is-ghost is-sm" @click="openEdit(selected)">编辑</button>
              <button class="a-btn is-ghost is-sm" @click="toggleEnabled(selected)">
                {{ selected.enabled === 0 ? '启用' : '停用' }}
              </button>
              <button class="a-btn is-ghost is-sm kl-danger" @click="remove(selected)">删除</button>
            </div>
          </div>

          <div class="kl-detail-body">
            <!-- 内存标尺 -->
            <div class="kl-map">
              <div class="kl-map-head">
                <h2 class="a-panel-title">_EPROCESS 内存图谱</h2>
                <span class="kl-map-note mono">
                  {{ selected.eprocessSize }} B · {{ hex(selected.eprocessSize) }}
                </span>
              </div>
              <div class="kl-ruler-wrap">
                <div class="kl-ruler" :style="{ height: RULER_HEIGHT + 'px' }">
                  <div class="kl-ruler-line"></div>
                  <template v-for="t in ticks" :key="t.label">
                    <div class="kl-tick" :style="{ top: t.top + 'px' }">
                      <i></i><span class="mono">{{ t.label }}</span>
                    </div>
                  </template>
                  <template v-for="m in markers" :key="m.key">
                    <div
                      class="kl-marker"
                      :class="'tone-' + m.tone"
                      :style="{ top: m.top + 'px', height: m.height + 'px' }"
                    ></div>
                    <div
                      class="kl-marker-label"
                      :class="'tone-' + m.tone"
                      :style="{ top: m.labelTop + 'px' }"
                    >
                      <b>{{ m.label }}</b>
                      <span class="mono">{{ hex(m.offset) }} · {{ m.offset }}</span>
                      <em v-if="m.key === 'workingSet'" class="mono">宽 {{ m.width }}</em>
                    </div>
                  </template>
                </div>
              </div>
              <div class="kl-legend">
                <span><i class="dot tone-accent"></i>Vm（玩家列表）</span>
                <span><i class="dot tone-success"></i>WorkingSet</span>
                <span><i class="dot tone-muted"></i>其他字段</span>
              </div>
            </div>

            <!-- 原始字段 -->
            <div class="kl-fields">
              <div class="kl-map-head">
                <h2 class="a-panel-title">字段对照</h2>
                <span class="kl-map-note mono">{{ selected.pdbName }}</span>
              </div>
              <table class="a-table kl-table">
                <thead>
                  <tr>
                    <th>字段</th>
                    <th>十进制</th>
                    <th>十六进制</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="f in fieldRows" :key="f.key">
                    <td>{{ f.name }}</td>
                    <td class="a-num">{{ f.dec }}</td>
                    <td class="a-num">{{ hex(f.dec) }}</td>
                  </tr>
                </tbody>
              </table>
              <div class="kl-preview">
                <span class="kl-preview-label">客户端取数</span>
                <code class="mono">GET /api/v1/client/kernel-layout?guid={{ selected.guid }}&amp;age={{ selected.imageAge }}</code>
              </div>
              <div class="kl-meta-row">
                <span class="kl-kind" :class="selected.supportKind === 'full' ? 'is-full' : 'is-legacy'">{{ selected.supportKind }}</span>
                <span class="kl-kind" :class="selected.enabled === 0 ? 'is-off' : 'is-on'">{{ selected.enabled === 0 ? '已停用' : '已启用' }}</span>
                <span class="a-faint">更新于 {{ selected.updatedAt || '—' }}</span>
              </div>
            </div>
          </div>
        </template>
        <div v-else class="a-empty kl-empty">
          <p class="a-empty-title">选择一条记录</p>
          <p class="a-empty-desc">左侧按 GUID + Age 定位，右侧显示 _EPROCESS 的内存图谱与字段对照。</p>
        </div>
      </section>
    </div>

    <!-- 编辑 / 新增弹层 -->
    <div v-if="showEdit" class="a-modal-mask">
      <div class="a-modal kl-modal" role="dialog" aria-modal="true">
        <h3 class="a-modal-title">{{ editingId == null ? '新增内核布局' : '编辑内核布局' }}</h3>
        <p class="a-modal-sub">GUID + Age 是主键；保存即按这对键更新或新增。</p>
        <div class="kl-form">
          <label class="a-field kl-span-2">
            <span class="a-field-label">GUID（32 位十六进制，不含连字符）</span>
            <input v-model="form.guid" class="a-input mono" placeholder="AA8FA4A74EFDDFBC0C94E218EF60D1B7" />
          </label>
          <label class="a-field">
            <span class="a-field-label">Age</span>
            <input v-model.number="form.imageAge" type="number" class="a-input mono" />
          </label>
          <label class="a-field">
            <span class="a-field-label">pdb 名称</span>
            <input v-model="form.pdbName" class="a-input mono" />
          </label>
          <label class="a-field">
            <span class="a-field-label">EPROCESS 大小</span>
            <input v-model.number="form.eprocessSize" type="number" class="a-input mono" />
          </label>
          <label class="a-field">
            <span class="a-field-label">Pid 偏移</span>
            <input v-model.number="form.pid" type="number" class="a-input mono" />
          </label>
          <label class="a-field">
            <span class="a-field-label">Vm 偏移</span>
            <input v-model.number="form.vm" type="number" class="a-input mono" />
          </label>
          <label class="a-field">
            <span class="a-field-label">SectionBase 偏移</span>
            <input v-model.number="form.sectionBase" type="number" class="a-input mono" />
          </label>
          <label class="a-field">
            <span class="a-field-label">CreateTime 偏移</span>
            <input v-model.number="form.createTime" type="number" class="a-input mono" />
          </label>
          <label class="a-field">
            <span class="a-field-label">FullSize</span>
            <input v-model.number="form.fullSize" type="number" class="a-input mono" />
          </label>
          <label class="a-field">
            <span class="a-field-label">Instance 偏移</span>
            <input v-model.number="form.instance" type="number" class="a-input mono" />
          </label>
          <label class="a-field">
            <span class="a-field-label">InstanceSize</span>
            <input v-model.number="form.instanceSize" type="number" class="a-input mono" />
          </label>
          <label class="a-field">
            <span class="a-field-label">WorkingSet 偏移（相对 Instance）</span>
            <input v-model.number="form.workingSet" type="number" class="a-input mono" />
          </label>
          <label class="a-field">
            <span class="a-field-label">WorkingSet 宽度</span>
            <input v-model.number="form.workingSetWidth" type="number" class="a-input mono" />
          </label>
          <label class="a-field">
            <span class="a-field-label">support_kind</span>
            <select v-model="form.supportKind" class="a-input">
              <option value="full">full</option>
              <option value="legacy">legacy</option>
            </select>
          </label>
          <label class="a-field">
            <span class="a-field-label">状态</span>
            <select v-model.number="form.enabled" class="a-input">
              <option :value="1">启用</option>
              <option :value="0">停用</option>
            </select>
          </label>
        </div>
        <footer class="a-modal-foot">
          <button class="a-btn is-ghost" @click="closeEdit" :disabled="saving">取消</button>
          <button class="a-btn is-primary" @click="submitEdit" :disabled="saving">
            {{ saving ? '保存中…' : '保存' }}
          </button>
        </footer>
      </div>
    </div>

    <!-- 批量导入弹层 -->
    <div v-if="showImport" class="a-modal-mask">
      <div class="a-modal kl-modal" role="dialog" aria-modal="true">
        <h3 class="a-modal-title">批量导入内核布局</h3>
        <p class="a-modal-sub">
          粘贴 tools/kernel_layouts.json 的 records 数组，或 {"records":[...]}；按 GUID + Age 覆盖写入。
        </p>
        <label class="a-field">
          <span class="a-field-label">JSON</span>
          <textarea
            v-model="importText"
            class="a-input a-textarea mono kl-import"
            placeholder='[{"guid":"…","image_age":1,"EprocessSize":2624,"Pid":1088,"Vm":1664,"SectionBase":1312,"CreateTime":1128,"WorkingSet":136,"support_kind":"full"}]'
          ></textarea>
        </label>
        <footer class="a-modal-foot">
          <button class="a-btn is-ghost" @click="closeImport" :disabled="importing">取消</button>
          <button class="a-btn is-primary" @click="submitImport" :disabled="importing">
            {{ importing ? '导入中…' : '导入' }}
          </button>
        </footer>
      </div>
    </div>
  </div>
</template>

<style scoped>
/* 签名条：计数 + 工具条，独立于表格的窄条 */
.kl-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  padding: 12px 16px;
  margin-bottom: 14px;
  background: var(--bg-container);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
}

.kl-stats {
  display: flex;
  gap: 22px;
  flex-wrap: wrap;
}

.kl-stat {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.kl-stat-label {
  font-size: 11px;
  color: var(--text-tertiary);
}

.kl-stat-value {
  font-size: 19px;
  font-weight: 600;
  letter-spacing: -0.4px;
  line-height: 1.2;
  color: var(--text-primary);
}

.kl-tools {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.kl-search {
  width: 260px;
  height: 32px;
  margin-bottom: 0;
}

/* 双栏：左索引 / 右图谱 */
.kl-grid {
  display: grid;
  grid-template-columns: minmax(280px, 360px) minmax(0, 1fr);
  gap: 14px;
  align-items: start;
}

.kl-list {
  display: flex;
  flex-direction: column;
  max-height: calc(100vh - 250px);
  min-height: 320px;
  overflow: hidden;
}

.kl-list-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 11px 14px;
  font-size: 11.5px;
  color: var(--text-tertiary);
  border-bottom: 1px solid var(--border-subtle);
}

.kl-list-head b {
  color: var(--text-primary);
  font-weight: 600;
}

.kl-list-body {
  flex: 1;
  overflow-y: auto;
  padding: 6px;
}

.kl-row {
  display: flex;
  flex-direction: column;
  gap: 4px;
  width: 100%;
  padding: 8px 10px;
  text-align: left;
  border-radius: var(--radius-small);
  border: 1px solid transparent;
  transition: background var(--dur-fast) var(--ease-standard),
              border-color var(--dur-fast) var(--ease-standard);
}

.kl-row:hover {
  background: var(--surface-hover);
}

.kl-row.is-active {
  background: var(--surface-row-selected);
  border-color: var(--border-info);
}

.kl-row.is-off {
  opacity: 0.6;
}

.kl-row-guid {
  font-size: 11.5px;
  font-weight: 500;
  color: var(--text-primary);
  letter-spacing: 0.02em;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.kl-row-meta {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.kl-row-pdb {
  font-size: 10.5px;
  color: var(--text-tertiary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.kl-age {
  flex: none;
  padding: 1px 6px;
  border-radius: var(--radius-tiny);
  background: var(--bg-muted);
  border: 1px solid var(--border-subtle);
  font-size: 10px;
  color: var(--text-secondary);
  white-space: nowrap;
}

.kl-kind {
  flex: none;
  padding: 1px 6px;
  border-radius: var(--radius-tiny);
  font-size: 10px;
  font-weight: 500;
  line-height: 1.6;
  white-space: nowrap;
}

.kl-kind.is-full {
  background: var(--surface-tint-info);
  color: var(--info-text);
  box-shadow: inset 0 0 0 1px var(--border-info);
}

.kl-kind.is-legacy {
  background: var(--surface-tint-warning);
  color: var(--warning-text);
  box-shadow: inset 0 0 0 1px var(--border-warning);
}

.kl-kind.is-off {
  background: var(--bg-muted);
  color: var(--text-tertiary);
  box-shadow: inset 0 0 0 1px var(--border-subtle);
}

.kl-kind.is-on {
  background: var(--surface-tint-success);
  color: var(--success-text);
  box-shadow: inset 0 0 0 1px var(--border-success);
}

.kl-more {
  display: block;
  width: 100%;
  margin-top: 6px;
  padding: 8px 0;
  font-size: 11.5px;
  color: var(--text-secondary);
  border-radius: var(--radius-small);
  border: 1px dashed var(--border);
  transition: background var(--dur-fast) var(--ease-standard),
              color var(--dur-fast) var(--ease-standard);
}

.kl-more:hover {
  background: var(--surface-hover);
  color: var(--text-primary);
}

/* 详情 */
.kl-detail {
  min-width: 0;
}

.kl-detail-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 14px 18px;
  border-bottom: 1px solid var(--border-subtle);
}

.kl-detail-id {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  min-width: 0;
}

.kl-detail-label {
  font-size: 11px;
  color: var(--text-tertiary);
}

.kl-detail-guid {
  font-size: 15px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--text-primary);
  word-break: break-all;
}

.kl-detail-actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.kl-danger {
  color: var(--danger-text);
}

.kl-danger:hover:not(:disabled) {
  border-color: var(--border-danger);
  color: var(--danger-text);
  background: var(--surface-tint-danger);
}

.kl-detail-body {
  display: grid;
  grid-template-columns: minmax(260px, 320px) minmax(0, 1fr);
  gap: 20px;
  padding: 18px;
}

.kl-map-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 12px;
}

.kl-map-note {
  font-size: 11px;
  color: var(--text-tertiary);
  white-space: nowrap;
}

/* 纵向内存标尺 */
.kl-ruler-wrap {
  padding: 4px 0 4px 0;
}

.kl-ruler {
  position: relative;
  margin-left: 58px;
  margin-right: 8px;
}

.kl-ruler-line {
  position: absolute;
  left: 0;
  top: 0;
  bottom: 0;
  width: 1px;
  background: var(--border-strong);
}

.kl-tick {
  position: absolute;
  left: -6px;
  display: flex;
  align-items: center;
  gap: 6px;
  transform: translateY(-50%);
  font-size: 9.5px;
  color: var(--text-tertiary);
  pointer-events: none;
}

.kl-tick i {
  display: block;
  width: 12px;
  height: 1px;
  background: var(--border-strong);
}

.kl-tick span {
  position: absolute;
  right: 14px;
  white-space: nowrap;
}

.kl-marker {
  position: absolute;
  left: 0;
  width: 18px;
  border-radius: 2px;
  background: var(--text-tertiary);
}

.kl-marker.tone-accent {
  background: var(--a-accent);
}

.kl-marker.tone-success {
  background: var(--success-text);
}

.kl-marker.tone-muted {
  background: var(--text-tertiary);
}

.kl-marker-label {
  position: absolute;
  left: 30px;
  display: flex;
  align-items: baseline;
  gap: 8px;
  white-space: nowrap;
  font-size: 11px;
  line-height: 1;
}

.kl-marker-label b {
  font-weight: 500;
  color: var(--text-primary);
}

.kl-marker-label span {
  font-size: 10.5px;
  color: var(--text-tertiary);
}

.kl-marker-label em {
  font-style: normal;
  font-size: 10px;
  color: var(--text-tertiary);
}

.kl-marker-label.tone-accent b {
  color: var(--info-text);
}

.kl-marker-label.tone-success b {
  color: var(--success-text);
}

.kl-legend {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 14px;
  padding-top: 10px;
  border-top: 1px solid var(--border-subtle);
  font-size: 10.5px;
  color: var(--text-tertiary);
}

.kl-legend span {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.kl-legend .dot {
  display: inline-block;
  width: 8px;
  height: 3px;
  border-radius: 2px;
  background: var(--text-tertiary);
}

.kl-legend .dot.tone-accent {
  background: var(--a-accent);
}

.kl-legend .dot.tone-success {
  background: var(--success-text);
}

/* 字段表 */
.kl-fields {
  min-width: 0;
}

.kl-table {
  width: 100%;
  min-width: 0 !important;
}

/* 右侧栏里的窄表：不吸顶，避免和页面顶栏抢层级 */
.kl-table thead th {
  position: static;
}

.kl-table td:first-child {
  white-space: normal;
}

.kl-preview {
  margin-top: 12px;
  padding: 10px 12px;
  border-radius: var(--radius-control);
  background: var(--bg-muted);
  border: 1px solid var(--border-subtle);
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.kl-preview-label {
  font-size: 10.5px;
  color: var(--text-tertiary);
}

.kl-preview code {
  font-size: 11px;
  color: var(--text-secondary);
  word-break: break-all;
}

.kl-meta-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 12px;
  font-size: 11px;
}

.kl-empty {
  padding: 80px 24px;
}

/* 弹层 */
.kl-modal {
  width: min(640px, 100%);
}

.kl-form {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.kl-span-2 {
  grid-column: span 2;
}

.kl-import {
  min-height: 180px;
  font-size: 11.5px;
}

/* 响应式 */
@media (max-width: 1080px) {
  .kl-grid {
    grid-template-columns: 1fr;
  }
  .kl-list {
    max-height: 300px;
  }
}

@media (max-width: 760px) {
  .kl-detail-body {
    grid-template-columns: 1fr;
  }
  .kl-form {
    grid-template-columns: 1fr;
  }
  .kl-span-2 {
    grid-column: auto;
  }
  .kl-search {
    width: 100%;
  }
}
</style>
