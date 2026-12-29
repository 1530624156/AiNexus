<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { getAnnualReport, format, percent, themes, type AnnualReport2026, type Day } from './annualReportThemes'
import { mountCity } from './annualCityRenderer'
import { ambientAudio } from './annualAmbientAudio'
import AnnualStory from './AnnualStory.vue'
import AnnualLab from './AnnualLab.vue'
import AnnualStudio from './AnnualStudio.vue'
import AnnualSky from './AnnualSky.vue'
import './annual-report.css'
import './annual-story.css'

defineEmits<{ back: []; market: [] }>()
const r = shallowRef<AnnualReport2026>(),
  s = computed(() => r.value?.summary),
  m = computed(() => r.value?.milestones)
const palette = computed(() => themes[r.value?.city.themeKey ?? 'other'] || themes.other)
const failed = ref(false),
  canvas = ref<HTMLCanvasElement>(),
  selected = shallowRef<Day>(),
  drawer = ref(false),
  poster = ref(false)
const phase = ref<'cover' | 'film' | 'city'>('cover'),
  music = ref(false),
  page = ref(0),
  paused = ref(false)
const motion = matchMedia('(prefers-reduced-motion: reduce)')
const reduced = ref(motion.matches),
  cruise = ref(!motion.matches)
function motionChange() {
  reduced.value = motion.matches
  cruise.value = !motion.matches
  city?.setCruise(cruise.value)
}
const stats = computed(() => {
  const a = s.value
  return a
    ? [
        ['总 Token', format(a.totalTokens)],
        ['总请求', format(a.totalRequests)],
        ['活跃天数', format(a.activeDays)],
        ['缓存节省', percent(a.cacheHitRate)],
        ['使用模型', format(a.distinctModelCount)],
        ['成功率', percent(a.successRate)],
      ]
    : []
})
const audio = ambientAudio(),
  request = new AbortController()
