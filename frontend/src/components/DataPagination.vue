<script setup lang="ts">
import { computed } from 'vue'
import FilterSelect from './FilterSelect.vue'

/**
 * 统一分页条：总条数 + 页码导航（含省略号）+ 每页条数选择。
 * 由 RankPUBG 的 DataPagination 迁移而来，改用本项目的 FilterSelect 与主题变量。
 */
const props = withDefaults(defineProps<{
  total: number
  page: number
  pageSize: number
  pageSizes?: number[]
  disabled?: boolean
}>(), {
  pageSizes: () => [10, 20, 50, 100],
  disabled: false,
})

const emit = defineEmits<{
  (e: 'update:page', value: number): void
  (e: 'update:pageSize', value: number): void
}>()

const totalPages = computed(() => Math.max(1, Math.ceil(Number(props.total || 0) / Math.max(1, Number(props.pageSize || 10)))))
const sizeOptions = computed(() => props.pageSizes.map((value) => ({ label: `${value} / page`, value })))
const pageItems = computed<(number | string)[]>(() => {
  const last = totalPages.value
  const current = Math.min(last, Math.max(1, Number(props.page || 1)))
  if (last <= 7) return Array.from({ length: last }, (_, i) => i + 1)
  const items: (number | string)[] = [1]
  const start = Math.max(2, current - 1)
  const end = Math.min(last - 1, current + 1)
  if (start > 2) items.push('...')
  for (let i = start; i <= end; i++) items.push(i)
  if (end < last - 1) items.push('...')
  items.push(last)
  return items
})

function go(value: number) {
  const next = Math.min(totalPages.value, Math.max(1, value))
  if (props.disabled || next === Number(props.page || 1)) return
  emit('update:page', next)
}

function changeSize(value: string | number | null | undefined) {
  const next = Number(value)
  if (!Number.isFinite(next) || next <= 0) return
  emit('update:pageSize', next)
}
</script>

<template>
  <div class="pg">
    <span class="pg-total">共 {{ Number(total || 0).toLocaleString('en-US') }} 条记录</span>
    <nav class="pg-nav" aria-label="Pagination">
      <button class="pg-btn pg-arrow" type="button" aria-label="上一页" title="上一页" :disabled="disabled || page <= 1" @click="go(page - 1)">‹</button>
      <template v-for="(item, index) in pageItems" :key="String(index) + '-' + item">
        <span v-if="item === '...'" class="pg-ellipsis">…</span>
        <button v-else class="pg-btn" type="button" :class="{ active: Number(item) === Number(page || 1) }" :aria-current="Number(item) === Number(page || 1) ? 'page' : undefined" :disabled="disabled" @click="go(Number(item))">{{ item }}</button>
      </template>
      <button class="pg-btn pg-arrow" type="button" aria-label="下一页" title="下一页" :disabled="disabled || page >= totalPages" @click="go(page + 1)">›</button>
      <div class="pg-size">
        <FilterSelect :model-value="pageSize" :options="sizeOptions" aria-label="每页条数" @update:model-value="changeSize" />
      </div>
    </nav>
  </div>
</template>

<style scoped>
.pg { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; width: 100%; padding: 12px 15px; color: var(--text-tertiary); font-size: 12px; border-top: 1px solid var(--border-subtle); }
.pg-total { color: var(--text-tertiary); font-variant-numeric: tabular-nums; }
.pg-nav { display: flex; align-items: center; flex-wrap: wrap; gap: 4px; margin-left: auto; }
.pg-btn { display: inline-grid; min-width: 28px; height: 28px; padding: 0 6px; place-items: center; border: 1px solid transparent; border-radius: 7px; background: transparent; color: var(--text-secondary); font-family: inherit; font-size: 12px; cursor: pointer; transition: background .12s ease, border-color .12s ease, color .12s ease; }
.pg-btn:hover:not(:disabled) { border-color: var(--border); background: var(--bg-muted); color: var(--text-primary); }
.pg-btn.active { border-color: color-mix(in srgb, var(--primary) 28%, var(--border)); background: var(--bg-container); color: var(--primary); font-weight: 650; box-shadow: var(--shadow-seg); }
.pg-btn:disabled { opacity: .35; cursor: not-allowed; }
.pg-arrow { font-size: 18px; line-height: 1; }
.pg-ellipsis { display: inline-grid; width: 24px; height: 28px; place-items: center; color: var(--text-tertiary); }
.pg-size { width: 118px; margin-left: 4px; }
.pg-size :deep(.filter-select-menu) {
  top: auto;
  bottom: calc(100% + 6px);
  width: 100%;
  min-width: 0;
  transform-origin: bottom center;
}
.pg-size :deep(.filter-select-pop-enter-from),
.pg-size :deep(.filter-select-pop-leave-to) {
  transform: translateY(4px) scale(.99);
}
@media (max-width: 640px) { .pg { padding: 10px 12px; } .pg-nav { margin-left: 0; } .pg-size { width: 108px; } .pg-btn { min-width: 36px; height: 36px; } .pg-ellipsis { width: 28px; height: 36px; } }
</style>
