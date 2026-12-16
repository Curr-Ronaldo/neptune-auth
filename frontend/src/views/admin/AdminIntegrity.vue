<script setup lang="ts">
/**
 * 完整性校验（客户端运行库 DLL 哈希 / 路径 / hook 扫描）
 *
 * 策略表 client_integrity_policy 在线可改，客户端启动与心跳时拉取：
 *   report  —— 只上报异常，不阻断；
 *   enforce —— 且 allow_unknown=0 时，哈希不在白名单的 DLL 客户端拒绝加载。
 * leechcore.dll 默认 allow_unknown=1：用户换 leechcore 版本兼容其它 DMA 硬件，只上报不拦。
 * 上报明细在 client_integrity_log，可按文件/类型过滤。
 */
import { computed, onMounted, ref } from 'vue'
import { adminApi } from '../../api/admin'
import { toastError, toastSuccess } from '../../composables/useToast'
import { confirmDialog } from '../../composables/useDialog'

interface Policy {
  id: number
  file_name: string
  mode: string
  allow_unknown: number
  hashes: string
  note: string
  enabled: number
  updated_by?: string
  created_at?: string
  updated_at?: string
}
interface LogRow {
  id: number
  user_id: number | null
  session_id: string
  hwid: string
  file_name: string
  found_hash: string
  kind: string
  detail: string
  proof_ok: number
  ip: string
  created_at: string
}

const policies = ref<Policy[]>([])
const loading = ref(false)

const editing = ref<Partial<Policy> | null>(null)
const saving = ref(false)

const logs = ref<LogRow[]>([])
const logsTotal = ref(0)
const logPage = ref(1)
const logPageSize = ref(30)
const logFile = ref('')
const logKind = ref('')
const logsLoading = ref(false)

const logTotalPages = computed(() => Math.max(1, Math.ceil(logsTotal.value / logPageSize.value)))

function hashCount(p: Policy): number {
  return (p.hashes || '').split(',').filter((h) => h.length === 64).length
}

function modeLabel(m: string): string {
  return m === 'enforce' ? '强制' : '仅上报'
}

function shortHash(h: string): string {
  return h ? h.slice(0, 10) + '…' + h.slice(-6) : '—'
}

async function loadPolicies() {
  loading.value = true
  try {
    const res = await adminApi.get<{ items: Policy[]; total: number }>('/integrity-policies')
    policies.value = res.items || []
  } catch (e: any) {
    toastError(e?.message || '策略加载失败')
  } finally {
    loading.value = false
  }
}

function startEdit(p: Policy) {
  editing.value = { ...p, hashes: (p.hashes || '').split(',').filter(Boolean).join('\n') }
}

function startAdd() {
  editing.value = {
    file_name: '',
    mode: 'report',
    allow_unknown: 1,
    hashes: '',
    note: '',
    enabled: 1,
  }
}

async function savePolicy() {
  const f = editing.value
  if (!f) return
  const fileName = (f.file_name || '').trim()
  if (!fileName) {
    toastError('请填写文件名，例如 leechcore.dll')
    return
  }
  const hashes = (f.hashes || '')
    .split(/[\s,;]+/)
    .map((h) => h.trim().toLowerCase())
    .filter(Boolean)
  const bad = hashes.find((h) => !/^[0-9a-f]{64}$/.test(h))
  if (bad) {
    toastError(`哈希格式不对（需 64 位十六进制）：${bad.slice(0, 24)}…`)
    return
  }
  saving.value = true
  try {
    await adminApi.post('/integrity-policies', {
      file_name: fileName,
      mode: f.mode === 'enforce' ? 'enforce' : 'report',
      allow_unknown: f.allow_unknown ? 1 : 0,
      hashes: hashes.join(','),
      note: (f.note || '').trim(),
      enabled: f.enabled ? 1 : 0,
    })
    toastSuccess(`已保存 ${fileName}（客户端下次启动/心跳生效）`)
    editing.value = null
    await loadPolicies()
  } catch (e: any) {
    toastError(e?.message || '保存失败')
  } finally {
    saving.value = false
  }
}

async function toggleEnabled(p: Policy) {
  try {
    await adminApi.post('/integrity-policies', {
      file_name: p.file_name,
      mode: p.mode,
      allow_unknown: p.allow_unknown,
      hashes: p.hashes,
      note: p.note,
      enabled: p.enabled === 1 ? 0 : 1,
    })
    toastSuccess(p.enabled === 1 ? `已停用 ${p.file_name}` : `已启用 ${p.file_name}`)
    await loadPolicies()
  } catch (e: any) {
    toastError(e?.message || '操作失败')
  }
}

async function removePolicy(p: Policy) {
  if (!(await confirmDialog(`删除 ${p.file_name} 的策略？（客户端将不再校验该文件）`, { danger: true }))) return
  try {
    await adminApi.del(`/integrity-policies/${p.id}`)
    toastSuccess('已删除')
    await loadPolicies()
  } catch (e: any) {
    toastError(e?.message || '删除失败')
  }
}

