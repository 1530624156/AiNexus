<script setup lang="ts">
import { computed, ref, onBeforeUnmount, onMounted, watch, nextTick } from 'vue'
import {
  format,
  percent,
  timeOf,
  duration,
  seconds,
  speedStats,
  type AnnualReport2026,
} from './annualReportThemes'
import { visual } from './annualStoryVisuals'
import AnnualInsights from './AnnualInsights.vue'
const props = defineProps<{ r: AnnualReport2026; reduced: boolean }>()
const emit = defineEmits<{ enter: []; scene: [page: number, paused: boolean] }>()
const titles = [
  '初光时刻',
  '算力宇宙',
  '巅峰之塔',
  '十二月星轨',
  '时空节律',
  '模型星图',
  '速度与人格',
  '星辉勋章',
  '星城揭晓',
]
const english = [
  'FIRST LIGHT',
  'COMPUTE',
  'HIGH POINT',
  'ORBIT',
  'RHYTHM',
  'CONSTELLATION',
  'VELOCITY',
  'HONOURS',
  'ARRIVAL',
]
const s = props.r.summary,
  m = props.r.milestones,
  v = props.r.conversions,
  e = props.r.evolution
const requests = props.r.heightMetric === 'requests'
const page = ref(1),
  paused = ref(props.reduced),
  elapsed = ref(0),
  art = ref<HTMLCanvasElement>(),
  scroll = ref<HTMLElement>()
const value = computed(() =>
  Math.round(
    (requests ? s.totalRequests : s.totalTokens) *
      (props.reduced || paused.value ? 1 : 1 - (1 - Math.min(1, elapsed.value / 1600)) ** 4),
  ),
)
let disposed = false,
  frame = 0,
  last = 0,
  lastWheel = -Infinity,
  startY = 0,
  startScroll = 0,
  swipe = false
