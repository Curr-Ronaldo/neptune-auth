<script setup lang="ts">
/**
 * 下级代理（代理端）
 *
 * 规则：作者端建的 = 总代理；总代理建的 = 分代理；逐级往下。
 * 提卡价必须一级比一级高，差价就是上级的利润（生成卡密时自动回流）。
 */
import { computed, onMounted, ref } from 'vue'
import { api, type AgentInfo } from '../api'
import { toastError, toastSuccess } from '../composables/useToast'

// 通知外层布局刷新右上角余额
const emit = defineEmits<{ (e: 'refresh-agent'): void }>()

interface SubAgent {
  id: number
  username: string
  unit_price: number
  balance: number
  enabled: number
  max_batch: number
  cards: number
  create_time?: string
}

const me = ref<AgentInfo | null>(null)
const items = ref<SubAgent[]>([])
const loading = ref(false)
const error = ref('')

/* 新建下级 */
const showCreate = ref(false)
const creating = ref(false)
const form = ref({ username: '', password: '', unitPrice: '' })

/* 划拨 */
const transferTarget = ref<SubAgent | null>(null)
const transferAmount = ref('')
const transferring = ref(false)

const myPrice = computed(() => Number(me.value?.unit_price ?? 0))

function randomPwd(): string {
  const chars = 'abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789'
  let s = ''
  for (let i = 0; i < 10; i++) s += chars[Math.floor(Math.random() * chars.length)]
  return s
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    me.value = await api.get<AgentInfo>('/api/v1/agent/me')
    const res = await api.get<{ items: SubAgent[] }>('/api/v1/agent/sub-agents')
    items.value = res.items || []
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

function openCreate() {
  form.value = { username: '', password: randomPwd(), unitPrice: (myPrice.value * 1.2).toFixed(2) }
  showCreate.value = true
}

async function doCreate() {
  if (creating.value) return
  const price = Number(form.value.unitPrice)
  if (!form.value.username.trim()) return toastError('请填写下级账号')
  if (form.value.password.length < 6) return toastError('密码至少 6 位')
  if (!(price > myPrice.value)) return toastError(`提卡价必须高于你的 ¥${myPrice.value}/小时`)

  creating.value = true
  try {
    await api.post('/api/v1/agent/sub-agents', {
      username: form.value.username.trim(),
      password: form.value.password,
      unit_price: price,
    })
    toastSuccess(`已创建下级「${form.value.username.trim()}」，初始密码 ${form.value.password}`)
    showCreate.value = false
    await load()
    emit('refresh-agent')
  } catch (e: any) {
    toastError(e?.message || '创建失败')
  } finally {
    creating.value = false
  }
}

function openTransfer(s: SubAgent) {
  transferTarget.value = s
  transferAmount.value = ''
}

async function doTransfer() {
  if (!transferTarget.value || transferring.value) return
  const amount = Number(transferAmount.value)
  if (!(amount > 0)) return toastError('请输入划拨金额')
  transferring.value = true
  try {
    const res = await api.post<{ balance: number; sub_balance: number }>(
      `/api/v1/agent/sub-agents/${transferTarget.value.id}/transfer`,
      { amount },
    )
    toastSuccess(`已划拨 ¥${amount.toFixed(2)}，你的余额 ¥${Number(res.balance).toFixed(2)}`)
    transferTarget.value = null
    await load()
    emit('refresh-agent')
  } catch (e: any) {
    toastError(e?.message || '划拨失败')
  } finally {
    transferring.value = false
  }
}

function money(v: number | string): string {
  return `¥${Number(v || 0).toFixed(2)}`
}

onMounted(load)
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div>
        <h1 class="page-title">下级代理</h1>
        <p class="page-sub">
          你的提卡价 {{ money(myPrice) }}/小时 · 下级价格必须更高，差价在对方制卡时自动进你的余额
        </p>
      </div>
      <button class="btn btn-primary btn-sm" @click="openCreate">
        <span class="plus-circle">
          <svg width="9" height="9" viewBox="0 0 24 24" fill="none" stroke="currentColor"
               stroke-width="3" stroke-linecap="round"><path d="M12 5v14M5 12h14" /></svg>
        </span>
        发展下级
      </button>
    </header>

    <div v-if="error" class="err-note">{{ error }}</div>

    <section class="card">
      <div class="table-wrap">
        <table class="tbl">
          <thead>
            <tr>
              <th>账号</th>
              <th>提卡价</th>
              <th>你的差价</th>
              <th>余额</th>
              <th>制卡数</th>
              <th>状态</th>
              <th style="width: 120px">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="loading"><td colspan="7" class="empty">加载中…</td></tr>
            <tr v-else-if="!items.length"><td colspan="7" class="empty">还没有下级代理</td></tr>
            <tr v-for="s in items" :key="s.id">
              <td class="strong">{{ s.username }}<span class="dim">#{{ s.id }}</span></td>
              <td>{{ money(s.unit_price) }}/h</td>
              <td class="green">+{{ (Number(s.unit_price) - myPrice).toFixed(4) }}/h</td>
              <td>{{ money(s.balance) }}</td>
              <td>{{ s.cards }}</td>
              <td>
                <span class="chip" :class="s.enabled === 1 ? 'chip-success' : 'chip-neutral'">
                  {{ s.enabled === 1 ? '启用中' : '已停用' }}
                </span>
              </td>
              <td>
                <button class="btn btn-ghost btn-sm" @click="openTransfer(s)">划拨</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <!-- 新建下级 -->
    <Teleport to="body">
      <div v-if="showCreate" class="mask" @click.self="showCreate = false">
        <div class="modal">
          <header class="modal-head"><h2>发展下级代理</h2></header>
          <div class="modal-body">
            <label class="field">
              <span class="field-label">下级账号</span>
              <input v-model="form.username" class="input" placeholder="字母、数字、下划线，3-32 位" />
            </label>
            <label class="field">
              <span class="field-label">初始密码</span>
              <div class="input-line">
                <input v-model="form.password" class="input" />
                <button class="btn btn-ghost btn-sm" @click="form.password = randomPwd()">随机</button>
              </div>
            </label>
            <label class="field">
              <span class="field-label">下级提卡价（元/小时）</span>
              <input v-model="form.unitPrice" class="input" type="number" step="0.01" />
              <span class="field-hint">
                必须高于你的 {{ money(myPrice) }}；两者差额就是你的利润
              </span>
            </label>
          </div>
          <footer class="modal-foot">
            <button class="btn btn-ghost btn-sm" @click="showCreate = false">取消</button>
            <button class="btn btn-primary btn-sm" :disabled="creating" @click="doCreate">
              {{ creating ? '创建中…' : '创建' }}
            </button>
          </footer>
        </div>
      </div>
    </Teleport>

    <!-- 划拨 -->
    <Teleport to="body">
      <div v-if="transferTarget" class="mask" @click.self="transferTarget = null">
        <div class="modal is-sm">
          <header class="modal-head"><h2>给「{{ transferTarget.username }}」划拨</h2></header>
          <div class="modal-body">
            <label class="field">
              <span class="field-label">金额（元）</span>
              <input v-model="transferAmount" class="input" type="number" step="0.01" placeholder="从你的余额扣除" />
              <span class="field-hint">你的余额 {{ money(me?.balance ?? 0) }}</span>
            </label>
          </div>
          <footer class="modal-foot">
            <button class="btn btn-ghost btn-sm" @click="transferTarget = null">取消</button>
            <button class="btn btn-primary btn-sm" :disabled="transferring" @click="doTransfer">
              {{ transferring ? '划拨中…' : '确认划拨' }}
            </button>
          </footer>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.page { padding: 4px 0 24px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 12px; }
.page-title { font-size: var(--fs-title); font-weight: 600; color: var(--text-primary); margin: 0; }
.page-sub { margin: 6px 0 0; font-size: var(--fs-caption); color: var(--text-tertiary); }
.err-note { margin: 8px 0; padding: 8px 12px; border-radius: var(--radius-control); background: #fdecea; color: #b3261e; font-size: var(--fs-caption); }
.card { background: var(--bg-container); border: 1px solid var(--border); border-radius: var(--radius-card); overflow: hidden; }
.table-wrap { overflow-x: auto; }
.tbl { width: 100%; border-collapse: collapse; font-size: var(--fs-body); }
.tbl th { text-align: left; padding: 10px 14px; font-size: var(--fs-caption); color: var(--text-tertiary); background: var(--bg-layout); border-bottom: 1px solid var(--border); font-weight: 600; }
.tbl td { padding: 10px 14px; border-bottom: 1px solid var(--border-subtle); color: var(--text-primary); }
.tbl tr:last-child td { border-bottom: none; }
.empty { text-align: center; padding: 32px 0; color: var(--text-tertiary); }
.strong { font-weight: 500; }
.dim { color: var(--text-tertiary); font-size: var(--fs-caption); margin-left: 6px; }
.green { color: #16a34a; }
.mask { position: fixed; inset: 0; z-index: 1200; display: grid; place-items: center; background: rgba(24,24,27,0.28); }
.modal { width: 420px; max-width: 92vw; background: var(--bg-container); border-radius: var(--radius-card); border: 1px solid var(--border); box-shadow: 0 18px 48px rgba(24,24,27,0.18); }
.modal.is-sm { width: 360px; }
.modal-head { padding: 16px 18px 10px; }
.modal-head h2 { margin: 0; font-size: var(--fs-subtitle); font-weight: 600; }
.modal-body { padding: 4px 18px 14px; display: flex; flex-direction: column; gap: 12px; }
.modal-foot { display: flex; justify-content: flex-end; gap: 8px; padding: 12px 18px; border-top: 1px solid var(--border-subtle); }
.field { display: flex; flex-direction: column; gap: 6px; }
.field-label { font-size: var(--fs-caption); color: var(--text-secondary); }
.field-hint { font-size: 11.5px; color: var(--text-tertiary); }
.input { height: 32px; padding: 0 10px; border: 1px solid var(--border); border-radius: var(--radius-control); background: var(--bg-container); color: var(--text-primary); font-size: var(--fs-body); }
.input-line { display: flex; gap: 8px; }
.input-line .input { flex: 1; }
</style>
