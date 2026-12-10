<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { adminApi } from '../../api/admin'

interface TierRow {
  id: number
  level: number
  name: string
  code: string
  discount: number
  max_batch: number
  can_create_type: number
  threshold: number
  agent_count?: number
}

const DEFAULT_TIERS: TierRow[] = [
  { id: 1, level: 1, name: '体验代理',   code: 'trial', discount: 1.0,  max_batch: 50,   can_create_type: 0, threshold: 0,     agent_count: 0 },
  { id: 2, level: 2, name: '三级代理',   code: 'l3',    discount: 0.85, max_batch: 200,  can_create_type: 0, threshold: 100,   agent_count: 0 },
  { id: 3, level: 3, name: '二级代理',   code: 'l2',    discount: 0.7,  max_batch: 500,  can_create_type: 1, threshold: 500,   agent_count: 0 },
  { id: 4, level: 4, name: '一级代理',   code: 'l1',    discount: 0.6,  max_batch: 1000, can_create_type: 1, threshold: 2000,  agent_count: 0 },
  { id: 5, level: 5, name: '超级管理员', code: 'admin', discount: 0.5,  max_batch: 9999, can_create_type: 1, threshold: 10000, agent_count: 0 },
]

const tiers = ref<TierRow[]>([])
const basePrice = ref(0)
const loading = ref(true)
const saving = ref(false)
const error = ref('')

/* ══ 弹窗 ══ */
const showDialog = ref(false)
const editingId = ref<number | null>(null)   // null = 新增
const isNew = computed(() => editingId.value === null)

const form = ref({
  level: 1, name: '', code: '', discount: 0.7,
  max_batch: 500, can_create_type: 1, threshold: 500,
})
/** 打开弹窗时的原始值，用于展示改动对比 */
const original = ref<TierRow | null>(null)

/* 删除确认 */
const showDelete = ref(false)
const deleteTarget = ref<TierRow | null>(null)

const nextLevel = computed(() =>
  Math.max(0, ...tiers.value.map((t) => t.level)) + 1
)

/** 表单里的折扣换算 */
const formUnitPrice = computed(() => basePrice.value * form.value.discount)
const formMonthPrice = computed(() => basePrice.value * form.value.discount * 720)

/** 改动汇总（编辑时对比原始值） */
const changes = computed(() => {
  const o = original.value
  if (!o) return [] as { label: string; from: string; to: string }[]
  const out: { label: string; from: string; to: string }[] = []
  if (o.name !== form.value.name.trim()) {
    out.push({ label: '档位名称', from: o.name, to: form.value.name.trim() })
  }
  if ((o.code || '').trim() !== form.value.code.trim()) {
    out.push({ label: '英文缩写', from: o.code || '—', to: form.value.code.trim() || '—' })
  }
  if (Number(o.discount) !== Number(form.value.discount)) {
    out.push({
      label: '折扣',
      from: discountText(o.discount),
      to: discountText(form.value.discount),
    })
  }
  if (Number(o.threshold) !== Number(form.value.threshold)) {
    out.push({ label: '升档门槛', from: money(o.threshold), to: money(form.value.threshold) })
  }
  if (Number(o.max_batch) !== Number(form.value.max_batch)) {
    out.push({ label: '批量上限', from: o.max_batch + ' 张', to: form.value.max_batch + ' 张' })
  }
  if (Number(o.can_create_type) !== Number(form.value.can_create_type)) {
    out.push({
      label: '卡型权限',
      from: o.can_create_type ? '可自建' : '仅用已有',
      to: form.value.can_create_type ? '可自建' : '仅用已有',
    })
  }
  return out
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    let rows: TierRow[] = []
    try {
      const r = await adminApi.get<any>('/agent-tiers')
      rows = r.items || r || []
    } catch { rows = [] }
    tiers.value = (rows.length ? rows : DEFAULT_TIERS.map((t) => ({ ...t })))
      .sort((a, b) => a.level - b.level)

    try {
      const a = await adminApi.get<any>('/agents?page=1&page_size=200')
      const list: any[] = a.items || []
      for (const t of tiers.value) {
        t.agent_count = list.filter((x) => Number(x.discount) === Number(t.discount)).length
      }
    } catch { /* 忽略 */ }

    const p = await adminApi.get<any>('/pricing')
    basePrice.value = Number(p.base_price || 0)
  } catch (e: any) {
    error.value = e?.message || '读取失败'
  } finally {
    loading.value = false
  }
}