let draw = visual(props.r, 1)
function paint() {
  const canvas = art.value
  if (!canvas) return
  const size = Math.max(560, Math.round(canvas.clientWidth * Math.min(2, window.devicePixelRatio || 1)))
  if (canvas.width !== size) canvas.width = canvas.height = size
  const c = canvas.getContext('2d')!
  c.setTransform(size / 560, 0, 0, size / 560, 0, 0)
  draw(c, props.reduced || paused.value ? 3 : elapsed.value / 1000)
}
function run(now: number) {
  if (!paused.value) elapsed.value += Math.max(0, now - last)
  last = now
  if (elapsed.value >= 5500) {
    go(page.value + 1)
    return
  }
  if (!props.reduced) paint()
  if (!paused.value) frame = requestAnimationFrame(run)
}
function restart() {
  if (disposed) return
  cancelAnimationFrame(frame)
  last = performance.now()
  paint()
  if (!paused.value) frame = requestAnimationFrame(run)
}
function go(n: number) {
  if (n > 9) {
    emit('enter')
    return
  }
  cancelAnimationFrame(frame)
  page.value = Math.max(1, n)
  elapsed.value = 0
  draw = visual(props.r, page.value)
  if (scroll.value) scroll.value.scrollTop = 0
  void nextTick(restart)
}
function toggle() {
  paused.value = !paused.value
  restart()
}
function key(e: KeyboardEvent) {
  if (e.repeat) return
  if (e.code === 'Space' && (e.target as HTMLElement)?.closest('button:focus-visible,a,input')) return
  if (!['ArrowLeft', 'ArrowUp', 'ArrowDown', 'ArrowRight', ' '].includes(e.key)) return
  e.preventDefault()
  go(page.value + (['ArrowLeft', 'ArrowUp'].includes(e.key) ? -1 : 1))
}
function canScroll(delta: number) {
  const el = scroll.value
  return !!el && (delta < 0 ? el.scrollTop > 1 : el.scrollTop + el.clientHeight < el.scrollHeight - 2)
}
function wheel(event: WheelEvent) {
  if (event.ctrlKey || Math.abs(event.deltaY) < 10 || canScroll(event.deltaY)) return
  event.preventDefault()
  const now = performance.now(),
    gap = now - lastWheel
  lastWheel = now
  if (gap > 470) go(page.value + Math.sign(event.deltaY))
}
function touchStart(event: TouchEvent) {
  swipe = event.touches.length === 1 && !(event.target as HTMLElement).closest('button,a,input')
  startY = event.touches[0].clientY
  startScroll = scroll.value?.scrollTop || 0
}
function touchEnd(event: TouchEvent) {
  const dy = startY - event.changedTouches[0].clientY
  if (swipe && Math.abs(dy) > 52 && Math.abs(startScroll - (scroll.value?.scrollTop || 0)) < 3 && !canScroll(dy))
    go(page.value + Math.sign(dy))
}
watch([page, paused], () => emit('scene', page.value, paused.value), { immediate: true })
watch(
  () => props.reduced,
  () => {
    if (props.reduced) paused.value = true
    restart()
  },
)
onMounted(() => {
  restart()
  window.addEventListener('keydown', key)
})
onBeforeUnmount(() => {
  disposed = true
  cancelAnimationFrame(frame)
  window.removeEventListener('keydown', key)
})
</script>
<template>
  <section class="story" @wheel="wheel" @touchstart.passive="touchStart" @touchend="touchEnd">
    <nav class="segments">
      <button
        v-for="(title, i) in titles"
        :key="title"
        :aria-label="title"
        :aria-current="page === i + 1 ? 'step' : undefined"
        @click="go(i + 1)"
      >
        <i :style="{ width: (i + 1 < page ? 100 : i + 1 === page ? elapsed / 55 : 0) + '%' }" />
      </button>
    </nav>
    <div class="story-actions">
      <button @click="toggle">{{ paused ? '▶ 自动播放' : 'Ⅱ 暂停' }}</button
      ><button @click="emit('enter')">跳过 · 进入 3D ↗</button>
    </div>
    <div class="story-scroll" ref="scroll">
      <article :key="page" class="story-scene" :class="'scene-' + page">
        <div class="scene-title">
          <small>CHAPTER　0{{ page }}　 /　 {{ english[page - 1] }}</small>
          <h2>{{ titles[page - 1] }}</h2>
        </div>
        <canvas class="story-art" :aria-label="titles[page - 1]" ref="art" width="560" height="560" />
        <div class="story-copy">
          <template v-if="page === 1"
            ><h3>相伴 {{ format(r.account.companionDays) }} 天</h3>
            <p>你在这里点亮的第一盏灯</p>
            <strong>{{ m.firstActiveDate || '—' }}　{{ timeOf(m.firstActiveTime) }}</strong>
            <p>{{ m.firstActiveModel || '首个模型未记录' }}</p></template
          >
          <template v-if="page === 2"
            ><h3>{{ format(value) }} {{ requests ? '次请求' : 'Token' }}</h3>
            <template v-if="!requests"
              ><div class="parts">
                <i v-for="n in [s.inputTokens, s.outputTokens, s.cacheTokens]" :style="{ flex: n }" />
              </div>
              <p>
                输入 {{ format(s.inputTokens) }} · 输出 {{ format(s.outputTokens) }} · 缓存
                {{ format(s.cacheTokens) }}
              </p>
              <div class="fact-grid">
                <div
                  v-for="[name, n] in [
                    ['估算中文字符', format(v?.estimatedChars)],
                    ['相当于《三体》', format(v?.threeBodyBooks, ' 册')],
                    ['等效代码', format(v?.codeLines, ' 行')],
                    ['缓存命中节省', percent(s.cacheHitRate)],
                  ]"
                >
                  <span>{{ name }}</span
                  ><strong>{{ n }}</strong>
                </div>
              </div></template
            >
            <p v-else>本年度按请求次数绘制天际线，尚无 Token 计量。</p>
            <p>超越全站 {{ percent(s.sitePercentile) }} 的活跃用户</p></template
          >
          <template v-if="page === 3"
            ><div
              class="record-card"
              v-for="[name, n, model] in [
                [
                  '峰日 · ' + (m.peakDay?.date || '—'),
                  requests ? format(m.peakDay?.requests, ' 次') : format(m.peakDay?.totalTokens, ' Token'),
                  m.peakDay?.topModel,
                ],
                [
                  '最重单次请求',
                  format(r.moments?.maxTokenRequest?.totalTokens, ' Token'),
                  r.moments?.maxTokenRequest?.model,
                ],
                [
                  '最长思考',
                  seconds(r.moments?.longestLatencyRequest?.latencyMs),
                  r.moments?.longestLatencyRequest?.model,
                ],
              ]"
            >
              <span>{{ name }}</span
              ><strong>{{ n }}</strong
              >{{ model }}
            </div></template
          >
          <template v-if="page === 4"
            ><h3>{{ e?.peakMonth || '暂无峰月记录' }}</h3>
            <p v-if="e?.peakMonth">
              峰月 · {{ requests ? format(e.peakMonthRequests, ' 次请求') : format(e.peakMonthTokens, ' Token') }}
            </p>
            <b>最长连续 {{ s.longestStreakDays }} 天</b>
            <p>{{ s.longestStreakStart || '—' }}　→　{{ s.longestStreakEnd || '—' }}</p>
            <div class="migration">
              <div>
                {{ e?.earlyPeriodLabel || '年初' }}<strong>{{ e?.earlyTopModel || '—' }}</strong>
              </div>
              <i>⟶</i>
              <div>
                {{ e?.latePeriodLabel || '年末' }}<strong>{{ e?.lateTopModel || '—' }}</strong>
              </div>
            </div>
            <p v-if="e?.earlyTopModel && e.lateTopModel">
              {{ e.shifted ? '主力模型完成交接' : '始终如一的默契' }}
            </p></template
          >
          <template v-if="page === 5"
            ><AnnualInsights :r="r" kind="week" /><AnnualInsights :r="r" kind="moments" night-only
          /></template>
          <template v-if="page === 6"><AnnualInsights :r="r" kind="models" /></template>
          <template v-if="page === 7"
            ><h3>{{ duration(r) }}</h3>
            <p>累计思考时间</p>
            <div class="fact-grid">
              <div v-for="[name, n] in speedStats(r)">
                <span>{{ name }}</span
                ><strong>{{ n }}</strong>
              </div>
            </div>
            <p>{{ v?.dialogStyle || '对话风格待揭晓' }}　·　输出 / 输入 {{ format(v?.outputInputRatio) }}</p>
            {{ v?.dialogStyleDesc }}</template
          >
          <template v-if="page === 8"><AnnualInsights :r="r" kind="badges" /></template>
          <template v-if="page === 9"
            ><h3 class="laser">{{ r.city.cityName }}</h3>
            <b>{{ r.city.personaTitle }}</b>
            <p>{{ r.city.personaReason }}</p>
            <button class="gold" @click="emit('enter')">步入我的 3D 星城 →</button>
            <p v-if="!paused">{{ Math.ceil((5500 - elapsed) / 1000) }} 秒后抵达</p></template
          >
        </div>
      </article>
    </div>
    <div class="story-index">
      <button aria-label="上一幕" :disabled="page === 1" @click="go(page - 1)">←</button
      ><span>0{{ page }}　/　09</span><button aria-label="下一幕" @click="go(page + 1)">→</button>
    </div>
  </section>
</template>
