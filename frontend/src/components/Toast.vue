<script setup lang="ts">
import { toasts } from '../composables/useToast'
</script>

<template>
  <div class="toast-host">
    <div
      v-for="t in toasts"
      :key="t.id"
      class="toast"
      :class="{
        'toast-danger': t.type === 'danger',
        'toast-success': t.type === 'success',
      }"
    >
      <svg
        v-if="t.type === 'danger'"
        width="15"
        height="15"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="2"
      >
        <circle cx="12" cy="12" r="10" />
        <path d="M12 8v5M12 16h.01" />
      </svg>
      <svg
        v-else-if="t.type === 'success'"
        width="15"
        height="15"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        stroke-width="2"
      >
        <circle cx="12" cy="12" r="10" />
        <path d="M8 12l3 3 5-6" />
      </svg>
      <span>{{ t.message }}</span>
    </div>
  </div>
</template>
