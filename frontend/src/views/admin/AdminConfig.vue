<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { adminApi } from '../../api/admin'

/* ═══════════════════════════════════════════════════════════════
   配置 · Codex 风格
   Tab 切换分组 → 每个分组一张大卡片 → 卡片内细线分隔的字段
   ═══════════════════════════════════════════════════════════════ */

type TabKey = 'unbind' | 'auth' | 'security' | 'account' | 'agent'

const TABS: { key: TabKey; label: string }[] = [
  { key: 'unbind', label: '解绑配置' },
  { key: 'auth', label: '验证配置' },
  { key: 'security', label: '安全配置' },
  { key: 'account', label: '账号安全' },
  { key: 'agent', label: '代理配置' },
]

const activeTab = ref<TabKey>('unbind')

const loading = ref(true)
const saving = ref(false)
const savedAt = ref('')
const error = ref('')

const origin = ref<Record<string, any>>({})
const form = ref<Record<string, any>>({})
// 后端算完的「实际生效值」：会话不足两倍心跳时会被自动抬高，光看配置值会误判
const effective = ref<{
  heartbeat?: number
  sessionTtl?: number
  onlineWindow?: number
}>({})

/** 注册赠送用：可选的卡密类型 */
interface GiftType {
  id: number
  name: string
  duration_days: number
  duration_hours?: number
}
const cardTypes = ref<GiftType[]>([])

const unbindKeys = ['unbind_self_service', 'unbind_deduct_hours']
const authKeys = [
  'auth_bind_machine',
  'auth_bind_ip',
  'auth_register_gift_card_type',
  'auth_max_devices',
  'auth_change_pwd_mode',
  'auth_heartbeat_interval',
  'auth_session_ttl',
  'auth_trial_enabled',
  'auth_trial_minutes',
  'auth_login_guard_enabled',
  'auth_login_guard_max_per_hour',
]
const secKeys = [
  'security_login_rate',
  'security_brute_check',
  'security_fail_alert',
  'security_client_hash_enforce',
  'profile_lease_image_timestamp',
  'profile_lease_image_size',
  'profile_lease_u_world',
]
const accountKeys = [
  'security_agent_2fa_required',
  'security_admin_2fa_required',
  'security_agent_login_max_fail',
  'security_agent_login_window_seconds',
  'security_agent_login_lock_minutes',
  'security_admin_login_max_fail',
  'security_admin_login_window_seconds',
  'security_admin_login_lock_minutes',
]
const agentKeys = ['agent_auto_promote']
const allKeys = [...unbindKeys, ...authKeys, ...secKeys, ...accountKeys, ...agentKeys]
const booleanKeys = [
  'auth_trial_enabled',
  'auth_login_guard_enabled',
  'security_client_hash_enforce',
  'security_agent_2fa_required',
  'security_admin_2fa_required',
  'security_brute_check',
  'security_fail_alert',
]
const settingDefaults: Record<string, string> = {
  auth_trial_enabled: '0',
  auth_trial_minutes: '30',
  auth_login_guard_enabled: '0',
  auth_login_guard_max_per_hour: '10',
  security_client_hash_enforce: '0',
  security_agent_2fa_required: '0',
  security_admin_2fa_required: '0',
  security_agent_login_max_fail: '5',
  security_agent_login_window_seconds: '600',
  security_agent_login_lock_minutes: '60',
  security_admin_login_max_fail: '5',
  security_admin_login_window_seconds: '600',
  security_admin_login_lock_minutes: '30',
  profile_lease_image_timestamp: '0x6B1FC8C3',
  profile_lease_image_size: '0x1DC47000',
  profile_lease_u_world: '0x15E70B58',
}

const dirty = computed(() =>
  Object.keys(form.value).some((k) => String(form.value[k]) !== String(origin.value[k] ?? ''))
)

function toBool(v: any) {
  return v === true || v === 1 || v === '1' || v === 'true'
}

/** 注册赠送下拉用：只列启用的卡密类型 */
async function loadCardTypes() {
  try {
    const r = await adminApi.get<{ items: any[] }>('/card-types')
    cardTypes.value = (r.items || [])
      .filter((x) => x.enabled === 1 && !(Number(x.duration_hours) > 0))
      .map((x) => ({ id: x.id, name: x.name, duration_days: x.duration_days, duration_hours: x.duration_hours }))
  } catch {
    cardTypes.value = []
  }
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const r = await adminApi.get<any>('/settings')
        effective.value = {
          heartbeat: r._effective_heartbeat_seconds,
          sessionTtl: r._effective_session_ttl_seconds,
          onlineWindow: r._effective_online_window_seconds,
        }
    const map: Record<string, any> = r.values || r.settings || r || {}
    const values = { ...settingDefaults, ...map }
    for (const key of booleanKeys) values[key] = toBool(values[key]) ? '1' : '0'
    origin.value = { ...values }
    form.value = { ...values }
  } catch (e: any) {
    error.value = e?.message || '读取配置失败'
  } finally {
    loading.value = false
  }
}

