<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api, setToken } from '../api'
import { validateAdminPassword } from '../utils/passwordPolicy'
import BrandLogo from '../components/BrandLogo.vue'
import QRCode from 'qrcode'

const router = useRouter()
const route = useRoute()

const username = ref('')
const password = ref('')
const initialPassword = ref('')
const newPassword = ref('')
const confirmPassword = ref('')
const loading = ref(false)
const error = ref('')
const step = ref<1 | 2 | 3 | 4 | 5>(1)
const challengeId = ref('')
const totpCode = ref('')
const recoveryCode = ref('')
const useRecovery = ref(false)
const usernameInput = ref<HTMLInputElement | null>(null)
const passwordInput = ref<HTMLInputElement | null>(null)
const totpInput = ref<HTMLInputElement | null>(null)
const setupToken = ref('')
const setupSecret = ref('')
const qrDataUrl = ref('')
const setupUri = ref('')
const setupCode = ref('')
const recoveryCodes = ref<string[]>([])
const setupInput = ref<HTMLInputElement | null>(null)

function next() {
  error.value = ''
  if (!username.value.trim()) {
    error.value = '请输入代理用户名'
    return
  }
  step.value = 2
  requestAnimationFrame(() => passwordInput.value?.focus())
}

function back() {
  step.value = 1
  error.value = ''
  requestAnimationFrame(() => usernameInput.value?.focus())
}

async function submit() {
  error.value = ''
  if (!password.value) {
    error.value = '请输入登录密码'
    return
  }
  loading.value = true
  try {
    const res = await api.post<{
      ok: boolean
      token?: string
      expires_in?: number
      must_change_password?: boolean
      need_2fa?: boolean
      need_2fa_setup?: boolean
      challenge_id?: string
      setup_token?: string
    }>('/api/v1/agent/login', {
      username: username.value.trim(),
      password: password.value,
    })
    if (res.need_2fa && res.challenge_id) {
      challengeId.value = res.challenge_id
      totpCode.value = ''
      recoveryCode.value = ''
      useRecovery.value = false
      step.value = 4
      requestAnimationFrame(() => totpInput.value?.focus())
      return
    }
    if (res.need_2fa_setup) {
      setupToken.value = res.setup_token || ''
      setupSecret.value = (res as any).secret || ''
      setupUri.value = (res as any).otpauth_uri || ''
      setupCode.value = ''
      qrDataUrl.value = ''
      if (setupUri.value) {
        QRCode.toDataURL(setupUri.value, { width: 200, margin: 1 })
          .then((url: string) => { qrDataUrl.value = url })
          .catch(() => { qrDataUrl.value = '' })
      }
      recoveryCodes.value = []
      step.value = 5
      requestAnimationFrame(() => setupInput.value?.focus())
      return
    }
    setToken(res.token!)
    if (res.must_change_password) {
      initialPassword.value = password.value
      newPassword.value = ''
      confirmPassword.value = ''
      password.value = ''
      step.value = 3
      return
    }
    const redirect = (route.query.redirect as string) || '/dashboard'
    router.replace(redirect)
  } catch (e: any) {
    error.value = e?.message || '登录失败'
    password.value = ''
    passwordInput.value?.focus()
  } finally {
    loading.value = false
  }
}

async function submit2fa() {
  error.value = ''
  if (!useRecovery.value && totpCode.value.trim().replace(/\D/g, '').length !== 6) {
    error.value = '请输入 6 位验证码'
    return
  }
  if (useRecovery.value && !recoveryCode.value.trim()) {
    error.value = '请输入恢复码'
    return
  }
  loading.value = true
  try {
    const res = await api.post<{
      ok: boolean
      token?: string
      expires_in?: number
      must_change_password?: boolean
    }>('/api/v1/agent/login/2fa', {
      challenge_id: challengeId.value,
      code: useRecovery.value ? undefined : totpCode.value.trim(),
      recovery_code: useRecovery.value ? recoveryCode.value.trim() : undefined,
    })
    setToken(res.token!)
    if (res.must_change_password) {
      initialPassword.value = password.value
      newPassword.value = ''
      confirmPassword.value = ''
      step.value = 3
      return
    }
    const redirect = (route.query.redirect as string) || '/dashboard'
    router.replace(redirect)
  } catch (e: any) {
    error.value = e?.message || '验证失败'
    totpCode.value = ''
  } finally {
    loading.value = false
  }
}

