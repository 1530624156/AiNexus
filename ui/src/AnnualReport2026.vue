<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { getAnnualReport, format, percent, themes, type AnnualReport2026, type Day } from './annualReportThemes'
import { mountCity } from './annualCityRenderer'
import { ambientAudio } from './annualAmbientAudio'
import { annualPoster } from './annualPoster'
import './annual-report.css'

defineEmits<{ back: []; market: [] }>()
const r = shallowRef<AnnualReport2026>(),
  s = computed(() => r.value?.summary),
  m = computed(() => r.value?.milestones)
const palette = computed(() => themes[r.value?.city.themeKey ?? 'other'] || themes.other)
const failed = ref(false),
  canvas = ref<HTMLCanvasElement>(),
  selected = shallowRef<Day>(),
  drawer = ref(false),
  poster = ref('')
const phase = ref<'cover' | 'film' | 'city'>('cover'),
  chapter = ref(0),
  progress = ref(0),
  music = ref(false)
const titles = ['第一盏灯', '算力天际线', '思考节律', '星图揭晓']
const hour = ref(0),
  month = ref(1)
const bars = computed(() => {
  const hours = Array.from({ length: 24 }, (_, i) => r.value?.hourly.find((x) => x.hour === i)?.requests ?? 0)
  const max = Math.max(1, ...hours)
  return hours.map((n) => ({ n, height: `${Math.max(2, (n / max) * 100)}%` }))
})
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
const milestones = computed(
  () =>
    [
      ['峰值日', m.value?.peakDay?.date],
      ['首次点亮', m.value?.firstActiveDate],
      ['最近活跃', m.value?.lastActiveDate],
    ] as const,
)
const parts = computed(() => [s.value?.inputTokens ?? 0, s.value?.outputTokens ?? 0, s.value?.cacheTokens ?? 0])
const calendar = computed(() =>
  Array.from({ length: new Date(2026, month.value, 0).getDate() }, (_, i) => {
    const date = `2026-${String(month.value).padStart(2, '0')}-${String(i + 1).padStart(2, '0')}`
    return { date, lit: r.value?.daily.some((d) => d.date === date && (d.requests || d.totalTokens)) }
  }),
)
const audio = ambientAudio(),
  request = new AbortController()
