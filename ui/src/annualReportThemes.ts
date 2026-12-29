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
export interface AnnualReport2026 {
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
export const getAnnualReport = (signal: AbortSignal) =>
  api.get<AnnualReport2026>('/console/annual-report/2026', { signal })
export const percent = (n: number) => +n.toFixed(1) + '%'
export const format = (n: number) => n.toLocaleString('en-US')