/* ══ 打开弹窗 ══ */
function openCreate() {
  editingId.value = null
  original.value = null
  form.value = {
    level: nextLevel.value,
    name: '',
    code: '',
    discount: 0.5,
    max_batch: 1000,
    can_create_type: 1,
    threshold: 20000,
  }
  showDialog.value = true
}

function openEdit(t: TierRow) {
  editingId.value = t.id
  original.value = { ...t }
  form.value = {
    level: t.level,
    name: t.name,
    code: t.code || '',
    discount: Number(t.discount),
    max_batch: t.max_batch,
    can_create_type: t.can_create_type,
    threshold: t.threshold,
  }
  showDialog.value = true
}

/* ══ 保存（弹窗内确认） ══ */
async function confirmSave() {
  if (saving.value) return
  if (!form.value.name.trim()) { alert('请填写档位名称'); return }
  const d = Number(form.value.discount)
  if (!(d > 0 && d <= 1)) { alert('折扣需在 0.01 ~ 1.00 之间'); return }
  if (Number(form.value.threshold) < 0) { alert('门槛不能为负'); return }
  if (Number(form.value.max_batch) < 1) { alert('批量上限至少 1'); return }

  saving.value = true
  try {
    await adminApi.post('/agent-tiers', {
      level: form.value.level,
      name: form.value.name.trim(),
      code: form.value.code.trim(),
      discount: d,
      max_batch: Number(form.value.max_batch),
      can_create_type: Number(form.value.can_create_type),
      threshold: Number(form.value.threshold),
    })
    showDialog.value = false
    await load()
  } catch (e: any) {
    alert(e?.message || '保存失败')
  } finally {
    saving.value = false
  }
}

/* ══ 删除 ══ */
function askDelete(t: TierRow) {
  if (t.agent_count && t.agent_count > 0) {
    alert(`「${t.name}」下还有 ${t.agent_count} 个代理，无法删除`)
    return
  }
  deleteTarget.value = t
  showDelete.value = true
}
async function confirmDelete() {
  const t = deleteTarget.value
  if (!t) return
  saving.value = true
  try {
    await adminApi.post('/agent-tiers/delete', { id: t.id, level: t.level })
    showDelete.value = false
    deleteTarget.value = null
    await load()
  } catch (e: any) {
    alert(e?.message || '删除失败')
  } finally {
    saving.value = false
  }
}

function price(n: number) { return '¥' + Number(n).toFixed(4) }
function money(n: number) { return '¥' + Number(n).toFixed(2) }
function discountText(d: number) { return (Number(d) * 10).toFixed(1) + ' 折' }

function onKeydown(e: KeyboardEvent) {
  if (e.key !== 'Escape') return
  if (showDelete.value) { showDelete.value = false; return }
  if (showDialog.value) { showDialog.value = false }
}
onMounted(() => { load(); document.addEventListener('keydown', onKeydown) })
onBeforeUnmount(() => document.removeEventListener('keydown', onKeydown))
</script>

