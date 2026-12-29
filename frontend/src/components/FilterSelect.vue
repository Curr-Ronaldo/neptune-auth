<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'

type SelectValue = string | number
interface SelectOption {
  label: string
  value: SelectValue
  disabled?: boolean
}

const props = withDefaults(defineProps<{
  modelValue: SelectValue
  options: SelectOption[]
  placeholder?: string
  disabled?: boolean
  ariaLabel?: string
}>(), {
  placeholder: '请选择',
  disabled: false,
  ariaLabel: '选择选项',
})
const emit = defineEmits<{
  'update:modelValue': [value: SelectValue]
  change: [value: SelectValue]
}>()

const root = ref<HTMLElement | null>(null)
const open = ref(false)
const activeIndex = ref(-1)
const selectedIndex = computed(() => props.options.findIndex(option => option.value === props.modelValue))
const selectedLabel = computed(() => props.options[selectedIndex.value]?.label ?? props.placeholder)
const listId = `filter-select-${Math.random().toString(36).slice(2, 9)}`

function showMenu() {
  if (props.disabled) return
  open.value = true
  activeIndex.value = selectedIndex.value >= 0 ? selectedIndex.value : 0
  nextTick(() => scrollActiveIntoView())
}
function toggleMenu() {
  if (open.value) open.value = false
  else showMenu()
}
function choose(option: SelectOption) {
  if (option.disabled) return
  emit('update:modelValue', option.value)
  emit('change', option.value)
  open.value = false
}
function scrollActiveIntoView() {
  root.value?.querySelector<HTMLElement>('[data-active="true"]')?.scrollIntoView({ block: 'nearest' })
}
function onKeydown(event: KeyboardEvent) {
  if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
    event.preventDefault()
    if (!open.value) {
      showMenu()
      return
    }
    const direction = event.key === 'ArrowDown' ? 1 : -1
    let index = activeIndex.value
    for (let i = 0; i < props.options.length; i += 1) {
      index = (index + direction + props.options.length) % props.options.length
      if (!props.options[index].disabled) break
    }
    activeIndex.value = index
    nextTick(scrollActiveIntoView)
  } else if ((event.key === 'Enter' || event.key === ' ') && open.value) {
    event.preventDefault()
    const option = props.options[activeIndex.value]
    if (option) choose(option)
  } else if (event.key === 'Escape' && open.value) {
    event.preventDefault()
    open.value = false
  } else if (event.key === 'Tab') {
    open.value = false
  }
}
function onOutside(event: PointerEvent) {
  if (event.target instanceof Node && !root.value?.contains(event.target)) open.value = false
}
onMounted(() => document.addEventListener('pointerdown', onOutside))
onBeforeUnmount(() => document.removeEventListener('pointerdown', onOutside))
</script>

<template>
  <div ref="root" class="filter-select" :class="{ 'is-open': open, 'is-disabled': disabled }" @keydown="onKeydown">
    <button
      type="button"
      class="filter-select-trigger"
      role="combobox"
      aria-haspopup="listbox"
      :aria-label="ariaLabel"
      :aria-expanded="open"
      :aria-controls="listId"
      :aria-activedescendant="open && activeIndex >= 0 ? `${listId}-${activeIndex}` : undefined"
      :disabled="disabled"
      @click="toggleMenu"
    >
      <span class="filter-select-value" :class="{ 'is-placeholder': selectedIndex < 0 }">{{ selectedLabel }}</span>
      <svg class="filter-select-chevron" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
        <path d="m6 9 6 6 6-6" />
      </svg>
    </button>
    <Transition name="filter-select-pop">
      <div v-if="open" :id="listId" class="filter-select-menu" role="listbox" :aria-label="ariaLabel">
        <button
          v-for="(option, index) in options"
          :id="`${listId}-${index}`"
          :key="`${typeof option.value}:${option.value}`"
          type="button"
          class="filter-select-option"
          :class="{ 'is-selected': option.value === modelValue, 'is-active': index === activeIndex, 'is-disabled': option.disabled }"
          :data-active="index === activeIndex"
          role="option"
          :aria-selected="option.value === modelValue"
          :disabled="option.disabled"
          tabindex="-1"
          @mouseenter="activeIndex = index"
          @click="choose(option)"
        >
          <span>{{ option.label }}</span>
          <svg v-if="option.value === modelValue" class="filter-select-check" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="m5 12 4 4L19 6" />
          </svg>
        </button>
      </div>
    </Transition>
  </div>
