<script setup lang="ts">
defineEmits<{annual: []}>()
import { computed, ref, watch } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { portalApi, type ApiKey, type ModelUsage, type PersonalUsage, type Quota, type TokenActivity } from './api'
import UserUsageActivity from './UserUsageActivity.vue'
import UserUsageQuotas from './UserUsageQuotas.vue'

const range = ref('all')
const startDate = ref('')
const endDate = ref('')
const selectedKey = ref('')
const selectedModel = ref('')
const metric = ref<'requests' | 'totalTokens'>('requests')
const keys = ref<ApiKey[]>([])
const records = ref<ModelUsage[]>([])
const overview = ref<PersonalUsage>()
const quotas = ref<Quota[]>()
const activity = ref<TokenActivity>()
const detailsLoading = ref(false)
const modelsLoading = ref(false)
const loading = computed(() => detailsLoading.value || modelsLoading.value)
const error = ref('')
const refresh = ref(0)

const dateHint = computed(() => {
  if (range.value !== 'custom') return ''
  if (!startDate.value || !endDate.value) return '请选择开始和结束日期'
  if (endDate.value < startDate.value) return '结束日期不能早于开始日期'
  const limit = new Date(`${startDate.value}T00:00:00Z`)
  const month = limit.getUTCMonth()
  limit.setUTCFullYear(limit.getUTCFullYear() + 2)
  if (limit.getUTCMonth() !== month) limit.setUTCDate(0)
  return endDate.value > limit.toISOString().slice(0, 10) ? '自定义时间区间最长为两年' : ''
})

// Audit app names can still identify keys if their current labels are unavailable.
watch(refresh, async (_, __, onCleanup) => {
  let cancelled = false
  onCleanup(() => { cancelled = true })
  const response = await portalApi.keys().catch(() => null)
  if (!cancelled && response) keys.value = response.data
}, { immediate: true })

const timeWindow = computed(() => range.value === 'custom'
  ? { range: range.value, startDate: startDate.value, endDate: endDate.value }
  : { range: range.value })

function resetFilters() {
  range.value = 'all'
  selectedKey.value = selectedModel.value = startDate.value = endDate.value = ''
}

watch([timeWindow, refresh], async (_, __, onCleanup) => {
  records.value = []
  error.value = ''
  modelsLoading.value = false
  if (dateHint.value) return
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  modelsLoading.value = true
  try {
    const report = await portalApi.modelUsage(timeWindow.value, controller.signal)
    if (!controller.signal.aborted) records.value = report.data
  } catch {
    if (!controller.signal.aborted) error.value = '模型用量加载失败，请刷新重试'
  } finally {
    if (!controller.signal.aborted) modelsLoading.value = false
  }
}, { immediate: true })

watch([timeWindow, selectedKey, selectedModel, refresh], async (_, __, onCleanup) => {
  overview.value = undefined
  activity.value = undefined
  detailsLoading.value = false
  if (dateHint.value) return
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  const params = { ...timeWindow.value, apiKey: selectedKey.value || undefined, model: selectedModel.value || undefined }
  detailsLoading.value = true
  const [summary, calendar] = await Promise.allSettled([
    portalApi.usage(params, controller.signal),
    portalApi.tokenActivity(params, controller.signal),
  ])
  if (controller.signal.aborted) return
  if (summary.status === 'fulfilled') {
    overview.value = summary.value.data
    quotas.value = summary.value.data.quotas
  } else {
    quotas.value = undefined
  }
  if (calendar.status === 'fulfilled') activity.value = calendar.value.data
  detailsLoading.value = false
}, { immediate: true })

const modelOptions = computed(() => {
  const names = new Set(overview.value?.models ?? records.value.map(row => row.model))
  if (selectedModel.value) names.add(selectedModel.value)
  return [...names].sort()
})

const metrics = computed(() => {
  const data = overview.value
  if (!data) return []
  return [
    { label: '总 Token', value: data.totalTokens },
    { label: '输入 Token', value: data.inputTokens },
    { label: '输出 Token', value: data.outputTokens },
    { label: '缓存 Token', value: data.cacheTokens, note: `命中率 ${data.cacheHitRate.toFixed(2)}%` },
    { label: '请求量', value: data.requests },
    { label: '异常调用', value: data.errors },
  ]
})

