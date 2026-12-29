import axios, { type AxiosError, type AxiosRequestConfig } from 'axios'

const TOKEN_KEY = 'ainexus.console.token'
const USERNAME_KEY = 'ainexus.console.username'
const ROLE_KEY = 'ainexus.console.role'
export const SESSION_EXPIRED_EVENT = 'ainexus:session-expired'

export type Session = { token: string; username: string; role: 'ADMIN' | 'USER' }

type RenewableRequestConfig = AxiosRequestConfig & { _ainexusRenewed?: boolean }

function storedValue(key: string) {
  return localStorage.getItem(key) ?? sessionStorage.getItem(key)
}

export function readStoredSession(): Session | null {
  const token = storedValue(TOKEN_KEY)
  const username = storedValue(USERNAME_KEY)
  const role = storedValue(ROLE_KEY)
  return token && username && (role === 'ADMIN' || role === 'USER') ? { token, username, role } : null
}

export function saveStoredSession(session: Session) {
  sessionExpired = false
  localStorage.setItem(TOKEN_KEY, session.token)
  localStorage.setItem(USERNAME_KEY, session.username)
  localStorage.setItem(ROLE_KEY, session.role)
  sessionStorage.removeItem(TOKEN_KEY)
  sessionStorage.removeItem(USERNAME_KEY)
  sessionStorage.removeItem(ROLE_KEY)
}

export function clearStoredSession() {
  for (const storage of [localStorage, sessionStorage]) {
    storage.removeItem(TOKEN_KEY)
    storage.removeItem(USERNAME_KEY)
    storage.removeItem(ROLE_KEY)
  }
}

export const api = axios.create({ baseURL: '/api', timeout: 20_000 })
api.interceptors.request.use((config) => {
  const token = storedValue(TOKEN_KEY)
  if (token) {
    const authorization = `Bearer ${token}`
    if (typeof config.headers.set === 'function') config.headers.set('Authorization', authorization)
    else config.headers.Authorization = authorization
  }
  return config
})

export type LoginOptions = { passwordEnabled: boolean; githubEnabled: boolean; casEnabled: boolean; legacyBoundGithubOnly: boolean }
export type LoginSettings = LoginOptions & { casServerUrl: string; publicBaseUrl: string }
export type AnnualReportConfig = { enabled: boolean; videoUrl: string; title: string; subtitle: string; posterUrl: string }
export type ManagedFile = { filename: string; url: string; size: number; contentType?: string; updatedAt: string; isAnnualVideo: boolean; isAnnualPoster: boolean }
export type ManagedFileList = { rootDir: string; publicPrefix: string; files: ManagedFile[] }
let renewingSession: Promise<void> | null = null
let sessionExpired = false

function expireSession() {
  if (sessionExpired) return
  sessionExpired = true
  clearStoredSession()
  window.dispatchEvent(new CustomEvent(SESSION_EXPIRED_EVENT))
}

function renewSession() {
  renewingSession ??= api.post<Session>('/auth/renew')
    .then(({ data }) => saveStoredSession(data))
    .finally(() => { renewingSession = null })
  return renewingSession
}

api.interceptors.response.use(undefined, async (error: AxiosError) => {
  const config = error.config as RenewableRequestConfig | undefined
  const path = config?.url ?? ''
  const canRenew = error.response?.status === 401
    && !!config
    && !config._ainexusRenewed
    && !!storedValue(TOKEN_KEY)
    && !path.startsWith('/auth/login')
    && !path.startsWith('/auth/cas/')
    && !path.startsWith('/auth/renew')

  if (!canRenew) {
    if (error.response?.status === 401 && config?._ainexusRenewed) expireSession()
    throw error
  }

  config._ainexusRenewed = true
  try {
    await renewSession()
    return api.request(config)
  } catch {
    expireSession()
    throw error
  }
})