</template>

<style scoped>
.filter-select { position: relative; min-width: 0; color: var(--a-ink, var(--text-primary)); }
.filter-select-trigger {
  display: flex; align-items: center; justify-content: space-between; gap: 12px;
  width: 100%; min-width: 0; height: 36px; padding: 0 11px 0 12px;
  border: 1px solid var(--a-line, var(--border)); border-radius: var(--radius-control, 8px);
  background: var(--a-surface, var(--bg-container)); color: inherit; text-align: left;
  font: inherit; font-size: 12.5px; cursor: pointer;
  transition: border-color .14s ease, box-shadow .14s ease, background .14s ease;
}
.filter-select-trigger:hover { border-color: var(--a-line-strong, var(--border-strong)); background: var(--a-bg-subtle, var(--bg-layout)); }
.filter-select-trigger:focus-visible { outline: none; border-color: var(--focus-ring, #2563eb); box-shadow: 0 0 0 3px var(--focus-halo, rgba(37,99,235,.12)); }
.filter-select.is-open .filter-select-trigger { border-color: var(--a-line-strong, var(--border-strong)); box-shadow: 0 0 0 3px var(--focus-halo-neutral, rgba(0,0,0,.04)); }
.filter-select-value { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.filter-select-value.is-placeholder { color: var(--a-ink-2, var(--text-secondary)); }
.filter-select-chevron { flex: none; color: var(--a-ink-4, var(--text-tertiary)); transition: transform .16s ease, color .16s ease; }
.filter-select.is-open .filter-select-chevron { color: var(--a-ink-2, var(--text-secondary)); transform: rotate(180deg); }
.filter-select-menu {
  position: absolute; z-index: 80; top: calc(100% + 6px); left: 0; width: 100%; min-width: 176px;
  max-height: 256px; overflow: auto; padding: 5px; border: 1px solid var(--a-line, var(--border));
  border-radius: 9px; background: var(--a-surface, var(--bg-container)); box-shadow: 0 10px 28px rgba(24,24,27,.14);
  transform-origin: top center;
}
.filter-select-option {
  display: flex; align-items: center; justify-content: space-between; gap: 14px; width: 100%; min-height: 34px;
  padding: 0 9px; border: 0; border-radius: 6px; background: transparent; color: var(--a-ink-2, var(--text-secondary));
  text-align: left; font: inherit; font-size: 12.5px; cursor: pointer; transition: background .12s ease, color .12s ease;
}
.filter-select-option:hover, .filter-select-option.is-active { background: var(--a-bg-subtle, var(--bg-layout)); color: var(--a-ink, var(--text-primary)); }
.filter-select-option.is-selected { color: var(--a-ink, var(--text-primary)); font-weight: 550; }
.filter-select-option.is-selected.is-active { background: var(--surface-tint-info, #eff4ff); }
.filter-select-check { flex: none; color: var(--info, #2563eb); }
.filter-select-option.is-disabled { opacity: .45; cursor: not-allowed; }
.filter-select.is-disabled { opacity: .55; }
.filter-select.is-disabled .filter-select-trigger { cursor: not-allowed; }
.filter-select-pop-enter-active, .filter-select-pop-leave-active { transition: opacity .12s ease, transform .12s ease; }
.filter-select-pop-enter-from, .filter-select-pop-leave-to { opacity: 0; transform: translateY(-4px) scale(.99); }
@media (max-width: 640px) {
  .filter-select-menu { min-width: 0; max-width: calc(100vw - 24px); }
}
@media (prefers-reduced-motion: reduce) { .filter-select-pop-enter-active, .filter-select-pop-leave-active { transition: none; } }
</style>
