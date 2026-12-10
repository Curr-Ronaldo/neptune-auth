/**
 * 动效底座（精简版）。
 *
 * 从 MailNex 的 composables/motion.ts 里裁出 TrendChart 真正用到的四项：
 * EASE / motionSkipped / drawPath / gsap。其余（页面入场、浮层、涟漪等）
 * 与图表无关，没有搬过来。
 */
import { gsap } from 'gsap'

export const EASE = Object.freeze({
  reveal: 'expo.out',
  glide: 'power4.out',
  exit: 'power2.in',
  swap: 'power2.inOut',
  settle: 'back.out(1.6)',
  /** 轻量进场：进场曲线柔和但不过冲，符合「Subtle」动效档 */
  enter: 'power1.out',
})

/**
 * 时长刻度（秒）。
 * 对齐 ui-ux-pro-max 的 Subtle 档：进场 300–400ms，微交互 150–250ms。
 * 与 tokens.css 的 --dur-* 保持同一套档位，CSS 和 GSAP 不会各走各的。
 */
export const DUR = Object.freeze({
  /** 微交互：hover / 状态切换 */
  micro: 0.15,
  /** 常规：展开收起、菜单浮层 */
  fast: 0.2,
  /** 进场：元素浮现、数据形变 */
  base: 0.35,
  /** 强调：图表描边生长 */
  slow: 0.72,
})

/** 用户偏好减少动效，或环境不支持时跳过动画 */
export function motionSkipped(): boolean {
  if (typeof window === 'undefined') return true
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false
}

/**
 * 折线描边入场：先铺满 dash 再收回去，视觉上是「线在生长」。
 * area 是下方的渐变面积，延迟淡入。
 * 减少动效时直接返回，图线以最终形态呈现。
 */
export function drawPath(path: SVGPathElement | null, area?: SVGPathElement | null) {
  if (!path) return
  if (motionSkipped()) return

  const length = path.getTotalLength()
  gsap.fromTo(
    path,
    { strokeDasharray: length, strokeDashoffset: length },
    {
      strokeDashoffset: 0,
      duration: 1.1,
      ease: EASE.swap,
      clearProps: 'strokeDasharray,strokeDashoffset',
    },
  )
  if (area) {
    gsap.fromTo(area, { opacity: 0 }, { opacity: 1, duration: 0.8, delay: 0.5, ease: EASE.enter })
  }
}

/**
 * 轻量进场：淡入 + 上浮。
 * 用于卡片、列表行等重复元素的首次呈现；reduced-motion 下直接置为终态。
 */
export function fadeUp(el: Element | null, opts?: { delay?: number; y?: number }) {
  if (!el) return
  if (motionSkipped()) {
    gsap.set(el, { opacity: 1, y: 0 })
    return
  }
  gsap.fromTo(
    el,
    { opacity: 0, y: opts?.y ?? 8 },
    { opacity: 1, y: 0, duration: DUR.base, delay: opts?.delay ?? 0, ease: EASE.enter },
  )
}

export { gsap }
