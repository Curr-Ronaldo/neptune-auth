<script setup lang="ts">
/**
 * 作者端 · 证书 pin 上报（P0-1 配套只读视图）
 *
 * 数据源：GET /api/v1/admin/pin-reports + /pin-summary
 * 用途：证书轮换时看"还有多少客户端带着旧 pin 集合"。
 */
import { computed, onMounted, ref } from 'vue'
import { adminApi as api } from '../../api/admin'

interface PinRow {
  id: number
  user_id: number | null
  pin_set_hash: string
  cert_spki: string
  result: string
  ip: string
  create_time: string
}

const items = ref<PinRow[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const result = ref('all')
const loading = ref(false)
const error = ref('')

const summary = ref<{ total: number; by_pin_set: Record<string, number>; by_result: Record<string, number> }>({
  total: 0,
  by_pin_set: {},
  by_result: {},
})

const pages = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)))
const pinSets = computed(() => Object.entries(summary.value.by_pin_set || {}).sort((a, b) => b[1] - a[1]))

async function load(silent = false) {
  if (!silent) loading.value = true
  error.value = ''
  try {
    const qs = new URLSearchParams({ page: String(page.value), page_size: String(pageSize.value) })
    if (result.value !== 'all') qs.set('result', result.value)
    const res = await api.get<{ items: PinRow[]; total: number }>(`/pin-reports?${qs}`)
    items.value = res.items || []
    total.value = res.total || 0
    const s = await api.get<typeof summary.value>('/pin-summary?days=30')
    summary.value = s
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

function search() {
  page.value = 1
  load()
}

function goPage(p: number) {
  if (p < 1 || p > pages.value) return
  page.value = p
  load(false)
}

const short = (s: string) => (s && s.length > 24 ? s.slice(0, 24) + '…' : s || '—')

onMounted(() => load())
</script>

<template>
  <div class="admin-page">
    <header class="a-head a-rise">
      <div>
        <h1 class="a-title">证书 pin 上报</h1>
        <p class="a-sub">轮换灰度依据：客户端带上来的 pin 集合摘要分布（近 30 天）</p>
      </div>
      <div class="a-head-actions">
        <button class="a-btn is-ghost is-sm" :disabled="loading" @click="load()">刷新</button>
      </div>
    </header>

    <section class="filter-card a-rise">
      <div class="fc-row">
        <div class="fc-field is-mid">
          <select v-model="result" class="fc-input" @change="search">
            <option value="all">全部结果</option>
            <option value="ok">ok</option>
            <option value="unpinned">unpinned</option>
            <option value="chain_fail">chain_fail</option>
          </select>
        </div>
        <button class="btn btn-primary btn-sm" @click="search">
          <span class="plus-circle"><svg width="9" height="9" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round"><path d="M12 5v14M5 12h14" /></svg></span>
          查询
        </button>
      </div>
    </section>

    <div v-if="error" class="err-note">{{ error }}</div>

    <section class="sum-card a-rise">
      <div class="sum-title">pin 集合分布（30 天共 {{ summary.total }} 次上报）</div>
      <div v-if="!pinSets.length" class="sum-empty">还没有客户端上报</div>
      <div v-for="[hash, count] in pinSets" :key="hash" class="sum-row">
        <span class="mono">{{ hash }}</span>
        <span class="sum-count">{{ count }} 次</span>
      </div>
      <div class="sum-result">
        <span v-for="(v, k) in summary.by_result" :key="k" class="chip" :class="k === 'ok' ? 'chip-success' : k === 'unpinned' ? 'chip-neutral' : 'chip-danger'">
          {{ k }} {{ v }}
        </span>
      </div>
    </section>

    <section class="table-card a-rise">
      <div class="table-wrap">
        <table class="d-table">
          <thead>
            <tr>
              <th style="width: 90px">账号 ID</th>
              <th style="width: 180px">pin 集合摘要</th>
              <th style="width: 250px">实际 SPKI</th>
              <th style="width: 110px">结果</th>
              <th style="width: 130px">IP</th>
              <th style="width: 170px">时间</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading"><td colspan="6" class="d-empty">加载中…</td></tr>
            <tr v-else-if="!items.length"><td colspan="6" class="d-empty">暂无上报记录</td></tr>
            <tr v-for="r in items" :key="r.id">
              <td class="mono">{{ r.user_id ?? '—' }}</td>
              <td class="mono">{{ r.pin_set_hash }}</td>
              <td class="mono dim" :title="r.cert_spki">{{ short(r.cert_spki) }}</td>
              <td>
                <span class="chip" :class="r.result === 'ok' ? 'chip-success' : r.result === 'unpinned' ? 'chip-neutral' : 'chip-danger'">
                  {{ r.result }}
                </span>
              </td>
              <td class="mono">{{ r.ip || '—' }}</td>
              <td class="mono dim">{{ (r.create_time || '').replace('T', ' ').slice(0, 19) }}</td>
            </tr>
          </tbody>
        </table>
      </div>

      <div class="tf-pager">
        <span class="tf-info">共 {{ total }} 条 · 第 {{ page }}/{{ pages }} 页</span>
        <div style="display:flex;align-items:center;gap:4px;margin-left:auto">
          <button class="tf-btn" :disabled="page === 1" @click="goPage(page - 1)">‹</button>
          <span class="tf-num is-active">{{ page }}</span>
          <button class="tf-btn" :disabled="page >= pages" @click="goPage(page + 1)">›</button>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.sum-card { background: var(--bg-container); border: 1px solid var(--border); border-radius: var(--radius-card); padding: 14px 16px; margin-bottom: 12px; }
.sum-title { font-size: var(--fs-caption); color: var(--text-tertiary); margin-bottom: 10px; }
.sum-empty { font-size: var(--fs-caption); color: var(--text-tertiary); }
.sum-row { display: flex; align-items: center; justify-content: space-between; padding: 6px 0; border-bottom: 1px dashed var(--border-subtle); font-size: var(--fs-caption); }
.sum-row:last-of-type { border-bottom: none; }
.sum-count { color: var(--text-secondary); }
.sum-result { display: flex; gap: 8px; margin-top: 10px; flex-wrap: wrap; }
.table-card { background: var(--bg-container); border: 1px solid var(--border); border-radius: var(--radius-card); overflow: hidden; }
.table-wrap { overflow-x: auto; }
.d-table { width: 100%; border-collapse: collapse; font-size: var(--fs-body); }
.d-table th {
  text-align: left; padding: 10px 14px; font-weight: 600; font-size: var(--fs-caption);
  color: var(--text-tertiary); background: var(--bg-layout); border-bottom: 1px solid var(--border);
}
.d-table td { padding: 10px 14px; border-bottom: 1px solid var(--border-subtle); color: var(--text-primary); }
.d-table tr:last-child td { border-bottom: none; }
.d-empty { text-align: center; padding: 28px 0; color: var(--text-tertiary); }
.mono { font-family: ui-monospace, SFMono-Regular, Consolas, monospace; }
.dim { color: var(--text-tertiary); font-size: var(--fs-caption); }
.tf-pager { display: flex; align-items: center; gap: 8px; padding: 10px 14px; border-top: 1px solid var(--border-subtle); }
.tf-info { font-size: var(--fs-caption); color: var(--text-tertiary); }
.err-note { margin: 8px 0; padding: 8px 12px; border-radius: var(--radius-control); background: var(--surface-tint-danger, #fdecea); color: var(--danger-text, #b3261e); font-size: var(--fs-caption); }
</style>
