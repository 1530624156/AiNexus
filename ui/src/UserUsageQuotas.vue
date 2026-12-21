<script setup lang="ts">
import type { Quota } from './api'

defineProps<{ quotas: Quota[] }>()

function periodLabel(period: string) {
  return { DAY: '日', WEEK: '周', MONTH: '月', YEAR: '年' }[period] ?? period
}

function limits(row: Quota) {
  return [
    { name: '个人配额', used: row.personalUsed, limit: row.personalQuota, remaining: row.personalRemaining },
    { name: '组共享配额', used: row.groupUsed, limit: row.effectiveGroupQuota ?? row.groupQuota, remaining: row.groupRemaining },
  ]
}
</script>

<template>
  <section class="personal-quotas">
    <header>
      <h3>剩余配额</h3>
      <span>当前周期 · 不受筛选条件影响</span>
    </header>
    <article v-for="quota in quotas" :key="quota.userGroup">
      <div class="group">
        <b>{{ quota.userGroup }}</b>
        <span>按{{ periodLabel(quota.period) }}结算</span>
      </div>
      <div v-for="item in limits(quota)" :key="item.name" class="limit">
        <div class="line">
          <span>{{ item.name }}</span>
          <strong>{{ item.remaining == null ? '不限制' : `剩余 ${item.remaining.toLocaleString()} Token` }}</strong>
        </div>
        <template v-if="item.limit">
          <div class="meter"><i :style="{ width: `${Math.min(100, item.used / item.limit * 100)}%` }" /></div>
          <span>已用 {{ item.used.toLocaleString() }} / {{ item.limit.toLocaleString() }} Token</span>
        </template>
      </div>
      <div v-if="quota.period === 'DAY' && quota.dailyTotalGroupQuota" class="schedule">
        当日组总额度 {{ quota.dailyTotalGroupQuota.toLocaleString() }} Token
        <span v-if="quota.nextQuotaActivationTime"> · 下次追加 {{ quota.nextQuotaActivationTime }}</span>
      </div>
    </article>
    <p v-if="!quotas.length">当前未分配用户组配额。</p>
  </section>
</template>

<style scoped>
.personal-quotas { padding: 20px 22px; font-size: 12px; color: #626681; }
header, .line { display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap; }
h3 { margin: 0; font-size: 16px; color: var(--glass-ink); }
article { display: grid; grid-template-columns: minmax(120px, .65fr) repeat(2, minmax(0, 1fr)); gap: 12px 28px; padding-top: 18px; margin-top: 18px; border-top: 1px solid var(--glass-line); overflow-wrap: anywhere; }
.group b { display: block; margin-bottom: 6px; color: var(--glass-ink); font-size: 14px; }
strong { color: var(--glass-violet-deep); font-variant-numeric: tabular-nums; }
.meter { margin: 9px 0; background: rgba(112, 69, 234, .1); border-radius: 5px; }
.meter i { display: block; height: 6px; background: var(--glass-violet); border-radius: inherit; }
.schedule { grid-column: 3; }
@media (max-width: 760px) {
  .personal-quotas { padding: 16px 14px; }
  article { grid-template-columns: 1fr; gap: 16px; }
  .group { display: flex; align-items: baseline; gap: 10px; }
  .schedule { grid-column: 1; }
}
</style>
