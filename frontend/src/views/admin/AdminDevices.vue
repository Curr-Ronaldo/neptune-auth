<script setup lang="ts">
/**
 * 作者端 · 设备指纹（P0-1 配套只读视图）
 *
 * 数据源：GET /api/v1/admin/client-devices
 * 用来回答："某账号绑了哪几台机器 / 哪台被解绑 / 换硬件有没有放行"
 */
import { computed, onMounted, ref } from 'vue'
import { adminApi as api } from '../../api/admin'

interface DeviceRow {
  id: number
  user_id: number
  fingerprint: string
  components: string | null
  status: string
  ip: string
  first_seen: string
  last_seen: string
}

const items = ref<DeviceRow[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const keyword = ref('')
const status = ref('all')
const loading = ref(false)
const error = ref('')

const pages = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)))

async function load(silent = false) {
  if (!silent) loading.value = true
  error.value = ''
  try {
    const qs = new URLSearchParams({ page: String(page.value), page_size: String(pageSize.value) })
    if (keyword.value.trim()) qs.set('keyword', keyword.value.trim())
    if (status.value !== 'all') qs.set('status', status.value)
    const res = await api.get<{ items: DeviceRow[]; total: number }>(`/client-devices?${qs}`)
    items.value = res.items || []
    total.value = res.total || 0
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

/** 5 项采集值的可读展示 */
function componentList(raw: string | null): string {
  if (!raw) return '—'
  try {
    const map = JSON.parse(raw) as Record<string, string>
    return Object.entries(map)
      .map(([k, v]) => `${k}=${(v || '').slice(0, 10)}`)
      .join(' · ')
  } catch {
    return raw.slice(0, 60)
  }
}

const short = (fp: string) => (fp.length > 20 ? fp.slice(0, 20) + '…' : fp)

onMounted(() => load())
</script>

<template>
  <div class="admin-page">
    <header class="a-head a-rise">
      <div>
        <h1 class="a-title">设备指纹</h1>
        <p class="a-sub">模糊匹配记忆与换机审计 · 真正的绑定在账号的 machine_code 上</p>
      </div>
      <div class="a-head-actions">
        <button class="a-btn is-ghost is-sm" :disabled="loading" @click="load()">刷新</button>
      </div>
    </header>

    <section class="filter-card a-rise">
      <div class="fc-row">
        <div class="fc-field is-grow">
          <input v-model="keyword" class="fc-input" placeholder="指纹 / IP / 账号 ID" @keyup.enter="search" />
        </div>
        <div class="fc-field is-mid">
          <select v-model="status" class="fc-input" @change="search">
            <option value="all">全部状态</option>
            <option value="active">active</option>
            <option value="revoked">revoked</option>
          </select>
        </div>
        <button class="btn btn-primary btn-sm" @click="search">
          <span class="plus-circle"><svg width="9" height="9" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round"><path d="M12 5v14M5 12h14" /></svg></span>
          查询
        </button>
      </div>
    </section>

    <div v-if="error" class="err-note">{{ error }}</div>

    <section class="table-card a-rise">
      <div class="table-wrap">
        <table class="d-table">
          <thead>
            <tr>
              <th style="width: 90px">账号 ID</th>
              <th style="width: 230px">指纹</th>
              <th>5 项采集值</th>
              <th style="width: 100px">状态</th>
              <th style="width: 130px">IP</th>
              <th style="width: 170px">首次 / 最近</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading"><td colspan="6" class="d-empty">加载中…</td></tr>
            <tr v-else-if="!items.length"><td colspan="6" class="d-empty">暂无设备记录</td></tr>
            <tr v-for="d in items" :key="d.id">
              <td class="mono">{{ d.user_id }}</td>
              <td class="mono" :title="d.fingerprint">{{ short(d.fingerprint) }}</td>
              <td class="mono dim">{{ componentList(d.components) }}</td>
              <td>
                <span class="chip" :class="d.status === 'active' ? 'chip-success' : 'chip-neutral'">{{ d.status }}</span>
              </td>
              <td class="mono">{{ d.ip || '—' }}</td>
              <td class="mono dim">
                {{ (d.first_seen || '').replace('T', ' ').slice(0, 16) }}<br />
                {{ (d.last_seen || '').replace('T', ' ').slice(0, 16) }}
              </td>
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