async function save() {
  if (saving.value) return
  const leaseKeys = ['profile_lease_image_timestamp', 'profile_lease_image_size', 'profile_lease_u_world'] as const
  const leaseValues: Record<string, number> = {}
  for (const key of leaseKeys) {
    const raw = String(form.value[key] ?? '').trim()
    if (!/^(0x[0-9a-fA-F]+|\d+)$/.test(raw)) {
      error.value = `${key} 需为十进制或 0x 十六进制整数`
      return
    }
    const value = raw.toLowerCase().startsWith('0x') ? parseInt(raw.slice(2), 16) : parseInt(raw, 10)
    if (!Number.isSafeInteger(value) || value <= 0 || value > 0xffffffff) {
      error.value = `${key} 需为 1-4294967295`
      return
    }
    leaseValues[key] = value
  }
  if (leaseValues.profile_lease_u_world >= leaseValues.profile_lease_image_size) {
    error.value = 'UWorld 偏移必须小于游戏镜像大小'
    return
  }
  for (const [key, enabledKey, label, max] of [
    ['auth_trial_minutes', 'auth_trial_enabled', '试用时长', 1440],
    ['auth_login_guard_max_per_hour', 'auth_login_guard_enabled', '单卡滚动登录次数上限', 10000],
  ] as const) {
    if (!toBool(form.value[enabledKey])) continue
    const value = Number(form.value[key])
    if (!Number.isInteger(value) || value < 1 || value > max) {
      error.value = `${label}需为 1–${max} 的整数`
      return
    }
  }
  for (const [key, label, min, max] of [
    ['security_agent_login_max_fail', '代理登录失败阈值', 1, 100],
    ['security_agent_login_window_seconds', '代理失败统计窗口', 60, 86400],
    ['security_agent_login_lock_minutes', '代理锁定时长', 1, 1440],
    ['security_admin_login_max_fail', '管理员登录失败阈值', 1, 100],
    ['security_admin_login_window_seconds', '管理员失败统计窗口', 60, 86400],
    ['security_admin_login_lock_minutes', '管理员锁定时长', 1, 1440],
  ] as const) {
    const value = Number(form.value[key])
    if (!Number.isInteger(value) || value < min || value > max) {
      error.value = `${label}需为 ${min}–${max} 的整数`
      return
    }
  }
  saving.value = true
  error.value = ''
  try {
    const payload: Record<string, any> = {}
    for (const k of allKeys) {
      if (form.value[k] !== undefined) {
        payload[k] = booleanKeys.includes(k) ? (toBool(form.value[k]) ? '1' : '0') : String(form.value[k])
      }
    }
    const result = await adminApi.post<{ ok: boolean; saved: number }>('/settings', payload)
    if (result.saved !== Object.keys(payload).length) {
      throw new Error(`配置仅保存 ${result.saved ?? 0}/${Object.keys(payload).length} 项，请重试`)
    }
    const persisted = await adminApi.get<any>('/settings')
    const persistedValues: Record<string, any> = persisted.values || persisted.settings || {}
    const missing = Object.entries(payload).filter(([key, value]) =>
      String(persistedValues[key] ?? '') !== String(value)
    )
    if (missing.length) {
      throw new Error(`配置回读校验失败：${missing.map(([key]) => key).join('、')}`)
    }
    origin.value = { ...form.value }
    savedAt.value = new Date().toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
  } catch (e: any) {
    error.value = e?.message || '保存失败'
  } finally {
    saving.value = false
  }
}

function reset() {
  form.value = { ...origin.value }
}

// ══ 账号安全：锁定列表 / 解除锁定 / 登录失败记录 ══
const locks = ref<Array<{
  account_type: string
  account_id: number
  username: string
  remaining_seconds: number
  lock_count: number
}>>([])
const attempts = ref<Array<{
  account_type: string
  account_id: number
  username: string
  success: number
  created_at: number
}>>([])
const unlocking = ref('')

async function loadSecurity() {
  try {
    const [l, a] = await Promise.all([
      adminApi.get<{ items: typeof locks.value }>('/security/locks'),
      adminApi.get<{ items: typeof attempts.value }>('/security/login-attempts?limit=50'),
    ])
    locks.value = l.items || []
    attempts.value = a.items || []
  } catch {
    locks.value = []
    attempts.value = []
  }
}

async function unlockAccount(row: { account_type: string; account_id: number }) {
  const key = `${row.account_type}-${row.account_id}`
  if (unlocking.value === key) return
  unlocking.value = key
  try {
    await adminApi.post('/security/locks/unlock', {
      account_type: row.account_type,
      account_id: row.account_id,
    })
    await loadSecurity()
  } catch (e: any) {
    error.value = e?.message || '解除锁定失败'
  } finally {
    unlocking.value = ''
  }
}