async function loadLogs() {
  logsLoading.value = true
  try {
    const qs = new URLSearchParams({
      page: String(logPage.value),
      page_size: String(logPageSize.value),
    })
    if (logFile.value) qs.set('file', logFile.value)
    if (logKind.value) qs.set('kind', logKind.value)
    const res = await adminApi.get<{ items: LogRow[]; total: number }>(`/integrity-logs?${qs}`)
    logs.value = res.items || []
    logsTotal.value = res.total || 0
  } catch (e: any) {
    toastError(e?.message || '日志加载失败')
  } finally {
    logsLoading.value = false
  }
}

function searchLogs() {
  logPage.value = 1
  loadLogs()
}

function goPage(n: number) {
  logPage.value = Math.min(Math.max(1, n), logTotalPages.value)
  loadLogs()
}

onMounted(async () => {
  await Promise.all([loadPolicies(), loadLogs()])
})
</script>

<template>
  <div class="admin-page">
    <header class="a-head">
      <div class="a-head-main">
        <h1 class="a-title">完整性校验</h1>
        <p class="a-sub">
          客户端对运行库 DLL 做哈希 / 路径 / hook 扫描，异常静默上报到服务端；策略在线修改，客户端启动与心跳时拉取。
          <span class="chip">leechcore.dll 默认允许替换（仅上报）</span>
        </p>
      </div>
      <button class="btn btn-primary btn-sm" @click="startAdd">新增文件</button>
    </header>

    <section class="a-card block">
      <div class="block-head">
        <h2 class="block-title">校验策略</h2>
        <em class="hint">「强制 + 不允许未知哈希」才会在客户端加载前拦截；其余只记录</em>
      </div>
      <table class="a-table">
        <thead>
          <tr>
            <th style="width: 180px">文件</th>
            <th style="width: 100px">模式</th>
            <th style="width: 110px">允许未知哈希</th>
            <th>白名单</th>
            <th>备注</th>
            <th style="width: 80px">启用</th>
            <th class="col-op" style="width: 150px">操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="p in policies" :key="p.id">
            <td class="mono">{{ p.file_name }}</td>
            <td>
              <span class="pill" :class="p.mode === 'enforce' ? 'is-on' : 'is-off'">{{ modeLabel(p.mode) }}</span>
            </td>
            <td>{{ p.allow_unknown === 1 ? '允许' : '不允许' }}</td>
            <td class="mono">{{ hashCount(p) }} 个</td>
            <td class="note">{{ p.note }}</td>
            <td>
              <span class="pill" :class="p.enabled === 1 ? 'is-on' : 'is-off'">{{ p.enabled === 1 ? '启用' : '停用' }}</span>
            </td>
            <td class="col-op">
              <button class="btn btn-outline btn-sm" @click="startEdit(p)">编辑</button>
              <button class="btn btn-outline btn-sm" @click="toggleEnabled(p)">{{ p.enabled === 1 ? '停用' : '启用' }}</button>
              <button class="btn btn-outline btn-sm" @click="removePolicy(p)">删除</button>
            </td>
          </tr>
          <tr v-if="!policies.length">
            <td colspan="7" class="empty">{{ loading ? '加载中…' : '还没有策略' }}</td>
          </tr>
        </tbody>
      </table>

      <div v-if="editing" class="edit-panel">
        <div class="form-grid">
          <label class="fld">
            <span>文件名</span>
            <input v-model="editing.file_name" class="ipt mono" placeholder="leechcore.dll" :disabled="!!editing.id" />
          </label>
          <label class="fld">
            <span>模式</span>
            <select v-model="editing.mode" class="ipt">
              <option value="report">report（仅上报）</option>
              <option value="enforce">enforce（强制拦截）</option>
            </select>
          </label>
          <label class="fld">
            <span>未知哈希</span>
            <select v-model.number="editing.allow_unknown" class="ipt">
              <option :value="1">允许（不拦截，仍上报）</option>
              <option :value="0">不允许（enforce 时拦截）</option>
            </select>
          </label>
          <label class="fld">
            <span>启用</span>
            <select v-model.number="editing.enabled" class="ipt">
              <option :value="1">启用</option>
              <option :value="0">停用</option>
            </select>
          </label>
          <label class="fld fld-wide">
            <span>哈希白名单（每行一个 sha256，小写 hex）</span>
            <textarea v-model="editing.hashes" class="ipt mono" rows="3" placeholder="b36172b5…"></textarea>
          </label>
          <label class="fld fld-wide">
            <span>备注</span>
            <input v-model="editing.note" class="ipt" placeholder="说明" />
          </label>
        </div>
        <div class="form-foot">
          <button class="btn btn-outline btn-sm" @click="editing = null">取消</button>
          <button class="btn btn-primary btn-sm" :disabled="saving" @click="savePolicy">
            {{ saving ? '保存中…' : '保存' }}
          </button>
        </div>
      </div>
    </section>

    <section class="a-card block">
      <div class="block-head">
        <h2 class="block-title">上报日志</h2>
        <em class="hint">最近 {{ logsTotal }} 条；同一用户/文件/类型 10 分钟内重复只记一次</em>
      </div>
      <div class="filters">
        <input v-model="logFile" class="ipt" placeholder="文件，如 leechcore.dll" @keyup.enter="searchLogs" />
        <input v-model="logKind" class="ipt" placeholder="类型，如 unknown_hash" @keyup.enter="searchLogs" />
        <button class="btn btn-primary btn-sm" @click="searchLogs">查询</button>
      </div>
      <div class="table-wrap">
        <table class="a-table">
          <thead>
            <tr>
              <th style="width: 150px">时间</th>
              <th style="width: 70px">用户</th>
              <th style="width: 150px">文件</th>
              <th style="width: 120px">类型</th>
              <th style="width: 130px">哈希</th>
              <th>详情</th>
              <th style="width: 70px">proof</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="l in logs" :key="l.id">
              <td class="mono">{{ (l.created_at || '').replace('T', ' ').slice(0, 19) }}</td>
              <td class="mono">{{ l.user_id ?? '—' }}</td>
              <td class="mono">{{ l.file_name }}</td>
              <td class="mono">{{ l.kind }}</td>
              <td class="mono sha">{{ shortHash(l.found_hash) }}</td>
              <td class="detail">{{ l.detail }}</td>
              <td>
                <span class="pill" :class="l.proof_ok === 1 ? 'is-on' : 'is-bad'">{{ l.proof_ok === 1 ? 'OK' : '失败' }}</span>
              </td>
            </tr>
            <tr v-if="!logs.length">
              <td colspan="7" class="empty">{{ logsLoading ? '加载中…' : '没有上报记录' }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="pager">
        <span class="pager-info">共 {{ logsTotal }} 条</span>
        <button class="btn btn-outline btn-sm" :disabled="logPage <= 1" @click="goPage(logPage - 1)">上一页</button>
        <span class="pager-num">{{ logPage }} / {{ logTotalPages }}</span>
        <button class="btn btn-outline btn-sm" :disabled="logPage >= logTotalPages" @click="goPage(logPage + 1)">下一页</button>
      </div>
    </section>
  </div>
</template>

<style scoped>
.block { padding: 14px 16px; margin-bottom: 14px; }
.block-head { display: flex; align-items: baseline; gap: 10px; margin-bottom: 10px; }
.block-title { margin: 0; font-size: var(--fs-body); font-weight: 600; }
.hint { font-size: var(--fs-caption); color: var(--text-tertiary); font-style: normal; }
.chip { margin-left: 8px; padding: 1px 8px; border-radius: 999px; background: var(--bg-layout); font-size: var(--fs-small); color: var(--text-tertiary); }
.col-op { text-align: right; white-space: nowrap; }
.col-op .btn + .btn { margin-left: 6px; }
.empty { text-align: center; color: var(--text-tertiary); padding: 24px 0; }
.note { color: var(--text-secondary); }
.sha { color: var(--text-tertiary); }
.detail { color: var(--text-secondary); word-break: break-all; }
.pill { display: inline-flex; align-items: center; height: 22px; padding: 0 8px; border-radius: 999px; font-size: var(--fs-small); }
.pill.is-on { background: rgba(18, 183, 106, 0.12); color: #12b76a; }
.pill.is-off { background: rgba(120, 120, 130, 0.12); color: var(--text-tertiary); }
.pill.is-bad { background: rgba(240, 68, 56, 0.12); color: #f04438; }
.edit-panel { margin-top: 14px; padding: 12px 14px; border: 1px solid var(--border); border-radius: 10px; background: var(--bg-layout); }
.form-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px 14px; }
.fld { display: flex; flex-direction: column; gap: 5px; }
.fld-wide { grid-column: 1 / -1; }
.fld > span { font-size: var(--fs-caption); color: var(--text-tertiary); }
.ipt {
  height: 32px; padding: 0 10px; border: 1px solid var(--border); border-radius: 8px;
  background: var(--bg-container); color: var(--text-primary); font-size: var(--fs-caption);
}
textarea.ipt { height: auto; padding: 8px 10px; resize: vertical; }
.form-foot { display: flex; justify-content: flex-end; gap: 8px; margin-top: 12px; }
.filters { display: flex; gap: 8px; margin-bottom: 10px; }
.table-wrap { overflow-x: auto; }
.pager { display: flex; align-items: center; justify-content: flex-end; gap: 10px; margin-top: 12px; }
.pager-info, .pager-num { font-size: var(--fs-caption); color: var(--text-tertiary); }
</style>
