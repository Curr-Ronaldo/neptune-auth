<script setup lang="ts">
import DataPagination from '../../components/DataPagination.vue'
/**
 * 版本发布（客户端自动更新）
 *
 * 两个概念：
 *   渠道（release_channel）：gitee / self / cdn …，按 priority 升序，客户端只会拿到
 *        「第一个启用渠道」的当前版本 —— 所以 Gitee 挂了就停用它，客户端无感切换。
 *   版本（client_release）：某渠道下的一个发布包。登记时服务端会下载直链算 sha256。
 *
 * 发布包不放服务端（走 Cloudflare 传大包会 524）：自己传到 Gitee / 自建 / CDN，
 * 这里只登记直链。
 */
import { computed, onMounted, ref } from 'vue'
import { adminApi } from '../../api/admin'
import { toastError, toastSuccess } from '../../composables/useToast'
import { confirmDialog } from '../../composables/useDialog'

interface Channel {
  id: number
  code: string
  name: string
  priority: number
  enabled: number
  remark?: string
  current_version?: string | null
  current_url?: string | null
}
interface Row {
  id: number
  version: string
  channel: string
  file_name: string
  file_size: number
  sha256: string
  download_url: string
  force_update: number
  status: number
  download_count: number
  create_by?: string
  create_time?: string
}

const channels = ref<Channel[]>([])
const items = ref<Row[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(10)
const loading = ref(false)
const currentVersion = ref<string | null>(null)
const currentChannel = ref<string | null>(null)

const filterChannel = ref('')
const form = ref({ version: '', channel: '', download_url: '', force_update: false })
const newChannel = ref({ code: '', name: '', priority: 100 })
const submitting = ref(false)

const money = (n: number) => (Number(n || 0) / 1024 / 1024).toFixed(2)
const statusLabel = (s: number) => (s === 1 ? '当前' : s === 2 ? '已下线' : '草稿')
const statusCls = (s: number) => (s === 1 ? 'is-on' : s === 2 ? 'is-off' : 'is-draft')
const totalPages = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)))

function goPage(n: number) {
  page.value = Math.min(Math.max(1, n), totalPages.value)
  load()
}

function setPageSize(n: number) {
  pageSize.value = n
  page.value = 1
  load()
}

async function loadChannels() {
  try {
    const res = await adminApi.get<{ items: Channel[] }>('/release-channels')
    channels.value = res.items || []
    if (!form.value.channel && channels.value.length) {
      const first = channels.value.find((c) => c.enabled === 1) || channels.value[0]
      form.value.channel = first.code
    }
  } catch (e: any) {
    toastError(e?.message || '渠道加载失败')
  }
}

async function load() {
  loading.value = true
  try {
    const qs = new URLSearchParams({ page: String(page.value), page_size: String(pageSize.value) })
    if (filterChannel.value) qs.set('channel', filterChannel.value)
    const res = await adminApi.get<{
      items: Row[]
      total: number
      current_version: string | null
      current_channel: string | null
    }>(`/releases?${qs}`)
    items.value = res.items || []
    total.value = res.total || 0
    currentVersion.value = res.current_version
    currentChannel.value = res.current_channel
  } catch (e: any) {
    toastError(e?.message || '加载失败')
  } finally {
    loading.value = false
  }
}

async function register() {
  if (!form.value.version.trim()) {
    toastError('请填写版本号，例如 1.0.8')
    return
  }
  if (!form.value.channel) {
    toastError('请选择渠道')
    return
  }
  if (!form.value.download_url.trim().startsWith('http')) {
    toastError('请填写发布包直链（https://…）')
    return
  }
  submitting.value = true
  try {
    const res = await adminApi.post<{ ok: boolean; item: Row }>('/releases/register', {
      version: form.value.version.trim(),
      channel: form.value.channel,
      download_url: form.value.download_url.trim(),
      force_update: form.value.force_update ? 1 : 0,
    })
    toastSuccess(`已登记 ${res.item.version}（${money(res.item.file_size)} MB，sha256 已由服务端计算）`)
    form.value.version = ''
    form.value.download_url = ''
    await Promise.all([load(), loadChannels()])
  } catch (e: any) {
    toastError(e?.message || '登记失败')
  } finally {
    submitting.value = false
  }
}

