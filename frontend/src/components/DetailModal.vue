<script setup lang="ts">
import { onBeforeUnmount, onMounted } from 'vue'

/**
 * 通用「查看详情」弹窗（新增总代理风格），长文本自动换行、不裁切。
 * 用法：<DetailModal v-model="show" title="操作说明" :text="row.detail" />
 * 需要自定义内容时使用默认插槽。
 */
const props = withDefaults(defineProps<{
  modelValue: boolean
  title?: string
  eyebrow?: string
  subtitle?: string
  text?: string
  sectionTitle?: string
  sectionDesc?: string
}>(), {
  title: '查看详情',
  eyebrow: 'SUPER ADMIN · DETAIL',
  subtitle: '',
  text: '',
  sectionTitle: '完整内容',
  sectionDesc: '',
})

const emit = defineEmits<{ (e: 'update:modelValue', v: boolean): void }>()

function close() {
  emit('update:modelValue', false)
}

function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape' && props.modelValue) close()
}

onMounted(() => window.addEventListener('keydown', onKeydown))
onBeforeUnmount(() => window.removeEventListener('keydown', onKeydown))
</script>

<template>
  <Teleport to="body">
    <Transition name="dm-fade">
      <div v-if="modelValue" class="uc-mask">
        <section class="uc-modal" role="dialog" aria-modal="true" aria-labelledby="dm-title">
          <header class="uc-head">
            <div class="uc-mark" aria-hidden="true">
              <svg width="21" height="21" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
                <path d="M14 2v6h6" /><path d="M8 13h8" /><path d="M8 17h8" />
              </svg>
            </div>
            <div class="uc-heading">
              <span class="uc-eyebrow">{{ eyebrow }}</span>
              <h3 id="dm-title">{{ title }}</h3>
              <p v-if="subtitle">{{ subtitle }}</p>
            </div>
            <button class="uc-close" type="button" aria-label="关闭" @click="close">×</button>
          </header>

          <div class="uc-body">
            <section class="uc-section">
              <div class="uc-sec-head">
                <span class="uc-sec-idx">01</span>
                <div>
                  <h4>{{ sectionTitle }}</h4>
                  <p v-if="sectionDesc">{{ sectionDesc }}</p>
                </div>
              </div>
              <div class="dm-text"><slot>{{ text }}</slot></div>
            </section>
          </div>

          <footer class="uc-foot">
            <button class="uc-btn" type="button" @click="close">关闭</button>
          </footer>
        </section>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
/* ══ 弹窗：与「新增总代理 / 用户权益」同一套视觉语言 ══ */
.uc-mask {
  position: fixed;
  inset: 0;
  z-index: 60;
  display: grid;
  place-items: center;
  padding: 20px;
  padding: max(12px, env(safe-area-inset-top)) max(12px, env(safe-area-inset-right)) max(12px, env(safe-area-inset-bottom)) max(12px, env(safe-area-inset-left));
  overflow-y: auto;
  background: rgba(15, 23, 42, .48);
  backdrop-filter: blur(5px);
}
.uc-modal {
  width: min(680px, calc(100vw - 32px));
  max-width: 680px;
  max-height: calc(100vh - 40px);
  max-height: calc(100dvh - 24px);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  border-radius: 18px;
  background: var(--bg-container);
  border: 1px solid color-mix(in srgb, var(--border) 72%, transparent);
  box-shadow: 0 28px 90px rgba(15, 23, 42, .25);
}
.uc-head {
  display: flex;
  align-items: center;
  gap: 14px;
  flex: none;
  padding: 21px 25px;
  border-bottom: 1px solid var(--border-subtle);
  background: linear-gradient(115deg, var(--bg-container), color-mix(in srgb, var(--primary) 5%, var(--bg-container)));
}
.uc-mark {
  display: grid;
  flex: none;
  width: 46px;
  height: 46px;
  place-items: center;
  border: 1px solid color-mix(in srgb, var(--primary) 18%, var(--border));
  border-radius: 14px;
  background: color-mix(in srgb, var(--primary) 9%, var(--bg-container));
  color: var(--primary);
}
.uc-heading { min-width: 0; }
.uc-eyebrow { color: var(--text-tertiary); font: 650 9px/1.4 var(--font-mono, monospace); letter-spacing: .12em; }
.uc-heading h3 { margin: 3px 0 2px; color: var(--text-primary); font-size: 19px; font-weight: 650; letter-spacing: -.25px; }
.uc-heading p { margin: 0; color: var(--text-tertiary); font-size: 11.5px; }
.uc-close {
  display: grid;
  flex: none;
  width: 30px;
  height: 30px;
  margin-left: auto;
  place-items: center;
  border: 1px solid var(--border-subtle);
  border-radius: 9px;
  background: transparent;
  color: var(--text-tertiary);
  font-size: 21px;
  line-height: 1;
  cursor: pointer;
}
.uc-close:hover { background: var(--bg-layout); color: var(--text-primary); }
.uc-body {
  flex: 1 1 auto;
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 21px 25px 18px;
  overflow-y: auto;
}
.uc-section { min-width: 0; padding: 14px 16px; border: 1px solid var(--border-subtle); border-radius: 12px; background: var(--bg-container); }
.uc-sec-head { display: flex; align-items: center; gap: 10px; margin-bottom: 12px; }
.uc-sec-idx {
  display: grid;
  flex: none;
  width: 27px;
  height: 27px;
  place-items: center;
  border-radius: 8px;
  background: var(--bg-layout);
  color: var(--text-secondary);
  font: 650 10px var(--font-mono, monospace);
}
.uc-sec-head h4 { margin: 0; color: var(--text-primary); font-size: 13px; font-weight: 650; }
.uc-sec-head p { margin: 3px 0 0; color: var(--text-tertiary); font-size: 10.5px; }
.uc-foot { display: flex; justify-content: flex-end; gap: 8px; flex: none; padding: 13px 25px 17px; border-top: 1px solid var(--border-subtle); }
.uc-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-height: 36px;
  padding: 0 14px;
  border: 1px solid var(--border);
  border-radius: 9px;
  background: var(--bg-container);
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
}
.uc-btn:hover { background: var(--bg-layout); color: var(--text-primary); }

/* 完整内容：自动换行，长路径 / 英文串也不会被裁 */
.dm-text {
  white-space: pre-wrap;
  word-break: break-word;
  overflow-wrap: anywhere;
  color: var(--text-primary);
  font-size: 13px;
  line-height: 1.75;
}

.dm-fade-enter-active, .dm-fade-leave-active { transition: opacity .16s ease; }
.dm-fade-enter-from, .dm-fade-leave-to { opacity: 0; }

@media (max-width: 640px) {
  .uc-mask { padding: 12px; }
  .uc-head { padding: 16px 18px; gap: 12px; }
  .uc-body { padding: 16px 18px 14px; }
  .uc-foot { padding: 12px 18px 14px; }
}
</style>