let city: ReturnType<typeof mountCity> | undefined
async function load() {
  failed.value = false
  try {
    const report = (await getAnnualReport(request.signal)).data
    if (request.signal.aborted) return
    if (!report?.summary || !report.milestones || !report.city || !Array.isArray(report.daily)) {
      failed.value = true
      return
    }
    r.value = report
    await nextTick()
    if (canvas.value) {
      city?.destroy()
      city = mountCity(canvas.value, report, (day) => {
        selected.value = day
        if (day) {
          cruise.value = false
          city?.setCruise(false)
        }
        if (day && music.value) audio.bell()
      })
    }
  } catch {
    failed.value = true
  }
}
function toggleMusic() {
  if (music.value) {
    muted = true
    audio.mute()
    music.value = false
  } else music.value = audio.play()
}
function explore() {
  phase.value = 'city'
  paused.value = false
  city?.reset()
}
let muted = false
function play() {
  poster.value = false
  drawer.value = false
  if (!music.value && !muted) music.value = audio.play()
  phase.value = 'film'
  page.value = 1
}
function scene(n: number, stop: boolean) {
  if (music.value && !stop && (!paused.value || page.value !== n)) {
    audio.wind()
    if (n === 8 && r.value?.badges?.some((b) => b.unlocked)) audio.chord()
  }
  paused.value = stop
  page.value = n
}
function focus(date: string) {
  drawer.value = false
  city?.focusDate(date)
}
function openPanel(studio: boolean) {
  poster.value = studio
  drawer.value = !studio && !drawer.value
}
function toggleCruise() {
  cruise.value = !cruise.value
  city?.setCruise(cruise.value)
}
function key(e: KeyboardEvent) {
  if (e.key === 'Escape') {
    if (poster.value) poster.value = false
    else if (drawer.value) drawer.value = false
    else if (phase.value === 'film') explore()
    else city?.reset()
  }
}
onMounted(() => {
  motion.addEventListener('change', motionChange)
  load()
  window.addEventListener('keydown', key)
})
onBeforeUnmount(() => {
  request.abort()
  city?.destroy()
  audio.close()
  motion.removeEventListener('change', motionChange)
  window.removeEventListener('keydown', key)
})
</script>
<template>
  <main
    class="annual"
    :class="[phase, { inspecting: drawer || poster, printing: poster }]"
    :style="{ '--night': palette[1], '--sky': palette[2], '--light': palette[3], '--star': palette[4] }"
  >
    <AnnualSky v-if="phase !== 'city'" :page="page" :paused="paused" :reduced="reduced" />
    <canvas
      v-if="r"
      v-show="phase !== 'film'"
      class="city-canvas"
      ref="canvas"
      aria-label="年度城市，拖动旋转，点击大楼查看明细"
    />
    <header>
      <strong>✦ AiNexus</strong><button @click="toggleMusic">♫ {{ music ? '音乐开' : '音乐关' }}</button
      ><button @click="$emit('back')">返回控制台 ↗</button>
    </header>
    <section v-if="failed" class="intro">报告暂时无法加载 <button @click="load">重试</button></section>
    <section v-else-if="!r || !s || !m" class="intro">正在点亮星穹之城…</section>
    <template v-else>
      <section v-if="phase === 'cover'" class="intro">
        <small>✦　2026 年度报告　 /　 星穹之城</small>
        <template v-if="r.hasActivity">
          <h1>{{ r.city.cityName }}</h1>
          <b>{{ r.city.cityEnglish }}</b>
          <p>{{ r.city.personaTagline }}<br />每一个活跃日，都在这里点亮一座楼。</p>
          <p>{{ r.coverageStart.slice(0, 10) }}　—　{{ r.coverageEnd.slice(0, 10) }}</p>
          <button class="gold" @click="play">▶ 开启年度短片</button>
          <button @click="explore">直接逛逛我的城 →</button>
        </template>
        <template v-else
          ><h1>初光启程者</h1>
          <p>星空待建城，第一座高楼正等你点亮。</p>
          <p>加入 {{ r.account.companionDays }} 天　·　已授权 {{ r.account.authorizedModelCount }} 个模型</p>
          <button class="gold" @click="$emit('market')">前往模型广场发起第一次对话 →</button></template
        >
      </section>
      <AnnualStory v-else-if="phase === 'film'" :r="r" :reduced="reduced" @enter="explore" @scene="scene" />
      <template v-else>
        <div class="city-title">
          <small>2026　 /　 {{ r.city.cityEnglish }}</small>
          <h2>{{ r.city.cityName }}</h2>
          <span>✦ {{ r.city.personaTitle }}</span
          ><br /><button @click="play">↻ 重温九幕</button>
          <button v-if="!reduced" @click="toggleCruise">{{ cruise ? 'Ⅱ 暂停巡航' : '▶ 自动巡航' }}</button>
        </div>
        <div v-if="!drawer" class="controls">
          <button aria-label="放大" @click="city?.adjust(1.2)">＋</button
          ><button aria-label="缩小" @click="city?.adjust(1 / 1.2)">−</button
          ><button aria-label="恢复全景" title="恢复全景" @click="city?.reset()">◎</button>
        </div>
        <article v-if="selected && !drawer" class="panel detail">
          <button @click="city?.reset()">×</button><strong>{{ selected.date }}</strong>
          <p>{{ format(selected.totalTokens) }} Token · {{ format(selected.requests) }} 次请求</p>
          首选 {{ selected.topModel }}
          <p>缓存率 {{ percent(selected.cacheHitRate) }}</p>
        </article>
        <footer class="panel">
          <div v-for="stat in stats.slice(0, 4)" :key="stat[0]">
            <span>{{ stat[0] }}</span
            ><strong>{{ stat[1] }}</strong>
          </div>
          <button
            @click="openPanel(false)"
          >
            我的数据</button
          ><button
            class="gold"
            @click="openPanel(true)"
          >
            生成海报 ↗
          </button>
        </footer>
        <AnnualLab v-if="drawer" :r="r" :stats="stats" @close="drawer = false" @focus="focus" />
        <AnnualStudio v-if="poster" :r="r" @close="poster = false" />
      </template>
    </template>
  </main>
</template>