async function toggleForce(r: Row) {
  const next = r.force_update === 1 ? 0 : 1
  const tip = next === 1
    ? `把 ${r.channel} 的 ${r.version} 设为「强制更新」？用户启动会静默下载并重启。`
    : `把 ${r.channel} 的 ${r.version} 改为「可选更新」？客户端只提示，用户可跳过。`
  if (!(await confirmDialog(tip))) return
  try {
    const res = await adminApi.post<{ ok: boolean; force_update: number }>(
      `/releases/${r.id}/force-update`,
      { force_update: next },
    )
    r.force_update = res.force_update
    // 强制更新是互斥的：服务端会把同渠道其它版本的标记清掉，刷新一次让列表跟上
    if (res.force_update === 1) await load()
    toastSuccess(res.force_update === 1 ? '已设为强制更新（同渠道旧版本已自动取消）' : '已改为可选更新')
  } catch (e: any) {
    toastError(e?.message || '切换失败')
  }
}

async function setCurrent(r: Row) {
  if (!(await confirmDialog(`把渠道 ${r.channel} 的 ${r.version} 设为当前版本？`))) return
  try {
    await adminApi.post(`/releases/${r.id}/publish`, {})
    toastSuccess('已切换')
    await Promise.all([load(), loadChannels()])
  } catch (e: any) {
    toastError(e?.message || '操作失败')
  }
}

async function offline(r: Row) {
  if (!(await confirmDialog(`下线 ${r.channel} 的 ${r.version}？`))) return
  try {
    await adminApi.post(`/releases/${r.id}/offline`, {})
    toastSuccess('已下线')
    await Promise.all([load(), loadChannels()])
  } catch (e: any) {
    toastError(e?.message || '操作失败')
  }
}

async function remove(r: Row) {
  if (!(await confirmDialog(`删除 ${r.channel} / ${r.version} 的记录？（发布页上的文件不删）`, { danger: true }))) return
  try {
    await adminApi.del(`/releases/${r.id}`)
    toastSuccess('已删除')
    await Promise.all([load(), loadChannels()])
  } catch (e: any) {
    toastError(e?.message || '删除失败')
  }
}

async function toggleChannel(c: Channel) {
  const next = c.enabled === 1 ? 0 : 1
  if (!(await confirmDialog(
    next === 0
      ? `停用渠道「${c.name}」？客户端会自动切到下一个启用渠道（无感）。`
      : `启用渠道「${c.name}」？`
  ))) return
  try {
    await adminApi.post(`/release-channels/${c.id}/toggle`, { enabled: next })
    toastSuccess(next === 1 ? '已启用' : '已停用')
    await Promise.all([loadChannels(), load()])
  } catch (e: any) {
    toastError(e?.message || '操作失败')
  }
}

async function addChannel() {
  if (!/^[a-zA-Z0-9_-]{2,32}$/.test(newChannel.value.code.trim())) {
    toastError('渠道标识只能字母数字 _ -，2~32 位')
    return
  }
  try {
    await adminApi.post('/release-channels', {
      code: newChannel.value.code.trim(),
      name: newChannel.value.name.trim() || newChannel.value.code.trim(),
      priority: Number(newChannel.value.priority) || 100,
      enabled: 1,
    })
    toastSuccess('渠道已添加')
    newChannel.value = { code: '', name: '', priority: 100 }
    await loadChannels()
  } catch (e: any) {
    toastError(e?.message || '添加失败')
  }
}

async function removeChannel(c: Channel) {
  if (!(await confirmDialog(`删除渠道「${c.name}」？（渠道下有版本时会被拒绝）`, { danger: true }))) return
  try {
    await adminApi.del(`/release-channels/${c.id}`)
    toastSuccess('已删除')
    await loadChannels()
  } catch (e: any) {
    toastError(e?.message || '删除失败')
  }
}

onMounted(async () => {
  await loadChannels()
  await load()
})
</script>