onMounted(async () => {
  await Promise.all([load(), loadCardTypes(), loadSecurity()])
})
</script>

<template>
  <div class="admin-page cfg-page">
    <!-- 顶部标题行 -->
    <div class="page-bar a-rise">
      <div class="pb-left">
        <div class="hero-copy">
          <div class="hero-eyebrow"><span class="hero-pulse"></span> SUPER ADMIN · SYSTEM CONFIG</div>
          <h1 class="a-title">配置</h1>
          <p class="hero-sub">平台与客户端运行参数、Gitee 发布、风控与安全开关统一在此调整。</p>
        </div>
        <span v-if="savedAt" class="pb-saved">已保存 {{ savedAt }}</span>
      </div>
      <div class="pb-right">
        <button v-if="dirty" class="btn-ghost" @click="reset">撤销</button>
        <button class="btn-dark" :disabled="saving || !dirty" @click="save">
          {{ saving ? '保存中…' : '保存配置' }}
        </button>
      </div>
    </div>

    <div v-if="error" class="err-note a-rise">{{ error }}</div>

    <!-- Tab -->
    <nav class="tabs a-rise" role="tablist">
      <button
        v-for="t in TABS"
        :key="t.key"
        class="tab"
        :class="{ 'is-active': activeTab === t.key }"
        role="tab"
        :aria-selected="activeTab === t.key"
        @click="activeTab = t.key"
      >
        {{ t.label }}
      </button>
    </nav>

    <!-- 加载 -->
    <div v-if="loading" class="panel a-rise">
      <div class="panel-head">
        <div class="sk" style="width:120px;height:18px"></div>
        <div class="sk" style="width:280px;height:12px;margin-top:8px"></div>
      </div>
      <div class="panel-body">
        <div class="sk" style="height:56px;border-radius: var(--radius-control);margin-bottom:12px"></div>
        <div class="sk" style="height:56px;border-radius: var(--radius-control)"></div>
      </div>
    </div>

    <template v-else>
      <!-- ══════ 解绑配置 ══════ -->
      <section v-if="activeTab === 'unbind'" class="panel a-rise">
        <header class="panel-head">
          <h2 class="panel-title">解绑配置</h2>
          <p class="panel-desc">控制客户端能否自行解绑设备，以及解绑是否扣减时长。</p>
        </header>

        <div class="panel-body">
          <div class="field">
            <div class="field-row">
              <div class="field-main">
                <label class="field-label">允许自助解绑</label>
                <p class="field-hint">
                  开启并保存后，客户端才能调用解绑接口换设备；关闭时只能由管理员在「终端用户」里手动解绑。
                </p>
              </div>
              <label class="sw">
                <input v-model="form.unbind_self_service" type="checkbox" true-value="1" false-value="0" />
                <span class="sw-track"><span class="sw-thumb"></span></span>
              </label>
            </div>
          </div>

          <div class="field" :class="{ 'is-disabled': !toBool(form.unbind_self_service) }">
            <div class="field-col">
              <label class="field-label">自助解绑扣时长</label>
              <p class="field-hint">每次解绑扣减的小时数，0 表示不扣。设为 0 时用户可无限换设备。</p>
              <div class="input-line">
                <input
                  v-model="form.unbind_deduct_hours"
                  class="input"
                  type="number"
                  min="0"
                  :disabled="!toBool(form.unbind_self_service)"
                />
                <span class="input-suffix">小时</span>
              </div>
            </div>
          </div>
        </div>
      </section>

      <!-- ══════ 验证配置 ══════ -->
      <section v-if="activeTab === 'auth'" class="panel a-rise">
        <header class="panel-head">
          <h2 class="panel-title">验证配置</h2>
          <p class="panel-desc">登录与卡密校验时的绑定策略、试用期与改密方式。</p>
        </header>

        <div class="panel-body">
          <div class="field">
            <div class="field-row">
              <div class="field-main">
                <label class="field-label">绑定机器码</label>
                <p class="field-hint">
                  开启后卡密首次激活即绑定设备指纹，换设备会被拒绝。关闭则同一张卡可任意设备使用。
                </p>
              </div>
              <label class="sw">
                <input v-model="form.auth_bind_machine" type="checkbox" true-value="1" false-value="0" />
                <span class="sw-track"><span class="sw-thumb"></span></span>
              </label>
            </div>
          </div>

          <div class="field">
            <div class="field-row">
              <div class="field-main">
                <label class="field-label">绑定 IP</label>
                <p class="field-hint">
                  开启后卡密首次激活的 IP 被固定，再次登录需 IP 一致。适合限制代理转卖，但会误伤动态 IP 用户。
                </p>
              </div>
              <label class="sw">
                <input v-model="form.auth_bind_ip" type="checkbox" true-value="1" false-value="0" />
                <span class="sw-track"><span class="sw-thumb"></span></span>
              </label>
            </div>
          </div>

          <div class="field">
            <div class="field-col">
              <label class="field-label">注册赠送卡密类型</label>
              <p class="field-hint">
                新账号注册成功后，自动发一张该类型的卡密并直接激活（在「卡密管理」里能看到这张卡）。
                选「不赠送」则注册后没有时长，必须先充值才能登录。
              </p>
              <div class="input-line">
                <select v-model="form.auth_register_gift_card_type" class="input">
                  <option value="0">不赠送</option>
                  <option v-for="t in cardTypes" :key="t.id" :value="String(t.id)">
                    {{ t.name }}（{{ t.duration_hours ? `${t.duration_hours} 小时` : `${t.duration_days} 天` }}）
                  </option>
                </select>
              </div>
            </div>
          </div>

          <div class="field">
            <div class="field-col">
              <label class="field-label">单账号最多设备数</label>
              <p class="field-hint">同一账号允许绑定的设备上限，1 表示只能单机使用。超过需要解绑旧设备。</p>
              <div class="input-line">
                <input v-model="form.auth_max_devices" class="input" type="number" min="1" />
                <span class="input-suffix">台</span>
              </div>
            </div>
          </div>

          <div class="field">
            <div class="field-row">
              <div class="field-main">
                <label class="field-label">开放账号试用</label>
                <p class="field-hint">开启后，账号可为每台设备领取一次固定期限试用；试用期限从首次领取时开始计算。</p>
              </div>
              <label class="sw">
                <input v-model="form.auth_trial_enabled" type="checkbox" true-value="1" false-value="0" />
                <span class="sw-track"><span class="sw-thumb"></span></span>
              </label>
            </div>
          </div>

          <div class="field" :class="{ 'is-disabled': !toBool(form.auth_trial_enabled) }">
            <div class="field-col">
              <label class="field-label">试用时长</label>
              <p class="field-hint">试用有效分钟数，范围 1–1440 分钟。关闭试用时保留此数值。</p>
              <div class="input-line">
                <input v-model="form.auth_trial_minutes" class="input" type="number" min="1" max="1440" :disabled="!toBool(form.auth_trial_enabled)" />
                <span class="input-suffix">分钟</span>
              </div>
            </div>
          </div>

          <div class="field">
            <div class="field-col">
              <label class="field-label">改密验证方式</label>
              <p class="field-hint">用户修改密码时的校验方式。建议保持校验旧密码。</p>
              <select v-model="form.auth_change_pwd_mode" class="select">
                <option value="old_password">验证旧密码</option>
                <option value="none">不验证（不推荐）</option>
              </select>
            </div>
          </div>
        </div>
      </section>

      <!-- ══════ 安全配置 ══════ -->
      <section v-if="activeTab === 'security'" class="panel a-rise">
        <header class="panel-head">
          <h2 class="panel-title">安全配置</h2>
          <p class="panel-desc">会话与心跳节奏、登录频率限制、异常检测开关。</p>
        </header>

        <div class="panel-body">
          <div class="field">
            <div class="field-col">
              <label class="field-label">会话时长</label>
              <p class="field-hint">登录后 session 的有效期，客户端需在此期间内持续心跳续期。</p>
              <div class="input-line">
                <input v-model="form.auth_session_ttl" class="input" type="number" min="1" />
                <span class="input-suffix">分钟</span>
              </div>
            </div>
          </div>

          <div class="field">
            <div class="field-col">
              <label class="field-label">心跳间隔</label>
              <p class="field-hint">建议 300 秒（5 分钟），范围 30~600 秒。保存后下一次 /version 与心跳响应就下发新值，客户端下一拍生效；在线判定窗口自动跟随（间隔 × 2 + 30 秒）。
              <p v-if="effective.heartbeat" class="field-hint" style="color:var(--a-ink-2, #52525b)">当前生效：心跳 {{ effective.heartbeat }} 秒 · 在线窗口 {{ effective.onlineWindow }} 秒 · 会话 {{ Math.round((effective.sessionTtl || 0) / 60) }} 分钟</p></p>
              <div class="input-line">
                <input
            v-model="form.auth_heartbeat_interval"
            class="input"
            type="number"
            min="30"
            max="600"
            step="30"
            placeholder="300"
          />
                <span class="input-suffix">秒</span>
              </div>
            </div>
          </div>

          <div class="field">
            <div class="field-col">
              <label class="field-label">Profile 租约-游戏镜像时间戳</label>
              <p class="field-hint">游戏 EXE 镜像头中的时间戳，需与客户端编译时内置值一致。支持十进制或 0x 十六进制。</p>
              <div class="input-line">
                <input v-model="form.profile_lease_image_timestamp" class="input" type="text" placeholder="0x6B1FC8C3" />
              </div>
            </div>
          </div>

          <div class="field">
            <div class="field-col">
              <label class="field-label">Profile 租约-游戏镜像大小</label>
              <p class="field-hint">游戏 EXE 的 SizeOfImage。UWorld 偏移必须小于此值。</p>
              <div class="input-line">
                <input v-model="form.profile_lease_image_size" class="input" type="text" placeholder="0x1DC47000" />
              </div>
            </div>
          </div>

          <div class="field">
            <div class="field-col">
              <label class="field-label">Profile 租约-UWorld 偏移</label>
              <p class="field-hint">当前游戏版本的 UWorld 相对地址。新客户端登录并心跳后会验签使用此值。</p>
              <div class="input-line">
                <input v-model="form.profile_lease_u_world" class="input" type="text" placeholder="0x15E70B58" />
              </div>
            </div>
          </div>

          <div class="field">
            <div class="field-row">
              <div class="field-main">
                <label class="field-label">客户端发布包哈希校验</label>
                <p class="field-hint">默认关闭。启用后每次客户端请求的 EXE SHA-256 必须已在「版本发布」登记。先登记最终加壳产物并完成旧客户端迁移，再启用。</p>
              </div>
              <label class="sw">
                <input v-model="form.security_client_hash_enforce" type="checkbox" true-value="1" false-value="0" />
                <span class="sw-track"><span class="sw-thumb"></span></span>
              </label>
            </div>
          </div>

          <div class="field">
            <div class="field-col">
              <label class="field-label">登录频率限制</label>
              <p class="field-hint">同一 IP 每分钟允许的登录请求数，0 表示不限制。用于缓解撞库。</p>
              <div class="input-line">
                <input v-model="form.security_login_rate" class="input" type="number" min="0" />
                <span class="input-suffix">次/分</span>
              </div>
            </div>
          </div>

          <div class="field">
            <div class="field-row">
              <div class="field-main">
                <label class="field-label">登录频繁封卡</label>
                <p class="field-hint">默认关闭。启用后，按每张关联活卡分别统计滚动 60 分钟内的成功登录次数，失败登录与心跳不计数。关闭开关不会自动解除已有封禁。</p>
                <p class="field-hint">自动封卡由所属代理、其各级上级或超级管理员解封；兄弟代理与跨线代理无权操作。上级手动封卡仅封卡者本人、其上级或超级管理员可解，卡片所属下级无权解封。</p>
              </div>
              <label class="sw">
                <input v-model="form.auth_login_guard_enabled" type="checkbox" true-value="1" false-value="0" />
                <span class="sw-track"><span class="sw-thumb"></span></span>
              </label>
            </div>
          </div>

          <div class="field" :class="{ 'is-disabled': !toBool(form.auth_login_guard_enabled) }">
            <div class="field-col">
              <label class="field-label">单卡滚动登录次数上限</label>
              <p class="field-hint">滚动 60 分钟内，前 N 次成功登录允许，第 N+1 次触发封卡。范围 1–10000；关闭开关时保留此数值。</p>
              <div class="input-line">
                <input v-model="form.auth_login_guard_max_per_hour" class="input" type="number" min="1" max="10000" :disabled="!toBool(form.auth_login_guard_enabled)" />
                <span class="input-suffix">次/滚动 60 分钟</span>
              </div>
            </div>
          </div>

          <div class="field">
            <div class="field-row">
              <div class="field-main">
                <label class="field-label">撞库检测</label>
                <p class="field-hint">
                  登录失败次数异常时在「风控预警」里生成告警。仅记录不拦截，不影响正常用户。
                </p>
              </div>
              <label class="sw">
                <input v-model="form.security_brute_check" type="checkbox" true-value="1" false-value="0" />
                <span class="sw-track"><span class="sw-thumb"></span></span>
              </label>
            </div>
          </div>

          <div class="field">
            <div class="field-row">
              <div class="field-main">
                <label class="field-label">失败告警</label>
                <p class="field-hint">
                  卡密验证失败率突增时记录告警，便于发现盗卡或批量试卡行为。
                </p>
              </div>
              <label class="sw">
                <input v-model="form.security_fail_alert" type="checkbox" true-value="1" false-value="0" />
                <span class="sw-track"><span class="sw-thumb"></span></span>
              </label>
            </div>
          </div>
        </div>
      </section>

      <!-- ══════ 账号安全 ══════ -->
      <section v-if="activeTab === 'account'" class="panel a-rise">
        <header class="panel-head">
          <h2 class="panel-title">账号安全</h2>
          <p class="panel-desc">登录失败封禁账号、二次验证（TOTP）强制策略；达到阈值后锁定账号而非 IP。</p>
        </header>

        <div class="panel-body">
          <div class="field">
            <div class="field-row">
              <div class="field-main">
                <label class="field-label">强制所有代理开启二次验证</label>
                <p class="field-hint">开启后，代理登录必须先绑定微软 Authenticator（TOTP）才能进入后台。已在系统中的代理下次登录会被要求扫码绑定。</p>
              </div>
              <label class="sw">
                <input v-model="form.security_agent_2fa_required" type="checkbox" true-value="1" false-value="0" />
                <span class="sw-track"><span class="sw-thumb"></span></span>
              </label>
            </div>
          </div>

          <div class="field">
            <div class="field-row">
              <div class="field-main">
                <label class="field-label">强制超管开启二次验证</label>
                <p class="field-hint">开启后，超级管理员登录同样必须完成 TOTP 绑定与校验。建议先给 admin 绑定再开启。</p>
              </div>
              <label class="sw">
                <input v-model="form.security_admin_2fa_required" type="checkbox" true-value="1" false-value="0" />
                <span class="sw-track"><span class="sw-thumb"></span></span>
              </label>
            </div>
          </div>

          <div class="field">
            <div class="field-col">
              <label class="field-label">代理 · 登录失败阈值</label>
              <p class="field-hint">同一代理账号在统计窗口内密码错误达到该次数后，锁定该账号（不封 IP）。范围 1–100。</p>
              <div class="input-line">
                <input v-model="form.security_agent_login_max_fail" class="input" type="number" min="1" max="100" />
                <span class="input-suffix">次</span>
              </div>
            </div>
          </div>

          <div class="field">
            <div class="field-col">
              <label class="field-label">代理 · 失败统计窗口</label>
              <p class="field-hint">统计代理失败次数的滑动窗口。范围 60–86400 秒，默认 600 秒（10 分钟）。</p>
              <div class="input-line">
                <input v-model="form.security_agent_login_window_seconds" class="input" type="number" min="60" max="86400" step="60" />
                <span class="input-suffix">秒</span>
              </div>
            </div>
          </div>

          <div class="field">
            <div class="field-col">
              <label class="field-label">代理 · 锁定时长</label>
              <p class="field-hint">达到阈值后首次锁定分钟数；24 小时内再次触发按 1x → 6x → 24x 升级。范围 1–1440 分钟。</p>
              <div class="input-line">
                <input v-model="form.security_agent_login_lock_minutes" class="input" type="number" min="1" max="1440" />
                <span class="input-suffix">分钟</span>
              </div>
            </div>
          </div>

          <div class="field">
            <div class="field-col">
              <label class="field-label">管理员 · 登录失败阈值</label>
              <p class="field-hint">同一管理员账号在统计窗口内密码错误达到该次数后锁定。范围 1–100。</p>
              <div class="input-line">
                <input v-model="form.security_admin_login_max_fail" class="input" type="number" min="1" max="100" />
                <span class="input-suffix">次</span>
              </div>
            </div>
          </div>

          <div class="field">
            <div class="field-col">
              <label class="field-label">管理员 · 失败统计窗口</label>
              <p class="field-hint">统计管理员失败次数的滑动窗口。范围 60–86400 秒。</p>
              <div class="input-line">
                <input v-model="form.security_admin_login_window_seconds" class="input" type="number" min="60" max="86400" step="60" />
                <span class="input-suffix">秒</span>
              </div>
            </div>
          </div>

          <div class="field">
            <div class="field-col">
              <label class="field-label">管理员 · 锁定时长</label>
              <p class="field-hint">管理员首次锁定分钟数，默认 30 分钟；24 小时内再次触发按 1x → 6x → 24x 升级。范围 1–1440 分钟。</p>
              <div class="input-line">
                <input v-model="form.security_admin_login_lock_minutes" class="input" type="number" min="1" max="1440" />
                <span class="input-suffix">分钟</span>
              </div>
            </div>
          </div>
        </div>

        <!-- 当前锁定账号 -->
        <div class="panel-head" style="border-top:1px solid var(--border-card)">
          <h2 class="panel-title">当前锁定账号</h2>
          <p class="panel-desc">达到失败阈值被临时锁定的账号，可在此提前解除。</p>
        </div>
        <div class="panel-body">
          <p v-if="!locks.length" class="field-hint">当前没有锁定的账号。</p>
          <div v-for="row in locks" :key="row.account_type + '-' + row.account_id" class="field">
            <div class="field-row">
              <div class="field-main">
                <label class="field-label">
                  {{ row.username }}（{{ row.account_type === 'admin' ? '管理员' : '代理' }} #{{ row.account_id }}）
                </label>
                <p class="field-hint">
                  剩余 {{ Math.ceil(row.remaining_seconds / 60) }} 分钟 · 累计触发 {{ row.lock_count }} 次
                </p>
              </div>
              <button class="btn-ghost" :disabled="unlocking === row.account_type + '-' + row.account_id" @click="unlockAccount(row)">
                解除锁定
              </button>
            </div>
          </div>
        </div>

        <!-- 最近登录失败记录 -->
        <div class="panel-head" style="border-top:1px solid var(--border-card)">
          <h2 class="panel-title">最近登录失败记录</h2>
          <p class="panel-desc">最近 50 条登录失败明细（成功登录会清空失败计数）。</p>
        </div>
        <div class="panel-body">
          <p v-if="!attempts.length" class="field-hint">暂无登录失败记录。</p>
          <div v-for="(row, i) in attempts" :key="i" class="field">
            <div class="field-row">
              <div class="field-main">
                <label class="field-label">{{ row.username }}（{{ row.account_type === 'admin' ? '管理员' : '代理' }} #{{ row.account_id }}）</label>
                <p class="field-hint">{{ new Date(row.created_at).toLocaleString('zh-CN') }}</p>
              </div>
            </div>
          </div>
        </div>
      </section>

      <!-- ══════ 代理配置 ══════ -->
      <section v-if="activeTab === 'agent'" class="panel a-rise">
        <header class="panel-head">
          <h2 class="panel-title">代理配置</h2>
          <p class="panel-desc">控制代理累计充值达到门槛时是否自动升档，以及升档时同步哪些字段。</p>
        </header>

        <div class="panel-body">
          <div class="field">
            <div class="field-row">
              <div class="field-main">
                <label class="field-label">启用自动升档</label>
                <p class="field-hint">
                  开启后，代理每笔充值会累加到「累计充值」；金额达到某档门槛时自动升到该档，
                  折扣、批量上限、卡型权限一并按新档位生效。关闭后档位只能手动指定。
                </p>
              </div>
              <label class="sw">
                <input v-model="form.agent_auto_promote" type="checkbox" true-value="1" false-value="0" />
                <span class="sw-track"><span class="sw-thumb"></span></span>
              </label>
            </div>
          </div>

          <div class="field">
            <div class="field-col">
              <label class="field-label">档位规则维护</label>
              <p class="field-hint">
                各档位的折扣、升档门槛、批量上限在「代理管理 → 代理等级」里配置。累计充值只增不减，
                已达成的档位不会因为余额消耗而降低。
              </p>
            </div>
          </div>
        </div>
      </section>

      <!-- 底部提示 -->
      <p class="foot-note a-rise">
        配置修改后点击右上角「保存配置」生效。所有值存储在 system_setting，客户端下次请求即读取新值。
      </p>
    </template>
  </div>