async function submitSetup() {
  error.value = ''
  if (setupCode.value.trim().replace(/\D/g, '').length !== 6) {
    error.value = '请输入 6 位验证码'
    return
  }
  loading.value = true
  try {
    const res = await api.post<{ ok: boolean; recovery_codes: string[] }>(
      '/api/v1/security/2fa/enable',
      { setup_token: setupToken.value, code: setupCode.value.trim() },
    )
    recoveryCodes.value = res.recovery_codes || []
    setupCode.value = ''
  } catch (e: any) {
    error.value = e?.message || '绑定失败'
  } finally {
    loading.value = false
  }
}

async function finishSetup() {
  recoveryCodes.value = []
  step.value = 2
  await submit()
}

async function changeInitialPassword() {
  error.value = ''
  const weak = validateAdminPassword(newPassword.value, username.value.trim())
  if (weak) {
    error.value = weak
    return
  }
  if (newPassword.value === initialPassword.value) {
    error.value = '新密码需与初始密码不同'
    return
  }
  if (newPassword.value !== confirmPassword.value) {
    error.value = '两次输入的新密码不一致'
    return
  }
  loading.value = true
  try {
    await api.post('/api/v1/agent/password', {
      old_password: initialPassword.value,
      new_password: newPassword.value,
    })
    initialPassword.value = ''
    const redirect = (route.query.redirect as string) || '/dashboard'
    router.replace(redirect)
  } catch (e: any) {
    error.value = e?.message || '密码修改失败'
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <div class="login-card">
      <!-- Logo：共享 BrandLogo 组件（Vento 官方 SVG 路径） -->
      <div class="logo">
        <BrandLogo :size="42" label="Neptune" />
      </div>

      <h1 class="title">{{ step === 1 ? '登录 Neptune' : step === 2 ? '请输入密码' : step === 4 ? '二次验证' : step === 5 ? '绑定二次验证' : '首次登录，请修改密码' }}</h1>

      <!-- 副标题：仅第一步显示 -->
      <p v-if="step === 1" class="subtitle">Neptune · 卡密代理门户</p>

      <!-- 已选用户胶囊：仅第二步显示 -->
      <div v-else class="user-pill">
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
          <circle cx="12" cy="8" r="4" />
          <path d="M4 21v-2a6 6 0 0 1 6-6h4a6 6 0 0 1 6 6v2" />
        </svg>
        <span>{{ username }}</span>
      </div>

      <form class="form" @submit.prevent="step === 1 ? next() : step === 2 ? submit() : step === 4 ? submit2fa() : step === 5 ? submitSetup() : changeInitialPassword()">
        <template v-if="step === 5">
          <div v-if="!recoveryCodes.length" class="bind-box">
            <p class="bind-hint">
              {{ qrDataUrl
                ? '请用 Microsoft Authenticator / Google Authenticator 扫描二维码，或手动输入下面的密钥，然后输入显示的 6 位验证码完成绑定。'
                : '请用 Microsoft Authenticator / Google Authenticator 手动输入下面的密钥，然后输入显示的 6 位验证码完成绑定。' }}
            </p>
            <div v-if="qrDataUrl" class="qr-wrap">
              <img :src="qrDataUrl" alt="二次认证二维码" width="200" height="200" style="border-radius:8px;background:#fff;padding:6px" />
            </div>
            <div class="bind-row">
              <label class="bind-label">手动密钥</label>
              <p class="bind-hint bind-code">{{ setupSecret }}</p>
            </div>
            <div v-if="!qrDataUrl" class="bind-row">
              <label class="bind-label">otpauth 链接</label>
              <p class="bind-hint bind-code">{{ setupUri }}</p>
            </div>
            <div class="bind-row">
              <label class="bind-label">6 位验证码</label>
              <input
                ref="setupInput"
                v-model="setupCode"
                class="field-input bind-input"
                inputmode="numeric"
                maxlength="6"
                placeholder="输入 6 位验证码"
                autocomplete="one-time-code"
                @input="error = ''"
              />
            </div>
          </div>
          <div v-else class="bind-box">
            <p class="bind-hint">绑定成功。以下是 10 个一次性恢复码，请立即保存（关闭后不再显示）。</p>
            <div class="recovery-grid" role="list" aria-label="一次性恢复码">
              <div v-for="(c, i) in recoveryCodes" :key="c" class="recovery-code" role="listitem">{{ c }}</div>
            </div>
          </div>
          <p v-if="error" class="error" role="alert" aria-live="assertive">{{ error }}</p>
          <button v-if="!recoveryCodes.length" class="submit" type="submit" :disabled="loading">
            {{ loading ? '绑定中…' : '完成绑定' }}
          </button>
          <button v-else class="submit" type="button" @click="finishSetup">我已保存，继续登录</button>
        </template>

        <div v-if="step === 4" class="field">
          <svg class="field-icon" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
            <rect x="5" y="2" width="14" height="20" rx="2" />
            <path d="M9 6h6M9 10h6M9 14h2M9 18h4" />
          </svg>
          <input
            v-if="!useRecovery"
            ref="totpInput"
            v-model="totpCode"
            class="field-input totp-input"
            inputmode="numeric"
            maxlength="6"
            placeholder="6 位验证码"
            autocomplete="one-time-code"
            @input="error = ''"
          />
          <input
            v-else
            v-model="recoveryCode"
            class="field-input"
            placeholder="恢复码（10 位）"
            autocomplete="off"
            @input="error = ''"
          />
        </div>

        <p v-if="step === 4 && error" class="error" role="alert" aria-live="assertive">{{ error }}</p>

        <button v-if="step === 4" class="submit" type="submit" :disabled="loading">
          {{ loading ? '验证中…' : '验证并登录' }}
        </button>
        <div v-if="step === 4" class="back-row">
          <button class="back" type="button" @click="useRecovery = !useRecovery; error = ''">
            {{ useRecovery ? '改用 6 位验证码' : '使用恢复码' }}
          </button>
        </div>

        <!-- 常规三步（1/2/3）里原有的字段 -->
        <template v-if="step !== 4 && step !== 5">
        <div class="field">
          <svg class="field-icon" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
            <circle v-if="step === 1" cx="12" cy="8" r="4" />
            <path v-if="step === 1" d="M4 21v-2a6 6 0 0 1 6-6h4a6 6 0 0 1 6 6v2" />
            <template v-else>
              <rect x="4" y="10" width="16" height="11" rx="2" />
              <path d="M8 10V7a4 4 0 1 1 8 0v3" />
            </template>
          </svg>
          <input
            v-if="step === 1"
            ref="usernameInput"
            v-model="username"
            class="field-input"
            placeholder="请输入代理用户名"
            autocomplete="username"
            autofocus
            @input="error = ''"
          />
          <input
            v-else-if="step === 2"
            ref="passwordInput"
            v-model="password"
            class="field-input"
            type="password"
            placeholder="请输入登录密码"
            autocomplete="current-password"
            @input="error = ''"
          />
          <input
            v-else
            v-model="newPassword"
            class="field-input"
            type="password"
            placeholder="请输入新密码（至少 12 位，含大小写字母、数字、符号）"
            autocomplete="new-password"
            @input="error = ''"
          />
        </div>

        <div v-if="step === 3" class="field">
          <svg class="field-icon" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
            <rect x="4" y="10" width="16" height="11" rx="2" />
            <path d="M8 10V7a4 4 0 1 1 8 0v3" />
          </svg>
          <input
            v-model="confirmPassword"
            class="field-input"
            type="password"
            placeholder="请再次输入新密码"
            autocomplete="new-password"
            @input="error = ''"
          />
        </div>

        <p v-if="error" class="error" role="alert" aria-live="assertive">{{ error }}</p>

        <button class="submit" type="submit" :disabled="loading">
          {{ loading ? (step === 3 ? '保存中…' : '登录中…') : step === 1 ? '下一步' : step === 2 ? '登录' : '确认并继续' }}
        </button>

        <div v-if="step === 2" class="back-row">
          <button class="back" type="button" @click="back">返回修改用户名</button>
        </div>
        </template>
      </form>

      <!-- 底部提示：仅第一步显示 -->
      <p v-if="step === 1" class="hint">还没有代理账号？请联系平台管理员开通。</p>
    </div>

    <div class="footer">
      <span>Neptune 卡密代理门户</span>
      <span>数据与安全</span>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  min-height: 100vh;
  min-height: 100dvh;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  background: var(--bg-layout);
  position: relative;
}

/* 实测：400×338，padding 36/32/32，radius 12，5 层阴影 */
.login-card {
  width: 400px;
  padding: 36px 32px 32px;
  background: var(--bg-container);
  border: 1px solid var(--border-card);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-login-card);
  text-align: center;
}

