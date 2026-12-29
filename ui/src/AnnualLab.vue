<script setup lang="ts">
import { ref, computed } from 'vue'
import { format, percent, speedStats, duration, type AnnualReport2026 } from './annualReportThemes'
import AnnualInsights from './AnnualInsights.vue'
const props = defineProps<{ r: AnnualReport2026; stats: string[][] }>()
const emit = defineEmits<{ close: []; focus: [date: string] }>()
const r = computed(() => props.r),
  s = computed(() => props.r.summary),
  m = computed(() => props.r.milestones)
const tab = ref(0),
  pane = ref<HTMLElement>()
function switchTab(index: number) {
  tab.value = index
  pane.value?.scrollTo(0, 0)
}
function focus(date?: string | null) {
  if (date) emit('focus', date)
}
const hour = ref(props.r.milestones.peakHour ?? 0),
  month = ref(Number(props.r.milestones.lastActiveDate?.slice(5, 7)) || 1)
const bars = computed(() => {
  const hours = Array.from({ length: 24 }, (_, i) => r.value?.hourly.find((x) => x.hour === i)?.requests ?? 0)
  const max = Math.max(1, ...hours)
  return hours.map((n) => ({ n, height: `${Math.max(2, (n / max) * 100)}%` }))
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
</script>
<template>
  <aside class="panel" ref="pane">
    <div class="row">
      <h3>数据实验室</h3>
      <button aria-label="关闭数据" @click="emit('close')">×</button>
    </div>
    <nav class="lab-tabs">
      <button
        v-for="(name, i) in ['总览与节律', '模型与兵器谱', '勋章与日历']"
        :class="{ gold: tab === i }"
        @click="switchTab(i)"
      >
        {{ name }}
      </button>
    </nav>
    <template v-if="tab === 0"
      ><div class="six">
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
      <AnnualInsights :r="r" kind="week" />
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
      <AnnualInsights :r="r" kind="moments" />
      <p>超越全站 {{ percent(s.sitePercentile) }} 的活跃用户</p></template
    >
    <template v-if="tab === 1"
      ><h4>模型星图　/　请求占比</h4>
      <div
        v-for="model in r.topModels.slice(0, 5)"
        :key="model.model"
        class="row model"
        :style="{ '--share': model.requestShare + '%' }"
      >
        {{ model.model }} <span>{{ percent(model.requestShare) }}</span>
      </div>
      <AnnualInsights :r="r" kind="models" />
      <h4>速度与思考</h4>
      <p v-for="[name, n] in speedStats(r)">{{ name }}　{{ n }}</p>
      累计思考 {{ duration(r) }}</template
    >
    <template v-if="tab === 2"
      ><AnnualInsights :r="r" kind="badges" />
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
    </template>
  </aside>
</template>