</template>

<style scoped>
.cfg-page {
  max-width: 880px;
}

/* ══════ 顶部标题行 ══════ */
.page-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
}
.pb-left { display: block; min-width: 0; }
.pb-title {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
  letter-spacing: -0.4px;
  color: var(--a-ink);
}
.pb-saved {
  display: inline-block;
  margin-top: 6px;
  font-size: 11.5px;
  color: var(--a-ink-4);
}
.pb-right { display: flex; align-items: center; gap: 8px; flex: none; }

.btn-ghost {
  height: 32px;
  padding: 0 13px;
  border-radius: var(--radius-control);
  border: 1px solid var(--a-line);
  background: var(--a-surface);
  font-size: 12.5px;
  color: var(--a-ink-2);
  cursor: pointer;
  transition: background 0.14s, border-color 0.14s, color 0.14s;
}
.btn-ghost:hover { background: var(--a-bg-subtle); border-color: var(--a-line-strong); color: var(--a-ink); }

.btn-dark:hover:not(:disabled) { background: #2a2a2f; }
.btn-dark:disabled { opacity: 0.35; cursor: not-allowed; }

/* ══════ 错误提示 ══════ */
.err-note {
  padding: 10px 14px;
  margin-bottom: 16px;
  border-radius: var(--radius-control);
  background: var(--a-danger-soft);
  box-shadow: inset 0 0 0 1px var(--a-danger-line);
  font-size: 12.5px;
  color: var(--a-danger);
}

/* ══════ Tab ══════ */
.tabs {
  display: flex;
  align-items: center;
  gap: 2px;
  margin-bottom: 16px;
  padding-bottom: 1px;
  border-bottom: 1px solid var(--a-line);
}
.tab {
  position: relative;
  height: 34px;
  padding: 0 13px;
  border-radius: var(--radius-small) 7px 0 0;
  font-size: 13px;
  font-weight: 450;
  color: var(--a-ink-3);
  cursor: pointer;
  transition: color 0.14s, background 0.14s;
}
.tab:hover { color: var(--a-ink); background: var(--a-bg-subtle); }
.tab.is-active {
  color: var(--a-ink);
  font-weight: 500;
}
.tab.is-active::after {
  content: '';
  position: absolute;
  left: 8px;
  right: 8px;
  bottom: -1px;
  height: 2px;
  border-radius: 2px 2px 0 0;
  background: var(--a-primary);
}

/* ══════ 面板（大卡片）══════ */
.panel {
  background: var(--a-surface);
  border: 1px solid var(--a-line);
  border-radius: var(--radius-card);
  overflow: hidden;
}
.panel-head {
  padding: 22px 24px 18px;
}
.panel-title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  letter-spacing: -0.2px;
  color: var(--a-ink);
}
.panel-desc {
  margin: 6px 0 0;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--a-ink-3);
}

