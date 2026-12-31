<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { adminApi, setAdminToken, type AdminLoginResult } from '../../api/admin'
import BrandLogo from '../../components/BrandLogo.vue'

const router = useRouter()
const route = useRoute()

const username = ref('')
const password = ref('')
const loading = ref(false)
const error = ref('')
const step = ref<1 | 2 | 3>(1)
const challengeId = ref('')
const totpCode = ref('')
const recoveryCode = ref('')
const useRecovery = ref(false)
const totpInput = ref<HTMLInputElement | null>(null)
const usernameInput = ref<HTMLInputElement | null>(null)
const passwordInput = ref<HTMLInputElement | null>(null)

onMounted(() => {
  document.title = '登录 Neptune'
})

function next() {
  error.value = ''
  if (!username.value.trim()) {
    error.value = '请输入账号'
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
    const res = await adminApi.post<AdminLoginResult>('/auth/login', {
      username: username.value.trim(),
      password: password.value,
    })
    if ((res as any).need_2fa && (res as any).challenge_id) {
      challengeId.value = (res as any).challenge_id
      step.value = 3
      requestAnimationFrame(() => totpInput.value?.focus())
      return
    }
    if ((res as any).need_2fa_setup) {
      error.value = '管理员账号尚未绑定二次验证，请先完成绑定'
      return
    }
    setAdminToken(res.token)

    const redirect = (route.query.redirect as string) || '/admin_panel/dashboard'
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
    const res = await adminApi.post<any>('/auth/login/2fa', {
      challenge_id: challengeId.value,
      code: useRecovery.value ? undefined : totpCode.value.trim(),
      recovery_code: useRecovery.value ? recoveryCode.value.trim() : undefined,
    })
    setAdminToken(res.token)
    const redirect = (route.query.redirect as string) || '/admin_panel/dashboard'
    router.replace(redirect)
  } catch (e: any) {
    error.value = e?.message || '验证失败'
    totpCode.value = ''
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <div class="login-card">
      <div class="logo">
        <BrandLogo :size="42" label="Neptune" />
      </div>

      <h1 class="title">{{ step === 1 ? '登录 Neptune' : step === 2 ? '请输入密码' : '二次验证' }}</h1>

      <p v-if="step === 1" class="subtitle">Neptune · 内部系统</p>

      <div v-else class="user-pill">
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
          <circle cx="12" cy="8" r="4" />
          <path d="M4 21v-2a6 6 0 0 1 6-6h4a6 6 0 0 1 6 6v2" />
        </svg>
        <span>{{ username }}</span>
      </div>

      <form class="form" @submit.prevent="step === 1 ? next() : step === 2 ? submit() : submit2fa()">
        <div v-if="step === 3" class="a-field">
          <svg class="field-icon" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
            <rect x="5" y="2" width="14" height="20" rx="2" />
            <path d="M9 6h6M9 10h6M9 14h2M9 18h4" />
          </svg>
          <input
            v-if="!useRecovery"
            ref="totpInput"
            v-model="totpCode"
            class="a-input"
            inputmode="numeric"
            maxlength="6"
            placeholder="6 位验证码"
            autocomplete="one-time-code"
            @input="error = ''"
          />
          <input
            v-else
            v-model="recoveryCode"
            class="a-input"
            placeholder="恢复码（10 位）"
            autocomplete="off"
            @input="error = ''"
          />
        </div>

        <div v-if="step !== 3" class="a-field">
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
            class="a-input"
            placeholder="请输入账号"
            autocomplete="username"
            autofocus
            @input="error = ''"
          />
          <input
            v-else
            ref="passwordInput"
            v-model="password"
            class="a-input"
            type="password"
            placeholder="请输入登录密码"
            autocomplete="current-password"
            @input="error = ''"
          />
        </div>

        <p v-if="error" class="error" role="alert" aria-live="assertive">{{ error }}</p>

        <button class="submit" type="submit" :disabled="loading">
          {{ loading ? '登录中…' : step === 1 ? '下一步' : step === 2 ? '登录' : '验证并登录' }}
        </button>

        <div v-if="step === 3" class="back-row">
          <button class="back" type="button" @click="useRecovery = !useRecovery; error = ''">
            {{ useRecovery ? '改用 6 位验证码' : '使用恢复码' }}
          </button>
        </div>

        <div v-if="step === 2" class="back-row">
          <button class="back" type="button" @click="back">返回修改账号</button>
        </div>
      </form>

      <p v-if="step === 1" class="hint">仅限授权人员使用，请勿泄露访问地址。</p>
    </div>

    <div class="footer">
      <span>Neptune 内部系统</span>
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

.login-card {
  width: 400px;
  padding: 36px 32px 32px;
  background: var(--bg-container);
  border: 1px solid var(--border-card);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-login-card);
  text-align: center;
}

.logo {
  display: flex;
  justify-content: center;
  margin-bottom: 12px;
}

.title {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
  line-height: 27px;
  color: var(--text-primary);
  letter-spacing: -0.2px;
}

.subtitle {
  margin: 4px 0 0;
  font-size: 13px;
  font-weight: 400;
  color: var(--text-tertiary);
}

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

.form {
  display: flex;
  flex-direction: column;
  gap: 16px;
  margin-top: 24px;
}

.a-field {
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

.a-input {
  width: 100%;
  height: 40px;
  padding: 0 12px 0 36px;
  /* 常驻浅灰描边：白底卡片上也看得见输入框边界 */
  border: 1px solid var(--border-strong, #d4d4d8);
  border-radius: var(--radius-control);
  background: var(--surface, #fff);
  font-size: 14px;
  color: var(--text-primary);
  outline: none;
  box-shadow: 0 1px 1px rgba(0, 0, 0, 0.02);
  transition: border-color 0.12s ease, box-shadow 0.12s ease;
}

.a-input::placeholder {
  color: var(--ink-4, #b0b0b0);
}

.a-input:hover {
  border-color: #c2c2c9;
}

.a-input:focus {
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
