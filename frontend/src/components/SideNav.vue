<script setup lang="ts">
/**
 * 侧栏导航（代理端 / 作者端共用）。
 *
 * 只负责侧栏内容：品牌区 + 分组 + 条目 + 底部插槽。
 * 外壳（宽度、定位、背景、边框、移动端位移）留在各自 Layout ——
 * 代理端是 flex 布局里的普通 aside，作者端是 position:fixed，两种定位契约不同，
 * 硬塞进一个组件只会把两边的布局都改坏。
 *
 * 视觉在此统一：分组分隔线、计数徽标、折叠箭头、条目 hover、选中态（白色圆角药丸）。
 */
import { ref } from 'vue'
import { useRoute } from 'vue-router'
import BrandLogo from './BrandLogo.vue'
import { NAV_ICONS } from './nav-icons'

export interface NavItem {
  name: string
  label: string
  icon: string
  status?: string
}

export interface NavGroup {
  title: string
  items: NavItem[]
}

const props = defineProps<{
  badge: string
  groups: NavGroup[]
  collapsed?: boolean
}>()

const emit = defineEmits<{ (e: 'navigate', name: string): void }>()

const route = useRoute()
const collapsedGroups = ref<string[]>([])

function toggleGroup(title: string) {
  const i = collapsedGroups.value.indexOf(title)
  if (i >= 0) collapsedGroups.value.splice(i, 1)
  else collapsedGroups.value.push(title)
}

function go(name: string) {
  emit('navigate', name)
}

function iconPaths(name: string): string[] {
  return NAV_ICONS[name] || NAV_ICONS.grid
}
</script>

<template>
  <div class="side-nav" :class="{ 'is-collapsed': collapsed }">
    <!-- ── 品牌区 ─────────────────────────────────────────────── -->
    <div class="brand">
      <BrandLogo :size="20" label="Neptune" />
      <span v-show="!collapsed" class="brand-name">Neptune</span>
      <span v-show="!collapsed" class="brand-tag">{{ badge }}</span>
    </div>

    <!-- ── 分组导航 ───────────────────────────────────────────── -->
    <nav class="nav">
      <div v-for="g in groups" :key="g.title" class="nav-group">
        <button
          v-show="!collapsed"
          type="button"
          class="nav-group-title"
          :aria-expanded="!collapsedGroups.includes(g.title)"
          @click="toggleGroup(g.title)"
        >
          <span class="ngt-name">{{ g.title }}</span>
          <span class="ngt-count">{{ g.items.length }}</span>
          <svg
            class="group-chevron"
            :class="{ collapsed: collapsedGroups.includes(g.title) }"
            width="11"
            height="11"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            stroke-linecap="round"
            stroke-linejoin="round"
          >
            <path d="m6 9 6 6 6-6" />
          </svg>
        </button>

        <div v-show="collapsed || !collapsedGroups.includes(g.title)" class="nav-group-body">
          <button
            v-for="it in g.items"
            :key="it.name"
            type="button"
            class="nav-item"
            :class="{ active: route.name === it.name }"
            :title="collapsed ? it.label : ''"
            @click="go(it.name)"
          >
            <svg
              class="nav-icon"
              width="17"
              height="17"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.7"
              stroke-linecap="round"
              stroke-linejoin="round"
            >
              <path v-for="(d, i) in iconPaths(it.icon)" :key="i" :d="d" />
            </svg>
            <span v-show="!collapsed" class="nav-label">{{ it.label }}</span>
          </button>
        </div>
      </div>
    </nav>

    <!-- ── 底部（用户卡片 / 外观面板 / 用户菜单，由各 Layout 提供）── -->
    <slot name="footer" />
  </div>
</template>

<style scoped>
.side-nav {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
}

/* ── 品牌区 ───────────────────────────────────────────────── */
.brand {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 32px;
  margin-bottom: 16px;
  padding: 0 4px;
  color: var(--text-primary);
}

.brand-name {
  font-weight: 600;
  font-size: 15px;
  letter-spacing: -0.2px;
  white-space: nowrap;
}

.brand-tag {
  padding: 2px 7px;
  border-radius: var(--radius-small);
  background: var(--bg-muted);
  font-size: 11px;
  font-weight: 500;
  color: var(--text-secondary);
  white-space: nowrap;
}

/* ── 导航容器 ─────────────────────────────────────────────── */
.nav {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overflow-x: hidden;
  scrollbar-width: thin;
  scrollbar-color: var(--border-strong) transparent;
  padding-right: 2px;
}

.nav::-webkit-scrollbar {
  width: 5px;
}

.nav::-webkit-scrollbar-thumb {
  background: var(--border-strong);
  border-radius: 3px;
}

/* 分组之间统一一条细分隔线 + 间距 */
.nav-group + .nav-group {
  margin-top: 4px;
  padding-top: 10px;
  border-top: 1px solid var(--border-subtle);
}

/* ── 分组标题 ─────────────────────────────────────────────── */
.nav-group-title {
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  padding: 6px 8px;
  border: 0;
  background: none;
  cursor: pointer;
  font-size: var(--fs-caption);
  font-weight: 600;
  color: var(--text-tertiary);
  transition: color 0.14s ease;
}

.nav-group-title:hover {
  color: var(--text-secondary);
}

.ngt-name {
  flex: 1;
  text-align: left;
}

.ngt-count {
  padding: 0 6px;
  border-radius: var(--radius-pill);
  background: var(--bg-muted);
  font-size: 11px;
  font-weight: 500;
  line-height: 16px;
  color: var(--text-tertiary);
}

.group-chevron {
  flex: none;
  opacity: 0.7;
  transition: transform 0.16s ease;
}

.group-chevron.collapsed {
  transform: rotate(-90deg);
}

/* ── 条目 ─────────────────────────────────────────────────── */
.nav-group-body {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 2px 0 4px;
}

.nav-item {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 8px 10px;
  border: 0;
  background: none;
  border-radius: var(--radius-control);
  cursor: pointer;
  color: var(--text-secondary);
  font-size: var(--fs-body);
  font-weight: 500;
  text-align: left;
  transition: background 0.14s ease, color 0.14s ease;
}

.nav-item:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

/* 选中态：白色圆角药丸（两端统一成这一种，取代作者端原来的左侧竖条） */
.nav-item.active {
  background: var(--bg-container);
  box-shadow: var(--shadow-seg);
  color: var(--text-primary);
  font-weight: 600;
}

.nav-icon {
  flex: none;
}

.nav-label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* ── 折叠态：只留图标居中 ─────────────────────────────────── */
.is-collapsed .brand {
  justify-content: center;
  padding: 0;
}

.is-collapsed .nav-item {
  justify-content: center;
  padding: 9px 0;
}
</style>