<template>
  <div class="admin-page tier-page">
    <!-- 页头 -->
    <div class="page-bar a-rise">
      <div>
        <h1 class="page-title">代理等级</h1>
        <p class="page-desc">
          等级越高折扣越低 · 累计充值达到门槛自动升档 · 基准单价 {{ price(basePrice) }}/小时
        </p>
      </div>
      <button class="btn-dark" @click="openCreate">
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor"
             stroke-width="2.2" stroke-linecap="round"><path d="M12 5v14M5 12h14" /></svg>
        新增档位
      </button>
    </div>

    <div v-if="error" class="err-note a-rise">{{ error }}</div>

    <!-- 档位表（只读） -->
    <section class="panel a-rise">
      <div class="table-wrap">
        <table class="cfg-table">
          <thead>
            <tr>
              <th style="width:56px">等级</th>
              <th>档位名称</th>
              <th style="width:96px">缩写</th>
              <th style="width:100px">折扣</th>
              <th style="width:116px">到手单价</th>
              <th style="width:116px">30 天卡价</th>
              <th style="width:120px">升档门槛</th>
              <th style="width:104px">批量上限</th>
              <th style="width:100px">卡型权限</th>
              <th style="width:72px">代理</th>
              <th style="width:72px"></th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading"><td colspan="11" class="td-empty">加载中…</td></tr>
            <tr v-else-if="!tiers.length"><td colspan="11" class="td-empty">暂无档位</td></tr>

            <tr v-for="t in tiers" v-else :key="t.id">
              <td class="td-level">L{{ t.level }}</td>
              <td class="td-name">
                {{ t.name }}
              </td>
              <td class="td-code">{{ t.code || '—' }}</td>
              <td><span class="pill">{{ discountText(t.discount) }}</span></td>
              <td class="td-calc">{{ price(basePrice * t.discount) }}</td>
              <td class="td-calc">{{ money(basePrice * t.discount * 720) }}</td>
              <td class="td-calc">{{ t.threshold > 0 ? money(t.threshold) : '默认档位' }}</td>
              <td class="td-num">{{ t.max_batch }} 张</td>
              <td class="td-dim">{{ t.can_create_type ? '可自建' : '仅用已有' }}</td>
              <td class="td-agents">{{ t.agent_count ?? 0 }}</td>
              <td class="td-actions">
                <button class="icon-btn" title="编辑" @click="openEdit(t)">
                  <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                       stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M12 20h9M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4 12.5-12.5z" />
                  </svg>
                </button>
                <button class="icon-btn is-danger" title="删除" @click="askDelete(t)">
                  <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                       stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M3 6h18M8 6V4h8v2M19 6l-1 14H6L5 6" />
                  </svg>
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="table-foot">
        <span>共 {{ tiers.length }} 个档位</span>
        <span class="tf-hint">点击行尾图标修改，改动会在弹窗里二次确认</span>
      </div>
    </section>

    <!-- 自动升档规则 -->
    <section class="panel a-rise">
      <header class="panel-head">
        <h2 class="panel-title">自动升档规则</h2>
        <span class="panel-hint">代理累计充值达到门槛时自动改档</span>
      </header>
      <div class="rules">
        <div class="rule-row">
          <span class="rr-tag is-ok">升档</span>
          <p>代理累计充值金额达到某档门槛时，自动升到该档位，折扣与单价立即生效。</p>
        </div>
        <div class="rule-row">
          <span class="rr-tag is-idle">不降档</span>
          <p>累计充值只增不减，已达成的档位不会因为余额消耗而掉级。</p>
        </div>
        <div class="rule-row">
          <span class="rr-tag is-warn">手动优先</span>
          <p>管理员手动指定的档位不受自动升档影响，除非手动改回自动模式。</p>
        </div>
      </div>
    </section>

    <p class="foot-note a-rise">
      基准价是扣费标准价。等级越高折扣越低，生成同样时长的卡密扣的点数越少、成本越低。
      30 天 = 720 小时，卡价 = 单价 × 720。
    </p>

    <!-- ══ 编辑 / 新增弹窗 ══ -->
    <Transition name="fade">
      <div v-if="showDialog" class="modal-mask" @click.self="showDialog = false">
        <div class="modal" role="dialog" aria-modal="true">
          <header class="modal-head">
            <div>
              <h3 class="modal-title">{{ isNew ? '新增档位' : '编辑档位' }}</h3>
              <p class="modal-sub">
                {{ isNew ? '新档位将排在第 ' + form.level + ' 级' : 'L' + form.level + ' · 修改后立即生效' }}
              </p>
            </div>
            <button class="icon-btn" aria-label="关闭" @click="showDialog = false">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                   stroke-width="2" stroke-linecap="round"><path d="M18 6L6 18M6 6l12 12" /></svg>
            </button>
          </header>

          <div class="modal-body">
            <!-- 第 1 行：名称 / 缩写 -->
            <div class="row-2">
              <label class="field">
                <span class="field-label">档位名称 <i class="req">*</i></span>
                <input v-model="form.name" class="input" placeholder="例如：一级代理" />
              </label>
              <label class="field">
                <span class="field-label">英文缩写</span>
                <input v-model="form.code" class="input" placeholder="例如：l1" />
              </label>
            </div>

            <!-- 折扣（整行） -->
            <label class="field">
              <span class="field-label">折扣（0.01 ~ 1.00，越小越便宜）</span>
              <div class="input-line">
                <input
                  v-model.number="form.discount"
                  class="input"
                  type="number" step="0.01" min="0.01" max="1"
                />
                <span class="input-suffix">{{ discountText(form.discount) }}</span>
              </div>
              <span class="field-hint">
                到手 {{ price(formUnitPrice) }}/小时 · 30 天卡 {{ money(formMonthPrice) }}
              </span>
            </label>

            <!-- 升档门槛（整行） -->
            <label class="field">
              <span class="field-label">升档门槛（累计充值）</span>
              <div class="input-line">
                <span class="input-prefix">¥</span>
                <input v-model.number="form.threshold" class="input" type="number" min="0" step="100" />
              </div>
              <span class="field-hint">
                {{ form.threshold > 0
                  ? `代理累计充值满 ${money(form.threshold)} 时自动升到此档`
                  : '默认档位，新注册代理直接归属此档' }}
              </span>
            </label>

            <!-- 第 3 行：批量上限 / 卡型权限 -->
            <div class="row-2">
              <label class="field">
                <span class="field-label">批量上限</span>
                <div class="input-line">
                  <input v-model.number="form.max_batch" class="input" type="number" min="1" />
                  <span class="input-suffix">张</span>
                </div>
              </label>
              <label class="field">
                <span class="field-label">卡型权限</span>
                <select v-model.number="form.can_create_type" class="input">
                  <option :value="1">可自建卡型</option>
                  <option :value="0">仅用已有卡型</option>
                </select>
              </label>
            </div>

            <!-- 改动对比（仅编辑时） -->
            <div v-if="!isNew && changes.length" class="diff-box">
              <div class="diff-head">本次改动</div>
              <div v-for="c in changes" :key="c.label" class="diff-row">
                <span class="diff-label">{{ c.label }}</span>
                <span class="diff-from">{{ c.from }}</span>
                <span class="diff-arrow">→</span>
                <span class="diff-to">{{ c.to }}</span>
              </div>
            </div>
            <div v-else-if="!isNew" class="diff-box is-quiet">
              <span>未做任何改动</span>
            </div>
          </div>

          <footer class="modal-foot">
            <button class="btn-ghost" @click="showDialog = false">取消</button>
            <button
              class="btn-dark"
              :disabled="saving || (!isNew && !changes.length)"
              @click="confirmSave"
            >
              {{ saving ? '保存中…' : '确认保存' }}
            </button>
          </footer>
        </div>
      </div>
    </Transition>

    <!-- ══ 删除确认 ══ -->
    <Transition name="fade">
      <div v-if="showDelete" class="modal-mask" @click.self="showDelete = false">
        <div class="modal is-sm" role="dialog" aria-modal="true">
          <header class="modal-head">
            <h3 class="modal-title">删除档位</h3>
            <button class="icon-btn" aria-label="关闭" @click="showDelete = false">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                   stroke-width="2" stroke-linecap="round"><path d="M18 6L6 18M6 6l12 12" /></svg>
            </button>
          </header>
          <div class="modal-body">
            <p class="del-text">
              确定删除「<b>{{ deleteTarget?.name }}</b>」（L{{ deleteTarget?.level }}）吗？
            </p>
            <p class="del-note">删除后该档位的门槛规则失效，已在此档的代理不会被改档。</p>
          </div>
          <footer class="modal-foot">
            <button class="btn-ghost" @click="showDelete = false">取消</button>
            <button class="btn-danger" :disabled="saving" @click="confirmDelete">
              {{ saving ? '删除中…' : '确认删除' }}
            </button>
          </footer>
        </div>
      </div>
    </Transition>
  </div>