const keyOptions = computed(() => {
  const options = new Map(keys.value.map(key => [
    key.appName, key.remark ? `${key.remark} · ${key.tokenMasked}` : key.tokenMasked,
  ]))
  for (const name of overview.value?.apiKeys ?? []) {
    if (!options.has(name)) options.set(name, name)
  }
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
    .filter(row => !selectedModel.value || row.model === selectedModel.value)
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
        <p class="eyebrow">PERSONAL USAGE</p>
        <h2>用量概览</h2>
      </div>
      <button class="annual-pill" @click="$emit('annual')">✦ 开启 2026 年度报告 ↗</button>
      <el-button :icon="Refresh" circle plain aria-label="刷新用量" :loading="loading" :disabled="!!dateHint" @click="refresh++" />
    </div>
    <section class="summary-panel">
      <div class="filters">
        <el-select v-model="selectedKey" filterable :empty-values="[null, undefined]" placeholder="全部 API Key" aria-label="API Key" class="key-select">
          <el-option label="全部 API Key" value="" />
          <el-option v-for="[name, label] in keyOptions" :key="name" :label="label" :value="name" />
        </el-select>
        <el-select v-model="selectedModel" filterable :empty-values="[null, undefined]" placeholder="全部模型" aria-label="模型" class="model-select">
          <el-option label="全部模型" value="" />
          <el-option v-for="name in modelOptions" :key="name" :label="name" :value="name" />
        </el-select>
        <el-select v-model="range" aria-label="统计时间范围" class="time-select">
          <el-option label="全部时间" value="all" />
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
        <el-button text @click="resetFilters">重置</el-button>
      </div>
      <div v-loading="detailsLoading" class="summary" aria-live="polite">
        <dl v-if="overview" class="metrics-list">
          <div v-for="item in metrics" :key="item.label">
            <dt>{{ item.label }}</dt>
            <dd>{{ item.value.toLocaleString() }}</dd>
            <small v-if="item.note">{{ item.note }}</small>
          </div>
        </dl>
        <p v-else class="empty-note">{{ dateHint || (detailsLoading ? '' : '用量概览加载失败，请刷新重试') }}</p>
      </div>
    </section>
    <section v-if="!dateHint" class="model-report">
      <div class="section-heading">
        <h3>模型用量</h3>
        <el-segmented v-model="metric" aria-label="统计口径" :options="[
          { label: '调用次数', value: 'requests' },
          { label: 'Token 用量', value: 'totalTokens' },
        ]" />
      </div>
      <div v-loading="modelsLoading" class="results" aria-live="polite">
        <p v-if="error || !rows.length" class="empty-note">{{ error || (modelsLoading ? '' : '所选时间内暂无模型用量') }}</p>
        <table v-else aria-label="模型用量分布">
          <thead>
            <tr>
              <th scope="col">模型</th>
              <th scope="col">{{ metric === 'requests' ? '调用次数' : 'Token 用量' }}</th>
              <th scope="col">{{ selectedModel ? '占全部模型' : metric === 'requests' ? '调用占比' : 'Token 占比' }}</th>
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
    <UserUsageActivity v-if="activity" :activity="activity" :all-time="range === 'all'" />
    <section v-else-if="!detailsLoading && !dateHint" class="empty-note">每日活跃度加载失败，请刷新重试</section>
    <UserUsageQuotas v-if="quotas" :quotas="quotas" />
  </section>
</template>

<style scoped>
.user-page-head { flex-direction: row; align-items: center; }
.user-usage > section + section { margin-top: 18px; }
.summary-panel, .model-report { overflow: hidden; }
.summary { min-height: 108px; border-top: 1px solid var(--glass-line); }
.metrics-list { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); margin: 0; padding: 20px 0; row-gap: 20px; }
.metrics-list div { padding: 0 20px; border-left: 1px solid var(--glass-line); }
.metrics-list div:first-child { border: 0; }
.metrics-list dt, .metrics-list small { color: #626681; font-size: 12px; }
.metrics-list dd { margin: 6px 0 0; font-size: clamp(17px, 1.5vw, 23px); font-weight: 650; font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.metrics-list div:first-child dd { color: var(--glass-violet-deep); }
.metrics-list small { display: block; margin-top: 4px; font-size: 11px; }
.section-heading { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; padding: 16px 22px; }
h3 { margin: 0; font-size: 16px; }
.model-select { width: 200px; }
.filters .el-button { margin-left: auto; }
@media (max-width: 1220px) {
  .metrics-list { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .metrics-list div:nth-child(4) { border: 0; }
}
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
  .filters, .section-heading { padding: 14px; }
  .metrics-list { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .metrics-list div { padding: 0 14px; }
  .metrics-list div:nth-child(odd) { border: 0; }
  .metrics-list div:nth-child(4) { border-left: 1px solid var(--glass-line); }
  .model-select { order: 1; width: calc(100% - 72px); }
  .filters .el-button { order: 2; }
  .dates { order: 3; }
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
