<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { sky } from './annualStoryVisuals'
const props = defineProps<{ page: number; reduced: boolean; paused: boolean }>()
const canvas = ref<HTMLCanvasElement>()
let frame = 0,
  last = 0,
  t = 0,
  warm = 0
function paint(now: number) {
  const el = canvas.value
  if (!el) return
  const c = el.getContext('2d')!,
    dpr = devicePixelRatio || 1,
    w = el.clientWidth,
    h = el.clientHeight
  if (el.width !== Math.round(w * dpr) || el.height !== Math.round(h * dpr)) {
    el.width = Math.round(w * dpr)
    el.height = Math.round(h * dpr)
    c.setTransform(dpr, 0, 0, dpr, 0, 0)
  }
  const dt = Math.max(0, Math.min(80, now - last)) / 1000
  last = now
  const target = [0.15, 1, 0.4, 0.9, 0.5, 0.1, 0.3, 0.08, 0.66, 1][props.page] ?? 0
  warm = props.reduced ? target : warm + (target - warm) * dt * 2
  if (!props.paused && !props.reduced) t += dt
  sky(c, w, h, t, warm)
  if (!props.reduced && !props.paused) frame = requestAnimationFrame(paint)
}
function refresh() {
  cancelAnimationFrame(frame)
  paint(performance.now())
}
watch(() => [props.reduced, props.paused, props.page], refresh)
onMounted(() => {
  refresh()
  window.addEventListener('resize', refresh)
})
onBeforeUnmount(() => {
  cancelAnimationFrame(frame)
  window.removeEventListener('resize', refresh)
})
</script>
<template><canvas class="annual-sky" ref="canvas" aria-hidden="true" /></template>