.panel-body {
  padding: 0 24px 8px;
}

/* ══════ 字段（细线分隔）══════ */
.field {
  padding: 18px 0;
  border-top: 1px solid var(--a-line-faint);
}
.field.is-disabled { opacity: 0.5; }

.field-row {
  display: flex;
  align-items: center;
  gap: 24px;
}
.field-main { flex: 1; min-width: 0; }
.field-col { display: flex; flex-direction: column; gap: 7px; }

.field-label {
  display: block;
  font-size: 13px;
  font-weight: 500;
  line-height: 1.5;
  color: var(--a-ink);
}
.field-hint {
  margin: 5px 0 0;
  font-size: 12px;
  line-height: 1.7;
  color: var(--a-ink-4);
}
.field-col .field-hint { margin: 0; }

/* ══════ 输入框（Codex 风：全宽 + 单位后缀）══════ */
.input-line {
  display: flex;
  align-items: center;
  width: 100%;
  max-width: 260px;
  height: 34px;
  margin-top: 3px;
  border: 1px solid var(--a-line);
  border-radius: var(--radius-control);
  background: var(--a-surface);
  transition: border-color 0.14s, box-shadow 0.14s;
}
.input-line:hover { border-color: var(--a-line-strong); }
.input-line:focus-within {
  border-color: var(--a-ink-4);
  box-shadow: 0 0 0 3px rgba(24, 24, 27, 0.05);
}
.input {
  flex: 1;
  min-width: 0;
  height: 100%;
  padding: 0 4px 0 11px;
  border: none;
  background: transparent;
  font-size: 13px;
  color: var(--a-ink);
  font-variant-numeric: tabular-nums;
  outline: none;
}
.input::-webkit-outer-spin-button,
.input::-webkit-inner-spin-button { -webkit-appearance: none; margin: 0; }
.input[type='number'] { -moz-appearance: textfield; appearance: textfield; }
.input:disabled { color: var(--a-ink-4); cursor: not-allowed; }
.input-suffix {
  flex: none;
  padding: 0 11px 0 4px;
  font-size: 11.5px;
  color: var(--a-ink-4);
  white-space: nowrap;
}