</template>

<style scoped>
.tier-page { max-width: 1240px; }

.page-bar {
  display: flex; align-items: flex-start; justify-content: space-between;
  gap: 16px; margin-bottom: 16px;
}
.page-title {
  margin: 0; font-size: var(--fs-title); font-weight: 600;
  letter-spacing: -0.2px; color: var(--text-primary);
}
.page-desc { margin: 4px 0 0; font-size: var(--fs-caption); color: var(--text-tertiary); }

.btn-dark {
  display: inline-flex; align-items: center; gap: 6px;
  height: 32px; padding: 0 14px;
  border-radius: var(--radius-control);
  border: 1px solid var(--primary);
  background: var(--primary); color: var(--btn-primary-text);
  font-size: var(--fs-sm); font-weight: 500; cursor: pointer;
  transition: background var(--dur) var(--ease-standard);
}
.btn-dark:hover:not(:disabled) { background: var(--primary-hover); }
.btn-dark:disabled { opacity: 0.4; cursor: not-allowed; }

.btn-ghost {
  height: 32px; padding: 0 12px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border);
  background: var(--bg-container); color: var(--text-secondary);
  font-size: var(--fs-sm); cursor: pointer;
  transition: background var(--dur) var(--ease-standard);
}
.btn-ghost:hover { background: var(--bg-muted); color: var(--text-primary); }