export type Quota = { userGroup: string; period: string; personalQuota?: number | null; personalUsed: number; personalRemaining?: number | null; dailyTotalGroupQuota?: number | null; effectiveGroupQuota?: number | null; groupQuota?: number | null; groupUsed: number; groupRemaining?: number | null; nextQuotaActivationTime?: string | null }
export type Account = { id: number; username: string; email: string; remark?: string | null; status: number; quotas: Quota[]; createTime?: string }
export type UserProfile = { username: string; email: string }
export type ModelBinding = { id?: number; modelName: string; upstreamModelName?: string | null; status?: number; remark?: string | null }
export type Channel = { id: number; name: string; provider: string; protocol: string; supportedProtocols?: string[]; baseUrl: string; priority: number; weight: number; maxConcurrent: number; failureCount: number; defaultTestModel?: string | null; status: number; remark?: string | null; models: ModelBinding[] }
export type AuditLog = { id: number; requestId?: string; appName?: string; apiKeyName?: string; userName?: string; userGroupNames?: string; modelGroupNames?: string; requestModel?: string; upstreamModel?: string; targetChannel?: string; provider?: string; upstreamAccount?: string; apiType?: string; stream?: number; upstreamEndpoint?: string; protocolPath?: string; inputTokens?: number; outputTokens?: number; totalTokens?: number; cacheTokens?: number; statusCode: number; upstreamStatusCode?: number; latencyMs: number; firstTokenMs?: number; queueMs?: number; upstreamLatencyMs?: number; errorCode?: string; errorMsg?: string; createTime: string }
export type ApiKey = { id: number; appName: string; tokenMasked: string; status: number; remark?: string | null; createTime?: string }
export type ModelUsage = { appName: string | null; model: string; requests: number; totalTokens: number }
export type UsageWindow = { range: string; startDate?: string; endDate?: string }
export type PersonalUsageFilter = UsageWindow & { apiKey?: string; model?: string }
export type PersonalUsage = UsageTotals & { errors: number; apiKeys: string[]; models: string[]; quotas: Quota[] }
export type OpenAiBaseUrl = { name: string; url: string }
export type ModelCatalog = { baseUrl: string; accessUrls?: OpenAiBaseUrl[]; models: string[] }
export type UsageTotals = { requests: number; inputTokens: number; outputTokens: number; totalTokens: number; cacheTokens: number; cacheHitRate: number }
export type UsageDistribution = { name: string; requests: number; totalTokens: number; cacheTokens: number; cacheHitRate: number }
export type AdminUsage = { totals: UsageTotals; providers: UsageDistribution[]; channels: UsageDistribution[]; upstreamAccounts: UsageDistribution[]; modelGroups: UsageDistribution[]; models: UsageDistribution[]; userGroups: UsageDistribution[]; users: UsageDistribution[] }
export type UsageFilters = { users: string[]; providers: string[]; apiTypes: string[] }
export type UsageRank = { rank: number; username: string; remark?: string | null; requests: number; totalTokens: number; cacheTokens: number; cacheHitRate: number }
export type UsageRankingPeriod = 'all' | 'day'
export type UsageRanking = { rankings: UsageRank[]; totalTokens: number; totalUsers: number }
export type TokenActivityDay = { date: string; totalTokens: number; requests: number }
export type TokenActivity = { startDate: string; endDate: string; totalTokens: number; totalRequests: number; activeDays: number; days: TokenActivityDay[] }
export type GatewaySettings = { accessUrl: string; accessUrls: OpenAiBaseUrl[]; protocolConversionEnabled: boolean; maxConcurrent: number; queueCapacity: number; queueTimeoutSeconds: number; nonStreamTimeoutSeconds: number; streamIdleTimeoutSeconds: number; maxPayloadMb: number; crazyModeEnabled: boolean }
export type GithubStarSettings = { enabled: boolean; repository?: string | null; publicBaseUrl?: string | null; oauthClientId?: string | null; oauthClientSecret?: string | null; dailyCheckTime?: string | null }
export type GithubBinding = { enabled: boolean; loginEnabled: boolean; repository?: string | null; bound: boolean; githubLogin?: string | null; starVerifiedAt?: string | null; refreshable?: boolean; accessTokenExpiresAt?: string | null; refreshTokenExpiresAt?: string | null }
export type GithubStarIssue = { username: string; githubLogin?: string | null; reason: string }
export type GithubStarCheckResult = { checkedUsers: number; verifiedBindings: number; disabledKeys: number; unverified: GithubStarIssue[] }
export type Overview = { gateway: { activeUsers: number; streamingRequests: number; concurrent: number; maxConcurrent: number; waiting: number; queueCapacity: number }; userGroups: { name: string; active: number; limit: number }[]; channels: { id: number; name: string; provider: string; priority: number; active: number; limit: number; health: string }[]; usage: { tokens: number; requests: number; totalActiveUsers: number }; history: { time: string; concurrent: number; waiting: number; activeUsers: number; streams: number }[] }
export type MonitorSnapshot = { online: number; streamingRequests: number; concurrent: number; waiting: number; maxConcurrent: number; queueCapacity: number; cpu: number; processCpu: number; cpuCores: number; memory: number; memoryUsedGb: number; memoryTotalGb: number; uptimeSeconds: number; users: { name: string; ip: string; region: string; status: string }[]; logs: { time: string; level: 'INFO' | 'WARN' | 'ERROR'; message: string }[]; history: { time: number; concurrent: number; waiting: number; activeUsers: number; streams: number }[] }
export type ModelGroup = { id: number; name: string; models: string[]; remark?: string | null; createTime?: string; updateTime?: string }
export type NamedOption = { id: number; name: string }
export type QuotaSlot = { time: string; amount: number }
export type UserGroup = { id: number; name: string; maxConcurrent: number; apiKeyMaxConcurrent: number; tokenQuota: number; effectiveTokenQuota: number; dailyTotalTokenQuota: number; nextWindowStart?: string | null; quotaPeriod: 'DAY' | 'WEEK' | 'MONTH' | 'YEAR'; quotaSchedule: QuotaSlot[]; memberTokenQuota: number; memberMaxConcurrent: number; allowTimeStart?: string | null; allowTimeEnd?: string | null; remark?: string | null; memberIds: number[]; memberNames: string[]; modelGroupIds: number[]; modelGroupNames: string[]; usedPromptTokens: number; remainingTokenQuota?: number | null; createTime?: string; updateTime?: string }
export type EpaySettings = { enabled: boolean; gatewayUrl?: string | null; merchantId?: string | null; merchantKey?: string | null; notifyUrl?: string | null; returnUrl?: string | null; defaultPaymentType?: string | null; signType?: string | null }
export type MailSettings = { enabled: boolean; host?: string | null; port?: number | null; username?: string | null; password?: string | null; fromAddress?: string | null; fromName?: string | null; startTlsEnabled: boolean; sslEnabled: boolean }
export type SponsorshipOrder = { outTradeNo: string; sponsorName: string; amount: number; currency: string; paymentType?: string | null; status: 'PENDING' | 'PAID' | 'CLOSED'; tradeNo?: string | null; paidAt?: string | null; createTime?: string | null }
export type SponsorshipRank = { sponsorName: string; amount: number }
export type FeedbackCategory = 'SUGGESTION' | 'BUG' | 'PERFORMANCE' | 'OTHER'
export type FeedbackStatus = 'PENDING' | 'REPLIED'
export type Feedback = { id: number; accountId: number; username: string; category: FeedbackCategory; content: string; contact?: string | null; status: FeedbackStatus; replyContent?: string | null; repliedBy?: string | null; repliedAt?: string | null; createTime?: string; updateTime?: string }
export type FeedbackSubmit = { category: FeedbackCategory; content: string; contact?: string }
export type ReleaseNoteStatus = 'DRAFT' | 'PUBLISHED'
export type ReleaseNote = { id: number; version: string; title: string; content: string; status: ReleaseNoteStatus; publishedAt?: string | null; createdBy?: string | null; createTime?: string; updateTime?: string }
export type ReleaseNoteInput = { version: string; title: string; content: string; status: ReleaseNoteStatus }
export type ReleaseNotePublishResult = { note: ReleaseNote; mail: { recipients: number; mailEnabled: boolean; dispatched: boolean } | null }
export type MailLogScenario = 'TEST' | 'RELEASE_NOTE'
export type MailLogStatus = 'SUCCESS' | 'FAILED'
export type MailLog = { id: number; recipient: string; subject: string; scenario: MailLogScenario; status: MailLogStatus; errorMessage?: string | null; releaseNoteId?: number | null; createTime: string }
export type AdSlotKey = 'LOGIN_ASIDE' | 'USER_HERO' | 'USER_SIDEBAR'
export type AdStatus = 'LEASING' | 'ACTIVE' | 'CLOSED'
export type AdContactType = 'WECHAT' | 'QQ' | 'EMAIL' | 'QR' | 'LINK'
export type AdContact = { type: AdContactType; value?: string | null }
export type AdSlot = { slotKey: AdSlotKey; status: AdStatus; logoUrl?: string | null; title?: string | null; subtitle?: string | null; buttonText?: string | null; linkUrl?: string | null }
export type AdsConfig = { contact: AdContact; slots: AdSlot[] }
export type RiskEvent = { id: number; requestId?: string; accountId?: number; userName?: string; appName?: string; riskCategory: string; riskScore: number; matchedSignals: string; contentFingerprint: string; contentPreview?: string; reviewStatus: string; createTime: string }
export type RiskSummary = { todayEvents: number; pendingReview: number; categories: Record<string, number>; notice: string }

