<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { portalApi, type ApiKey, type ModelUsage } from './api'

const range = ref('today')
const startDate = ref('')
const endDate = ref('')
const selectedKey = ref('')
const metric = ref<'requests' | 'totalTokens'>('requests')
const keys = ref<ApiKey[]>([])
const records = ref<ModelUsage[]>([])
const loading = ref(false)
const error = ref('')
const refresh = ref(0)

const dateHint = computed(() => {
  if (range.value !== 'custom') return ''
  if (!startDate.value || !endDate.value) return '请选择开始和结束日期'
  return endDate.value < startDate.value ? '结束日期不能早于开始日期' : ''
})

// Audit app names can still identify keys if their current labels are unavailable.
watch(refresh, async (_, __, onCleanup) => {
  let cancelled = false
  onCleanup(() => { cancelled = true })
  const response = await portalApi.keys().catch(() => null)
  if (!cancelled && response) keys.value = response.data
}, { immediate: true })

watch([range, startDate, endDate, refresh], async (_, __, onCleanup) => {
  records.value = []
  error.value = ''
  loading.value = false
  if (dateHint.value) return
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  const custom = range.value === 'custom'
  loading.value = true
  try {
    const report = await portalApi.modelUsage({
      range: range.value,
      startDate: custom ? startDate.value : undefined,
      endDate: custom ? endDate.value : undefined,
    }, controller.signal)
    if (!controller.signal.aborted) records.value = report.data
  } catch (err: any) {
    if (controller.signal.aborted) return
    error.value = err.response?.data?.error?.code === 'invalid_usage_date_range'
      ? '自定义时间区间最长为两年'
      : '用量加载失败，请刷新重试'
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}, { immediate: true })

const keyOptions = computed(() => {
  const options = new Map(keys.value.map(key => [
    key.appName, key.remark ? `${key.remark} · ${key.tokenMasked}` : key.tokenMasked,
  ]))
  // Keep previously revoked keys selectable when their audit history is still available.
  for (const { appName } of records.value) {
    if (appName && !options.has(appName)) options.set(appName, appName)
  }
  if (selectedKey.value && !options.has(selectedKey.value)) options.set(selectedKey.value, selectedKey.value)
  return options
})

const rows = computed(() => {
  const values = new Map<string, number>()
  let total = 0
  for (const record of records.value) {
    if (selectedKey.value && record.appName !== selectedKey.value) continue
    const value = record[metric.value]
    total += value
    values.set(record.model, (values.get(record.model) ?? 0) + value)
  }
  return Array.from(values, ([model, value]) => ({ model, value, share: total ? value / total * 100 : 0 }))
    .sort((a, b) => b.value - a.value || a.model.localeCompare(b.model))
})

function percent(share: number) {
  return share > 0 && share < 0.01 ? '<0.01%' : `${share.toFixed(2)}%`
}
</script>

<template>
  <section class="user-page user-usage">
    <div class="user-page-head">
      <div>
        <p class="eyebrow">MODEL USAGE</p>
        <h2>模型用量</h2>
      </div>
      <el-button :icon="Refresh" circle plain aria-label="刷新用量" :loading="loading" :disabled="!!dateHint" @click="refresh++" />
    </div>
    <section class="model-report">
      <div class="filters">
        <el-select v-model="selectedKey" filterable :empty-values="[null, undefined]" placeholder="全部 API Key" aria-label="API Key" class="key-select">
          <el-option label="全部 API Key" value="" />
          <el-option v-for="[name, label] in keyOptions" :key="name" :label="label" :value="name" />
        </el-select>
        <el-select v-model="range" aria-label="统计时间范围" class="time-select">
          <el-option label="今日" value="today" />
          <el-option label="近 24 小时" value="24h" />
          <el-option label="本周" value="week" />
          <el-option label="本月" value="month" />
          <el-option label="近 30 天" value="30d" />
          <el-option label="自定义" value="custom" />
        </el-select>
        <div v-if="range === 'custom'" class="dates">
          <span class="from">从</span>
          <el-date-picker v-model="startDate" type="date" value-format="YYYY-MM-DD" placeholder="开始日期" aria-label="开始日期" />
          <span>至</span>
          <el-date-picker v-model="endDate" type="date" value-format="YYYY-MM-DD" placeholder="结束日期" aria-label="结束日期" />
        </div>
        <el-segmented v-model="metric" aria-label="统计口径" :options="[
          { label: '调用次数', value: 'requests' },
          { label: 'Token 用量', value: 'totalTokens' },
        ]" />
      </div>
      <div v-loading="loading" class="results" aria-live="polite">
        <p v-if="dateHint || error || !rows.length" class="empty-note">{{ dateHint || error || (loading ? '' : '所选时间内暂无模型用量') }}</p>
        <table v-else aria-label="模型用量分布">
          <thead>
            <tr>
              <th scope="col">模型</th>
              <th scope="col">{{ metric === 'requests' ? '调用次数' : 'Token 用量' }}</th>
              <th scope="col">{{ metric === 'requests' ? '调用占比' : 'Token 占比' }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in rows" :key="row.model">
              <th scope="row">{{ row.model }}</th>
              <td>{{ row.value.toLocaleString() }}</td>
              <td>
                <div class="share">
                  <span class="track" aria-hidden="true"><i :style="{ width: `${row.share}%` }" /></span>
                  <b>{{ percent(row.share) }}</b>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </section>
</template>

<style scoped>
.user-page-head { flex-direction: row; align-items: center; }
.model-report { overflow: hidden; }
.filters, .dates, .share { display: flex; align-items: center; gap: 10px; }
.filters { flex-wrap: wrap; padding: 18px 22px; }
.key-select { width: 260px; }
.time-select { width: 136px; }
.dates { color: var(--glass-muted); font-size: 12px; }
.dates :deep(.el-date-editor) { width: 152px; }
.from { display: none; }
.el-segmented {
  margin-left: auto;
  --el-segmented-bg-color: rgba(104, 92, 166, .08);
  --el-segmented-item-selected-bg-color: var(--glass-violet-deep);
  --el-border-radius-base: 9px;
}
.results { min-height: 150px; border-top: 1px solid var(--glass-line); }
.empty-note { margin: 0; padding: 64px 16px; text-align: center; color: var(--glass-muted); }
table { width: 100%; table-layout: fixed; border-collapse: collapse; font-size: 14px; font-variant-numeric: tabular-nums; }
th, td { padding: 18px 22px; text-align: right; overflow-wrap: anywhere; }
th:first-child { width: 38%; text-align: left; }
th:nth-child(2) { width: 21%; }
thead th { padding-block: 12px; background: rgba(104, 92, 166, .045); color: #606483; font-size: 12px; font-weight: 500; }
tbody th { font: 500 14px/1.5 'DM Mono', monospace; }
tbody tr + tr { border-top: 1px solid var(--glass-line); }
tbody tr:hover { background: rgba(255, 255, 255, .45); }
.share b { min-width: 70px; color: var(--glass-violet-deep); font-weight: 600; }
.track { flex: 1; background: rgba(112, 69, 234, .1); border-radius: 5px; }
.track i { display: block; height: 7px; border-radius: inherit; background: var(--glass-violet); }
@media (max-width: 680px) {
  .filters { padding: 14px; }
  .key-select { flex: 1; min-width: 120px; }
  .time-select { width: 112px; }
  .el-segmented, .dates { width: 100%; }
  .dates { display: grid; grid-template-columns: auto minmax(0, 1fr); }
  .from { display: inline; }
  .dates :deep(.el-date-editor) { width: 100%; }
  th, td { padding: 14px 10px; }
  table, tbody th { font-size: 12px; }
  th:nth-child(2) { width: 30%; }
  .share { flex-direction: column-reverse; align-items: stretch; gap: 5px; }
  .share b { min-width: 0; }
  .track { flex: auto; }
  .track i { height: 4px; }
}
</style>