/* 实测：42×42 */
.logo {
  display: flex;
  justify-content: center;
  margin-bottom: 12px;
}

/* 实测：20px / 600 / lh 27 */
.title {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
  line-height: 27px;
  color: var(--text-primary);
  letter-spacing: -0.2px;
}

/* 实测：13px / 400 / #8a8a8a */
.subtitle {
  margin: 4px 0 0;
  font-size: 13px;
  font-weight: 400;
  color: var(--text-tertiary);
}

/* 第二步的用户胶囊 */
.user-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 12px;
  margin-top: 8px;
  border: 1px solid var(--border);
  border-radius: var(--radius-chip);
  font-size: var(--fs-caption);
  color: var(--text-secondary);
}

/* 实测（按外层容器坐标）：副标题底 473 → 输入框顶 497 = 24px；
   输入框底 537 → 按钮顶 553 = 16px */
.form {
  display: flex;
  flex-direction: column;
  gap: 16px;
  margin-top: 24px;
}

.field {
  position: relative;
  display: flex;
  align-items: center;
}

.field-icon {
  position: absolute;
  left: 12px;
  top: 50%;
  transform: translateY(-50%);
  color: var(--text-tertiary);
  pointer-events: none;
}

/* 绑定二次验证：纵向排版（此前误用横向 flex 容器导致内容挤在一行） */
.bind-box {
  display: flex;
  flex-direction: column;
  gap: 10px;
  width: 100%;
  text-align: left;
}