.select {
  width: 100%;
  max-width: 260px;
  height: 34px;
  margin-top: 3px;
  padding: 0 30px 0 11px;
  border: 1px solid var(--a-line);
  border-radius: var(--radius-control);
  background: var(--a-surface);
  font-size: 13px;
  color: var(--a-ink);
  cursor: pointer;
  appearance: none;
  outline: none;
  background-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='12' height='12' viewBox='0 0 24 24' fill='none' stroke='%23a6a8b0' stroke-width='2.2' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='m6 9 6 6 6-6'/%3E%3C/svg%3E");
  background-repeat: no-repeat;
  background-position: right 11px center;
  transition: border-color 0.14s;
}
.select:hover { border-color: var(--a-line-strong); }
.select:focus { border-color: var(--a-ink-4); }

/* ══════ 开关 ══════ */
.sw {
  flex: none;
  position: relative;
  display: inline-flex;
  cursor: pointer;
}
.sw input { position: absolute; opacity: 0; width: 0; height: 0; }
.sw-track {
  display: block;
  width: 40px;
  height: 23px;
  border-radius: var(--radius-pill);
  background: #e4e4e7;
  transition: background var(--dur) var(--ease-standard);
}
.sw-thumb {
  display: block;
  width: 19px;
  height: 19px;
  margin: 2px;
  border-radius: var(--radius-pill);
  background: #fff;
  box-shadow: 0 1px 2px rgba(16, 18, 24, 0.18);
  transition: transform var(--dur) var(--ease-standard);
}
.sw:hover .sw-track { background: #d4d4d8; }
.sw input:checked + .sw-track { background: var(--switch-on); }
.sw input:checked + .sw-track .sw-thumb { transform: translateX(17px); }
.sw input:focus-visible + .sw-track { outline: 2px solid var(--a-accent); outline-offset: 2px; }

/* ══════ 骨架屏 ══════ */
.sk {
  border-radius: var(--radius-small);
  background: var(--bg-muted);
}

/* ══════ 底部说明 ══════ */
.foot-note {
  margin: 16px 0 0;
  font-size: 11.5px;
  line-height: 1.7;
  color: var(--a-ink-4);
}

/* ══════ 响应式 ══════ */
@media (max-width: 640px) {
  .page-bar { flex-direction: column; align-items: flex-start; gap: 12px; }
  .panel-head, .panel-body { padding-left: 16px; padding-right: 16px; }
  .field-row { gap: 14px; }
  .tabs { overflow-x: auto; }
  .tab { white-space: nowrap; }
}

@media (prefers-reduced-motion: reduce) {
  .sw-track, .sw-thumb, .input-line, .select, .tab, .btn-dark, .btn-ghost { transition: none !important; }
  .sk { animation: none; }
}
</style>