export const authApi = {
  login: (body: { username: string; password: string }) => api.post<Session>('/auth/login', body),
  loginOptions: () => api.get<LoginOptions>('/auth/login-options'),
  casAuthorize: () => api.get<{ authorizationUrl: string }>('/auth/cas/authorize'),
  casSession: () => api.post<Session>('/auth/cas/session'),
  githubAuthorize: () => api.get<{ authorizationUrl: string }>('/console/github/login-authorize'),
  me: () => api.get<Omit<Session, 'token'>>('/auth/me'),
}
export const adminApi = {
  files: () => api.get<ManagedFileList>('/admin/files'),
  uploadFile: (file: File, overwrite = false, onProgress?: (percent: number) => void) => { const data = new FormData(); data.append('file', file); return api.post<ManagedFile>('/admin/files/upload', data, { params: { overwrite }, onUploadProgress: event => onProgress?.(event.total ? Math.round(event.loaded / event.total * 100) : 0) }) },
  deleteFile: (filename: string) => api.delete(`/admin/files/${encodeURIComponent(filename)}`),
  annualReport: () => api.get<AnnualReportConfig>('/admin/annual-report'),
  updateAnnualReport: (body: AnnualReportConfig) => api.put<AnnualReportConfig>('/admin/annual-report', body),
  dashboard: () => api.get<{ todayRequests: number; todayErrors: number; enabledChannels: number }>('/admin/dashboard'),
  changeAdminPassword: (body: { currentPassword: string; newPassword: string; confirmPassword: string }) => api.post('/admin/system/change-password', body),
  loginSettings: () => api.get<LoginSettings>('/admin/login-settings'),
  updateLoginSettings: (body: Omit<LoginSettings, 'legacyBoundGithubOnly'>) => api.put<LoginSettings>('/admin/login-settings', body),
  githubStarSettings: () => api.get<GithubStarSettings>('/admin/github-star'),
  updateGithubStarSettings: (body: GithubStarSettings) => api.put<GithubStarSettings>('/admin/github-star', body),
  runGithubStarCheck: () => api.post<GithubStarCheckResult>('/admin/github-star/check'),
  overview: (range: string) => api.get<Overview>('/admin/overview', { params: { range } }),
  cancelRequests: () => api.post<{ cancelled: number }>('/admin/overview/cancel-requests'),
  monitorSnapshot: () => api.get<MonitorSnapshot>('/admin/monitor/snapshot'),
  gatewaySettings: () => api.get<GatewaySettings>('/admin/gateway-settings'),
  updateGatewaySettings: (body: GatewaySettings) => api.put<GatewaySettings>('/admin/gateway-settings', body),
  usage: (params: { user?: string; provider?: string; apiType?: string; range: string; startDate?: string; endDate?: string }) => api.get<AdminUsage>('/admin/usage', { params }),
  usageFilters: () => api.get<UsageFilters>('/admin/usage/filters'),
  tokenActivity: (params: { user?: string; provider?: string; apiType?: string; range: string; startDate?: string; endDate?: string }) => api.get<TokenActivity>('/admin/usage/token-activity', { params }),
  usageRanking: (period: UsageRankingPeriod = 'all') => api.get<UsageRanking>('/console/usage-ranking', { params: { period } }),
  channels: () => api.get<Channel[]>('/admin/channels'),
  createChannel: (body: any) => api.post<Channel>('/admin/channels', body),
  updateChannel: (id: number, body: any) => api.put<Channel>(`/admin/channels/${id}`, body),
  deleteChannel: (id: number) => api.delete(`/admin/channels/${id}`),
  channelStatus: (id: number, status: number) => api.patch(`/admin/channels/${id}/status`, { status }),
  testChannel: (id: number, body: { modelNames?: string[]; prompt?: string; stream?: boolean }) => api.post<any[]>(`/admin/channels/${id}/test`, body, { timeout: 180_000 }),
  discoverModels: (body: { baseUrl: string; apiKey: string; protocol: string; protocolConfig?: string }) => api.post<{ id: string; ownedBy?: string }[]>('/admin/channels/discover-models', body),
  discoverSavedChannelModels: (id: number) => api.post<{ id: string; ownedBy?: string }[]>(`/admin/channels/${id}/discover-models`),
  modelGroups: () => api.get<ModelGroup[]>('/admin/model-groups'),
  availableGroupModels: () => api.get<string[]>('/admin/model-groups/available-models'),
  createModelGroup: (body: { name: string; models: string[]; remark?: string }) => api.post<ModelGroup>('/admin/model-groups', body),
  updateModelGroup: (id: number, body: { name: string; models: string[]; remark?: string }) => api.put<ModelGroup>(`/admin/model-groups/${id}`, body),
  deleteModelGroup: (id: number) => api.delete(`/admin/model-groups/${id}`),
  userGroups: () => api.get<UserGroup[]>('/admin/user-groups'),
  availableGroupMembers: () => api.get<NamedOption[]>('/admin/user-groups/available-members'),
  availableAuthorizedModelGroups: () => api.get<NamedOption[]>('/admin/user-groups/available-model-groups'),
  createUserGroup: (body: any) => api.post<UserGroup>('/admin/user-groups', body),
  updateUserGroup: (id: number, body: any) => api.put<UserGroup>(`/admin/user-groups/${id}`, body),
  deleteUserGroup: (id: number) => api.delete(`/admin/user-groups/${id}`),
  users: () => api.get<Account[]>('/admin/users'),
  createUser: (body: { username: string; email: string; password: string; confirmPassword: string; remark?: string; status?: number }) => api.post<Account>('/admin/users', body),
  updateUser: (id: number, body: { password?: string; confirmPassword?: string; remark?: string; status?: number }) => api.put<Account>(`/admin/users/${id}`, body),
  deleteUser: (id: number) => api.delete(`/admin/users/${id}`),
  logs: (params: { page: number; size: number }) => api.get<{ records: AuditLog[]; total: number }>('/admin/logs', { params }),
  logDetail: (id: number) => api.get<AuditLog>(`/admin/logs/${id}`),
  epaySettings: () => api.get<EpaySettings>('/admin/epay/settings'),
  updateEpaySettings: (body: EpaySettings) => api.put<EpaySettings>('/admin/epay/settings', body),
  mailSettings: () => api.get<MailSettings>('/admin/mail/settings'),
  updateMailSettings: (body: MailSettings) => api.put<MailSettings>('/admin/mail/settings', body),
  testMail: (body: { settings: MailSettings; recipient: string }) => api.post('/admin/mail/test', body, { timeout: 30_000 }),
  sponsorshipOrders: () => api.get<SponsorshipOrder[]>('/admin/epay/sponsorship-orders'),
  feedback: (params?: { status?: FeedbackStatus }) => api.get<Feedback[]>('/admin/feedback', { params }),
  replyFeedback: (id: number, body: { reply: string }) => api.put<Feedback>(`/admin/feedback/${id}/reply`, body),
  ads: () => api.get<AdsConfig>('/admin/ads'),
  updateAds: (body: AdsConfig) => api.put<AdsConfig>('/admin/ads', body),
  riskSummary: () => api.get<RiskSummary>('/admin/risk-monitor/summary'),
  riskEvents: (params: { page: number; size: number; category?: string }) => api.get<{ records: RiskEvent[]; total: number }>('/admin/risk-monitor', { params }),
  releaseNotes: () => api.get<ReleaseNote[]>('/admin/release-notes'),
  createReleaseNote: (body: ReleaseNoteInput) => api.post<ReleaseNotePublishResult>('/admin/release-notes', body),
  updateReleaseNote: (id: number, body: ReleaseNoteInput) => api.put<ReleaseNotePublishResult>(`/admin/release-notes/${id}`, body),
  deleteReleaseNote: (id: number) => api.delete(`/admin/release-notes/${id}`),
  mailLogs: (params: { page: number; size: number; scenario?: MailLogScenario; status?: MailLogStatus }) => api.get<{ records: MailLog[]; total: number; success: number; failed: number }>('/admin/mail/logs', { params }),
}
export const portalApi = {
  profile: () => api.get<UserProfile>('/console/profile'),
  updateProfile: (body: { email: string }) => api.patch<UserProfile>('/console/profile', body),
  models: () => api.get<ModelCatalog>('/console/models'),
  keys: () => api.get<ApiKey[]>('/console/api-keys'),
  createKey: (body: { remark?: string }) => api.post<{ id: number; token: string; remark?: string }>('/console/api-keys', body),
  deleteKey: (id: number) => api.delete(`/console/api-keys/${id}`),
  updateKeyStatus: (id: number, status: number) => api.patch(`/console/api-keys/${id}/status`, { status }),
  usage: (params: PersonalUsageFilter, signal: AbortSignal) => api.get<PersonalUsage>('/console/usage', { params, signal }),
  tokenActivity: (params: PersonalUsageFilter, signal: AbortSignal) => api.get<TokenActivity>('/console/token-activity', { params, signal }),
  modelUsage: (params: UsageWindow, signal: AbortSignal) =>
    api.get<ModelUsage[]>('/console/usage/models', { params, signal }),
  usageRanking: (period: UsageRankingPeriod = 'all') => api.get<UsageRanking>('/console/usage-ranking', { params: { period } }),
  changePassword: (body: { currentPassword: string; newPassword: string; confirmPassword: string }) => api.post('/console/change-password', body),
  githubStatus: () => api.get<GithubBinding>('/console/github/status'),
  githubAuthorize: () => api.get<{ authorizationUrl: string }>('/console/github/authorize'),
  unbindGithub: () => api.delete('/console/github/binding'),
  createSponsorshipOrder: (body: { amount: number; paymentType?: string }) => api.post<{ outTradeNo: string; paymentUrl: string }>('/console/sponsorship-orders', body),
  sponsorshipOrderStatus: (outTradeNo: string) => api.get<SponsorshipOrder>('/console/sponsorship-orders/status', { params: { outTradeNo } }),
  sponsorshipRanking: () => api.get<SponsorshipRank[]>('/console/sponsorship-ranking'),
  feedback: () => api.get<Feedback[]>('/console/feedback'),
  submitFeedback: (body: FeedbackSubmit) => api.post<Feedback>('/console/feedback', body),
  releaseNotes: () => api.get<ReleaseNote[]>('/console/release-notes'),
}
/** Unauthenticated endpoints used before a console session exists (login page). */
export const publicApi = {
  ads: () => api.get<AdsConfig>('/public/ads'),
  annualReport: () => api.get<AnnualReportConfig>('/public/annual-report'),
}