.bind-row {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.bind-label {
  font-size: 12.5px;
  color: var(--text-secondary);
}

.bind-hint {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--text-tertiary);
}

.bind-code {
  word-break: break-all;
  user-select: all;
}

.recovery-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  width: 100%;
  user-select: all;
}

.recovery-code {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 36px;
  padding: 6px 8px;
  border: 1px solid var(--border-strong, #d4d4d8);
  border-radius: 8px;
  background: var(--surface, #fff);
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 13px;
  letter-spacing: 0.04em;
  color: var(--text-primary);
  word-break: break-all;
}

.qr-wrap {
  display: flex;
  justify-content: center;
}

.bind-input {
  padding-left: 12px;
}

/* 实测：外层容器 334px 宽，按钮同宽 40px 高 */
.field-input {
  width: 100%;
  height: 40px;
  padding: 0 12px 0 36px;
  border: 1px solid var(--border);
  border-radius: var(--radius-control);
  background: var(--bg-container);
  font-size: 14px;
  color: var(--text-primary);
  outline: none;
  transition: border-color 0.12s ease, box-shadow 0.12s ease;
}

.field-input::placeholder {
  color: var(--text-tertiary);
}

.field-input:focus {
  border-color: var(--text-secondary);
  box-shadow: 0 0 0 3px var(--focus-halo-neutral);
}

.error {
  margin: 0;
  text-align: left;
  font-size: 12px;
  color: var(--danger-text-strong);
  line-height: 1.5;
}

/* 实测：40px 高，radius 8，bg #222，color #f8f8f8，14px/500 */
.submit {
  width: 100%;
  height: 40px;
  cursor: pointer;
  border-radius: var(--radius-control);
  background: var(--primary);
  color: var(--btn-primary-text);
  font-size: 14px;
  font-weight: 500;
  transition: background 0.12s ease;
}

.submit:hover:not(:disabled) {
  background: var(--primary-hover);
}

.submit:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

/* 返回修改用户名 */
.back-row {
  display: flex;
  justify-content: center;
}

.back {
  cursor: pointer;
  font-size: 12.5px;
  color: var(--text-tertiary);
  text-decoration: underline;
  text-underline-offset: 3px;
}

.back:hover {
  color: var(--text-primary);
}

/* 实测：12px / #8a8a8a，与按钮间距 24px（Vento: 按钮底 593 → 提示顶 617） */
.hint {
  margin: 24px 0 0;
  font-size: 12px;
  color: var(--text-tertiary);
  line-height: 1.6;
}

.footer {
  position: absolute;
  bottom: 20px;
  left: 24px;
  right: 24px;
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: var(--text-tertiary);
}
/* ── 窄屏：卡片铺满，去掉固定 400px ─────────────────────────── */
@media (max-width: 480px) {
  .login-page {
    padding: max(16px, env(safe-area-inset-top)) var(--space-3) max(16px, env(safe-area-inset-bottom));
  }

  .login-card {
    width: 100%;
    max-width: 400px;
    padding: 28px 20px 24px;
    border-radius: var(--radius-card);
  }

  .title {
    font-size: 18px;
    line-height: 25px;
  }

  .form {
    gap: 14px;
    margin-top: 20px;
  }

  .hint {
    margin-top: 20px;
    font-size: 11.5px;
  }

  .footer {
    position: static;
    margin-top: 24px;
    font-size: 11px;
    gap: var(--space-2);
    flex-wrap: wrap;
    justify-content: center;
  }
}

/* ── 极窄：footer 纵向排列避免挤压 ─────────────────────────── */
@media (max-width: 360px) {
  .login-card {
    padding: 24px 16px 20px;
  }

  .footer {
    flex-direction: column;
    align-items: center;
    gap: 2px;
  }
}
</style>