.btn-danger {
  height: 32px; padding: 0 14px;
  border-radius: var(--radius-control);
  border: 1px solid var(--danger);
  background: var(--danger);
  color: #fff;
  font-size: var(--fs-sm); font-weight: 500;
  cursor: pointer;
  transition: opacity var(--dur) var(--ease-standard);
}
.btn-danger:hover:not(:disabled) { opacity: 0.88; }
.btn-danger:disabled { opacity: 0.4; cursor: not-allowed; }

.err-note {
  padding: 10px 14px; margin-bottom: 14px;
  border-radius: var(--radius-control);
  background: var(--surface-tint-danger);
  box-shadow: inset 0 0 0 1px var(--border-danger);
  font-size: var(--fs-sm); color: var(--danger-text);
}

.panel {
  margin-bottom: 16px;
  background: var(--bg-container);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  overflow: hidden;
}
.panel-head {
  display: flex; align-items: baseline; gap: 8px;
  padding: 14px 18px;
  border-bottom: 1px solid var(--border-subtle);
}
.panel-title { margin: 0; font-size: var(--fs-md); font-weight: 600; color: var(--text-primary); }
.panel-hint { font-size: var(--fs-caption); color: var(--text-tertiary); }

/* ══ 表格（只读）══ */
.table-wrap { overflow-x: auto; }

.cfg-table {
  width: 100%;
  border-collapse: separate;
  border-spacing: 0;
  font-size: var(--fs-body);
}

.cfg-table thead th {
  height: 36px;
  padding: 0 14px;
  text-align: left;
  font-size: var(--fs-sm);
  font-weight: 500;
  color: var(--text-secondary);
  background: var(--bg-layout);
  border-bottom: 1px solid var(--border);
  white-space: nowrap;
}

