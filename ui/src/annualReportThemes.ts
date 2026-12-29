import { api } from './api'
export const themes = {
  openai: ['翠环星城', '#050b0d', '#091a1d', '#4ade80', '#f4e08a'],
  claude: ['琥珀穹城', '#0f0806', '#21120c', '#f59e0b', '#fb7185'],
  gemini: ['星澜穹宇', '#050817', '#0e1938', '#60a5fa', '#c084fc'],
  deepseek: ['深海晶城', '#040914', '#081b33', '#38bdf8', '#818cf8'],
  qwen: ['紫宸星城', '#090514', '#130b29', '#a855f7', '#f4e08a'],
  other: ['曜金圣殿', '#08070d', '#1b142c', '#eab308', '#c084fc'],
}
type Theme = keyof typeof themes
type Volume = { requests: number; totalTokens: number }
type Tokens = { inputTokens: number; outputTokens: number; cacheTokens: number; cacheHitRate: number }
type Family = Volume & { family: string; themeKey: Theme; requestShare: number }
export type Day = Volume & Tokens & { date: string; topModel: string; topFamily: string; themeKey: Theme }
export interface AnnualMoment {
  date: string
  time: string
  dateTime: string
  model: string
  totalTokens: number
  latencyMs?: number | null
}
export interface AnnualReport2026V2Extension {
  monthlyFull: (Volume & { month: string; activeDays: number })[]
  weekdays: (Volume & { dayOfWeek: number; label: string })[]
  rhythm: {
    weekdayRequests: number
    weekendRequests: number
    weekendRatio: number
    rhythmTag: string
    rhythmSummary: string
  }
  moments: {
    latestNightCall: AnnualMoment | null
    earliestMorningCall: AnnualMoment | null
    maxTokenRequest: AnnualMoment | null
    longestLatencyRequest: (AnnualMoment & { latencyMs: number }) | null
  }
  speed: {
    totalLatencyMs: number
    totalThinkMinutes: number
    totalThinkHours: number
    fastestFirstTokenMs: number | null
    p50LatencyMs: number | null
    p95LatencyMs: number | null
    errorRequests: number
    bestZeroErrorStreakDays: number
  }
  conversions: {
    estimatedChars: number
    threeBodyBooks: number
    codeLines: number
    outputInputRatio: number
    avgTokensPerRequest: number
    dialogStyle: string
    dialogStyleDesc: string
  }
  evolution: {
    earlyPeriodLabel: string
    earlyTopModel: string | null
    latePeriodLabel: string
    lateTopModel: string | null
    shifted: boolean
    peakMonth: string | null
    peakMonthTokens: number
    peakMonthRequests: number
  }
  arsenal: {
    topApiKeys: { name: string; requests: number; requestShare: number; totalTokens: number }[]
    apiTypes: { apiType: string; label: string; requests: number; requestShare: number }[]
  }
  radar: { key: string; label: string; score: number }[]
  badges: { id: string; name: string; icon: string; unlocked: boolean; metricText: string; condition: string }[]
}
type Extension = {
  [K in keyof AnnualReport2026V2Extension]?:
    | (AnnualReport2026V2Extension[K] extends unknown[]
        ? AnnualReport2026V2Extension[K]
        : Partial<AnnualReport2026V2Extension[K]>)
    | null
}
export interface AnnualReport2026 extends Extension {
  year: number
  generatedAt: string
  timezone: string
  coverageStart: string
  coverageEnd: string
  account: {
    id: number
    username: string
    createdAt: string | null
    companionDays: number
    authorizedModelCount: number
    isSponsor: boolean
  }
  hasActivity: boolean
  heightMetric: 'tokens' | 'requests' | 'none'
  city: {
    themeKey: Theme
    cityName: string
    cityEnglish: string
    dominantFamily: string
    dominantFamilyLabel: string
    personaTitle: string
    personaTagline: string
    personaReason: string
  }
  summary: Tokens & {
    totalTokens: number
    totalRequests: number
    successRequests: number
    successRate: number
    distinctModelCount: number
    activeDays: number
    activeHours: number
    longestStreakDays: number
    longestStreakStart: string | null
    longestStreakEnd: string | null
    streamRatio: number
    avgFirstTokenMs: number | null
    avgLatencyMs: number | null
    sitePercentile: number
    siteActiveUsers: number
  }
  milestones: {
    firstActiveDate: string | null
    firstActiveTime: string | null
    firstActiveModel: string | null
    lastActiveDate: string | null
    lastActiveTime: string | null
    peakDay: (Volume & { date: string; topModel: string; cacheHitRate: number }) | null
    peakHour: number | null
    peakHourRequests: number
    lateNightRatio: number
  }
  hourly: (Volume & { hour: number })[]
  topModels: (Family & { model: string; tokenShare: number; cacheTokens: number })[]
  families: Family[]
  daily: Day[]
  monthly: (Volume & { month: string; activeDays: number })[]
}
export const badgeIcons: Record<string, string> = {
  sunrise: '☀',
  moon: '☾',
  sparkles: '✧',
  orbit: '◈',
  zap: '★',
  flame: '✺',
  bolt: 'ϟ',
  brain: '♢',
  compass: '✦',
  crown: '♛',
}
export function badgeIcon(icon?: string | null) {
  const key = icon?.trim()
  if (!key) return '✦'
  const mapped = badgeIcons[key.toLowerCase()]
  if (mapped) return mapped
  return /^[a-z0-9_-]+$/i.test(key) ? '✦' : key
}
export const getAnnualReport = (signal: AbortSignal) =>
  api.get<AnnualReport2026>('/console/annual-report/2026', { signal })
