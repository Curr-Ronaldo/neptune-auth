<script setup lang="ts">
/** 站内对话框宿主：挂在两个布局里各一份，全站共用同一个 dialogState */
import { nextTick, ref, watch } from 'vue'
import { dialogState, settle } from '../composables/useDialog'

const okBtn = ref<HTMLButtonElement | null>(null)

watch(
  () => dialogState.value.open,
  async (open) => {
    if (!open) return
    await nextTick()
    okBtn.value?.focus()
  },
)

function onKey(e: KeyboardEvent) {
  if (!dialogState.value.open) return
  if (e.key === 'Escape') {
    e.preventDefault()
    settle(false)
  } else if (e.key === 'Enter') {
    e.preventDefault()
    settle(true)
  }
}
</script>

<template>
  <Teleport to="body">
    <Transition name="dlg">
      <div
        v-if="dialogState.open"
        class="dlg-mask"
        role="dialog"
        aria-modal="true"
        @click.self="settle(false)"
        @keydown="onKey"
      >
        <div class="dlg" :class="{ 'is-danger': dialogState.danger }">
          <header class="dlg-head">
            <span class="dlg-icon" :class="{ 'is-danger': dialogState.danger }">
              <svg v-if="dialogState.danger" width="15" height="15" viewBox="0 0 24 24" fill="none"
                   stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M10.3 3.9 2.3 17.9A2 2 0 0 0 4 21h16a2 2 0 0 0 1.7-3.1l-8-14a2 2 0 0 0-3.4 0z" />
                <path d="M12 9v4M12 17h.01" />
              </svg>
              <svg v-else width="15" height="15" viewBox="0 0 24 24" fill="none"
                   stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <circle cx="12" cy="12" r="9" />
                <path d="M12 8h.01M11 12h1v4h1" />
              </svg>
            </span>
            <h3 class="dlg-title">{{ dialogState.title }}</h3>
          </header>

          <p class="dlg-body">{{ dialogState.message }}</p>

          <footer class="dlg-foot">
            <button
              v-if="dialogState.kind === 'confirm'"
              class="btn btn-outline btn-sm"
              @click="settle(false)"
            >{{ dialogState.cancelText }}</button>
            <button
              ref="okBtn"
              class="btn btn-sm"
              :class="dialogState.danger ? 'btn-danger' : 'btn-primary'"
              @click="settle(true)"
            >{{ dialogState.okText }}</button>
          </footer>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.dlg-mask {
  position: fixed;
  inset: 0;
  z-index: 2000;
  display: grid;
  place-items: center;
  background: rgba(24, 24, 27, 0.34);
  backdrop-filter: blur(2px);
}
.dlg {
  width: min(420px, 92vw);
  padding: 18px 20px 14px;
  border-radius: 14px;
  background: var(--bg-container);
  border: 1px solid var(--border);
  box-shadow: 0 24px 56px rgba(24, 24, 27, 0.24);
}
.dlg-head { display: flex; align-items: center; gap: 9px; }
.dlg-icon {
  width: 26px;
  height: 26px;
  flex: none;
  display: grid;
  place-items: center;
  border-radius: 8px;
  background: #eef4ff;
  color: #1d4ed8;
}
.dlg-icon.is-danger { background: #fdecea; color: #b3261e; }
.dlg-title { margin: 0; font-size: var(--fs-body); font-weight: 600; color: var(--text-primary); }
.dlg-body {
  margin: 12px 0 4px;
  font-size: var(--fs-caption);
  line-height: 1.75;
  color: var(--text-secondary);
  white-space: pre-line;
  word-break: break-word;
}
.dlg-foot { display: flex; justify-content: flex-end; gap: 8px; margin-top: 16px; }

.btn-danger { background: #dc2626; color: #fff; font-weight: 500; }
.btn-danger:hover:not(:disabled) { background: #b91c1c; }
.btn-danger:active:not(:disabled) { background: #991b1b; }

.dlg-enter-active, .dlg-leave-active { transition: opacity 0.16s ease; }
.dlg-enter-active .dlg, .dlg-leave-active .dlg { transition: transform 0.18s cubic-bezier(0.22, 0.61, 0.36, 1); }
.dlg-enter-from, .dlg-leave-to { opacity: 0; }
.dlg-enter-from .dlg, .dlg-leave-to .dlg { transform: translateY(8px) scale(0.98); }
</style>
