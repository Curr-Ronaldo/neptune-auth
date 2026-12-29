/**
 * 金额格式化：最少 2 位小数，最多 4 位（去掉多余的 0）。
 *
 * 折后提卡价常见 0.028 这种 3 位小数，统一按 2 位会显示成 ¥0.03。
 */
export function money(v: number | string | undefined | null): string {
  const n = Number(v) || 0
  return `¥${n.toFixed(4).replace(/(\.\d\d\d*?)0+$/, '$1')}`
}
