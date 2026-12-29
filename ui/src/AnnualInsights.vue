<script setup lang="ts">
import { computed } from 'vue'
import {
  format,
  percent,
  timeOf,
  seconds,
  records,
  keyLabel,
  familiesOf,
  badgeIcon,
  type AnnualReport2026,
} from './annualReportThemes'
const props = defineProps<{
  r: AnnualReport2026
  kind: 'week' | 'moments' | 'models' | 'badges'
  nightOnly?: boolean
}>()
const badges = computed(() => props.r.badges?.filter(Boolean) ?? [])
const week = computed(() => props.r.weekdays?.filter(Boolean) ?? [])
const max = computed(() => Math.max(1, ...week.value.map((v) => v.requests || 0)))
</script>
<template>
  <div v-if="kind === 'week'" class="week-block">
    <div class="row">
      <b>{{ r.rhythm?.rhythmTag || '一周节律' }}</b
      ><span v-if="r.rhythm?.weekendRatio != null">周末 {{ percent(r.rhythm.weekendRatio) }}</span>
    </div>
    <div v-if="week.length" class="week-bars">
      <div v-for="w in week" :key="w.dayOfWeek">
        <strong>{{ format(w.requests) }}</strong
        ><i :style="{ height: Math.max(1, (w.requests / max) * 54) + 'px' }" />{{ w.label }}
      </div>
    </div>
    <p v-else>暂无星期分布</p>
    <p v-if="r.rhythm?.rhythmSummary">{{ r.rhythm.rhythmSummary }}</p>
  </div>
  <div v-else-if="kind === 'moments'" class="moment-grid">
    <section v-for="([title, item], i) in records(r).slice(0, nightOnly ? 2 : 4)" :key="title">
      <span>{{ ['☾', '☀', '◈', '◷'][i] }}　{{ title }}</span>
      <template v-if="item"
        ><strong>{{
          i === 3
            ? seconds(item.latencyMs)
            : i === 2
              ? format(item.totalTokens, ' Token')
              : timeOf(item.time || item.dateTime)
        }}</strong>
        <div>{{ item.date }} · {{ item.model }}</div></template
      >
      <p v-else>暂无记录</p>
    </section>
  </div>
  <template v-else-if="kind === 'models'">
    <div class="family-list">
      <span v-for="f in familiesOf(r)" :key="f.label" :style="{ borderColor: f.color }"
        >{{ f.label }}　{{ percent(f.share) }}</span
      >
    </div>
    <h4>主力 API Key · 请求占比</h4>
    <div
      class="row model"
      v-for="(key, i) in r.arsenal?.topApiKeys?.filter(Boolean).slice(0, 3)"
      :key="i"
      :style="{ '--share': percent(key.requestShare) }"
    >
      {{ keyLabel(key.name) }} <span>{{ percent(key.requestShare) }}</span>
    </div>
    <p v-if="!r.arsenal?.topApiKeys?.length">暂无应用统计</p>
    <div class="type-list">
      <span>流式 {{ percent(r.summary.streamRatio) }}</span
      ><span v-for="type in r.arsenal?.apiTypes?.filter(Boolean)" :key="type.apiType"
        >{{ type.label || type.apiType }} {{ percent(type.requestShare) }}</span
      >
    </div>
  </template>
  <template v-else>
    <div class="row">
      <b>年度勋章</b
      ><span v-if="badges.length">已解锁 {{ badges.filter((b) => b.unlocked).length }} / {{ badges.length }}</span>
    </div>
    <div class="badge-wall">
      <section
        v-for="(badge, i) in badges"
        :key="badge.id"
        :class="{
          earned: badge.unlocked,
          special: /sponsor|公益|赞助/i.test(badge.id + badge.name) && badge.unlocked,
        }"
        :style="{ '--order': i }"
      >
        <i>{{ badgeIcon(badge.icon) }}</i
        ><b>{{ badge.name }}</b
        ><span>{{ badge.unlocked ? badge.metricText : badge.condition }}</span>
      </section>
    </div>
    <p v-if="!badges.length">勋章记录暂未生成</p>
    <div v-if="r.account.isSponsor" class="sponsor-gift">♥　公益赞助彩蛋　·　感谢你为大家点亮一颗星。</div>
  </template>
</template>