.cfg-table tbody td {
  height: 46px;
  padding: 0 14px;
  border-bottom: 1px solid var(--border-subtle);
  white-space: nowrap;
  vertical-align: middle;
}
.cfg-table tbody tr:last-child td { border-bottom: none; }
.cfg-table tbody tr:hover { background: var(--bg-layout); }

.td-empty {
  height: 80px !important;
  text-align: center;
  color: var(--text-tertiary);
  font-size: var(--fs-sm);
}

.td-level {
  font-family: var(--font-mono);
  font-size: var(--fs-sm);
  font-weight: 500;
  color: var(--text-tertiary);
}
.td-name { font-weight: 500; color: var(--text-primary); }
.td-code {
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
}

.pill {
  display: inline-block;
  padding: 2px 8px;
  border-radius: var(--radius-small);
  background: var(--bg-muted);
  font-family: var(--font-mono);
  font-size: var(--fs-sm);
  font-weight: 500;
  color: var(--text-primary);
  font-variant-numeric: tabular-nums;
}

.td-calc {
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  color: var(--text-secondary);
  font-variant-numeric: tabular-nums;
}
.td-num {
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  color: var(--text-secondary);
  font-variant-numeric: tabular-nums;
}
.td-dim { color: var(--text-tertiary); font-size: var(--fs-caption); }
.td-agents {
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  text-align: center;
}

.td-actions { text-align: right; padding-right: 14px !important; }

.icon-btn {
  width: 22px; height: 22px;
  display: inline-grid; place-items: center;
  border-radius: var(--radius-small);
  color: var(--text-tertiary);
  opacity: 0.35;
  cursor: pointer;
  transition: opacity var(--dur) var(--ease-standard),
              background var(--dur) var(--ease-standard),
              color var(--dur) var(--ease-standard);
}
.cfg-table tbody tr:hover .icon-btn { opacity: 1; }
.icon-btn + .icon-btn { margin-left: 2px; }
.icon-btn:hover { background: var(--bg-muted); color: var(--text-primary); }
.icon-btn.is-danger:hover { background: var(--surface-tint-danger); color: var(--danger-text); }

.table-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 11px 18px;
  border-top: 1px solid var(--border-subtle);
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  flex-wrap: wrap;
}
.tf-hint { opacity: 0.75; }

/* ══ 规则 ══ */
.rules { padding: 4px 18px 10px; }
.rule-row {
  display: flex;
  align-items: baseline;
  gap: 12px;
  padding: 11px 0;
  border-bottom: 1px solid var(--border-subtle);
}
.rule-row:last-child { border-bottom: none; }
.rr-tag {
  flex: none;
  padding: 1px 7px;
  border-radius: var(--radius-small);
  font-size: var(--fs-2xs, 10px);
  font-weight: 500;
  white-space: nowrap;
}
.rr-tag.is-ok {
  background: var(--surface-tint-success);
  box-shadow: inset 0 0 0 1px var(--border-success);
  color: var(--success-text);
}
.rr-tag.is-idle {
  background: var(--bg-layout);
  box-shadow: inset 0 0 0 1px var(--border);
  color: var(--text-tertiary);
}
.rr-tag.is-warn {
  background: var(--surface-tint-warning);
  box-shadow: inset 0 0 0 1px var(--border-warning);
  color: var(--warning-text);
}
.rule-row p {
  margin: 0;
  font-size: var(--fs-caption);
  line-height: 1.7;
  color: var(--text-secondary);
}

.foot-note {
  margin: 0;
  font-size: var(--fs-caption);
  line-height: 1.7;
  color: var(--text-tertiary);
}