<template>
  <div class="admin-page">
    <header class="a-head">
      <div class="a-head-main hero-copy">
        <div class="hero-eyebrow"><span class="hero-pulse"></span> SUPER ADMIN · RELEASES</div>
        <h1 class="a-title">版本发布</h1>
        <p class="hero-sub">
          客户端启动时比对版本号，低就静默下载替换并重启（不询问、不显示更新说明）
          <span class="chip">当前生效：{{ currentVersion || '未发布' }}</span>
          <span v-if="currentChannel" class="chip">渠道 {{ currentChannel }}</span>
        </p>
      </div>
    </header>

    <!-- 渠道 -->
    <section class="a-card block">
      <div class="block-head">
        <h2 class="block-title">发布渠道</h2>
        <em class="hint">按优先级升序选用；停用某个渠道后客户端自动落到下一个</em>
      </div>
      <div class="table-wrap">
        <table class="a-table">
        <thead>
          <tr>
            <th style="width: 60px">优先级</th>
            <th style="width: 110px">标识</th>
            <th style="width: 170px">名称</th>
            <th style="width: 110px">当前版本</th>
            <th style="width: 90px">状态</th>
            <th class="col-op">操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="c in channels" :key="c.id">
            <td class="mono">{{ c.priority }}</td>
            <td class="mono">{{ c.code }}</td>
            <td>{{ c.name }}</td>
            <td class="mono">{{ c.current_version || '—' }}</td>
            <td>
              <span class="pill" :class="c.enabled === 1 ? 'is-on' : 'is-off'">
                {{ c.enabled === 1 ? '启用' : '停用' }}
              </span>
            </td>
            <td class="col-op">
              <button class="btn btn-outline btn-sm" @click="toggleChannel(c)">
                {{ c.enabled === 1 ? '停用' : '启用' }}
              </button>
              <button class="btn btn-outline btn-sm" @click="removeChannel(c)">删除</button>
            </td>
          </tr>
          <tr v-if="!channels.length">
            <td colspan="6" class="empty">还没有渠道</td>
          </tr>
        </tbody>
        </table>
      </div>
      <div class="add-channel">
        <input v-model="newChannel.code" class="ipt" placeholder="标识 如 cdn" style="width: 140px" />
        <input v-model="newChannel.name" class="ipt" placeholder="名称 如 国内 CDN" style="width: 180px" />
        <input v-model.number="newChannel.priority" class="ipt" placeholder="优先级 20" style="width: 110px" />
        <button class="btn btn-primary btn-sm" @click="addChannel">添加渠道</button>
      </div>
    </section>

    <!-- 登记版本 -->
    <section class="a-card block">
      <div class="block-head">
        <h2 class="block-title">登记新版本</h2>
        <em class="hint">发布包自己传到渠道（Gitee 附件 / 自建 / CDN），这里只填直链；服务端会下载一遍算 sha256</em>
      </div>
      <div class="form-grid">
        <label class="fld">
          <span>版本号</span>
          <input v-model="form.version" class="ipt" placeholder="1.0.9（必须比当前大）" />
        </label>
        <label class="fld">
          <span>渠道</span>
          <select v-model="form.channel" class="ipt">
            <option v-for="c in channels" :key="c.code" :value="c.code">{{ c.name }}（{{ c.code }}）</option>
          </select>
        </label>
        <div class="fld">
          <span>更新策略</span>
          <label
            class="chk-wrap"
            title="勾选：客户端启动即静默下载替换并重启；不勾选：只提示「发现新版本」，用户可稍后自行更新"
          >
            <input v-model="form.force_update" type="checkbox" class="chk" />
            <em>{{ form.force_update ? '强制更新' : '可选更新' }}</em>
          </label>
        </div>
        <label class="fld fld-wide">
          <span>发布包直链</span>
          <input v-model="form.download_url" class="ipt" placeholder="https://gitee.com/.../releases/download/v1.0.9/Neptune.exe" />
        </label>
      </div>
      <div class="form-foot">
        <button class="btn btn-primary btn-sm" :disabled="submitting" @click="register">
          {{ submitting ? '登记中（服务端在下载校验）…' : '登记并设为当前' }}
        </button>
      </div>
    </section>

    <!-- 版本列表 -->
    <section class="a-card block">
      <div class="list-head">
        <h2 class="block-title">版本记录</h2>
        <select v-model="filterChannel" class="ipt" style="width: 180px" @change="page = 1; load()">
          <option value="">全部渠道</option>
          <option v-for="c in channels" :key="c.code" :value="c.code">{{ c.name }}</option>
        </select>
      </div>
      <div class="table-wrap">
      <table class="a-table">
        <thead>
          <tr>
            <th style="width: 90px">版本</th>
            <th style="width: 100px">渠道</th>
            <th style="width: 160px">程序名</th>
            <th style="width: 90px">大小</th>
            <th style="width: 80px">状态</th>
            <th style="width: 90px">更新策略</th>
            <th style="width: 140px">sha256</th>
            <th style="width: 90px">下载次数</th>
            <th style="width: 140px">登记时间</th>
            <th class="col-op">操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="r in items" :key="r.id">
            <td class="mono">{{ r.version }}</td>
            <td class="mono">{{ r.channel }}</td>
            <td class="mono">{{ r.file_name }}</td>
            <td class="mono">{{ money(r.file_size) }} MB</td>
            <td><span class="pill" :class="statusCls(r.status)">{{ statusLabel(r.status) }}</span></td>
            <td>
              <button
                class="btn btn-outline btn-sm"
                :class="{ 'force-on': r.force_update === 1 }"
                @click="toggleForce(r)"
              >{{ r.force_update === 1 ? '强制' : '可选' }}</button>
            </td>
            <td class="mono sha">{{ (r.sha256 || '').slice(0, 12) }}…</td>
            <td class="mono">{{ r.download_count }}</td>
            <td class="mono">{{ (r.create_time || '').slice(0, 16).replace('T', ' ') }}</td>
            <td class="col-op">
              <button v-if="r.status !== 1" class="btn btn-outline btn-sm" @click="setCurrent(r)">设为当前</button>
              <button v-if="r.status === 1" class="btn btn-outline btn-sm" @click="offline(r)">下线</button>
              <button class="btn btn-outline btn-sm" @click="remove(r)">删除</button>
            </td>
          </tr>
          <tr v-if="!items.length && !loading">
            <td colspan="10" class="empty">还没有版本记录</td>
          </tr>
        </tbody>
      </table>
      </div>
      <DataPagination
        :total="total"
        :page="page"
        :page-size="pageSize"
        @update:page="goPage"
        @update:page-size="setPageSize"
      />
    </section>
  </div>