type Numeric = number | null | undefined
export const format = (n: Numeric, suffix = '') =>
  typeof n === 'number' && Number.isFinite(n) ? n.toLocaleString('en-US') + suffix : '—'
export const percent = (n: Numeric) => (n == null ? '—' : format(+n.toFixed(1), '%'))
export const timeOf = (value?: string | null) => value?.match(/\d{2}:\d{2}(?::\d{2})?/)?.[0] || '—'
export const hourOf = (n: Numeric) => (n == null ? '—' : String(n).padStart(2, '0') + ':00')
export const seconds = (ms: Numeric) => (ms == null ? '—' : format(ms / 1000, ' 秒'))
export const duration = (r: AnnualReport2026) => {
  const minutes = r.speed?.totalThinkMinutes
  if (minutes == null) return format(r.speed?.totalThinkHours, ' 小时')
  return `${Math.floor(minutes / 60)} 小时 ${Math.floor(minutes % 60)} 分钟`
}
export function keyLabel(name?: string) {
  const label = name?.trim()
  if (!label || /(?:sk[-_]|bearer\s|api[_-]?key\s*[:=]|[a-z\d_-]{20,})/i.test(label)) return '已隐藏名称'
  return label
}
export function records(r: AnnualReport2026) {
  const m = r.moments
  return [
    ['最晚深夜', m?.latestNightCall],
    ['最早清晨', m?.earliestMorningCall],
    ['单次最大用量', m?.maxTokenRequest],
    ['最长思考', m?.longestLatencyRequest],
  ] as const
}
export const familiesOf = (r: AnnualReport2026) =>
  Object.entries(themes).map(([key, theme], i) => {
    const rows = r.families.filter((f) => f.themeKey === key)
    return {
      label: ['OpenAI', 'Claude', 'Gemini', 'DeepSeek', 'Qwen', '其他'][i],
      color: theme[3],
      share: rows.length ? rows.reduce((a, b) => a + b.requestShare, 0) : null,
    }
  })
export function speedStats(r: AnnualReport2026) {
  const v = r.speed
  return [
    ['平均首字 TTFT', format(r.summary.avgFirstTokenMs, ' ms')],
    ['最快首字', format(v?.fastestFirstTokenMs, ' ms')],
    ['P50 延迟', format(v?.p50LatencyMs, ' ms')],
    ['P95 延迟', format(v?.p95LatencyMs, ' ms')],
    ['成功率', percent(r.summary.successRate)],
    ['连续零报错', format(v?.bestZeroErrorStreakDays, ' 天')],
  ]
}
export function monthlyValues(r: AnnualReport2026) {
  const rows = r.monthlyFull?.length ? r.monthlyFull : r.monthly
  return Array.from(
    { length: 12 },
    (_, i) =>
      rows?.find((row) => row?.month === `2026-${String(i + 1).padStart(2, '0')}`)?.[
        r.heightMetric === 'requests' ? 'requests' : 'totalTokens'
      ],
  )
}