/* ══ 弹窗 ══ */
.modal-mask {
  position: fixed; inset: 0; z-index: 60;
  display: grid; place-items: center; padding: 20px;
  background: var(--overlay);
}
.modal {
  width: min(500px, 100%);
  max-height: 88vh; overflow-y: auto;
  border-radius: var(--radius-card);
  background: var(--bg-container);
  border: 1px solid var(--border);
  box-shadow: var(--shadow-dialog);
}
.modal.is-sm { width: min(400px, 100%); }

.modal-head {
  display: flex; align-items: flex-start; justify-content: space-between;
  gap: 12px; padding: 16px 20px;
  border-bottom: 1px solid var(--border-subtle);
}
.modal-title { margin: 0; font-size: var(--fs-md); font-weight: 600; color: var(--text-primary); }
.modal-sub {
  margin: 3px 0 0;
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
}
.modal-body { padding: 20px; display: flex; flex-direction: column; gap: 16px; }
.modal-foot {
  display: flex; justify-content: flex-end; gap: 8px;
  padding: 14px 20px; border-top: 1px solid var(--border-subtle);
}

.row-2 { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; }
.field { display: flex; flex-direction: column; gap: 8px; }
.field-label { font-size: var(--fs-sm); font-weight: 500; color: var(--text-secondary); }
.field-hint { font-size: var(--fs-caption); color: var(--text-tertiary); line-height: 1.6; }
.req { color: var(--danger-text); font-style: normal; }

.input {
  width: 100%; height: 38px; padding: 0 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: var(--fs-body); color: var(--text-primary);
  outline: none;
  transition: border-color var(--dur) var(--ease-standard);
}
.input:focus { border-color: var(--text-tertiary); }
select.input { cursor: pointer; }

/* 输入行：全宽输入框 + 前缀/后缀 */
.input-line {
  display: flex;
  align-items: center;
  height: 38px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  transition: border-color var(--dur) var(--ease-standard);
}
.input-line:focus-within { border-color: var(--text-tertiary); }
.input-prefix {
  flex: none;
  padding: 0 0 0 11px;
  font-size: var(--fs-sm);
  color: var(--text-tertiary);
}
.input-suffix {
  flex: none;
  padding: 0 11px 0 0;
  font-size: var(--fs-sm);
  color: var(--text-tertiary);
  white-space: nowrap;
}
.input-line .input {
  border: none;
  height: 100%;
  padding: 0 10px;
  flex: 1;
  background: transparent;
}
.input-line .input:focus { border: none; }

/* 改动对比 */
.diff-box {
  margin-top: 2px;
  padding: 11px 14px;
  border-radius: var(--radius-control);
  background: var(--bg-layout);
  box-shadow: inset 0 0 0 1px var(--border-subtle);
}
.diff-box.is-quiet {
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  text-align: center;
}
.diff-head {
  font-size: var(--fs-2xs, 10px);
  font-weight: 500;
  color: var(--text-tertiary);
  text-transform: uppercase;
  letter-spacing: 0.4px;
  margin-bottom: 8px;
}
.diff-row {
  display: flex;
  align-items: baseline;
  gap: 8px;
  font-size: var(--fs-caption);
  line-height: 1.9;
}
.diff-label {
  flex: none;
  min-width: 72px;
  color: var(--text-tertiary);
}
.diff-from { color: var(--text-tertiary); font-family: var(--font-mono); }
.diff-arrow { color: var(--border-strong); }
.diff-to { color: var(--text-primary); font-weight: 500; font-family: var(--font-mono); }

.del-text {
  margin: 0;
  font-size: var(--fs-body);
  color: var(--text-primary);
  line-height: 1.7;
}
.del-note {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--text-tertiary);
  line-height: 1.7;
}

.fade-enter-active, .fade-leave-active { transition: opacity var(--dur) var(--ease-standard); }
.fade-enter-from, .fade-leave-to { opacity: 0; }

@media (max-width: 1100px) {
  .cfg-table { min-width: 1060px; }
}
@media (max-width: 720px) {
  .page-bar { flex-wrap: wrap; }
  .row-2 { grid-template-columns: 1fr; }
}
</style>