let city: ReturnType<typeof mountCity> | undefined, timer: number | undefined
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
    hour.value = report.milestones.peakHour ?? 0
    month.value = Number(report.milestones.lastActiveDate?.slice(5, 7)) || 1
    await nextTick()
    if (canvas.value) {
      city?.destroy()
      city = mountCity(canvas.value, report, (day) => {
        selected.value = day
        if (day && music.value) audio.bell()
      })
    }
  } catch {
    failed.value = true
  }
}
function toggleMusic() {
  if (music.value) {
    audio.mute()
    music.value = false
  } else music.value = audio.play()
}
function explore() {
  clearInterval(timer)
  phase.value = 'city'
  city?.reset()
}
function play() {
  drawer.value = false
  if (!music.value) toggleMusic()
  phase.value = 'film'
  show(0)
}
function show(index: number) {
  if (index >= 4) return explore()
  chapter.value = Math.max(0, index)
  progress.value = 0
  clearInterval(timer)
  if (index === 1 && m.value?.peakDay) city?.focusDate(m.value.peakDay.date)
  else city?.reset()
  const start = performance.now()
  timer = window.setInterval(() => {
    progress.value = Math.min(1, (performance.now() - start) / 4500)
    if (progress.value === 1) show(chapter.value + 1)
  }, 40)
}
function focus(date?: string | null) {
  if (date) {
    drawer.value = false
    city?.focusDate(date)
  }
}
function key(e: KeyboardEvent) {
  if (e.key === 'Escape') {
    if (poster.value) poster.value = ''
    else if (drawer.value) drawer.value = false
    else if (phase.value === 'film') explore()
    else city?.reset()
  } else if (phase.value === 'film' && ['ArrowLeft', 'ArrowRight'].includes(e.key))
    show(chapter.value + (e.key === 'ArrowLeft' ? -1 : 1))
}
onMounted(() => {
  load()
  window.addEventListener('keydown', key)
})
onBeforeUnmount(() => {
  request.abort()
  city?.destroy()
  audio.close()
  clearInterval(timer)
  window.removeEventListener('keydown', key)
})
</script>
<template>
  <main
    class="annual"
    :class="[phase, { inspecting: drawer }]"
    :style="{ '--night': palette[1], '--sky': palette[2], '--light': palette[3], '--star': palette[4] }"
  >
    <canvas v-if="r" ref="canvas" aria-label="年度城市，拖动旋转，点击大楼查看明细" />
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
      <section v-else-if="phase === 'film'" class="movie" @click="show(chapter + 1)">
        <div class="timeline"><i :style="{ width: (chapter + progress) * 25 + '%' }" /></div>
        <article :key="chapter">
          <small>CHAPTER　0{{ chapter + 1 }}　 /　 {{ titles[chapter] }}</small>
          <template v-if="chapter === 0"
            ><h2>{{ m.firstActiveDate ?? '初光' }}</h2>
            <p>{{ m.firstActiveModel || '首次调用' }} 点亮第一盏灯</p>
            AiNexus 已与你相伴 {{ r.account.companionDays }} 天</template
          >
          <template v-if="chapter === 1">
            <h2>
              {{
                format(
                  Math.round(
                    (r.heightMetric === 'requests' ? s.totalRequests : s.totalTokens) * Math.min(1, progress * 2),
                  ),
                )
              }}
            </h2>
            <template v-if="r.heightMetric === 'requests'">
              次请求　 /　 按请求数构筑天际线
              <p>全年共记录 {{ format(s.totalRequests) }} 次调用（Token 为 0）　·　峰日 {{ m.peakDay?.date ?? '—' }}</p>
            </template>
            <template v-else>
              Token　 /　 {{ format(s.totalRequests) }} 次请求
              <div class="parts"><i v-for="(part, i) in parts" :key="i" :style="{ flex: part }" /></div>
              <span v-for="(part, i) in parts" :key="i">{{ ['输入', '输出', '缓存'][i] }} {{ format(part) }}　</span>
              <p>缓存节省 {{ percent(s.cacheHitRate) }}　·　峰日 {{ m.peakDay?.date ?? '—' }}</p>
            </template>
          </template>
          <template v-if="chapter === 2"
            ><h2>{{ m.peakHour == null ? '—' : `${String(m.peakHour).padStart(2, '0')}:00` }}</h2>
            最繁忙的时刻 · {{ format(m.peakHourRequests) }} 次请求
            <div class="hours">
              <i
                v-for="(bar, i) in bars"
                :key="i"
                :class="{ lit: i === m.peakHour }"
                :style="{ height: bar.height }"
              />
            </div>
            活跃 {{ s.activeDays }} 天 / {{ s.activeHours }} 小时　·　最长连续 {{ s.longestStreakDays }} 天
          </template>
          <template v-if="chapter === 3"
            ><h2>{{ r.city.cityName }}</h2>
            <b>{{ r.city.personaTitle }}</b>
            <p>{{ r.city.personaReason }}</p>
            <div class="orbits">
              <span v-for="model in r.topModels.slice(0, 3)" :key="model.model">✦ {{ model.model }}</span>
            </div>
          </template>
        </article>
        <nav @click.stop>
          <button
            v-for="(title, i) in titles"
            :key="i"
            :aria-label="title"
            :class="{ gold: i === chapter }"
            @click="show(i)"
          >
            ●</button
          ><button @click="explore">跳过短片 →</button>
        </nav>
      </section>
      <template v-else>
        <div class="city-title">
          <small>2026　 /　 {{ r.city.cityEnglish }}</small>
          <h2>{{ r.city.cityName }}</h2>
          <span>✦ {{ r.city.personaTitle }}</span
          ><br /><button @click="play">↻ 重播短片</button>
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
          <button @click="drawer = !drawer">我的数据</button
          ><button class="gold" @click="poster = annualPoster(r)">生成海报 ↗</button>
        </footer>
        <aside v-if="drawer" class="panel">
          <div class="row">
            <h3>我的数据</h3>
            <button aria-label="关闭数据" @click="drawer = false">×</button>
          </div>
          <div class="six">
            <div v-for="stat in stats" :key="stat[0]">
              <span>{{ stat[0] }}</span
              ><strong>{{ stat[1] }}</strong>
            </div>
          </div>
          <details>
            <summary>Token 构成</summary>
            <p v-for="(part, i) in parts" :key="i">{{ ['输入', '输出', '缓存'][i] }}　{{ format(part) }}</p>
          </details>
          <div class="row">
            <h4>思考节律</h4>
            <span>{{ String(hour).padStart(2, '0') }}:00　{{ format(bars[hour]?.n ?? 0) }} 次请求</span>
          </div>
          <div class="hours">
            <i
              v-for="(bar, i) in bars"
              :key="i"
              :class="{ lit: i === hour }"
              :style="{ height: bar.height }"
              @click="hour = i"
            />
          </div>
          <input v-model.number="hour" aria-label="选择小时" type="range" min="0" max="23" />
          <div class="row"><span>00:00</span><span>12:00</span><span>23:00</span></div>
          <h4>城市里程碑</h4>
          <button
            v-for="[name, date] in milestones"
            :key="name"
            class="row milestone"
            :disabled="!date"
            @click="focus(date)"
          >
            {{ name }}<span>{{ date ?? '—' }}　↗</span>
          </button>
          <h4>模型星图　/　请求占比</h4>
          <div
            v-for="model in r.topModels.slice(0, 5)"
            :key="model.model"
            class="row model"
            :style="{ '--share': model.requestShare + '%' }"
          >
            {{ model.model }} <span>{{ percent(model.requestShare) }}</span>
          </div>
          <p>
            TTFT　{{ s.avgFirstTokenMs == null ? '—' : s.avgFirstTokenMs + ' ms' }}　·　流式
            {{ percent(s.streamRatio) }}
          </p>
          <p>超越全站 {{ percent(s.sitePercentile) }} 的活跃用户</p>
          <div class="row">
            <button :disabled="month === 1" @click="month--">‹</button>
            <h4>2026 年 {{ month }} 月</h4>
            <button :disabled="month === 12" @click="month++">›</button>
          </div>
          <div class="calendar">
            <span v-for="day in '日一二三四五六'" :key="day">{{ day }}</span
            ><button
              v-for="(day, i) in calendar"
              :key="day.date"
              :title="day.date"
              :disabled="!day.lit"
              :style="{ gridColumnStart: i === 0 ? new Date(2026, month - 1, 1).getDay() + 1 : undefined }"
              @click="focus(day.date)"
            >
              {{ i + 1 }}
            </button>
          </div>
        </aside>
        <div v-if="poster" class="poster" @click.self="poster = ''">
          <img :src="poster" alt="年度海报" />
          <div>
            <button @click="poster = ''">关闭</button>
            <a class="gold" :href="poster" download="AiNexus-2026.png">下载 PNG</a>
          </div>
        </div>
      </template>
    </template>
  </main>
</template>
