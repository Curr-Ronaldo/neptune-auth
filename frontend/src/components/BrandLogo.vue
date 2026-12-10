<script setup lang="ts">
/**
 * Neptune 品牌标识（与 Vento Hub 同构：viewBox 20 20 88 88，两段圆角 path）。
 * 颜色跟随 CSS 的 currentColor，由外层控制。
 */
withDefaults(
  defineProps<{
    size?: number
    label?: string
  }>(),
  { size: 42, label: 'Neptune' },
)
</script>

<template>
  <svg
    :aria-label="label"
    fill="none"
    :height="size"
    role="img"
    viewBox="20 20 88 88"
    :width="size"
    xmlns="http://www.w3.org/2000/svg"
    style="display: block; flex-shrink: 0"
  >
    <path
      d="M28.66 31.32 Q27.5 29 30.1 29 L44.6 29 Q47.2 29 48.48 31.26 L73.32 75.34 Q74.6 77.6 73.29 79.85 L63.71 96.35 Q62.4 98.6 61.24 96.28 Z"
      fill="currentColor"
    />
    <path
      d="M79.65 31.2 Q80.6 29 83 29 L97.6 29 Q100 29 98.84 31.1 L88.76 49.3 Q87.6 51.4 86.25 49.42 L78.75 38.38 Q77.4 36.4 78.35 34.2 Z"
      fill="currentColor"
    />
  </svg>
</template>
