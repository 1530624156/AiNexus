<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import type { TokenActivity } from './api'

const props = defineProps<{ activity: TokenActivity; allTime: boolean }>()
const scroller = ref<HTMLElement>()

onMounted(() => {
  if (scroller.value) scroller.value.scrollLeft = scroller.value.scrollWidth
})

const days = computed(() => {
  const { startDate, endDate, days } = props.activity
  const lookup = new Map(days.map(day => [day.date, day]))
  const max = Math.max(1, ...days.map(day => day.totalTokens))
  const result = []
  const cursor = new Date(`${startDate}T00:00:00Z`)
  const end = new Date(`${endDate}T00:00:00Z`)
  while (cursor <= end) {
    const date = cursor.toISOString().slice(0, 10)
    const day = lookup.get(date)
    const tokens = day?.totalTokens ?? 0
    result.push({
      date, ratio: tokens / max, weekday: cursor.getUTCDay() + 1,
      label: `${date} · ${tokens.toLocaleString()} Token · ${(day?.requests ?? 0).toLocaleString()} 次请求`,
    })
    cursor.setUTCDate(cursor.getUTCDate() + 1)
  }
  return result
})
</script>

<template>
  <section class="personal-activity">
    <header>
      <h3>每日 Token 活跃度</h3>
      <span>{{ allTime ? '最近 52 周 · ' : '' }}{{ activity.activeDays }} 个活跃日 · {{ activity.totalTokens.toLocaleString() }} Token</span>
    </header>
    <div ref="scroller" class="scroll">
      <div v-if="days.length > 31" class="calendar">
        <el-tooltip v-for="day in days" :key="day.date" :content="day.label" placement="top">
          <i :class="`level-${Math.ceil(day.ratio * 4)}`" :style="{ gridRow: day.weekday }" :aria-label="day.label" />
        </el-tooltip>
      </div>
      <div v-else class="bars">
        <el-tooltip v-for="day in days" :key="day.date" :content="day.label" placement="top">
          <div :aria-label="day.label">
            <i :style="{ height: `${day.ratio * 65}px` }" />
            <small>{{ day.date.slice(5).replace('-', '/') }}</small>
          </div>
        </el-tooltip>
      </div>
    </div>
    <footer>
      <span>{{ activity.startDate }} 至 {{ activity.endDate }}</span>
      <span v-if="days.length > 31" class="legend">少<i v-for="level in 5" :key="level" :class="`level-${level - 1}`" />多</span>
    </footer>
  </section>
</template>

<style scoped>
.personal-activity { padding: 20px 22px; color: #626681; font-size: 12px; }
header, footer, .legend { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; justify-content: space-between; }
h3 { margin: 0; color: var(--glass-ink); font-size: 16px; }
.scroll { overflow-x: auto; padding: 18px 0 12px; }
.calendar { display: grid; grid-template-rows: repeat(7, 1fr); grid-auto-flow: column; grid-auto-columns: minmax(11px, 1fr); gap: 4px; }
i { display: block; height: 13px; border-radius: 3px; background: rgba(104, 92, 166, .1); }
.level-1 { background: #c7b7fc; }
.level-2 { background: #a38aef; }
.level-3 { background: #8059e4; }
.level-4 { background: var(--glass-violet-deep); }
.legend { gap: 4px; }
.legend i { width: 12px; height: 12px; }
.bars { display: flex; align-items: flex-end; min-height: 85px; }
.bars div { display: grid; justify-items: center; gap: 6px; flex: 1 0 36px; }
.bars i { width: 55%; max-width: 40px; min-height: 2px; background: var(--glass-violet); }
.scroll i:hover { outline: 1px solid var(--glass-ink); }
@media (max-width: 680px) {
  .personal-activity { padding: 16px 14px; }
}
</style>