</template>

<style scoped>
.chk-wrap {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 32px;
  padding: 0 10px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--bg-container);
  cursor: pointer;
  user-select: none;
}
.chk-wrap:hover {
  border-color: var(--border-strong, #d4d4d8);
}
.chk-wrap .chk {
  width: 15px;
  height: 15px;
  margin: 0;
  accent-color: var(--text-primary);
  cursor: pointer;
  flex: 0 0 auto;
}
.chk-wrap em {
  font-style: normal;
  font-size: var(--fs-caption);
  color: var(--text-secondary, #52525b);
}
.btn.force-on {
  border-color: var(--text-primary);
  color: var(--text-primary);
  font-weight: 600;
}
.block { padding: 14px 16px; margin-bottom: 14px; }
.block-head { display: flex; align-items: baseline; gap: 10px; margin-bottom: 10px; }
.block-title { margin: 0; font-size: var(--fs-body); font-weight: 600; }
.hint { font-size: var(--fs-caption); color: var(--text-tertiary); font-style: normal; }
.form-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px 14px; }
.fld { display: flex; flex-direction: column; gap: 5px; }
.fld-wide { grid-column: 1 / -1; }
.fld > span { font-size: var(--fs-caption); color: var(--text-tertiary); }
.ipt {
  height: 32px; padding: 0 10px; border: 1px solid var(--border); border-radius: 8px;
  background: var(--bg-container); color: var(--text-primary); font-size: var(--fs-caption);
}
.form-foot { display: flex; justify-content: flex-end; margin-top: 12px; }
.add-channel { display: flex; gap: 8px; margin-top: 12px; align-items: center; }
.list-head { display: flex; align-items: center; justify-content: space-between; margin: 4px 0 10px; }
.table-wrap { overflow-x: auto; }
.list-head { padding: 0 2px; }
.sha { color: var(--text-tertiary); }
.col-op { text-align: right; }
.col-op .btn + .btn { margin-left: 6px; }
.empty { text-align: center; color: var(--text-tertiary); padding: 24px 0; }
.pager { display: flex; align-items: center; justify-content: flex-end; gap: 10px; margin-top: 12px; }
.pager-info, .pager-num { font-size: var(--fs-caption); color: var(--text-tertiary); }
.pill { display: inline-flex; align-items: center; height: 22px; padding: 0 8px; border-radius: 999px; font-size: var(--fs-small); }
.pill.is-on { background: var(--surface-tint-success); color: var(--success-text); }
.pill.is-off { background: rgba(120, 120, 130, 0.12); color: var(--text-tertiary); }
.pill.is-draft { background: var(--surface-tint-warning); color: var(--warning-text); }
.chip { margin-left: 8px; padding: 1px 8px; border-radius: 999px; background: var(--bg-layout); font-size: var(--fs-small); color: var(--text-tertiary); }

@media (max-width: 720px) {
  .block-head { align-items: flex-start; flex-wrap: wrap; }
  .block-head .hint { flex-basis: 100%; }
  .form-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .add-channel { flex-wrap: wrap; }
  .add-channel .ipt { flex: 1 1 150px; width: auto !important; min-width: 0; }
  .list-head { align-items: flex-start; flex-wrap: wrap; gap: 8px; }
  .list-head .ipt { flex: 0 1 180px; width: 180px !important; max-width: 100%; min-width: 0; }
  .pager { flex-wrap: wrap; }
}

@media (max-width: 480px) {
  .block { padding: 12px; }
  .form-grid { grid-template-columns: minmax(0, 1fr); }
  .add-channel .ipt { flex-basis: 100%; }
  .add-channel .btn { width: 100%; min-height: 38px; }
  .form-foot .btn { width: 100%; min-height: 38px; }
}
</style>
