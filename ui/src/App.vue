<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import * as echarts from 'echarts/core'
import { LineChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import type { EChartsType } from 'echarts/core'
import { ElMessage, ElMessageBox } from 'element-plus'
import 'element-plus/es/components/message/style/css'
import 'element-plus/es/components/message-box/style/css'

// 按需注册用到的 ECharts 模块（line 图 + grid/tooltip/legend + canvas 渲染器），
// 避免把整个 echarts（约 1MB）打进产物
echarts.use([LineChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer])
import { ArrowRight, ChatDotRound, Close, Collection, Connection, DataAnalysis, DocumentCopy, Key, Message, Monitor, Plus, Refresh, Setting, SwitchButton, Tickets, Trophy, User, UserFilled, Warning } from '@element-plus/icons-vue'
import { adminApi, authApi, clearStoredSession, portalApi, publicApi, readStoredSession, saveStoredSession, SESSION_EXPIRED_EVENT, type Account, type AdminUsage, type AdContactType, type AdSlot, type AdSlotKey, type AdStatus, type AdsConfig, type EpaySettings, type MailSettings, type ApiKey, type AuditLog, type Channel, type Feedback, type FeedbackCategory, type GatewaySettings, type GithubBinding, type GithubStarCheckResult, type GithubStarSettings, type LoginOptions, type MailLog, type MailLogScenario, type MailLogStatus, type ModelGroup, type NamedOption, type Overview, type ReleaseNote, type ReleaseNoteInput, type RiskEvent, type RiskSummary, type Session, type SponsorshipOrder, type SponsorshipRank, type TokenActivity, type Usage, type UsageFilters, type UsageRanking, type UsageRankingPeriod, type UserGroup } from './api'
import SystemMonitorScreen from './SystemMonitorScreen.vue'
import Activities from './Activities.vue'
import AdminForms from './AdminForms.vue'
import AdminLoginSettings from './AdminLoginSettings.vue'
import UserForms from './UserForms.vue'
import { logDiagnostic } from './log-diagnostics'

type AdminPage = 'activities' | 'overview' | 'channels' | 'model-groups' | 'users' | 'user-groups' | 'feedback' | 'forms' | 'usage' | 'ranking' | 'logs' | 'risk-monitor' | 'release-notes' | 'mail-logs' | 'gateway' | 'system' | 'sponsorships'
type UserPage = 'activities' | 'marketplace' | 'keys' | 'usage' | 'ranking' | 'sponsor' | 'feedback' | 'forms' | 'release-notes' | 'settings'
type OpenAiBaseUrl = { name: string; url: string }
const session = ref<Session | null>(null)
const booting = ref(true)
const workspace = ref<'admin' | 'user'>('user')
const adminPage = ref<AdminPage>('overview')
const adminFormsRef = ref<InstanceType<typeof AdminForms> | null>(null)
let formsNavigationPending = false
async function canLeaveAdminForms() {
  if (workspace.value !== 'admin' || adminPage.value !== 'forms') return true
  if (formsNavigationPending) return false
  formsNavigationPending = true
  try { return await adminFormsRef.value?.canLeave() ?? true }
  finally { formsNavigationPending = false }
}
const userPage = ref<UserPage>('marketplace')
const selectedFormId = ref<number | null>(formIdFromHash())
const FORM_LOGIN_RETURN_KEY = 'ainexus.forms.login-return'
const monitorScreenOpen = ref(window.location.hash === '#/system-monitor')
const sponsorQrReady = ref(false)
const sponsorshipAmount = ref<number>(20)
const sponsorshipCreating = ref(false)
const sponsorshipOrder = ref<SponsorshipOrder | null>(null)
const sponsorshipOrders = ref<SponsorshipOrder[]>([])
const sponsorshipRanking = ref<SponsorshipRank[]>([])
const epaySettings = reactive<EpaySettings>({ enabled: false, gatewayUrl: '', merchantId: '', merchantKey: '', notifyUrl: '', returnUrl: '', defaultPaymentType: 'alipay', signType: 'MD5' })
const mailSettings = reactive<MailSettings>({ enabled: false, host: '', port: 587, username: '', password: '', fromAddress: '', fromName: 'AiNexus', startTlsEnabled: true, sslEnabled: false })
const mailTestRecipient = ref('')
const mailTesting = ref(false)
const sponsorshipPaymentType = ref('alipay')
const loading = ref(false)
const loginOptions = ref<LoginOptions | null>(null)
const adminLogin = ref(false)
const loginOptionsFailed = ref(false)
const loginForm = reactive({ username: '', password: '' })
const overviewRange = ref('today')
const cancellingRequests = ref(false)
async function cancelAllRequests() {
  try {
    await ElMessageBox.confirm('将终止所有等待中及正在执行的网关请求，包括正在传输的请求。确认继续？', '清除所有请求', { type: 'warning', confirmButtonText: '确认清除', cancelButtonText: '取消', confirmButtonClass: 'el-button--danger' })
    cancellingRequests.value = true
    const { data } = await adminApi.cancelRequests()
    ElMessage.success(`已发出终止指令：${data.cancelled} 个请求`)
    await loadCurrent()
  } catch (error: any) {
    if (error !== 'cancel' && error !== 'close') ElMessage.error(error?.response?.data?.error?.message ?? '清除请求失败')
  } finally { cancellingRequests.value = false }
}
const overview = ref<Overview>({ gateway: { activeUsers: 0, streamingRequests: 0, concurrent: 0, maxConcurrent: 0, waiting: 0, queueCapacity: 0 }, userGroups: [], channels: [], usage: { tokens: 0, requests: 0, totalActiveUsers: 0 }, history: [] })
const timelineChartEl = ref<HTMLElement>()
const overviewUpdatedAt = ref('')
let timelineChart: EChartsType | undefined
const historyIsDemo = computed(() => !overview.value.history.length)
const concurrencyRate = computed(() => occupancy(overview.value.gateway.concurrent, overview.value.gateway.maxConcurrent))
const queueRate = computed(() => occupancy(overview.value.gateway.waiting, overview.value.gateway.queueCapacity))
function occupancy(active: number, limit: number) { return limit > 0 ? Math.min(100, Math.round(active / limit * 100)) : 0 }
function loadTone(rate: number) { return rate >= 80 ? 'high' : rate >= 50 ? 'medium' : 'normal' }
function formatDateTime(value: unknown) {
  if (value === null || value === undefined || value === '') return '未采集'
  const date = new Date(String(value).replace(' ', 'T'))
  return Number.isNaN(date.getTime()) ? String(value) : new Intl.DateTimeFormat('zh-CN', {
    year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23'
  }).format(date).replace(/\//g, '-')
}
function onOverviewResize() { timelineChart?.resize() }
// Element Plus table slots can infer DefaultRow in newer releases; narrow at the UI boundary.
function asChannel(row: unknown): Channel { return row as Channel }
function asModelGroup(row: unknown): ModelGroup { return row as ModelGroup }
function asUserGroup(row: unknown): UserGroup { return row as UserGroup }
function asAccount(row: unknown): Account { return row as Account }
function asAuditLog(row: unknown): AuditLog { return row as AuditLog }
function asFeedback(row: unknown): Feedback { return row as Feedback }
function asReleaseNote(row: unknown): ReleaseNote { return row as ReleaseNote }
const channels = ref<Channel[]>([])
const users = ref<Account[]>([])
const modelGroups = ref<ModelGroup[]>([])
const availableGroupModels = ref<string[]>([])
const modelGroupDialog = ref(false)
const editingModelGroup = ref<ModelGroup | null>(null)
const modelGroupForm = reactive({ name: '', models: [] as string[], remark: '' })
const userGroups = ref<UserGroup[]>([])
const availableGroupMembers = ref<NamedOption[]>([])
const availableAuthorizedModelGroups = ref<NamedOption[]>([])
const userGroupDialog = ref(false)
const editingUserGroup = ref<UserGroup | null>(null)
const userGroupForm = reactive({ name: '', maxConcurrent: 0, apiKeyMaxConcurrent: 0, tokenQuota: 0, quotaPeriod: 'MONTH', quotaSchedule: [] as { time: string; amount: number }[], memberTokenQuota: 0, memberMaxConcurrent: 0, allowTimeStart: null as string | null, allowTimeEnd: null as string | null, remark: '', memberIds: [] as number[], modelGroupIds: [] as number[] })
const logs = ref<AuditLog[]>([])
const logTotal = ref(0)
const riskEvents = ref<RiskEvent[]>([])
const riskTotal = ref(0)
const riskSummary = ref<RiskSummary>({ todayEvents: 0, pendingReview: 0, categories: {}, notice: '' })
const riskCategory = ref('')
const logDetailDrawer = ref(false)
const selectedLog = ref<AuditLog | null>(null)
const models = ref<string[]>([])
const userBaseUrls = ref<OpenAiBaseUrl[]>([])
const keys = ref<ApiKey[]>([])
const usage = ref<Usage>({ requests: 0, errors: 0, inputTokens: 0, outputTokens: 0, totalTokens: 0, cacheTokens: 0, cacheHitRate: 0, apiKeys: [], models: [], quotas: [] })
const userUsageFilter = reactive({ apiKey: '', model: '' })
const adminUsage = ref<AdminUsage>({ totals: { requests: 0, inputTokens: 0, outputTokens: 0, totalTokens: 0, cacheTokens: 0, cacheHitRate: 0 }, providers: [], channels: [], upstreamAccounts: [], modelGroups: [], models: [], userGroups: [], users: [] })
const usageFilters = ref<UsageFilters>({ users: [], providers: [], apiTypes: [] })
const usageFilterForm = reactive({ user: '', provider: '', apiType: '', range: 'today', dateRange: [] as string[] })
const emptyTokenActivity = (): TokenActivity => ({ startDate: '', endDate: '', totalTokens: 0, totalRequests: 0, activeDays: 0, days: [] })
const userTokenActivity = ref<TokenActivity>(emptyTokenActivity())
const adminTokenActivity = ref<TokenActivity>(emptyTokenActivity())
const emptyUsageRanking = (): UsageRanking => ({ rankings: [], totalTokens: 0, totalUsers: 0 })
const usageRanking = ref<UsageRanking>(emptyUsageRanking())
const usageRankingPeriod = ref<UsageRankingPeriod>('all')
const rankingDescription = computed(() => usageRankingPeriod.value === 'day'
  ? '按今日总 Token 排序，统计今日 00:00 起的调用（北京时间）。'
  : '按累计总 Token 排序，来源于已记录的调用审计日志。')
const rankingEmptyText = computed(() => usageRankingPeriod.value === 'day' ? '今日暂无可用于排名的调用数据' : '暂无可用于排名的调用数据')
let rankingRequestId = 0
async function loadUsageRanking() {
  const requestId = ++rankingRequestId
  const period = usageRankingPeriod.value
  const api = workspace.value === 'admin' ? adminApi : portalApi
  const { data } = await api.usageRanking(period)
  if (requestId === rankingRequestId && period === usageRankingPeriod.value) usageRanking.value = data
}
function changeRankingPeriod(period: UsageRankingPeriod) {
  if (usageRankingPeriod.value === period) return
  usageRankingPeriod.value = period
  usageRanking.value = emptyUsageRanking()
  loadCurrent()
}
const feedbacks = ref<Feedback[]>([])
const feedbackForm = reactive({ category: 'SUGGESTION' as FeedbackCategory, content: '', contact: '' })
const feedbackSubmitting = ref(false)
const feedbackStatusFilter = ref<'ALL' | 'PENDING' | 'REPLIED'>('ALL')
const feedbackReplyDrawer = ref(false)
const replyingFeedback = ref<Feedback | null>(null)
const feedbackReplyContent = ref('')
const feedbackReplySaving = ref(false)
const feedbackPendingCount = computed(() => feedbacks.value.filter(item => item.status === 'PENDING').length)
const releaseNotes = ref<ReleaseNote[]>([])
const releaseNoteDialog = ref(false)
const editingReleaseNote = ref<ReleaseNote | null>(null)
const releaseNoteSaving = ref(false)
const releaseNoteForm = reactive<ReleaseNoteInput>({ version: '', title: '', content: '', status: 'DRAFT' })
const releaseNoticeDialog = ref(false)
const latestReleaseNote = ref<ReleaseNote | null>(null)
const RELEASE_NOTE_SEEN_KEY_PREFIX = 'ainexus.release-note.seen.'
const mailLogs = ref<MailLog[]>([])
const mailLogTotal = ref(0)
const mailLogPage = ref(1)
const mailLogSuccess = ref(0)
const mailLogFailed = ref(0)
const mailLogScenario = ref<MailLogScenario | ''>('')
const mailLogStatus = ref<MailLogStatus | ''>('')
async function changeMailLogPage(page: number) { mailLogPage.value = page; await loadMailLogs() }
async function changeMailLogFilter() { mailLogPage.value = 1; await loadMailLogs() }
async function loadMailLogs() {
  const { data } = await adminApi.mailLogs({
    page: mailLogPage.value,
    size: 20,
    scenario: mailLogScenario.value || undefined,
    status: mailLogStatus.value || undefined,
  })
  mailLogs.value = data.records
  mailLogTotal.value = data.total
  mailLogSuccess.value = data.success
  mailLogFailed.value = data.failed
}
function mailScenarioLabel(scenario: string) { return scenario === 'RELEASE_NOTE' ? '更新通知' : '测试邮件' }
// 商业广告位: 公开配置用于登录页与用户端展示，管理员表单单独维护草稿，避免保存前影响已展示内容。
// 展示层类名一律用 promo-*（不用 ad-*/-ad）：通用广告拦截规则会按 [class$="-ad"]、[class*="ad-"]
// 等选择器做 cosmetic 屏蔽，用广告命名会让已售出的广告位对拦截器用户静默消失。
type AdSlotForm = { slotKey: AdSlotKey; status: AdStatus; logoUrl: string; title: string; subtitle: string; buttonText: string; linkUrl: string }
const AD_SLOT_KEYS: AdSlotKey[] = ['LOGIN_ASIDE', 'USER_HERO', 'USER_SIDEBAR']
function emptyAdSlot(slotKey: AdSlotKey): AdSlotForm { return { slotKey, status: 'LEASING', logoUrl: '', title: '', subtitle: '', buttonText: '', linkUrl: '' } }
const ads = ref<AdsConfig>({ contact: { type: 'WECHAT', value: '' }, slots: [] })
const adsForm = reactive<{ contact: { type: AdContactType; value: string }; slots: AdSlotForm[] }>({
  contact: { type: 'WECHAT', value: '' },
  slots: AD_SLOT_KEYS.map(emptyAdSlot),
})
const adsSaving = ref(false)
const adContactDialog = ref(false)
const adContactPlaceholder = computed(() => ({
  WECHAT: '微信号，例如 ainexus-bd',
  QQ: 'QQ 号，例如 10001',
  EMAIL: '邮箱，例如 bd@example.com',
  QR: '二维码图片地址，例如 https://example.com/qr.png',
  LINK: '联系链接，例如 https://example.com/contact',
} as Record<string, string>)[adsForm.contact.type] ?? '')
const adContactQrPreview = computed(() => adsForm.contact.type === 'QR' && adsForm.contact.value.trim() ? adsForm.contact.value.trim() : '')
const gatewaySettings = reactive<GatewaySettings>({ accessUrl: 'http://localhost:8080/v1', accessUrls: [{ name: '默认', url: 'http://localhost:8080/v1' }], protocolConversionEnabled: true, maxConcurrent: 0, queueCapacity: 0, queueTimeoutSeconds: 60, nonStreamTimeoutSeconds: 180, streamIdleTimeoutSeconds: 0, maxPayloadMb: 16, crazyModeEnabled: false })
const adminPasswordForm = reactive({ currentPassword: '', newPassword: '', confirmPassword: '' })
const userPasswordForm = reactive({ currentPassword: '', newPassword: '', confirmPassword: '' })
const userProfileForm = reactive({ email: '' })
const githubStarSettings = reactive<GithubStarSettings>({ enabled: false, repository: '', publicBaseUrl: '', oauthClientId: '', oauthClientSecret: '', dailyCheckTime: '06:00' })
const githubStarCheckRunning = ref(false)
const githubStarCheckResult = ref<GithubStarCheckResult | null>(null)
const githubBinding = ref<GithubBinding>({ enabled: false, loginEnabled: false, bound: false })
const userDialog = ref(false)
const editingUser = ref<Account | null>(null)
const userForm = reactive({ username: '', email: '', password: '', confirmPassword: '', remark: '', status: 1 })
const keyDialog = ref(false)
const keyRemark = ref('')
const revealedKey = ref('')
const keyRevealDialog = ref(false)
const channelDialog = ref(false)
const testingDialog = ref(false)
const editingChannel = ref<Channel | null>(null)
const testingChannel = ref<Channel | null>(null)
const testModels = ref<string[]>([])
const testPrompt = ref('Reply with exactly: OK')
const testStream = ref(false)
const resultStream = ref(false)
const testResults = ref<any[]>([])
const testing = ref(false)
const channelForm = reactive({ name: '', provider: 'custom', baseUrl: '', apiKey: '', protocol: 'openai-completions', supportedProtocols: ['openai-completions'] as string[], priority: 0, weight: 1, maxConcurrent: 0, defaultTestModel: '', status: 1, remark: '', models: [] as any[] })
const modelPickerDialog = ref(false)
const discoveringModels = ref(false)
const discoveredModels = ref<{ id: string; ownedBy?: string }[]>([])
const selectedDiscoveredModels = ref<string[]>([])

const title = computed(() => workspace.value === 'admin'
  ? ({ activities: '活动管理', overview: '概览', channels: '账号池', 'model-groups': '模型组', users: '用户', 'user-groups': '用户组', feedback: '用户反馈', forms: '表单管理', usage: '用量统计', ranking: '使用排行榜', logs: '调用日志', 'risk-monitor': '风险复核', 'release-notes': '更新日志', 'mail-logs': '发信日志', gateway: '网关设置', system: '系统设置', sponsorships: '赞助记录' }[adminPage.value])
  : ({ activities: '活动中心', marketplace: '模型广场', keys: 'API Keys', usage: '用量统计', ranking: '使用排行榜', sponsor: '赞助支持', feedback: '意见反馈', forms: '表单中心', 'release-notes': '更新日志', settings: '账户设置' }[userPage.value]))
const isAdmin = computed(() => session.value?.role === 'ADMIN')

function formIdFromHash(hash = window.location.hash): number | null {
  if (!/^#form=[1-9]\d*$/.test(hash)) return null
  const id = Number(hash.slice(6))
  return Number.isSafeInteger(id) ? id : null
}
function setFormLocation(id: number | null) {
  selectedFormId.value = id
  const url = new URL(window.location.href)
  if (id !== null) url.hash = `form=${id}`
  else if (formIdFromHash() !== null) url.hash = ''
  if (url.href !== window.location.href) window.history.pushState(null, '', url)
}
function openSharedForm(id: number) {
  selectedFormId.value = id
  monitorScreenOpen.value = false
  releaseNoticeDialog.value = false
  workspace.value = 'user'
  userPage.value = 'forms'
}
async function syncFormLocation() {
  const id = formIdFromHash()
  if (id !== null && session.value && !await canLeaveAdminForms()) {
    window.history.replaceState(null, '', window.location.pathname + window.location.search)
    return
  }
  selectedFormId.value = id
  if (id !== null && session.value) openSharedForm(id)
}
function applySession(result: Session) {
  session.value = result
  saveStoredSession(result)
  workspace.value = result.role === 'ADMIN' ? 'admin' : 'user'
  const linked = formIdFromHash()
  if (linked !== null) openSharedForm(linked)
}
async function loadLoginOptions() {
  loginOptionsFailed.value = false
  loginOptions.value = null
  adminLogin.value = false
  try { loginOptions.value = (await authApi.loginOptions()).data }
  catch { loginOptionsFailed.value = true }
}
async function restoreSession() {
  const hash = new URLSearchParams(window.location.hash.slice(1))
  const cas = hash.get('cas_login') === 'success'
  const error = hash.get('cas_login_error') || hash.get('github_login_error')
  const token = hash.get('github_login_token')
  const username = hash.get('github_login_username')
  const role = hash.get('github_login_role')
  if (error || token || cas) {
    window.history.replaceState(null, '', window.location.pathname + window.location.search)
    const formReturn = formIdFromHash(sessionStorage.getItem(FORM_LOGIN_RETURN_KEY) ?? '')
    sessionStorage.removeItem(FORM_LOGIN_RETURN_KEY)
    if (formReturn !== null) setFormLocation(formReturn)
    if (error) return void ElMessage.error(error)
    if (cas) {
      try { applySession((await authApi.casSession()).data) }
      catch (err: any) { ElMessage.error(err?.response?.data?.error?.message ?? '统一认证登录失败，请重试'); return }
    } else if (token && username && (role === 'USER' || role === 'ADMIN')) {
      applySession({ token, username, role })
    } else {
      return void ElMessage.error('登录回调无效，请重新登录')
    }
    ElMessage.success(cas ? '统一认证登录成功' : 'GitHub 登录成功，授权凭据已刷新')
    await loadCurrent()
    await checkLatestReleaseNote()
    return
  }

  const stored = readStoredSession()
  if (!stored) return
  session.value = stored
  workspace.value = stored.role === 'ADMIN' ? 'admin' : 'user'
  try {
    const current = (await authApi.me()).data
    applySession({ token: readStoredSession()?.token ?? stored.token, username: current.username, role: current.role })
    await loadCurrent()
    await checkLatestReleaseNote()
  } catch (error: any) {
    if (error?.response?.status === 401) logout()
  }
}
async function login() {
  try {
    loading.value = true
    applySession((await authApi.login(loginForm)).data)
    await loadCurrent()
    await checkLatestReleaseNote()
  } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '登录失败') } finally { loading.value = false }
}
async function externalLogin(provider: 'github' | 'cas') {
  try {
    const { data } = await (provider === 'cas' ? authApi.casAuthorize() : authApi.githubAuthorize())
    if (formIdFromHash() !== null) sessionStorage.setItem(FORM_LOGIN_RETURN_KEY, window.location.hash)
    else sessionStorage.removeItem(FORM_LOGIN_RETURN_KEY)
    window.location.assign(data.authorizationUrl)
  } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '无法发起登录，请稍后重试') }
}
function releaseNoteSeenKey(note: ReleaseNote) { return `${RELEASE_NOTE_SEEN_KEY_PREFIX}${session.value?.username ?? 'anonymous'}.${note.id}` }
async function checkLatestReleaseNote() {
  if (!session.value || session.value.role !== 'USER' || userPage.value === 'forms') return
  try {
    const notes = (await portalApi.releaseNotes()).data
    const latest = notes[0]
    if (!latest || localStorage.getItem(releaseNoteSeenKey(latest)) === '1') return
    latestReleaseNote.value = latest
    releaseNoticeDialog.value = true
  } catch {
    // A non-critical notification failure must not interrupt console access.
  }
}
function confirmLatestReleaseNote() {
  if (latestReleaseNote.value) localStorage.setItem(releaseNoteSeenKey(latestReleaseNote.value), '1')
  releaseNoticeDialog.value = false
}
function openLatestReleaseNotes() { releaseNoticeDialog.value = false; userPage.value = 'release-notes'; loadCurrent() }
function logout() { clearStoredSession(); session.value = null; loginForm.password = ''; void loadLoginOptions() }
async function requestLogout() { if (await canLeaveAdminForms()) logout() }
function onSessionExpired() { logout(); ElMessage.error('登录状态已失效，请重新登录') }
function githubRepositoryUrl(repository?: string | null) { if (!repository) return ''; return repository.startsWith('http://') || repository.startsWith('https://') ? repository : `https://github.com/${repository.replace(/^\/+/, '')}` }
async function copyText(value: string, label: string) { try { if (navigator.clipboard?.writeText && window.isSecureContext) { await navigator.clipboard.writeText(value) } else { const input = document.createElement('textarea'); input.value = value; input.setAttribute('readonly', ''); input.style.cssText = 'position:fixed;left:-9999px;top:0;opacity:0'; document.body.appendChild(input); input.select(); const copied = document.execCommand('copy'); document.body.removeChild(input); if (!copied) throw new Error('clipboard_copy_failed') } ElMessage.success(`${label} 已复制`) } catch { ElMessage.error(`复制失败，请手动复制${label}`) } }
async function copyModelId(model: string) { await copyText(model, '模型 ID') }
async function copyBaseUrl(baseUrl: string) { await copyText(baseUrl, 'Base URL') }
function addAccessUrl() { gatewaySettings.accessUrls.push({ name: '', url: '' }) }
function removeAccessUrl(index: number) { if (gatewaySettings.accessUrls.length > 1) gatewaySettings.accessUrls.splice(index, 1) }
function normalizeGatewayAccessUrls() {
  gatewaySettings.accessUrls = gatewaySettings.accessUrls
    .map(item => ({ name: item.name.trim(), url: item.url.trim() }))
    .filter(item => item.name || item.url)
  if (!gatewaySettings.accessUrls.length) gatewaySettings.accessUrls = [{ name: '默认', url: gatewaySettings.accessUrl }]
  gatewaySettings.accessUrl = gatewaySettings.accessUrls[0].url
}
function renderOverviewCharts() {
  if (!timelineChartEl.value) return
  if (timelineChart && timelineChart.getDom() !== timelineChartEl.value) { timelineChart.dispose(); timelineChart = undefined }
  timelineChart ??= echarts.init(timelineChartEl.value)
  // 仅在没有服务端历史数据时绘制明确标注的示意曲线，不影响真实指标。
  const now = new Date()
  const history = overview.value.history.length ? overview.value.history : Array.from({ length: 24 }, (_, i) => {
    const time = new Date(now.getTime() - (23 - i) * 3600000).toLocaleString('sv-SE').replace(' ', 'T')
    const concurrent = Math.max(0, Math.round(5 + 3.4 * Math.sin(i * .62) + 2.2 * Math.sin(i * 1.7)))
    return { time, concurrent, waiting: Math.max(0, Math.round((concurrent - 6) * .4)), streams: Math.max(0, Math.round(concurrent * .55)) }
  })
  const demo = historyIsDemo.value
  timelineChart.setOption({
    animationDuration: 550,
    color: ['#3978db', '#e9a258', '#66ada4'],
    tooltip: { trigger: 'axis', backgroundColor: '#172b43', borderWidth: 0, textStyle: { color: '#fff', fontSize: 12 }, axisPointer: { type: 'line', lineStyle: { color: '#9ab7e5', type: 'dashed' } }, valueFormatter: (value: number) => `${value}${demo ? ' · 示例' : ''}` },
    legend: { right: 4, top: 0, itemWidth: 14, itemHeight: 3, textStyle: { color: '#76869b', fontSize: 11 }, data: ['网关并发', '等待队列', '流式请求'] },
    grid: { left: 34, right: 12, top: 36, bottom: 26, containLabel: true },
    xAxis: { type: 'category', boundaryGap: false, data: history.map(point => point.time.replace('T', ' ').slice(5, 16)), axisLine: { lineStyle: { color: '#e7edf5' } }, axisTick: { show: false }, axisLabel: { color: '#91a0b2', fontSize: 10, hideOverlap: true } },
    yAxis: { type: 'value', min: 0, minInterval: 1, axisLabel: { color: '#91a0b2', fontSize: 10 }, splitLine: { lineStyle: { color: '#edf1f6', type: 'dashed' } } },
    series: [
      { name: '网关并发', type: 'line', smooth: .35, showSymbol: false, symbolSize: 7, data: history.map(point => point.concurrent), lineStyle: { width: 3 }, areaStyle: { color: { type: 'linear', x: 0, y: 0, x2: 0, y2: 1, colorStops: [{ offset: 0, color: 'rgba(57,120,219,.23)' }, { offset: 1, color: 'rgba(57,120,219,0)' }] } } },
      { name: '等待队列', type: 'line', smooth: .35, showSymbol: false, data: history.map(point => point.waiting), lineStyle: { width: 1.7 } },
      { name: '流式请求', type: 'line', smooth: .35, showSymbol: false, data: history.map(point => point.streams), lineStyle: { width: 1.7 } }
    ]
  }, true)
  timelineChart.resize()
}
function changeOverviewRange(range: string | number | boolean | undefined) { if (typeof range !== 'string') return; overviewRange.value = range; loadCurrent() }
function changeUsageRange() { if (usageFilterForm.range !== 'custom' || usageFilterForm.dateRange.length === 2) loadCurrent() }
function resetUsageFilters() { Object.assign(usageFilterForm, { user: '', provider: '', apiType: '', range: 'today', dateRange: [] }); loadCurrent() }
function dateKey(value: Date) { return value.toLocaleDateString('sv-SE') }
function activityMap(activity: TokenActivity) { return new Map(activity.days.map(day => [day.date, day])) }
function activityWeeks(activity: TokenActivity) {
  if (!activity.startDate || !activity.endDate) return [] as { date: string; totalTokens: number; requests: number }[][]
  const values = activityMap(activity)
  const start = new Date(`${activity.startDate}T00:00:00`)
  start.setDate(start.getDate() - start.getDay())
  const end = new Date(`${activity.endDate}T00:00:00`)
  const weeks: { date: string; totalTokens: number; requests: number }[][] = []
  for (let cursor = new Date(start); cursor <= end; cursor.setDate(cursor.getDate() + 7)) {
    weeks.push(Array.from({ length: 7 }, (_, day) => {
      const date = new Date(cursor); date.setDate(cursor.getDate() + day)
      const key = dateKey(date); return values.get(key) ?? { date: key, totalTokens: 0, requests: 0 }
    }))
  }
  return weeks
}
function activityLevel(totalTokens: number, activity: TokenActivity) {
  const max = Math.max(0, ...activity.days.map(day => day.totalTokens))
  if (totalTokens <= 0 || max <= 0) return 0
  return Math.min(4, Math.ceil(totalTokens / max * 4))
}
function activityTooltip(day: { date: string; totalTokens: number; requests: number }) { return `${day.date}：${day.totalTokens.toLocaleString()} Token，${day.requests.toLocaleString()} 次请求` }
async function switchWorkspace(next: 'admin' | 'user') {
  if (next === workspace.value || !await canLeaveAdminForms()) return
  if (next === 'admin') setFormLocation(null)
  workspace.value = next
  loadCurrent()
}
async function loadCurrent() {
  if (!session.value) return
  try {
    loading.value = true
    if (workspace.value === 'admin') {
      if (!ads.value.slots.length) loadAds()
      else refreshAdsIfStale()
      if (adminPage.value === 'overview') { overview.value = (await adminApi.overview(overviewRange.value)).data; overviewUpdatedAt.value = formatDateTime(new Date()); await nextTick(); renderOverviewCharts() }
      if (adminPage.value === 'channels') channels.value = (await adminApi.channels()).data
      if (adminPage.value === 'model-groups') { const [groups, available] = await Promise.all([adminApi.modelGroups(), adminApi.availableGroupModels()]); modelGroups.value = groups.data; availableGroupModels.value = available.data }
      if (adminPage.value === 'user-groups') { const [groups, members, modelGroups] = await Promise.all([adminApi.userGroups(), adminApi.availableGroupMembers(), adminApi.availableAuthorizedModelGroups()]); userGroups.value = groups.data; availableGroupMembers.value = members.data; availableAuthorizedModelGroups.value = modelGroups.data }
      if (adminPage.value === 'users') users.value = (await adminApi.users()).data
      if (adminPage.value === 'feedback') feedbacks.value = (await adminApi.feedback(feedbackStatusFilter.value === 'ALL' ? undefined : { status: feedbackStatusFilter.value })).data
      if (adminPage.value === 'usage') { const params = { user: usageFilterForm.user || undefined, provider: usageFilterForm.provider || undefined, apiType: usageFilterForm.apiType || undefined, range: usageFilterForm.range, startDate: usageFilterForm.range === 'custom' ? usageFilterForm.dateRange[0] : undefined, endDate: usageFilterForm.range === 'custom' ? usageFilterForm.dateRange[1] : undefined }; const [report, filters, activity] = await Promise.all([adminApi.usage(params), adminApi.usageFilters(), adminApi.tokenActivity(params)]); adminUsage.value = report.data; usageFilters.value = filters.data; adminTokenActivity.value = activity.data }
      if (adminPage.value === 'ranking') await loadUsageRanking()
      if (adminPage.value === 'gateway') Object.assign(gatewaySettings, (await adminApi.gatewaySettings()).data)
      if (adminPage.value === 'system') { const [githubStar, gateway, epay, mail, adConfig] = await Promise.all([adminApi.githubStarSettings(), adminApi.gatewaySettings(), adminApi.epaySettings(), adminApi.mailSettings(), adminApi.ads()]); Object.assign(githubStarSettings, githubStar.data); Object.assign(gatewaySettings, gateway.data); Object.assign(epaySettings, epay.data); Object.assign(mailSettings, mail.data); applyAdsConfig(adConfig.data) }
      if (adminPage.value === 'sponsorships') sponsorshipOrders.value = (await adminApi.sponsorshipOrders()).data
      if (adminPage.value === 'logs') { const r = (await adminApi.logs({ page: 1, size: 50 })).data; logs.value = r.records; logTotal.value = r.total }
      if (adminPage.value === 'risk-monitor') { const [summary, events] = await Promise.all([adminApi.riskSummary(), adminApi.riskEvents({ page: 1, size: 50, category: riskCategory.value || undefined })]); riskSummary.value = summary.data; riskEvents.value = events.data.records; riskTotal.value = events.data.total }
      if (adminPage.value === 'release-notes') releaseNotes.value = (await adminApi.releaseNotes()).data
      if (adminPage.value === 'mail-logs') await loadMailLogs()
    } else {
      // 首次加载失败或缓存为空时，进入用户端重新拉取，保证广告位不会一直缺失。
      if (!ads.value.slots.length) loadAds()
      else refreshAdsIfStale()
      if (userPage.value === 'marketplace') { const catalog = (await portalApi.models()).data; models.value = catalog.models; userBaseUrls.value = catalog.accessUrls?.length ? catalog.accessUrls : [{ name: '默认', url: catalog.baseUrl }] }
      if (userPage.value === 'keys') keys.value = (await portalApi.keys()).data
      if (userPage.value === 'usage') { const [report, activity] = await Promise.all([portalApi.usage(userUsageFilter), portalApi.tokenActivity({ apiKey: userUsageFilter.apiKey || undefined, model: userUsageFilter.model || undefined })]); usage.value = report.data; userTokenActivity.value = activity.data }
      if (userPage.value === 'ranking') await loadUsageRanking()
      if (userPage.value === 'sponsor') sponsorshipRanking.value = (await portalApi.sponsorshipRanking()).data
      if (userPage.value === 'feedback') feedbacks.value = (await portalApi.feedback()).data
      if (userPage.value === 'release-notes') releaseNotes.value = (await portalApi.releaseNotes()).data
      if (userPage.value === 'settings') { const [profile, binding] = await Promise.all([portalApi.profile(), portalApi.githubStatus()]); Object.assign(userProfileForm, profile.data); githubBinding.value = binding.data }
    }
  } catch (error: any) {
    if (error?.response?.status === 401) logout()
    else ElMessage.error(error?.response?.data?.error?.message ?? '加载数据失败')
  } finally { loading.value = false }
}
async function goAdmin(page: AdminPage) {
  if (page === adminPage.value || !await canLeaveAdminForms()) return
  adminPage.value = page
  loadCurrent()
}
function goUser(page: UserPage) { setFormLocation(null); userPage.value = page; loadCurrent() }
async function openSystemMonitor() {
  if (!await canLeaveAdminForms()) return
  monitorScreenOpen.value = true
  window.location.hash = '/system-monitor'
}
function closeSystemMonitor() { monitorScreenOpen.value = false; window.history.replaceState(null, '', `${window.location.pathname}${window.location.search}`) }
function resetChannel() { editingChannel.value = null; Object.assign(channelForm, { name: '', provider: 'custom', baseUrl: '', apiKey: '', protocol: 'openai-completions', supportedProtocols: ['openai-completions'], priority: 0, weight: 1, maxConcurrent: 0, defaultTestModel: '', status: 1, remark: '', models: [] }) }
function openCreateChannel() { resetChannel(); channelDialog.value = true }
function openEditChannel(channel: Channel) { editingChannel.value = channel; Object.assign(channelForm, { ...channel, apiKey: '', supportedProtocols: channel.supportedProtocols?.length ? [...channel.supportedProtocols] : [channel.protocol], models: channel.models.map(model => ({ ...model })) }); channelDialog.value = true }
function ensureChannelProtocol() { if (!channelForm.supportedProtocols.length) channelForm.supportedProtocols = [channelForm.protocol]; if (!channelForm.supportedProtocols.includes(channelForm.protocol)) channelForm.protocol = channelForm.supportedProtocols[0] }
function changeChannelPrimaryProtocol() { if (!channelForm.supportedProtocols.includes(channelForm.protocol)) channelForm.supportedProtocols.push(channelForm.protocol) }
function addChannelModel() { channelForm.models.push({ modelName: '', upstreamModelName: '', status: 1, remark: '' }) }
function removeChannelModel(index: number) { channelForm.models.splice(index, 1) }
async function discoverUpstreamModels() {
  if (!channelForm.baseUrl) return ElMessage.warning('请先填写 Base URL')
  if (!editingChannel.value && !channelForm.apiKey) return ElMessage.warning('新增渠道时请先填写 API Key')
  try {
    discoveringModels.value = true
    const response = editingChannel.value && !channelForm.apiKey
      ? await adminApi.discoverSavedChannelModels(editingChannel.value.id)
      : await adminApi.discoverModels({ baseUrl: channelForm.baseUrl, apiKey: channelForm.apiKey, protocol: channelForm.protocol })
    discoveredModels.value = response.data
    const existing = new Set(channelForm.models.map(model => model.modelName))
    selectedDiscoveredModels.value = response.data.filter(model => !existing.has(model.id)).map(model => model.id)
    modelPickerDialog.value = true
  } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '获取上游模型失败') } finally { discoveringModels.value = false }
}
function appendSelectedModels() {
  const existing = new Set(channelForm.models.map(model => model.modelName))
  let added = 0
  selectedDiscoveredModels.value.forEach((modelName) => { if (!existing.has(modelName)) { channelForm.models.push({ modelName, upstreamModelName: modelName, status: 1, remark: '' }); added++ } })
  modelPickerDialog.value = false
  ElMessage.success(`已添加 ${added} 个模型绑定`)
}
async function saveChannel() { if (!channelForm.name || !channelForm.baseUrl) return ElMessage.warning('请填写渠道名称和 Base URL'); try { const body = { ...channelForm, apiKey: channelForm.apiKey || undefined }; if (editingChannel.value) await adminApi.updateChannel(editingChannel.value.id, body); else await adminApi.createChannel(body); channelDialog.value = false; ElMessage.success('渠道已保存，路由缓存已刷新'); await loadCurrent() } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '保存渠道失败') } }
async function toggleChannel(channel: Channel) { await adminApi.channelStatus(channel.id, channel.status ? 0 : 1); ElMessage.success('渠道状态已更新'); loadCurrent() }
async function removeChannel(channel: Channel) { await ElMessageBox.confirm(`删除渠道 ${channel.name} 及其模型绑定？`, '确认删除', { type: 'warning' }); await adminApi.deleteChannel(channel.id); ElMessage.success('渠道已删除'); loadCurrent() }
function openChannelTest(channel: Channel) { testingChannel.value = channel; testModels.value = channel.defaultTestModel && channel.models.some(model => model.modelName === channel.defaultTestModel) ? [channel.defaultTestModel] : channel.models.slice(0, 1).map(model => model.modelName); testPrompt.value = 'Reply with exactly: OK'; testStream.value = false; testResults.value = []; testingDialog.value = true }
async function runChannelTest() { if (!testingChannel.value || !testModels.value.length) return ElMessage.warning('请至少选择一个模型'); const stream = testStream.value; try { testing.value = true; testResults.value = []; const results = (await adminApi.testChannel(testingChannel.value.id, { modelNames: testModels.value, prompt: testPrompt.value, stream })).data; resultStream.value = stream; testResults.value = results; const failures = results.filter(result => !result.success).length; failures ? ElMessage.warning(`完成：${results.length - failures} 可用，${failures} 失败`) : ElMessage.success('所选模型均可用') } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '测试失败') } finally { testing.value = false } }
async function saveGatewaySettings() { try { normalizeGatewayAccessUrls(); Object.assign(gatewaySettings, (await adminApi.updateGatewaySettings(gatewaySettings)).data); ElMessage.success('网关设置已保存并即时生效') } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '保存网关设置失败') } }
async function saveCrazyModeSettings() { try { Object.assign(gatewaySettings, (await adminApi.updateGatewaySettings(gatewaySettings)).data); ElMessage.success(gatewaySettings.crazyModeEnabled ? '疯狂模式已开启，用户额度限制已取消' : '疯狂模式已关闭，用户额度限制已恢复') } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '保存疯狂模式设置失败') } }
async function changeAdminPassword() { if (!adminPasswordForm.currentPassword || !adminPasswordForm.newPassword || !adminPasswordForm.confirmPassword) return ElMessage.warning('请填写所有密码字段'); if (adminPasswordForm.newPassword !== adminPasswordForm.confirmPassword) return ElMessage.warning('两次输入的新密码不一致'); try { await adminApi.changeAdminPassword(adminPasswordForm); ElMessage.success('密码已修改，请使用新密码重新登录'); Object.assign(adminPasswordForm, { currentPassword: '', newPassword: '', confirmPassword: '' }); logout() } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '修改密码失败') } }
async function changeUserPassword() { if (!userPasswordForm.currentPassword || !userPasswordForm.newPassword || !userPasswordForm.confirmPassword) return ElMessage.warning('请填写所有密码字段'); if (userPasswordForm.newPassword !== userPasswordForm.confirmPassword) return ElMessage.warning('两次输入的新密码不一致'); try { await portalApi.changePassword(userPasswordForm); ElMessage.success('密码已修改，请使用新密码重新登录'); Object.assign(userPasswordForm, { currentPassword: '', newPassword: '', confirmPassword: '' }); logout() } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '修改密码失败') } }
async function saveUserEmail() { const email = userProfileForm.email.trim(); if (!email) return ElMessage.warning('请填写邮箱'); try { Object.assign(userProfileForm, (await portalApi.updateProfile({ email })).data); ElMessage.success('邮箱已更新') } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '更新邮箱失败') } }
async function saveGithubStarSettings() { try { Object.assign(githubStarSettings, (await adminApi.updateGithubStarSettings(githubStarSettings)).data); ElMessage.success('GitHub Star 准入设置已保存') } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '保存 GitHub 设置失败') } }
async function saveEpaySettings() { try { Object.assign(epaySettings, (await adminApi.updateEpaySettings(epaySettings)).data); ElMessage.success('易支付设置已保存') } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '保存易支付设置失败') } }
async function saveMailSettings() { try { Object.assign(mailSettings, (await adminApi.updateMailSettings(mailSettings)).data); ElMessage.success('邮件设置已保存') } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '保存邮件设置失败') } }
async function testMailSettings() { if (!mailTestRecipient.value.trim()) return ElMessage.warning('请填写测试收件人邮箱'); try { mailTesting.value = true; await adminApi.testMail({ settings: { ...mailSettings }, recipient: mailTestRecipient.value.trim() }); ElMessage.success('测试邮件已发送，请检查收件箱') } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '测试邮件发送失败') } finally { mailTesting.value = false } }
async function createSponsorshipPayment() { if (!sponsorshipAmount.value || sponsorshipAmount.value < 0.01) return ElMessage.warning('请输入不低于 0.01 元的赞助金额'); try { sponsorshipCreating.value = true; const result = (await portalApi.createSponsorshipOrder({ amount: sponsorshipAmount.value, paymentType: sponsorshipPaymentType.value })).data; sponsorshipOrder.value = { outTradeNo: result.outTradeNo, sponsorName: session.value?.username ?? '', amount: sponsorshipAmount.value, currency: 'CNY', paymentType: sponsorshipPaymentType.value, status: 'PENDING' }; window.location.assign(result.paymentUrl) } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '创建易支付订单失败') } finally { sponsorshipCreating.value = false } }
async function runGithubStarCheck() { try { await ElMessageBox.confirm('将立即检查所有启用的普通用户，并停用未绑定 GitHub 或未 Star 项目的 API Key。', '立即执行 GitHub Star 校验', { type: 'warning' }); githubStarCheckRunning.value = true; const result = (await adminApi.runGithubStarCheck()).data; githubStarCheckResult.value = result; ElMessage.success(`校验完成：检查 ${result.checkedUsers} 位用户，Star 验证通过 ${result.verifiedBindings} 个，停用 ${result.disabledKeys} 个 API Key`) } catch (error: any) { if (error !== 'cancel') ElMessage.error(error?.response?.data?.error?.message ?? '执行 GitHub Star 校验失败') } finally { githubStarCheckRunning.value = false } }
async function authorizeGithub() { try { window.location.assign((await portalApi.githubAuthorize()).data.authorizationUrl) } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? 'GitHub 授权尚未配置') } }
async function unbindGithub() { try { await ElMessageBox.confirm('解绑后将无法通过 GitHub 登录。若已启用 Star 准入，API Key 也会受到影响。请确认你还有其他可用的登录方式。', '确认解绑 GitHub', { type: 'warning' }); await portalApi.unbindGithub(); await loadCurrent(); ElMessage.success('GitHub 账号已解绑') } catch (error: any) { if (error !== 'cancel') ElMessage.error(error?.response?.data?.error?.message ?? '解绑失败') } }
async function openLogDetail(log: AuditLog) { try { selectedLog.value = (await adminApi.logDetail(log.id)).data; logDetailDrawer.value = true } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '加载调用详情失败') } }
function detailValue(value: unknown) { return value === null || value === undefined || value === '' ? '未采集' : String(value) }
function openCreateReleaseNote() { editingReleaseNote.value = null; Object.assign(releaseNoteForm, { version: '', title: '', content: '', status: 'DRAFT' }); releaseNoteDialog.value = true }
function openEditReleaseNote(note: ReleaseNote) { editingReleaseNote.value = note; Object.assign(releaseNoteForm, { version: note.version, title: note.title, content: note.content, status: note.status }); releaseNoteDialog.value = true }
async function saveReleaseNote() {
  if (!releaseNoteForm.version.trim() || !releaseNoteForm.title.trim() || !releaseNoteForm.content.trim()) return ElMessage.warning('请填写版本号、标题和更新内容')
  try {
    releaseNoteSaving.value = true
    const payload = { version: releaseNoteForm.version.trim(), title: releaseNoteForm.title.trim(), content: releaseNoteForm.content.trim(), status: releaseNoteForm.status }
    const result = editingReleaseNote.value
      ? (await adminApi.updateReleaseNote(editingReleaseNote.value.id, payload)).data
      : (await adminApi.createReleaseNote(payload)).data
    releaseNoteDialog.value = false
    const published = payload.status === 'PUBLISHED'
    const base = published ? '更新日志已发布' : '更新日志草稿已保存'
    let message = base
    if (published && result.mail) {
      const { recipients, mailEnabled, dispatched } = result.mail
      if (!mailEnabled) message += '；邮件发送未启用，未发送通知'
      else if (!dispatched) message += '；暂没有绑定邮箱的用户，未发送通知'
      else message += `；已向 ${recipients} 位用户发送更新通知，可在「发信日志」查看发送结果`
    }
    ElMessage.success(message)
    await loadCurrent()
  } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '保存更新日志失败') } finally { releaseNoteSaving.value = false }
}
async function removeReleaseNote(note: ReleaseNote) { try { await ElMessageBox.confirm(`删除更新日志 ${note.version}「${note.title}」？`, '确认删除', { type: 'warning' }); await adminApi.deleteReleaseNote(note.id); ElMessage.success('更新日志已删除'); await loadCurrent() } catch (error: any) { if (error !== 'cancel') ElMessage.error(error?.response?.data?.error?.message ?? '删除更新日志失败') } }
function openCreateUserGroup() { editingUserGroup.value = null; Object.assign(userGroupForm, { name: '', maxConcurrent: 0, apiKeyMaxConcurrent: 0, tokenQuota: 0, quotaPeriod: 'MONTH', quotaSchedule: [], memberTokenQuota: 0, memberMaxConcurrent: 0, allowTimeStart: null, allowTimeEnd: null, remark: '', memberIds: [], modelGroupIds: [] }); userGroupDialog.value = true }
function openEditUserGroup(group: UserGroup) { editingUserGroup.value = group; Object.assign(userGroupForm, { name: group.name, maxConcurrent: group.maxConcurrent, apiKeyMaxConcurrent: group.apiKeyMaxConcurrent, tokenQuota: group.tokenQuota, quotaPeriod: group.quotaPeriod, quotaSchedule: (group.quotaSchedule ?? []).map(slot => ({ ...slot })), memberTokenQuota: group.memberTokenQuota, memberMaxConcurrent: group.memberMaxConcurrent, allowTimeStart: group.allowTimeStart || null, allowTimeEnd: group.allowTimeEnd || null, remark: group.remark ?? '', memberIds: [...group.memberIds], modelGroupIds: [...group.modelGroupIds] }); userGroupDialog.value = true }
async function saveUserGroup() { if (!userGroupForm.name) return ElMessage.warning('请填写用户组名称'); if (!!userGroupForm.allowTimeStart !== !!userGroupForm.allowTimeEnd) return ElMessage.warning('允许调用时间需同时填写开始时间与结束时间'); if (userGroupForm.quotaPeriod !== 'DAY' && userGroupForm.quotaSchedule.length) return ElMessage.warning('分时追加额度仅支持日周期'); const times = userGroupForm.quotaSchedule.map(slot => slot.time); if (times.some(time => !time) || new Set(times).size !== times.length) return ElMessage.warning('额度时段需要设置不同的生效时间'); try { if (editingUserGroup.value) await adminApi.updateUserGroup(editingUserGroup.value.id, userGroupForm); else await adminApi.createUserGroup(userGroupForm); userGroupDialog.value = false; ElMessage.success('用户组已保存'); await loadCurrent() } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '保存用户组失败') } }
async function removeUserGroup(group: UserGroup) { await ElMessageBox.confirm(`删除用户组 ${group.name}？`, '确认删除', { type: 'warning' }); await adminApi.deleteUserGroup(group.id); ElMessage.success('用户组已删除'); loadCurrent() }
function quotaDisplay(value: number) { return value === 0 ? '不限制' : value.toLocaleString() }
function tokenRemainingDisplay(value: number) { return value.toLocaleString() }
function allowTimeDisplay(group: UserGroup) { return group.allowTimeStart && group.allowTimeEnd ? `${group.allowTimeStart} - ${group.allowTimeEnd}` : '全天不限' }
function clearAllowTime() { userGroupForm.allowTimeStart = null; userGroupForm.allowTimeEnd = null }
function addQuotaSlot() { userGroupForm.quotaSchedule.push({ time: '12:00', amount: 1000 }) }
function removeQuotaSlot(index: number) { userGroupForm.quotaSchedule.splice(index, 1) }
function quotaPercentage(quota: number | null | undefined, used: number) { return quota && quota > 0 ? Math.min(100, Math.round(used / quota * 100)) : 0 }
function quotaStatus(quota: number | null | undefined, used: number) { const percentage = quotaPercentage(quota, used); return percentage >= 100 ? 'exception' : percentage >= 80 ? 'warning' : '' }
function quotaPeriodLabel(period: string) { return ({ DAY: '日', WEEK: '周', MONTH: '月', YEAR: '年' }[period] ?? period) }
function openCreateModelGroup() { editingModelGroup.value = null; Object.assign(modelGroupForm, { name: '', models: [], remark: '' }); modelGroupDialog.value = true }
function openEditModelGroup(group: ModelGroup) { editingModelGroup.value = group; Object.assign(modelGroupForm, { name: group.name, models: [...group.models], remark: group.remark ?? '' }); modelGroupDialog.value = true }
async function saveModelGroup() { if (!modelGroupForm.name || !modelGroupForm.models.length) return ElMessage.warning('请填写名称并至少选择一个模型'); try { if (editingModelGroup.value) await adminApi.updateModelGroup(editingModelGroup.value.id, modelGroupForm); else await adminApi.createModelGroup(modelGroupForm); modelGroupDialog.value = false; ElMessage.success('模型组已保存'); await loadCurrent() } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '保存模型组失败') } }
async function removeModelGroup(group: ModelGroup) { await ElMessageBox.confirm(`删除模型组 ${group.name}？`, '确认删除', { type: 'warning' }); await adminApi.deleteModelGroup(group.id); ElMessage.success('模型组已删除'); loadCurrent() }
function openCreateUser() { editingUser.value = null; Object.assign(userForm, { username: '', email: '', password: '', confirmPassword: '', remark: '', status: 1 }); userDialog.value = true }
function openEditUser(item: Account) { editingUser.value = item; Object.assign(userForm, { username: item.username, email: item.email, password: '', confirmPassword: '', remark: item.remark ?? '', status: item.status }); userDialog.value = true }
async function saveUser() {
  if (!editingUser.value && (!userForm.username || !userForm.email || !userForm.password || !userForm.confirmPassword)) return ElMessage.warning('请填写用户名、邮箱、密码和确认密码')
  if (userForm.password || userForm.confirmPassword) { if (userForm.password !== userForm.confirmPassword) return ElMessage.warning('两次输入的密码不一致') }
  try {
    if (editingUser.value) await adminApi.updateUser(editingUser.value.id, { password: userForm.password || undefined, confirmPassword: userForm.confirmPassword || undefined, remark: userForm.remark, status: userForm.status })
    else await adminApi.createUser(userForm)
    userDialog.value = false; ElMessage.success('用户已保存'); await loadCurrent()
  } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '保存失败') }
}
async function removeUser(item: Account) { await ElMessageBox.confirm(`删除用户 ${item.username}？`, '确认删除', { type: 'warning' }); await adminApi.deleteUser(item.id); ElMessage.success('用户已删除'); loadCurrent() }
async function createKey() { try { const r = (await portalApi.createKey({ remark: keyRemark.value || undefined })).data; revealedKey.value = r.token; keyDialog.value = false; keyRevealDialog.value = true; keyRemark.value = ''; await loadCurrent() } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '创建 API Key 失败') } }
async function removeKey(item: ApiKey) { await ElMessageBox.confirm('撤销该 API Key？', '确认撤销', { type: 'warning' }); await portalApi.deleteKey(item.id); ElMessage.success('API Key 已撤销'); loadCurrent() }
async function changeKeyStatus(item: ApiKey) { const enabling = item.status !== 1; try { if (enabling) await ElMessageBox.confirm('启用时会校验 GitHub 账号绑定和项目 Star 状态。', '确认启用 API Key', { type: 'warning' }); await portalApi.updateKeyStatus(item.id, enabling ? 1 : 0); ElMessage.success(enabling ? 'API Key 已启用' : 'API Key 已停用'); loadCurrent() } catch (error: any) { if (error !== 'cancel') ElMessage.error(error?.response?.data?.error?.message ?? '更新 API Key 状态失败') } }
function copyKey() { copyText(revealedKey.value, 'API Key') }
function changeFeedbackFilter(value: string | number | boolean | undefined) {
  if (value !== 'ALL' && value !== 'PENDING' && value !== 'REPLIED') return
  feedbackStatusFilter.value = value
  loadCurrent()
}
async function submitFeedback() {
  const content = feedbackForm.content.trim()
  if (content.length < 2) return ElMessage.warning('请填写至少 2 个字符的反馈内容')
  try {
    feedbackSubmitting.value = true
    await portalApi.submitFeedback({ category: feedbackForm.category, content, contact: feedbackForm.contact.trim() || undefined })
    Object.assign(feedbackForm, { category: 'SUGGESTION', content: '', contact: '' })
    ElMessage.success('反馈已提交，管理员回复后会显示在我的反馈中')
    await loadCurrent()
  } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '提交反馈失败') } finally { feedbackSubmitting.value = false }
}
function feedbackCategoryLabel(category: string) { return ({ SUGGESTION: '功能建议', BUG: '问题反馈', PERFORMANCE: '性能体验', OTHER: '其他' } as Record<string, string>)[category] ?? category }
function feedbackStatusLabel(status: string) { return status === 'REPLIED' ? '已回复' : '待回复' }
function openFeedbackReply(item: Feedback) {
  replyingFeedback.value = item
  feedbackReplyContent.value = item.replyContent ?? ''
  feedbackReplyDrawer.value = true
}
async function saveFeedbackReply() {
  if (!replyingFeedback.value) return
  const reply = feedbackReplyContent.value.trim()
  if (!reply) return ElMessage.warning('请填写回复内容')
  try {
    feedbackReplySaving.value = true
    await adminApi.replyFeedback(replyingFeedback.value.id, { reply })
    feedbackReplyDrawer.value = false
    ElMessage.success('回复已发送')
    await loadCurrent()
  } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '回复失败') } finally { feedbackReplySaving.value = false }
}

const AD_SLOT_META: Record<AdSlotKey, { label: string; position: string }> = {
  LOGIN_ASIDE: { label: '广告位 1 · 登录页左下角', position: '登录页左侧功能列表下方、版本号上方' },
  USER_HERO: { label: '广告位 2 · 用户端顶部右侧', position: '用户端主内容区标题右侧留白' },
  USER_SIDEBAR: { label: '广告位 3 · 用户端侧边栏底部', position: '用户端侧边栏当前用户信息上方' },
}
function adSlotLabel(key: string) { return AD_SLOT_META[key as AdSlotKey]?.label ?? key }
function adSlotPosition(key: string) { return AD_SLOT_META[key as AdSlotKey]?.position ?? '' }
function applyAds(config: AdsConfig) { ads.value = config }
/** Admin payload always carries the three slots, including CLOSED ones, so it is the only source for the editor form. */
function applyAdsConfig(config: AdsConfig) {
  ads.value = config
  adsForm.contact = { type: config.contact?.type ?? 'WECHAT', value: config.contact?.value ?? '' }
  adsForm.slots = AD_SLOT_KEYS.map((key) => {
    const stored = config.slots.find(item => item.slotKey === key)
    return {
      slotKey: key,
      status: stored?.status ?? 'LEASING',
      logoUrl: stored?.logoUrl ?? '',
      title: stored?.title ?? '',
      subtitle: stored?.subtitle ?? '',
      buttonText: stored?.buttonText ?? '',
      linkUrl: stored?.linkUrl ?? '',
    }
  })
}
let adsLoadedAt = 0
async function loadAds() {
  try {
    applyAds((await publicApi.ads()).data)
    adsLoadedAt = Date.now()
  } catch {
    // 部署/后端重启瞬间的失败不应让广告位在整个会话里一直空白，静默重试一次。
    window.setTimeout(() => {
      publicApi.ads().then(({ data }) => { applyAds(data); adsLoadedAt = Date.now() }).catch(() => {})
    }, 3000)
  }
}
/** 切换页面/工作区时按需刷新，管理员刚改完配置也能立即生效，同时避免每次导航都发请求。 */
function refreshAdsIfStale() {
  if (Date.now() - adsLoadedAt > 60_000) loadAds()
}
async function saveAds() {
  try {
    adsSaving.value = true
    const payload: AdsConfig = {
      contact: { type: adsForm.contact.type, value: adsForm.contact.value.trim() || undefined },
      slots: adsForm.slots.map(slot => ({
        slotKey: slot.slotKey,
        status: slot.status,
        logoUrl: slot.logoUrl.trim() || undefined,
        title: slot.title.trim() || undefined,
        subtitle: slot.subtitle.trim() || undefined,
        buttonText: slot.buttonText.trim() || undefined,
        linkUrl: slot.linkUrl.trim() || undefined,
      })),
    }
    applyAdsConfig((await adminApi.updateAds(payload)).data)
    ElMessage.success('广告位配置已保存，前端将立即生效')
  } catch (error: any) { ElMessage.error(error?.response?.data?.error?.message ?? '保存广告位配置失败') } finally { adsSaving.value = false }
}
function visibleAdSlot(key: AdSlotKey): AdSlot | undefined {
  const slot = ads.value.slots.find(item => item.slotKey === key)
  if (!slot || slot.status === 'CLOSED') return undefined
  if (slot.status === 'ACTIVE' && !slot.title?.trim()) return undefined
  return slot
}
const loginAd = computed(() => visibleAdSlot('LOGIN_ASIDE'))
const heroAd = computed(() => visibleAdSlot('USER_HERO'))
const sidebarAd = computed(() => visibleAdSlot('USER_SIDEBAR'))
function adTitle(slot: AdSlot, leasingDefault: string) { return slot.title?.trim() || leasingDefault }
function adSubtitle(slot: AdSlot, fallback: string) { return slot.subtitle?.trim() || fallback }
function adCtaText(slot: AdSlot, fallback: string) { return slot.buttonText?.trim() || fallback }
function adContactLabel(type: AdContactType) { return ({ WECHAT: '微信号', QQ: 'QQ', EMAIL: '邮箱', QR: '招商二维码', LINK: '联系链接' } as Record<string, string>)[type] ?? '联系方式' }
function openAdContact() {
  const value = ads.value.contact.value?.trim() ?? ''
  if (!value) { ElMessage.info('管理员暂未配置招商联系方式'); return }
  if (ads.value.contact.type === 'LINK') { window.open(value, '_blank', 'noopener,noreferrer'); return }
  adContactDialog.value = true
}

onMounted(() => {
  loadLoginOptions()
  loadAds()
  window.addEventListener(SESSION_EXPIRED_EVENT, onSessionExpired)
  window.addEventListener('resize', onOverviewResize)
  window.addEventListener('hashchange', syncFormLocation)
  window.addEventListener('popstate', syncFormLocation)
  restoreSession().finally(() => { booting.value = false })
})
onBeforeUnmount(() => {
  window.removeEventListener(SESSION_EXPIRED_EVENT, onSessionExpired)
  window.removeEventListener('resize', onOverviewResize)
  window.removeEventListener('hashchange', syncFormLocation)
  window.removeEventListener('popstate', syncFormLocation)
  timelineChart?.dispose()
})
</script>

<template>
  <main v-if="booting" class="boot-splash" aria-label="正在恢复登录状态" />
  <main v-else-if="!session" class="login-shell">
    <div class="login-ambient login-ambient-one" aria-hidden="true"></div><div class="login-ambient login-ambient-two" aria-hidden="true"></div>
    <section class="login-aside"><div class="login-brand"><span class="login-mark">A</span><span>AiNexus</span></div><div class="login-intro"><p class="eyebrow">PRIVATE AI GATEWAY</p><h1>Control the<br><em>intelligent</em> edge.</h1><p>在一个可信入口中管理模型访问、团队凭据与网关运行状态。</p></div><div class="login-signals"><span><i></i>身份验证与角色分流</span><span><i></i>GitHub 授权可自动续期</span><span><i></i>企业级调用审计</span></div>
      <aside v-if="loginAd" class="login-promo" role="complementary" aria-label="推广位">
        <template v-if="loginAd.status === 'LEASING'">
          <span class="promo-chip">广告</span>
          <div class="promo-copy">
            <b>{{ adTitle(loginAd, '广告位招租') }}</b>
            <small>{{ adSubtitle(loginAd, '登录页黄金曝光位，触达每一位进入控制台的成员。') }}</small>
          </div>
          <button type="button" class="promo-cta" @click="openAdContact">立即联系</button>
        </template>
        <template v-else>
          <span class="promo-logo">
            <img v-if="loginAd.logoUrl" :src="loginAd.logoUrl" alt="广告主 Logo" loading="lazy" />
            <template v-else>{{ (loginAd.title ?? 'A').slice(0, 1) }}</template>
          </span>
          <div class="promo-copy">
            <b>{{ loginAd.title }}</b>
            <small v-if="loginAd.subtitle">{{ loginAd.subtitle }}</small>
          </div>
          <a v-if="loginAd.linkUrl" class="promo-cta" :href="loginAd.linkUrl" target="_blank" rel="noopener noreferrer sponsored">{{ adCtaText(loginAd, '了解更多') }}</a>
          <span v-else class="promo-cta is-static">{{ adCtaText(loginAd, '了解更多') }}</span>
        </template>
      </aside>
      <small class="login-version">AINEXUS CONTROL ROOM · V0.1</small></section>
    <section class="login-stage">
      <section class="login-panel">
        <div class="login-panel-heading">
          <p class="eyebrow">WELCOME BACK</p><h2>{{ adminLogin ? '管理员登录' : '登录控制台' }}</h2>
          <p>{{ adminLogin ? '仅管理员可使用账号密码登录。' : '使用你的 AiNexus 账号继续。' }}</p>
        </div>
        <template v-if="loginOptions || adminLogin">
          <el-form v-if="loginOptions?.passwordEnabled || adminLogin" label-position="top" @submit.prevent="login">
            <el-form-item label="用户名"><el-input v-model="loginForm.username" autocomplete="username" placeholder="输入用户名" /></el-form-item>
            <el-form-item label="密码"><el-input v-model="loginForm.password" type="password" show-password autocomplete="current-password" placeholder="输入密码" /></el-form-item>
            <el-button type="primary" native-type="submit" class="login-button" :loading="loading">登录控制台 <ArrowRight /></el-button>
          </el-form>
          <template v-if="loginOptions && !adminLogin">
            <div v-if="loginOptions.passwordEnabled && (loginOptions.githubEnabled || loginOptions.casEnabled)" class="login-divider"><span>或选择其他登录方式</span></div>
            <button v-if="loginOptions.githubEnabled" type="button" class="github-login-entry" @click="externalLogin('github')">
              <span class="github-login-icon"><svg viewBox="0 0 16 16" aria-hidden="true"><path d="M8 0a8 8 0 0 0-2.53 15.59c.4.07.55-.17.55-.38v-1.49c-2.23.49-2.7-1.08-2.7-1.08-.36-.93-.89-1.18-.89-1.18-.73-.5.06-.49.06-.49.81.06 1.24.83 1.24.83.72 1.23 1.88.88 2.34.67.07-.52.28-.88.51-1.08-1.78-.2-3.65-.89-3.65-3.96 0-.87.31-1.58.82-2.14-.08-.2-.36-1.02.08-2.12 0 0 .67-.21 2.2.82A7.68 7.68 0 0 1 8 4.8c.68 0 1.36.09 2 .27 1.53-1.03 2.2-.82 2.2-.82.44 1.1.16 1.92.08 2.12.51.56.82 1.27.82 2.14 0 3.08-1.88 3.76-3.67 3.96.29.25.54.73.54 1.47v2.18c0 .21.14.46.55.38A8 8 0 0 0 8 0Z"/></svg></span>
              <span class="github-login-copy"><b>通过 GitHub 继续</b><small>使用已绑定的 GitHub 账号</small></span><ArrowRight class="github-login-arrow" />
            </button>
            <button v-if="loginOptions.casEnabled" type="button" class="github-login-entry cas-login-entry" @click="externalLogin('cas')">
              <span class="github-login-icon"><Key /></span>
              <span class="github-login-copy"><b>统一认证登录</b><small>使用所在组织的 CAS 账号</small></span><ArrowRight class="github-login-arrow" />
            </button>
            <p v-if="loginOptions.legacyBoundGithubOnly" class="login-help">已绑定 GitHub 的普通用户请使用 GitHub 登录。</p>
          </template>
        </template>
        <div v-else-if="loginOptionsFailed" role="alert">登录方式加载失败。<button type="button" class="login-link" @click="loadLoginOptions">重试</button></div>
        <p v-else>正在加载登录方式…</p>
        <div v-if="(loginOptions && !loginOptions.passwordEnabled) || loginOptionsFailed" class="login-help">
          <button type="button" class="login-link" @click="adminLogin = !adminLogin; loginForm.password = ''">{{ adminLogin ? '返回登录' : '管理员登录' }}</button>
        </div>
      </section>
    </section>
  </main>

  <SystemMonitorScreen v-else-if="monitorScreenOpen" @back="closeSystemMonitor" />

  <main v-else :class="['shell', `shell--${workspace}`]">
    <aside class="rail"><div class="brand"><span class="brand-mark">A</span><div><b>AiNexus</b><small>{{ workspace === 'admin' ? 'ADMIN CONTROL' : 'USER PORTAL' }}</small></div></div>
      <nav v-if="workspace === 'admin'" class="nav-list"><button :class="{active:adminPage==='overview'}" @click="goAdmin('overview')"><DataAnalysis />概览</button><button type="button" @click="openSystemMonitor"><Monitor />运行监控大屏</button><button :class="{active:adminPage==='channels'}" @click="goAdmin('channels')"><Connection />账号池</button><button :class="{active:adminPage==='model-groups'}" @click="goAdmin('model-groups')"><Collection />模型组</button><button :class="{active:adminPage==='users'}" @click="goAdmin('users')"><User />用户</button><button :class="{active:adminPage==='user-groups'}" @click="goAdmin('user-groups')"><UserFilled />用户组</button><button :class="{active:adminPage==='activities'}" @click="goAdmin('activities')"><Trophy />活动管理</button><button :class="{active:adminPage==='forms'}" @click="goAdmin('forms')"><Tickets />表单管理</button><button :class="{active:adminPage==='feedback'}" @click="goAdmin('feedback')"><ChatDotRound />用户反馈</button><button :class="{active:adminPage==='usage'}" @click="goAdmin('usage')"><Monitor />用量统计</button><button :class="{active:adminPage==='ranking'}" @click="goAdmin('ranking')"><Trophy />使用排行榜</button><button :class="{active:adminPage==='logs'}" @click="goAdmin('logs')"><Tickets />调用日志</button><button :class="{active:adminPage==='risk-monitor'}" @click="goAdmin('risk-monitor')"><Warning />风险复核</button><button :class="{active:adminPage==='release-notes'}" @click="goAdmin('release-notes')"><Tickets />更新日志</button><button :class="{active:adminPage==='mail-logs'}" @click="goAdmin('mail-logs')"><Message />发信日志</button><button :class="{active:adminPage==='sponsorships'}" @click="goAdmin('sponsorships')"><Trophy />赞助记录</button><button :class="{active:adminPage==='gateway'}" @click="goAdmin('gateway')"><Connection />网关设置</button><button :class="{active:adminPage==='system'}" @click="goAdmin('system')"><Setting />系统设置</button></nav>
      <nav v-else class="nav-list"><button :class="{active:userPage==='marketplace'}" @click="goUser('marketplace')"><Collection />模型广场</button><button :class="{active:userPage==='keys'}" @click="goUser('keys')"><Key />API Keys</button><button :class="{active:userPage==='usage'}" @click="goUser('usage')"><Monitor />用量统计</button><button :class="{active:userPage==='ranking'}" @click="goUser('ranking')"><Trophy />使用排行榜</button><button :class="{active:userPage==='sponsor'}" @click="goUser('sponsor')"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.6l-1-1a5.5 5.5 0 1 0-7.8 7.8l8.8 8.8 8.8-8.8a5.5 5.5 0 0 0 0-7.8Z"/></svg>赞助支持</button><button :class="{active:userPage==='activities'}" @click="goUser('activities')"><Trophy />活动中心</button><button :class="{active:userPage==='forms'}" @click="goUser('forms')"><Tickets />表单中心</button><button :class="{active:userPage==='feedback'}" @click="goUser('feedback')"><ChatDotRound />意见反馈</button><button :class="{active:userPage==='release-notes'}" @click="goUser('release-notes')"><Tickets />更新日志</button><button :class="{active:userPage==='settings'}" @click="goUser('settings')"><Setting />账户设置</button></nav>
      <div class="rail-bottom">
        <aside v-if="sidebarAd" class="rail-promo" role="complementary" aria-label="推广位">
          <template v-if="sidebarAd.status === 'LEASING'">
            <div class="rail-promo-head">
              <span class="rail-promo-icon"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 10v3a1 1 0 0 0 1 1h2l4 3V6L7 9H5a1 1 0 0 0-1 1Z"/><path d="M15 9a4 4 0 0 1 0 6"/></svg></span>
              <b class="rail-promo-title">{{ adTitle(sidebarAd, '广告位招租') }}</b>
            </div>
            <small class="rail-promo-line">{{ adSubtitle(sidebarAd, '虚位以待，期待与您合作。') }}</small>
            <button type="button" class="rail-promo-link" @click="openAdContact">合作联系 <ArrowRight /></button>
          </template>
          <template v-else>
            <header class="rail-promo-head">
              <span class="rail-promo-logo">
                <img v-if="sidebarAd.logoUrl" :src="sidebarAd.logoUrl" alt="广告主 Logo" loading="lazy" />
                <template v-else>{{ (sidebarAd.title ?? 'A').slice(0, 1) }}</template>
              </span>
              <b class="rail-promo-title">{{ sidebarAd.title }}</b>
              <span class="promo-chip">广告</span>
            </header>
            <p class="rail-promo-line">{{ sidebarAd.subtitle }}</p>
            <a v-if="sidebarAd.linkUrl" class="rail-promo-cta" :href="sidebarAd.linkUrl" target="_blank" rel="noopener noreferrer sponsored">{{ adCtaText(sidebarAd, '立即体验') }} <span aria-hidden="true">›</span></a>
            <span v-else class="rail-promo-cta is-static">{{ adCtaText(sidebarAd, '立即体验') }} <span aria-hidden="true">›</span></span>
          </template>
        </aside>
        <div class="rail-footer"><span class="live-dot" aria-hidden="true"></span><span>{{ session.username }} · {{ session.role }}</span><small>在线</small></div>
      </div></aside>
    <section class="workspace" v-loading="loading"><header class="topbar"><div><p class="eyebrow">{{ workspace === 'admin' ? 'ADMIN CONSOLE' : 'USER WORKSPACE' }}</p><div class="topbar-title"><h1>{{ title }}</h1><span v-if="workspace==='admin' && adminPage==='overview' && overviewUpdatedAt" class="update-stamp">数据更新于 {{ overviewUpdatedAt }}</span></div></div>
      <aside v-if="heroAd" class="hero-promo" role="complementary" aria-label="推广位">
        <span class="promo-corner">广告</span>
        <template v-if="heroAd.status === 'LEASING'">
          <div class="promo-copy">
            <b>{{ adTitle(heroAd, '广告牌招租') }}</b>
            <small>{{ adSubtitle(heroAd, '虚位以待，合作请联系') }}</small>
          </div>
          <button type="button" class="promo-cta promo-cta-sm" @click="openAdContact">立即联系</button>
        </template>
        <template v-else>
          <span class="promo-logo promo-logo-sm">
            <img v-if="heroAd.logoUrl" :src="heroAd.logoUrl" alt="广告主 Logo" loading="lazy" />
            <template v-else>{{ (heroAd.title ?? 'A').slice(0, 1) }}</template>
          </span>
          <div class="promo-copy">
            <b>{{ heroAd.title }}</b>
            <small v-if="heroAd.subtitle">{{ heroAd.subtitle }}</small>
          </div>
          <a v-if="heroAd.linkUrl" class="promo-cta promo-cta-sm" :href="heroAd.linkUrl" target="_blank" rel="noopener noreferrer sponsored">{{ adCtaText(heroAd, '立即了解') }}</a>
          <span v-else class="promo-cta promo-cta-sm is-static">{{ adCtaText(heroAd, '立即了解') }}</span>
        </template>
      </aside>
      <div class="workspace-actions"><button v-if="isAdmin" type="button" class="top-action top-action-primary" @click="switchWorkspace(workspace==='admin'?'user':'admin')"><span class="top-action-icon"><Connection /></span><span>{{ workspace==='admin'?'切换用户端':'切换管理端' }}</span></button><button type="button" class="top-action top-action-logout" @click="requestLogout"><span class="top-action-icon"><SwitchButton /></span><span>退出登录</span></button></div></header>

      <section v-if="workspace==='admin' && adminPage==='overview'" class="overview-page">
        <section class="overview-live">
          <div class="overview-card-head"><div><p class="eyebrow">LIVE GATEWAY OPERATIONS / 01</p><div class="heading-inline"><h2>网关状态</h2><span class="running-label"><i class="live-dot"></i> 实时运行</span></div><p class="card-description">当前网关负载 · 实时容量与请求活动</p></div><div class="workspace-actions"><el-button type="danger" plain :loading="cancellingRequests" @click="cancelAllRequests">清除所有请求</el-button><el-button :icon="Refresh" @click="loadCurrent">刷新数据</el-button></div></div>
          <div class="live-counters">
            <article class="gateway-metric"><div class="metric-label"><span class="metric-icon"><User /></span>活跃用户</div><div class="metric-number" :class="{ idle: !overview.gateway.activeUsers }">{{ overview.gateway.activeUsers }}</div><small>当前在线用户</small></article>
            <article class="gateway-metric"><div class="metric-label"><span class="metric-icon"><Monitor /></span>流式请求</div><div class="metric-number" :class="{ idle: !overview.gateway.streamingRequests }">{{ overview.gateway.streamingRequests }}</div><small>正在传输</small></article>
            <article class="gateway-metric"><div class="metric-label"><span class="metric-icon"><Connection /></span>网关并发</div><div class="metric-number" :class="{ idle: !overview.gateway.concurrent }">{{ overview.gateway.concurrent }}<span> / {{ overview.gateway.maxConcurrent || '∞' }}</span></div><div class="meter" :class="loadTone(concurrencyRate)"><i :style="{ width: `${concurrencyRate}%` }"></i></div><small>{{ overview.gateway.maxConcurrent ? `${concurrencyRate}% 容量占用` : '并发不限制' }}</small></article>
            <article class="gateway-metric"><div class="metric-label"><span class="metric-icon"><Tickets /></span>等待队列</div><div class="metric-number" :class="{ idle: !overview.gateway.waiting }">{{ overview.gateway.waiting }}<span> / {{ overview.gateway.queueCapacity }}</span></div><div class="meter" :class="loadTone(queueRate)"><i :style="{ width: `${queueRate}%` }"></i></div><small>{{ overview.gateway.queueCapacity ? `${queueRate}% 队列占用` : '队列未开放' }}</small></article>
          </div>
        </section>
        <section class="overview-usage">
<div class="range-tabs"><div><p class="eyebrow">USAGE SNAPSHOT / 02</p><h3>用量统计</h3></div>
<el-radio-group :model-value="overviewRange" size="small" @change="changeOverviewRange">
<el-radio-button value="today">今日</el-radio-button>
<el-radio-button value="24h">近24小时</el-radio-button>
<el-radio-button value="7d">近7天</el-radio-button>
<el-radio-button value="30d">近30天</el-radio-button>
</el-radio-group>
</div>
<div class="usage-kpis">
<article><span class="usage-icon"><DataAnalysis /></span><div><span>Token 消耗</span><b>{{overview.usage.tokens.toLocaleString()}}</b><small>累计 Token 用量</small></div></article>
<article><span class="usage-icon"><Tickets /></span><div><span>请求统计</span><b>{{overview.usage.requests.toLocaleString()}}</b><small>累计请求次数</small></div></article>
<article><span class="usage-icon"><UserFilled /></span><div><span>总活跃用户</span><b>{{overview.usage.totalActiveUsers.toLocaleString()}}</b><small>所选时段内</small></div></article>
</div>
</section>
<div class="overview-tables">
<section>
<div class="section-title">
<div>
<p class="eyebrow">USER GROUP CONCURRENCY</p>
<h3>用户组并发</h3>
</div>
</div>
<el-table :data="overview.userGroups" size="small" max-height="260">
<el-table-column prop="name" label="用户组" min-width="150"/>
<el-table-column label="当前 / 上限" width="130">
<template #default="{row}"><span class="capacity-value">{{row.active}} <span>/</span> {{row.limit || '∞'}}</span></template>
</el-table-column>
<el-table-column label="利用率" width="145">
<template #default="{row}">
<div v-if="row.limit" class="table-utilization"><div class="meter" :class="loadTone(occupancy(row.active,row.limit))"><i :style="{width: `${occupancy(row.active,row.limit)}%`}"></i></div><span>{{occupancy(row.active,row.limit)}}%</span></div><span v-else class="unlimited-badge">∞ <span>不限制</span></span>
</template>

<style scoped>
.log-diagnostic { padding: 14px 16px; border: 1px solid #e7a59a; border-left: 4px solid #be3f32; border-radius: 5px; background: #fff4f1; color: #702b23; }
.log-diagnostic h3 { margin: 0 0 8px; color: #982f25; }
.log-diagnostic p { margin: 6px 0; overflow-wrap: anywhere; }
.log-diagnostic small { color: #80554e; }
</style>
</el-table-column>
</el-table>
</section>
<section>
<div class="section-title">
<div>
<p class="eyebrow">UPSTREAM ACCOUNT CONCURRENCY</p>
<h3>模型账号并发</h3>
</div>
</div>
<el-table :data="overview.channels" size="small" max-height="260">
<el-table-column prop="name" label="上游账号" min-width="145">
<template #default="{row}">
<b>{{row.name}}</b>
<small class="sub">{{row.provider}}</small>
</template>
</el-table-column>
<el-table-column label="优先级" width="80"><template #default="{row}"><span class="priority-badge">P{{row.priority}}</span></template></el-table-column>
<el-table-column label="当前 / 上限" width="115">
<template #default="{row}"><span class="capacity-value">{{row.active}} <span>/</span> {{row.limit || '∞'}}</span></template>
</el-table-column>
<el-table-column label="利用率" width="120">
<template #default="{row}">
<div v-if="row.limit" class="table-utilization"><div class="meter" :class="loadTone(occupancy(row.active,row.limit))"><i :style="{width: `${occupancy(row.active,row.limit)}%`}"></i></div><span>{{occupancy(row.active,row.limit)}}%</span></div><span v-else class="unlimited-badge">∞ <span>不限制</span></span>
</template>
</el-table-column>
<el-table-column label="健康状态" width="110">
<template #default="{row}">
<el-tag :type="row.health==='HEALTHY'?'success':'danger'">{{row.health==='HEALTHY'?'健康':'熔断'}}</el-tag>
</template>
</el-table-column>
</el-table>
</section>
</div>
<section class="timeline-panel">
<div class="range-tabs">
<div>
<p class="eyebrow">CONCURRENCY HISTORY</p>
<h3>历史并发 <span v-if="historyIsDemo" class="demo-badge">示意数据</span></h3>
</div>
<el-radio-group :model-value="overviewRange" size="small" @change="changeOverviewRange">
<el-radio-button value="today">今日</el-radio-button>
<el-radio-button value="24h">近24小时</el-radio-button>
<el-radio-button value="7d">近7天</el-radio-button>
<el-radio-button value="30d">近30天</el-radio-button>
</el-radio-group>
</div>
<div ref="timelineChartEl" class="overview-chart timeline-chart" role="img" :aria-label="historyIsDemo ? '历史并发示意趋势图' : '历史并发趋势图'"></div>
</section>
</section>
      <section v-else-if="workspace==='admin' && adminPage==='channels'" class="page-panel"><div class="panel-head"><div><p class="eyebrow">UPSTREAM ACCOUNT POOL</p><h2>账号池</h2></div><div class="workspace-actions"><el-button :icon="Refresh" @click="loadCurrent">刷新</el-button><el-button type="primary" :icon="Plus" @click="openCreateChannel">新增渠道</el-button></div></div><el-table :data="channels" class="dense-table"><el-table-column prop="name" label="渠道" min-width="160"><template #default="{row}"><b>{{row.name}}</b><small class="sub">{{row.provider}} · {{row.baseUrl}}</small></template></el-table-column><el-table-column label="协议" min-width="200"><template #default="{row}"><el-tag v-for="p in row.supportedProtocols ?? [row.protocol]" :key="p" class="protocol-tag" :type="p===row.protocol?'success':'info'">{{p}}</el-tag></template></el-table-column><el-table-column label="模型绑定" width="120"><template #default="{row}"><el-tag effect="plain">已绑定 {{row.models.length}} 个</el-tag></template></el-table-column><el-table-column label="状态" width="90"><template #default="{row}"><el-tag :type="row.status?'success':'info'">{{row.status?'启用':'停用'}}</el-tag></template></el-table-column><el-table-column label="操作" width="265" fixed="right"><template #default="{row}"><el-button link type="primary" @click="openChannelTest(asChannel(row))">测试</el-button><el-button link type="primary" @click="openEditChannel(asChannel(row))">编辑</el-button><el-button link @click="toggleChannel(asChannel(row))">{{row.status?'停用':'启用'}}</el-button><el-button link type="danger" @click="removeChannel(asChannel(row))">删除</el-button></template></el-table-column></el-table></section>
      <section v-else-if="workspace==='admin' && adminPage==='model-groups'" class="page-panel"><div class="panel-head"><div><p class="eyebrow">MODEL COLLECTIONS</p><h2>模型组</h2></div><div class="workspace-actions"><el-button :icon="Refresh" @click="loadCurrent">刷新</el-button><el-button type="primary" :icon="Plus" @click="openCreateModelGroup">新增模型组</el-button></div></div><el-table :data="modelGroups" class="dense-table"><el-table-column prop="name" label="名称" min-width="180"/><el-table-column label="模型" min-width="280"><template #default="{row}"><el-tag v-for="model in row.models.slice(0,4)" :key="model" class="protocol-tag" effect="plain">{{model}}</el-tag><small v-if="row.models.length>4" class="sub">另 {{row.models.length-4}} 个</small></template></el-table-column><el-table-column label="数量" width="90"><template #default="{row}">{{row.models.length}}</template></el-table-column><el-table-column prop="remark" label="备注" min-width="180" show-overflow-tooltip/><el-table-column label="更新时间" width="180"><template #default="{row}">{{formatDateTime(row.updateTime)}}</template></el-table-column><el-table-column label="操作" width="150"><template #default="{row}"><el-button link type="primary" @click="openEditModelGroup(asModelGroup(row))">编辑</el-button><el-button link type="danger" @click="removeModelGroup(asModelGroup(row))">删除</el-button></template></el-table-column></el-table></section>
      <section v-else-if="workspace==='admin' && adminPage==='user-groups'" class="page-panel"><div class="panel-head"><div><p class="eyebrow">ACCESS POLICY & QUOTA</p><h2>用户组</h2></div><div class="workspace-actions"><el-button :icon="Refresh" @click="loadCurrent">刷新</el-button><el-button type="primary" :icon="Plus" @click="openCreateUserGroup">新增用户组</el-button></div></div><el-table :data="userGroups" class="dense-table"><el-table-column prop="name" label="名称" min-width="150"/><el-table-column label="成员" width="110"><template #default="{row}"><el-tag effect="plain">{{row.memberNames.length}} 人</el-tag></template></el-table-column><el-table-column label="授权模型组" min-width="180"><template #default="{row}"><el-tag v-for="name in row.modelGroupNames.slice(0,2)" :key="name" class="protocol-tag" effect="plain">{{name}}</el-tag><small v-if="row.modelGroupNames.length>2" class="sub">另 {{row.modelGroupNames.length-2}} 个</small></template></el-table-column><el-table-column label="组并发 / Key 并发" width="155"><template #default="{row}">{{quotaDisplay(row.maxConcurrent)}} / {{quotaDisplay(row.apiKeyMaxConcurrent)}}</template></el-table-column><el-table-column label="当前时段剩余 / 生效额度" width="205"><template #default="{row}"><b>{{row.remainingTokenQuota === null || row.remainingTokenQuota === undefined ? '不限制' : tokenRemainingDisplay(row.remainingTokenQuota)}} / {{quotaDisplay(row.effectiveTokenQuota ?? row.tokenQuota)}}</b><small v-if="row.tokenQuota" class="sub">当日总额 {{quotaDisplay(row.dailyTotalTokenQuota ?? row.tokenQuota)}} · 已用 {{quotaDisplay(row.usedPromptTokens)}}</small><small v-if="row.nextWindowStart" class="sub">下次追加 {{row.nextWindowStart}}</small></template></el-table-column><el-table-column label="成员 Token / 并发" width="160"><template #default="{row}">{{quotaDisplay(row.memberTokenQuota)}} / {{quotaDisplay(row.memberMaxConcurrent)}}</template></el-table-column><el-table-column label="允许调用时间" width="140"><template #default="{row}"><b>{{allowTimeDisplay(asUserGroup(row))}}</b></template></el-table-column><el-table-column prop="remark" label="备注" min-width="160" show-overflow-tooltip/><el-table-column label="操作" width="150"><template #default="{row}"><el-button link type="primary" @click="openEditUserGroup(asUserGroup(row))">编辑</el-button><el-button link type="danger" @click="removeUserGroup(asUserGroup(row))">删除</el-button></template></el-table-column></el-table></section>
      <section v-else-if="workspace==='admin' && adminPage==='usage'" class="page-panel usage-page"><div class="panel-head"><div><p class="eyebrow">USAGE ANALYTICS</p><h2>用量统计</h2></div><el-button :icon="Refresh" @click="loadCurrent">刷新</el-button></div><div class="usage-filter"><el-select v-model="usageFilterForm.range" aria-label="统计时间范围" @change="changeUsageRange"><el-option label="近 24 小时" value="24h"/><el-option label="今日" value="today"/><el-option label="本周" value="week"/><el-option label="本月" value="month"/><el-option label="近 30 天" value="30d"/><el-option label="自定义" value="custom"/></el-select><el-date-picker v-if="usageFilterForm.range==='custom'" v-model="usageFilterForm.dateRange" type="daterange" value-format="YYYY-MM-DD" range-separator="至" start-placeholder="开始日期" end-placeholder="结束日期" @change="changeUsageRange"/><el-select v-model="usageFilterForm.user" clearable filterable placeholder="全部用户" @change="loadCurrent"><el-option v-for="item in usageFilters.users" :key="item" :label="item" :value="item"/></el-select><el-select v-model="usageFilterForm.provider" clearable filterable placeholder="全部供应商" @change="loadCurrent"><el-option v-for="item in usageFilters.providers" :key="item" :label="item" :value="item"/></el-select><el-select v-model="usageFilterForm.apiType" clearable placeholder="全部 API 类型" @change="loadCurrent"><el-option v-for="item in usageFilters.apiTypes" :key="item" :label="item" :value="item"/></el-select><el-button @click="resetUsageFilters">重置筛选</el-button></div><div class="metrics usage-metrics"><article><span>请求量</span><strong>{{adminUsage.totals.requests.toLocaleString()}}</strong></article><article><span>输入 Token</span><strong>{{adminUsage.totals.inputTokens.toLocaleString()}}</strong></article><article><span>输出 Token</span><strong>{{adminUsage.totals.outputTokens.toLocaleString()}}</strong></article><article><span>总 Token</span><strong>{{adminUsage.totals.totalTokens.toLocaleString()}}</strong></article><article><span>缓存 Token</span><strong>{{adminUsage.totals.cacheTokens.toLocaleString()}}</strong><small>命中率 {{adminUsage.totals.cacheHitRate.toFixed(2)}}%</small></article></div><section class="token-activity"><div class="token-activity-head"><div><p class="eyebrow">DAILY TOKEN ACTIVITY</p><h3>{{ usageFilterForm.user ? `${usageFilterForm.user} 的每日 Token 活跃度` : '全站每日 Token 活跃度' }}</h3></div><div class="activity-summary"><b>{{adminTokenActivity.activeDays}}</b><span>活跃日 · {{adminTokenActivity.totalTokens.toLocaleString()}} Token</span></div></div><div class="activity-scroll"><div class="activity-grid"><div v-for="(week, weekIndex) in activityWeeks(adminTokenActivity)" :key="weekIndex" class="activity-week"><el-tooltip v-for="day in week" :key="day.date" :content="activityTooltip(day)" placement="top"><span class="activity-cell" :class="`level-${activityLevel(day.totalTokens, adminTokenActivity)}`" :aria-label="activityTooltip(day)"></span></el-tooltip></div></div></div><div class="activity-legend"><span>少</span><i class="level-0"></i><i class="level-1"></i><i class="level-2"></i><i class="level-3"></i><i class="level-4"></i><span>多</span></div></section><div class="usage-distributions"><section v-for="section in [{title:'按用户分布',data:adminUsage.users},{title:'按模型分布',data:adminUsage.models},{title:'按渠道分布',data:adminUsage.channels},{title:'按供应商分布',data:adminUsage.providers},{title:'按上游账号分布',data:adminUsage.upstreamAccounts},{title:'按模型组分布',data:adminUsage.modelGroups},{title:'按用户组分布',data:adminUsage.userGroups}]" :key="section.title" class="usage-table"><h3>{{section.title}}</h3><el-table :data="section.data" size="small" max-height="260"><el-table-column prop="name" label="名称" min-width="160" show-overflow-tooltip/><el-table-column prop="requests" label="请求量" width="90"/><el-table-column prop="totalTokens" label="总 Token" width="115"/><el-table-column prop="cacheTokens" label="缓存 Token" width="115"/></el-table></section></div></section>
      <section v-else-if="workspace==='admin' && adminPage==='users'" class="page-panel"><div class="panel-head"><div><p class="eyebrow">IDENTITY DIRECTORY</p><h2>用户</h2></div><div class="workspace-actions"><el-button :icon="Refresh" @click="loadCurrent">刷新</el-button><el-button type="primary" :icon="Plus" @click="openCreateUser">新增用户</el-button></div></div><el-table :data="users" class="dense-table"><el-table-column prop="username" label="用户名" min-width="160" /><el-table-column prop="email" label="邮箱" min-width="220" show-overflow-tooltip /><el-table-column label="额度与用量" min-width="290"><template #default="{row}"><div v-if="row.quotas.length" class="quota-progress-list"><div v-for="quota in row.quotas" :key="quota.userGroup" class="quota-progress"><div class="quota-progress-head"><span>{{quota.userGroup}} · {{quotaPeriodLabel(quota.period)}}</span><b v-if="quota.personalQuota">{{quota.personalUsed.toLocaleString()}} / {{quota.personalQuota.toLocaleString()}} Token</b><b v-else>不限制 · 已用 {{quota.personalUsed.toLocaleString()}} Token</b></div><el-progress v-if="quota.personalQuota" :percentage="quotaPercentage(quota.personalQuota, quota.personalUsed)" :status="quotaStatus(quota.personalQuota, quota.personalUsed)" :stroke-width="7" :show-text="false"/><small v-if="quota.personalQuota">个人剩余 {{(quota.personalRemaining ?? 0).toLocaleString()}} Token · 已用 {{quotaPercentage(quota.personalQuota, quota.personalUsed)}}%</small><small v-if="quota.effectiveGroupQuota">组当前时段剩余 {{(quota.groupRemaining ?? 0).toLocaleString()}} / {{quota.effectiveGroupQuota.toLocaleString()}} Token · 当日总额 {{(quota.dailyTotalGroupQuota ?? quota.effectiveGroupQuota).toLocaleString()}} Token<span v-if="quota.nextQuotaActivationTime"> · 下次追加 {{quota.nextQuotaActivationTime}}</span></small></div></div><span v-else class="sub">未加入用户组</span></template></el-table-column><el-table-column prop="remark" label="备注" min-width="160" show-overflow-tooltip /><el-table-column label="状态" width="100"><template #default="{row}"><el-tag :type="row.status?'success':'info'">{{row.status?'启用':'停用'}}</el-tag></template></el-table-column><el-table-column label="创建时间" width="180"><template #default="{row}">{{formatDateTime(row.createTime)}}</template></el-table-column><el-table-column label="操作" width="150" fixed="right"><template #default="{row}"><el-button link type="primary" @click="openEditUser(asAccount(row))">编辑</el-button><el-button link type="danger" @click="removeUser(asAccount(row))">删除</el-button></template></el-table-column></el-table></section>
      <section v-else-if="workspace==='admin' && adminPage==='gateway'" class="page-panel gateway-settings"><div class="panel-head"><div><p class="eyebrow">GATEWAY RUNTIME CONTROLS</p><h2>网关设置</h2></div><div class="workspace-actions"><el-button :icon="Refresh" @click="loadCurrent">刷新</el-button><el-button type="primary" @click="saveGatewaySettings">保存设置</el-button></div></div><section class="settings-section"><h3>OpenAI 接入地址</h3><p>用户模型广场会展示以下地址。第一条同时作为兼容旧客户端的默认地址。</p><div class="access-url-list"><div v-for="(item, index) in gatewaySettings.accessUrls" :key="index" class="access-url-row"><el-input v-model="item.name" aria-label="接入地址名称" placeholder="例如：香港"/><el-input v-model="item.url" aria-label="OpenAI Base URL" placeholder="https://gateway.example.com/v1"/><el-tooltip content="删除地址" placement="top"><el-button :icon="Close" circle plain :disabled="gatewaySettings.accessUrls.length===1" aria-label="删除接入地址" @click="removeAccessUrl(index)"/></el-tooltip></div></div><el-button :icon="Plus" plain @click="addAccessUrl">新增接入地址</el-button><small>每条地址需要名称，支持 HTTP 和 HTTPS；保存时会自动补全 /v1。</small><el-form label-position="top"><el-form-item label="协议转换"><el-switch v-model="gatewaySettings.protocolConversionEnabled" active-text="开启" inactive-text="关闭"/><small>开启后，可在无可用原生账号时使用已支持的 Chat Completions、Responses 与 Anthropic Messages 直接转换，原生协议始终优先。</small></el-form-item></el-form></section><section class="settings-section"><h3>性能设置</h3><el-form label-position="top" class="gateway-performance-form"><el-form-item label="最大并发"><el-input-number v-model="gatewaySettings.maxConcurrent" :min="0"/><small>网关同时处理的最大请求数，0 表示不限制；超出部分进入等待队列。</small></el-form-item><el-form-item label="等待队列大小"><el-input-number v-model="gatewaySettings.queueCapacity" :min="0"/><small>并发占满时允许排队等待的最大请求数，为 0 或队列已满时新请求直接失败。</small></el-form-item><el-form-item label="等待队列超时（秒）"><el-input-number v-model="gatewaySettings.queueTimeoutSeconds" :min="1"/><small>请求在全局等待队列中的最长停留时间；超时返回 429，不会无限等待。</small></el-form-item><el-form-item label="非流式请求超时（秒）"><el-input-number v-model="gatewaySettings.nonStreamTimeoutSeconds" :min="1"/><small>上游非流式响应的读取和总调用超时。</small></el-form-item><el-form-item label="流式空闲超时（秒）"><el-input-number v-model="gatewaySettings.streamIdleTimeoutSeconds" :min="0"/><small>两段流式响应数据之间的最大等待时间，0 表示不限制。</small></el-form-item><el-form-item label="最大报文大小（MB）"><el-input-number v-model="gatewaySettings.maxPayloadMb" :min="1" :max="1024"/><small>超出限制的请求会在网关入口拒绝。</small></el-form-item></el-form></section></section>
      <section v-else-if="workspace==='admin' && adminPage==='system'" class="page-panel system-settings"><div class="panel-head"><div><p class="eyebrow">ADMINISTRATION SECURITY</p><h2>系统设置</h2></div><el-button :loading="githubStarCheckRunning" :disabled="!githubStarSettings.enabled" @click="runGithubStarCheck">立即校验 GitHub Star</el-button></div>
        <AdminLoginSettings />
        <section class="settings-section crazy-mode-settings"><div><h3>疯狂模式</h3><p>开启后将取消所有用户组与成员的 Token 配额、用户组并发限制；网关全局并发、渠道并发、模型授权和 GitHub 准入仍然生效。</p></div><el-form label-position="top"><el-form-item label="取消用户额度限制"><el-switch v-model="gatewaySettings.crazyModeEnabled" active-text="开启" inactive-text="关闭"/></el-form-item><el-button type="danger" plain @click="saveCrazyModeSettings">保存疯狂模式</el-button></el-form></section><section class="settings-section password-settings"><div><h3>管理员账号密码</h3><p>修改后当前控制台会话将退出，需要使用新密码重新登录。</p></div><el-form label-position="top" @submit.prevent="changeAdminPassword"><el-form-item label="当前密码"><el-input v-model="adminPasswordForm.currentPassword" type="password" show-password autocomplete="current-password"/></el-form-item><el-form-item label="新密码"><el-input v-model="adminPasswordForm.newPassword" type="password" show-password autocomplete="new-password"/><small>密码长度为 8 至 128 个字符。</small></el-form-item><el-form-item label="确认新密码"><el-input v-model="adminPasswordForm.confirmPassword" type="password" show-password autocomplete="new-password" @keyup.enter="changeAdminPassword"/></el-form-item><el-button type="primary" @click="changeAdminPassword">更新管理员密码</el-button></el-form></section><section class="settings-section github-star-settings"><div><h3>GitHub Star 准入</h3><p>启用后，普通用户的 API Key 必须绑定 GitHub 账号并 Star 指定仓库后，才可以调用模型。管理员和内部服务 Key 不受影响。</p></div><el-form label-position="top"><el-form-item label="启用 Star 准入"><el-switch v-model="githubStarSettings.enabled" active-text="开启" inactive-text="关闭"/></el-form-item><el-form-item label="GitHub 仓库"><el-input v-model="githubStarSettings.repository" placeholder="1530624156/AiNexus"/><small>填写 owner/repository 或完整 GitHub 仓库地址。</small></el-form-item><el-form-item label="公网根地址"><el-input v-model="githubStarSettings.publicBaseUrl" placeholder="http://ainexus.b509.cn"/><small>OAuth 回调地址为：{{(githubStarSettings.publicBaseUrl || '公网根地址') + '/api/console/github/callback'}}</small></el-form-item><el-form-item label="GitHub OAuth Client ID"><el-input v-model="githubStarSettings.oauthClientId" placeholder="OAuth App Client ID"/></el-form-item><el-form-item label="GitHub OAuth Client Secret"><el-input v-model="githubStarSettings.oauthClientSecret" type="password" show-password placeholder="OAuth App Client Secret"/><small>已保存的密钥不会回显；保持不修改时请不要清空。</small></el-form-item><el-form-item label="每日 Star 检查时间"><el-time-picker v-model="githubStarSettings.dailyCheckTime" value-format="HH:mm" format="HH:mm" placeholder="06:00"/><small>每天在此时间检查所有启用用户；未绑定、未 Star 或 GitHub 授权失效会自动停用 Key。GitHub 限流与网络异常仅记录结果，不会停用 Key。</small></el-form-item><el-button type="primary" @click="saveGithubStarSettings">保存 GitHub 准入设置</el-button></el-form><el-alert v-if="githubStarCheckResult" class="github-check-result" type="warning" :closable="false" show-icon><template #title>最近一次校验：检查 {{githubStarCheckResult.checkedUsers}} 位启用用户，Star 验证通过 {{githubStarCheckResult.verifiedBindings}} 个，停用 {{githubStarCheckResult.disabledKeys}} 个 API Key</template><template #default><div v-for="issue in githubStarCheckResult.unverified" :key="issue.username" class="github-check-issue"><b>{{issue.username}}</b><span v-if="issue.githubLogin"> @{{issue.githubLogin}}</span> · {{issue.reason}}</div><div v-if="!githubStarCheckResult.unverified.length">全部用户校验通过。</div></template></el-alert></section><section class="settings-section alipay-settings"><div><h3>易支付</h3><p>用于用户端发起一次性赞助支付。商户密钥只保存在服务器，保存后不会回显。</p></div><el-form label-position="top"><el-form-item label="启用支付宝支付"><el-switch v-model="epaySettings.enabled" active-text="开启" inactive-text="关闭"/></el-form-item><el-form-item label="易支付网关地址"><el-input v-model="epaySettings.gatewayUrl" placeholder="https://pay.example.com/submit.php"/></el-form-item><el-form-item label="商户 ID（PID）"><el-input v-model="epaySettings.merchantId" placeholder="1000"/></el-form-item><el-form-item label="商户密钥（KEY）"><el-input v-model="epaySettings.merchantKey" type="password" show-password placeholder="保存后保留占位文字则不修改"/></el-form-item><el-form-item label="异步通知地址"><el-input v-model="epaySettings.notifyUrl" placeholder="https://example.com/api/payments/epay/notify"/></el-form-item><el-form-item label="同步跳转地址"><el-input v-model="epaySettings.returnUrl" placeholder="https://example.com/"/></el-form-item><div class="alipay-option-grid"><el-form-item label="默认支付方式"><el-select v-model="epaySettings.defaultPaymentType"><el-option label="支付宝" value="alipay"/><el-option label="微信支付" value="wxpay"/><el-option label="QQ 钱包" value="qqpay"/></el-select></el-form-item><el-form-item label="签名类型"><el-input model-value="MD5" disabled/></el-form-item></div><el-button type="primary" @click="saveEpaySettings">保存易支付设置</el-button></el-form></section>
      <section class="settings-section mail-settings">
        <div><h3>邮件发信设置</h3><p>配置 SMTP 后可发送 HTML 邮件。密码或邮箱服务商授权码只会在保存时提交，读取时会隐藏。</p></div>
        <el-form label-position="top" class="mail-settings-form" @submit.prevent="saveMailSettings">
          <el-form-item label="启用邮件发送"><el-switch v-model="mailSettings.enabled" active-text="开启" inactive-text="关闭" /></el-form-item>
          <div class="mail-settings-grid">
            <el-form-item label="SMTP 主机"><el-input v-model="mailSettings.host" placeholder="smtp.example.com" maxlength="255" /></el-form-item>
            <el-form-item label="SMTP 端口"><el-input-number v-model="mailSettings.port" :min="1" :max="65535" controls-position="right" style="width:100%" /></el-form-item>
            <el-form-item label="用户名"><el-input v-model="mailSettings.username" placeholder="name@example.com" maxlength="255" /></el-form-item>
            <el-form-item label="SMTP 密码 / 授权码"><el-input v-model="mailSettings.password" type="password" show-password placeholder="留空则保留当前密码" maxlength="512" /></el-form-item>
            <el-form-item label="发件人邮箱"><el-input v-model="mailSettings.fromAddress" placeholder="name@example.com" maxlength="255" /></el-form-item>
            <el-form-item label="发件人名称"><el-input v-model="mailSettings.fromName" placeholder="AiNexus" maxlength="128" /></el-form-item>
          </div>
          <div class="mail-security-switches"><el-switch v-model="mailSettings.startTlsEnabled" :disabled="mailSettings.sslEnabled" active-text="STARTTLS" inactive-text="STARTTLS" /><el-switch v-model="mailSettings.sslEnabled" :disabled="mailSettings.startTlsEnabled" active-text="SSL" inactive-text="SSL" /></div>
          <div class="mail-actions"><el-button type="primary" @click="saveMailSettings">保存邮件设置</el-button></div>
        </el-form>
        <div class="mail-test-row"><el-input v-model="mailTestRecipient" placeholder="测试收件人邮箱" maxlength="255" /><el-button :loading="mailTesting" :disabled="!mailSettings.enabled" @click="testMailSettings">发送 HTML 测试邮件</el-button></div>
      </section>
      <section class="settings-section promo-settings">
        <div>
          <h3>商业广告位</h3>
          <p>配置登录页与用户端的三处广告位。设为“关闭”后前端会直接隐藏对应卡片，不留空白；设为“招租中”时展示招租文案与下方全局招商联系方式。</p>
        </div>
        <el-form label-position="top" class="promo-form" @submit.prevent="saveAds">
          <el-form-item label="全局招商联系方式">
            <div class="promo-contact-fields">
              <el-select v-model="adsForm.contact.type" aria-label="招商联系方式类型" style="width:138px">
                <el-option label="微信号" value="WECHAT" />
                <el-option label="QQ" value="QQ" />
                <el-option label="邮箱" value="EMAIL" />
                <el-option label="二维码图片" value="QR" />
                <el-option label="跳转链接" value="LINK" />
              </el-select>
              <el-input v-model="adsForm.contact.value" :placeholder="adContactPlaceholder" maxlength="512" />
              <img v-if="adContactQrPreview" class="promo-qr-preview" :src="adContactQrPreview" alt="招商二维码预览" />
            </div>
            <small>二维码请填写图片地址（http(s) 或 / 开头的站内路径）；跳转链接会直接在新标签页打开。</small>
          </el-form-item>
          <div class="promo-slot-grid">
            <article v-for="slot in adsForm.slots" :key="slot.slotKey" class="promo-slot-editor">
              <header>
                <div>
                  <b>{{ adSlotLabel(slot.slotKey) }}</b>
                  <small>{{ adSlotPosition(slot.slotKey) }}</small>
                </div>
                <el-select v-model="slot.status" aria-label="广告位状态" style="width:118px">
                  <el-option label="招租中" value="LEASING" />
                  <el-option label="已投放" value="ACTIVE" />
                  <el-option label="关闭" value="CLOSED" />
                </el-select>
              </header>
              <template v-if="slot.status !== 'CLOSED'">
                <el-form-item label="广告主 Logo">
                  <el-input v-model="slot.logoUrl" placeholder="https://example.com/logo.png" maxlength="512" />
                </el-form-item>
                <el-form-item label="主标题">
                  <el-input v-model="slot.title" maxlength="128" :placeholder="slot.status === 'LEASING' ? '留空则展示“广告位招租”' : '广告主主标题'" />
                </el-form-item>
                <el-form-item label="副标题">
                  <el-input v-model="slot.subtitle" maxlength="255" :placeholder="slot.status === 'LEASING' ? '留空则展示默认招租引导文案' : '一句话卖点'" />
                </el-form-item>
                <el-form-item label="按钮文字">
                  <el-input v-model="slot.buttonText" maxlength="32" placeholder="了解更多" />
                </el-form-item>
                <el-form-item label="跳转链接">
                  <el-input v-model="slot.linkUrl" placeholder="https://example.com" maxlength="512" />
                </el-form-item>
                <small class="promo-slot-hint">{{ slot.status === 'LEASING' ? '招租中：展示“广告位招租”与“立即联系”，点击后展示全局招商联系方式。' : '已投放：展示广告主 Logo、主标题、副标题与行动按钮，跳转链接在新标签页打开。' }}</small>
              </template>
              <p v-else class="promo-slot-hint">该广告位已关闭，前端不渲染任何卡片，也不会占用布局空间。</p>
            </article>
          </div>
          <el-button type="primary" :loading="adsSaving" @click="saveAds">保存广告位配置</el-button>
        </el-form>
      </section></section>
      <section v-else-if="workspace==='admin' && adminPage==='sponsorships'" class="page-panel"><div class="panel-head"><div><p class="eyebrow">VOLUNTARY SPONSORSHIP</p><h2>赞助记录</h2></div><el-button :icon="Refresh" @click="loadCurrent">刷新</el-button></div><el-table :data="sponsorshipOrders" class="dense-table"><el-table-column prop="outTradeNo" label="商户订单号" min-width="210"/><el-table-column prop="sponsorName" label="赞助人" min-width="130"/><el-table-column label="金额" width="130"><template #default="{row}"><b>¥ {{Number(row.amount).toFixed(2)}}</b></template></el-table-column><el-table-column label="支付方式" width="110"><template #default="{row}">{{row.paymentType || '未指定'}}</template></el-table-column><el-table-column label="状态" width="110"><template #default="{row}"><el-tag :type="row.status==='PAID'?'success':row.status==='CLOSED'?'info':'warning'">{{row.status==='PAID'?'已支付':row.status==='CLOSED'?'已关闭':'待支付'}}</el-tag></template></el-table-column><el-table-column prop="tradeNo" label="平台交易号" min-width="190" show-overflow-tooltip/><el-table-column label="支付时间" width="180"><template #default="{row}">{{formatDateTime(row.paidAt)}}</template></el-table-column><el-table-column label="创建时间" width="180"><template #default="{row}">{{formatDateTime(row.createTime)}}</template></el-table-column><template #empty><el-empty description="暂无赞助记录"/></template></el-table></section>
      <section v-else-if="workspace==='admin' && adminPage==='ranking'" class="page-panel ranking-page"><div class="panel-head"><div><p class="eyebrow">ORGANIZATION USAGE LEADERBOARD</p><h2>用户使用排行榜</h2><small>{{rankingDescription}}</small></div><el-button :icon="Refresh" @click="loadCurrent">刷新</el-button></div><div class="ranking-period-switch" role="group" aria-label="排行榜统计范围"><button type="button" :class="{active:usageRankingPeriod==='all'}" :aria-pressed="usageRankingPeriod==='all'" @click="changeRankingPeriod('all')">总榜</button><button type="button" :class="{active:usageRankingPeriod==='day'}" :aria-pressed="usageRankingPeriod==='day'" @click="changeRankingPeriod('day')">日榜</button></div><div class="ranking-summary"><article><span>参与排名用户</span><strong>{{usageRanking.totalUsers.toLocaleString()}}</strong></article><article><span>{{usageRankingPeriod==='day'?'今日总 Token':'累计总 Token'}}</span><strong>{{usageRanking.totalTokens.toLocaleString()}}</strong></article></div><el-table :data="usageRanking.rankings" class="dense-table ranking-table" :row-class-name="({ row }) => row.username === session?.username ? 'current-user-row' : ''"><el-table-column prop="rank" label="排名" width="90"><template #default="{row}"><span class="rank-badge" :class="`rank-${row.rank}`">{{row.rank}}</span></template></el-table-column><el-table-column prop="username" label="用户" min-width="200"><template #default="{row}"><div class="ranking-user"><span class="ranking-avatar">{{row.username.slice(0,1).toUpperCase()}}</span><div class="ranking-name"><b>{{row.username}}</b><span v-if="row.remark?.trim()" class="ranking-remark" :title="row.remark">{{row.remark}}</span></div><el-tag v-if="row.username===session?.username" size="small" effect="plain">当前用户</el-tag></div></template></el-table-column><el-table-column prop="totalTokens" label="总 Token" width="170"><template #default="{row}"><b>{{row.totalTokens.toLocaleString()}}</b></template></el-table-column><el-table-column prop="requests" label="请求量" width="130"><template #default="{row}">{{row.requests.toLocaleString()}}</template></el-table-column><el-table-column prop="cacheTokens" label="缓存 Token" width="150"><template #default="{row}">{{row.cacheTokens.toLocaleString()}}</template></el-table-column><el-table-column prop="cacheHitRate" label="缓存命中率" width="135"><template #default="{row}">{{row.cacheHitRate.toFixed(2)}}%</template></el-table-column><template #empty><el-empty :description="rankingEmptyText"/></template></el-table></section>
      <section v-else-if="workspace==='admin' && adminPage==='logs'" class="page-panel"><div class="panel-head"><div><p class="eyebrow">REQUEST TRACE</p><h2>调用日志</h2></div><el-button :icon="Refresh" @click="loadCurrent">刷新</el-button></div><el-table :data="logs" class="dense-table" max-height="calc(100vh - 260px)"><el-table-column prop="requestId" label="Request ID" width="185" show-overflow-tooltip/><el-table-column label="供应商 / 账号" min-width="155"><template #default="{row}"><b>{{detailValue(row.provider)}}</b><small class="sub">{{detailValue(row.upstreamAccount)}}</small></template></el-table-column><el-table-column label="请求 / 上游模型" min-width="175"><template #default="{row}"><b>{{detailValue(row.requestModel)}}</b><small class="sub">{{detailValue(row.upstreamModel)}}</small></template></el-table-column><el-table-column label="用户 / 用户组" min-width="150"><template #default="{row}"><b>{{detailValue(row.userName)}}</b><small class="sub">{{detailValue(row.userGroupNames)}}</small></template></el-table-column><el-table-column prop="inputTokens" label="输入" width="80"/><el-table-column prop="outputTokens" label="输出" width="80"/><el-table-column prop="totalTokens" label="总 Token" width="95"/><el-table-column prop="cacheTokens" label="缓存" width="80"/><el-table-column prop="statusCode" label="状态" width="80"><template #default="{row}"><el-tag :type="row.statusCode===0?'info':(row.statusCode<400?'success':'danger')">{{row.statusCode===0?'处理中':row.statusCode}}</el-tag></template></el-table-column><el-table-column label="调用时间" width="175"><template #default="{row}">{{formatDateTime(row.createTime)}}</template></el-table-column><el-table-column label="操作" width="80" fixed="right"><template #default="{row}"><el-button link type="primary" @click="openLogDetail(asAuditLog(row))">查看</el-button></template></el-table-column></el-table></section>
      <section v-else-if="workspace==='admin' && adminPage==='risk-monitor'" class="page-panel risk-monitor-page">
        <div class="panel-head"><div><p class="eyebrow">ACCEPTABLE-USE REVIEW</p><h2>风险复核</h2><small>只显示人工复核候选；系统不会据此自动限制或停用用户。</small></div><el-button :icon="Refresh" @click="loadCurrent">刷新</el-button></div>
        <div class="risk-notice"><Warning /><span>{{ riskSummary.notice }}</span></div>
        <div class="metrics usage-metrics"><article><span>今日候选</span><strong>{{riskSummary.todayEvents.toLocaleString()}}</strong></article><article><span>待人工复核</span><strong>{{riskSummary.pendingReview.toLocaleString()}}</strong></article><article><span>当前列表</span><strong>{{riskTotal.toLocaleString()}}</strong></article></div>
        <div class="usage-filter"><el-select v-model="riskCategory" clearable placeholder="全部风险类别" @change="loadCurrent"><el-option label="AI 问答机器人" value="CHATBOT"/><el-option label="非编码自动化" value="AUTOMATION"/></el-select><el-button @click="riskCategory='';loadCurrent()">重置筛选</el-button></div>
        <el-table :data="riskEvents" class="dense-table" max-height="calc(100vh - 380px)"><el-table-column label="用户 / 应用" min-width="150"><template #default="{row}"><b>{{detailValue(row.userName)}}</b><small class="sub">{{detailValue(row.appName)}}</small></template></el-table-column><el-table-column label="类别" width="135"><template #default="{row}"><el-tag :type="row.riskCategory==='CHATBOT'?'warning':'danger'">{{row.riskCategory==='CHATBOT'?'问答机器人':'非编码自动化'}}</el-tag></template></el-table-column><el-table-column prop="riskScore" label="风险分" width="90"/><el-table-column prop="matchedSignals" label="命中信号" min-width="170"/><el-table-column label="请求内容（已脱敏）" min-width="320" show-overflow-tooltip><template #default="{row}">{{detailValue(row.contentPreview)}}</template></el-table-column><el-table-column prop="reviewStatus" label="复核状态" width="110"><template #default="{row}"><el-tag type="warning">{{row.reviewStatus==='PENDING'?'待复核':row.reviewStatus}}</el-tag></template></el-table-column><el-table-column label="发现时间" width="175"><template #default="{row}">{{formatDateTime(row.createTime)}}</template></el-table-column><template #empty><el-empty description="暂无风险复核候选"/></template></el-table>
      </section>
      <Activities v-else-if="(workspace==='admin' && adminPage==='activities') || (workspace==='user' && userPage==='activities')" :admin="workspace==='admin'" />
      <AdminForms v-else-if="workspace==='admin' && adminPage==='forms'" ref="adminFormsRef" />
      <UserForms v-else-if="workspace==='user' && userPage==='forms'" :form-id="selectedFormId" @select="setFormLocation" />
      <section v-else-if="workspace==='admin' && adminPage==='feedback'" class="page-panel feedback-admin-page">
        <div class="panel-head">
          <div>
            <p class="eyebrow">USER VOICE</p>
            <h2>用户反馈</h2>
            <small>查看用户提交的反馈并回复；用户在「意见反馈」页面可以看到最近一次回复，修改回复会覆盖旧内容。</small>
          </div>
          <div class="workspace-actions">
            <el-button :icon="Refresh" @click="loadCurrent">刷新</el-button>
          </div>
        </div>
        <div class="feedback-filter-bar">
          <el-radio-group :model-value="feedbackStatusFilter" size="small" @change="changeFeedbackFilter">
            <el-radio-button value="ALL">全部</el-radio-button>
            <el-radio-button value="PENDING">待回复</el-radio-button>
            <el-radio-button value="REPLIED">已回复</el-radio-button>
          </el-radio-group>
          <span>当前显示 {{ feedbacks.length }} 条反馈</span>
        </div>
        <el-table :data="feedbacks" class="dense-table feedback-table">
          <el-table-column prop="username" label="用户" width="130" />
          <el-table-column label="类型" width="115">
            <template #default="{row}"><el-tag size="small" effect="plain">{{ feedbackCategoryLabel(row.category) }}</el-tag></template>
          </el-table-column>
          <el-table-column label="反馈内容" min-width="300">
            <template #default="{row}">
              <p class="feedback-table-content">{{ row.content }}</p>
              <small v-if="row.contact" class="sub">联系方式：{{ row.contact }}</small>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{row}"><el-tag :type="row.status==='REPLIED'?'success':'warning'">{{ feedbackStatusLabel(row.status) }}</el-tag></template>
          </el-table-column>
          <el-table-column label="管理员回复" min-width="220">
            <template #default="{row}">
              <p v-if="row.replyContent" class="feedback-table-reply">{{ row.replyContent }}</p>
              <small v-else class="sub">尚未回复</small>
            </template>
          </el-table-column>
          <el-table-column label="提交时间" width="175">
            <template #default="{row}">{{ formatDateTime(row.createTime) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="110" fixed="right">
            <template #default="{row}"><el-button link type="primary" @click="openFeedbackReply(asFeedback(row))">{{ row.replyContent ? '修改回复' : '回复' }}</el-button></template>
          </el-table-column>
          <template #empty><el-empty description="暂无用户反馈" /></template>
        </el-table>
      </section>
      <section v-else-if="workspace==='admin' && adminPage==='release-notes'" class="page-panel release-notes-admin-page">
        <div class="panel-head"><div><p class="eyebrow">PRODUCT RELEASES</p><h2>更新日志</h2><small>草稿仅管理员可见；发布后会展示给所有已登录用户。</small></div><div class="workspace-actions"><el-button :icon="Refresh" @click="loadCurrent">刷新</el-button><el-button type="primary" :icon="Plus" @click="openCreateReleaseNote">新增更新</el-button></div></div>
        <el-table :data="releaseNotes" class="dense-table">
          <el-table-column prop="version" label="版本" width="130"><template #default="{row}"><b>{{ row.version }}</b></template></el-table-column>
          <el-table-column prop="title" label="标题" min-width="220" show-overflow-tooltip />
          <el-table-column label="状态" width="105"><template #default="{row}"><el-tag :type="row.status==='PUBLISHED'?'success':'info'">{{ row.status==='PUBLISHED'?'已发布':'草稿' }}</el-tag></template></el-table-column>
          <el-table-column label="发布时间" width="180"><template #default="{row}">{{ formatDateTime(row.publishedAt) }}</template></el-table-column>
          <el-table-column prop="createdBy" label="创建人" width="130" show-overflow-tooltip />
          <el-table-column label="更新时间" width="180"><template #default="{row}">{{ formatDateTime(row.updateTime) }}</template></el-table-column>
          <el-table-column label="操作" width="150" fixed="right"><template #default="{row}"><el-button link type="primary" @click="openEditReleaseNote(asReleaseNote(row))">编辑</el-button><el-button link type="danger" @click="removeReleaseNote(asReleaseNote(row))">删除</el-button></template></el-table-column>
          <template #empty><el-empty description="暂无更新日志" /></template>
        </el-table>
      </section>
      <section v-else-if="workspace==='admin' && adminPage==='mail-logs'" class="page-panel mail-logs-page">
        <div class="panel-head"><div><p class="eyebrow">MAIL DELIVERY</p><h2>发信日志</h2><small>更新通知与 SMTP 测试邮件的发送记录，逐封落库；发布更新后稍候片刻即可看到结果。</small></div><div class="workspace-actions"><el-select v-model="mailLogScenario" placeholder="全部场景" clearable style="width:132px" @change="changeMailLogFilter"><el-option label="更新通知" value="RELEASE_NOTE" /><el-option label="测试邮件" value="TEST" /></el-select><el-select v-model="mailLogStatus" placeholder="全部状态" clearable style="width:112px" @change="changeMailLogFilter"><el-option label="成功" value="SUCCESS" /><el-option label="失败" value="FAILED" /></el-select><el-button :icon="Refresh" @click="loadMailLogs">刷新</el-button></div></div>
        <div class="mail-log-summary"><span><b>{{ mailLogTotal.toLocaleString() }}</b><small>累计发送</small></span><span class="ok"><b>{{ mailLogSuccess.toLocaleString() }}</b><small>成功</small></span><span class="bad"><b>{{ mailLogFailed.toLocaleString() }}</b><small>失败</small></span></div>
        <el-table :data="mailLogs" class="dense-table" max-height="calc(100vh - 330px)">
          <el-table-column label="发送时间" width="175"><template #default="{row}">{{ formatDateTime(row.createTime) }}</template></el-table-column>
          <el-table-column prop="recipient" label="收件人" min-width="200" show-overflow-tooltip />
          <el-table-column prop="subject" label="主题" min-width="230" show-overflow-tooltip />
          <el-table-column label="场景" width="100"><template #default="{row}"><el-tag size="small" :type="row.scenario==='RELEASE_NOTE'?'primary':'info'">{{ mailScenarioLabel(row.scenario) }}</el-tag></template></el-table-column>
          <el-table-column label="状态" width="90"><template #default="{row}"><el-tag size="small" :type="row.status==='SUCCESS'?'success':'danger'">{{ row.status==='SUCCESS'?'成功':'失败' }}</el-tag></template></el-table-column>
          <el-table-column label="失败原因" min-width="240" show-overflow-tooltip><template #default="{row}">{{ row.errorMessage || '—' }}</template></el-table-column>
          <template #empty><el-empty description="暂无发信记录" /></template>
        </el-table>
        <el-pagination class="mail-log-pager" background layout="total, prev, pager, next" :total="mailLogTotal" :page-size="20" :current-page="mailLogPage" @current-change="changeMailLogPage" />
      </section>
      <section v-else-if="workspace==='admin'" class="empty-module"><p class="eyebrow">CONFIGURATION MODULE</p><h2>{{ title }}</h2><p>该模块已纳入控制台导航。模型组、用户组和配置项将在下一步接入可持久化的策略与分配规则。</p></section>

      <section v-else-if="userPage==='marketplace'" class="user-page user-marketplace"><div class="user-page-head"><div><p class="eyebrow">MODEL CATALOG</p><h2>模型广场</h2><p>选择已授权的模型 ID，用于 OpenAI 兼容接口调用。</p></div><el-button :icon="Refresh" circle plain aria-label="刷新模型目录" @click="loadCurrent"/></div><section class="connection-block"><div class="connection-heading"><span class="connection-label">OPENAI BASE URL</span><span class="connection-hint">请选择就近地址接入</span></div><div class="base-url-list"><div v-for="item in userBaseUrls" :key="`${item.name}-${item.url}`" class="base-url-value"><span class="base-url-name">{{item.name}}</span><code>{{item.url}}</code><el-tooltip content="复制 Base URL" placement="top"><el-button :icon="DocumentCopy" circle plain :aria-label="`复制 ${item.name} Base URL`" @click="copyBaseUrl(item.url)"/></el-tooltip></div></div><span class="connection-state"><i></i>可用</span></section><section class="catalog-block"><div class="catalog-title"><div><h3>已授权模型</h3><span>{{models.length}} 个模型</span></div><small>点击图标复制模型 ID</small></div><div class="model-grid user-model-grid"><article v-for="model in models" :key="model"><span class="model-symbol"><Collection /></span><div class="model-id-row"><b>{{model}}</b><small>MODEL ID</small></div><el-tooltip content="复制模型 ID" placement="top"><el-button :icon="DocumentCopy" circle plain aria-label="复制模型 ID" @click="copyModelId(model)"/></el-tooltip></article><p v-if="!models.length" class="empty-note">当前没有可用模型。</p></div></section></section>
      <section v-else-if="userPage==='keys'" class="user-page user-keys"><div class="user-page-head"><div><p class="eyebrow">PERSONAL CREDENTIALS</p><h2>API Keys</h2><p>管理连接 AiNexus 网关的个人访问凭据。</p></div><el-button type="primary" :icon="Plus" @click="keyDialog=true">创建 API Key</el-button></div><section class="credential-block"><div class="credential-summary"><span class="summary-icon"><Key /></span><div><b>{{keys.length}}</b><span>个已创建的 API Key</span></div></div><div class="credential-list"><article v-for="row in keys" :key="row.id" class="credential-item"><div class="credential-main"><span class="credential-status" :class="{disabled:row.status!==1}"></span><div><code>{{row.tokenMasked}}</code><p>{{row.remark || '未添加备注'}}</p></div></div><div class="credential-meta"><span class="key-state" :class="{disabled:row.status!==1}">{{row.status===1?'已启用':'已停用'}}</span><span>{{formatDateTime(row.createTime)}}</span><el-button link type="primary" @click="changeKeyStatus(row)">{{row.status===1?'停用':'启用'}}</el-button><el-button link type="danger" @click="removeKey(row)">撤销</el-button></div></article><p v-if="!keys.length" class="empty-note">尚未创建 API Key。</p></div></section></section>
      <section v-else-if="userPage==='ranking'" class="user-page user-ranking"><div class="user-page-head"><div><p class="eyebrow">COMMUNITY USAGE LEADERBOARD</p><h2>使用排行榜</h2><p>{{rankingDescription}}</p></div><el-button :icon="Refresh" circle plain aria-label="刷新使用排行榜" @click="loadCurrent"/></div><div class="ranking-period-switch" role="group" aria-label="排行榜统计范围"><button type="button" :class="{active:usageRankingPeriod==='all'}" :aria-pressed="usageRankingPeriod==='all'" @click="changeRankingPeriod('all')">总榜</button><button type="button" :class="{active:usageRankingPeriod==='day'}" :aria-pressed="usageRankingPeriod==='day'" @click="changeRankingPeriod('day')">日榜</button></div><section class="ranking-spotlight"><div><span>当前参与排名用户</span><strong>{{usageRanking.totalUsers.toLocaleString()}}</strong></div><div><span>{{usageRankingPeriod==='day'?'全站今日 Token':'全站累计 Token'}}</span><strong>{{usageRanking.totalTokens.toLocaleString()}}</strong></div></section><section class="user-ranking-list"><article v-for="row in usageRanking.rankings" :key="row.username" class="ranking-row" :class="{current:row.username===session?.username}"><span class="rank-badge" :class="`rank-${row.rank}`">{{row.rank}}</span><span class="ranking-avatar">{{row.username.slice(0,1).toUpperCase()}}</span><div class="ranking-name"><b>{{row.username}}</b><span v-if="row.remark?.trim()" class="ranking-remark" :title="row.remark">{{row.remark}}</span><small v-if="row.username===session?.username">当前用户</small></div><div class="ranking-value"><b>{{row.totalTokens.toLocaleString()}}</b><span>总 Token · {{row.requests.toLocaleString()}} 次请求</span></div></article><el-empty v-if="!usageRanking.rankings.length" :description="rankingEmptyText"/></section></section>
      <section v-else-if="userPage==='sponsor'" class="user-page user-sponsor">
        <div class="user-page-head">
          <div>
            <p class="eyebrow">VOLUNTARY SPONSORSHIP</p>
            <h2>赞助支持</h2>
            <p>AiNexus 对所有内部用户免费开放。如果它帮你省下了时间，欢迎自愿赞助维护者——是否赞助、赞助多少，全都由你决定。</p>
          </div>
          <a class="sponsor-share" href="/sponsor.html" target="_blank" rel="noopener" title="在新窗口打开独立赞助页" aria-label="在新窗口打开独立赞助页">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M14 3h7v7"/><path d="M21 3 11 13"/><path d="M19 14v5a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2h5"/></svg>
            <span>独立赞助页</span>
          </a>
        </div>

        <div class="sponsor-layout">
          <section class="sponsor-about">
            <p class="eyebrow">HOW IT WORKS</p>
            <h3>这不是一次购买</h3>
            <ol class="sponsor-principles">
              <li>
                <span class="sponsor-index">01</span>
                <div><b>不设档位</b><p>没有套餐、没有权益对比表；二维码收多少就是多少，不引导、不暗示。</p></div>
              </li>
              <li>
                <span class="sponsor-index">02</span>
                <div><b>不是订阅</b><p>一次性赞助，随时可以不再赞助，不扣款、不自动续费。</p></div>
              </li>
              <li>
                <span class="sponsor-index">03</span>
                <div><b>纯公益</b><p>不解锁任何功能，也不改变你的额度、并发与权限。</p></div>
              </li>
            </ol>
            <div class="sponsor-usage">
              <p class="sponsor-usage-label">SPONSORSHIP COVERS</p>
              <ul>
                <li><b>服务器与带宽</b><span>网关常驻实例与出网流量</span></li>
                <li><b>模型额度</b><span>共享池的 Token 消耗</span></li>
                <li><b>域名与证书</b><span>接入地址与 HTTPS 续期</span></li>
              </ul>
            </div>
            <section class="sponsor-ranking"><div class="sponsor-ranking-head"><div><p class="sponsor-usage-label">SPONSOR LEADERBOARD</p><h4>赞助排行榜</h4></div><span>累计已支付</span></div><ol v-if="sponsorshipRanking.length" class="sponsor-ranking-list"><li v-for="(entry,index) in sponsorshipRanking" :key="entry.sponsorName"><span class="sponsor-rank" :class="`rank-${index+1}`">{{index+1}}</span><b>{{entry.sponsorName}}</b><strong>¥ {{Number(entry.amount).toFixed(2)}}</strong></li></ol><p v-else class="sponsor-ranking-empty">尚无已支付的赞助记录。</p></section>
            <div class="sponsor-pledge">
              <p class="sponsor-pledge-title">不赞助也完全没问题</p>
              <p>网关的功能、额度与优先级都不由这个页面决定；赞助只是让服务器与模型额度能多撑一段时间。</p>
            </div>
          </section>

          <section class="sponsor-pay">
            <header class="sponsor-pay-head"><p class="eyebrow">EPAY · ONE-TIME SPONSORSHIP</p><h3>在线赞助</h3><p>选择支付方式并填写金额后前往易支付收银台。</p></header>
            <el-form label-position="top" class="sponsor-payment-form"><el-form-item label="支付方式"><el-radio-group v-model="sponsorshipPaymentType"><el-radio-button value="alipay">支付宝</el-radio-button></el-radio-group></el-form-item><el-form-item label="赞助金额（元）"><el-input-number v-model="sponsorshipAmount" :min="0.01" :max="100000" :precision="2" :step="10" controls-position="right" style="width:100%"/></el-form-item><el-button type="primary" :loading="sponsorshipCreating" @click="createSponsorshipPayment">前往收银台支付</el-button></el-form>
            <div v-if="sponsorshipOrder" class="sponsor-order-state"><span>订单号</span><code>{{sponsorshipOrder.outTradeNo}}</code><b>{{sponsorshipOrder.status==='PAID'?'支付成功':'待支付'}}</b></div>
            <div class="sponsor-divider"><span>或</span></div>
            <div class="sponsor-qr" :class="{ 'is-ready': sponsorQrReady }"><div class="sponsor-qr-head"><span class="sponsor-wechat"><i></i>微信收款</span><span class="sponsor-qr-hint">OPTIONAL</span></div><div class="sponsor-qr-stage"><img src="/sponsor-qr.png" alt="微信收款二维码，扫码自愿赞助" width="360" height="360" @load="sponsorQrReady = true" @error="sponsorQrReady = false" /><div v-if="!sponsorQrReady" class="sponsor-qr-empty"><div><b>收款码待放置</b><span>维护者上传微信收款码后<br>即可扫码赞助</span></div></div></div></div>
            <ul class="sponsor-meta"><li><b>一次性</b><span>非订阅制</span></li><li><b>任意金额</b><span>不设档位</span></li><li><b>纯公益</b><span>仅用于运维</span></li></ul><p class="sponsor-footnote">赞助完全自愿 · 不影响任何功能与额度</p>
          </section>
        </div>
      </section>
      <section v-else-if="userPage==='release-notes'" class="user-page release-notes-page">
        <div class="user-page-head"><div><p class="eyebrow">WHAT'S NEW</p><h2>更新日志</h2><p>查看 AiNexus 已发布的功能、优化与修复。</p></div><el-button :icon="Refresh" circle plain aria-label="刷新更新日志" @click="loadCurrent" /></div>
        <section class="release-note-timeline">
          <article v-for="note in releaseNotes" :key="note.id" class="release-note-item">
            <div class="release-note-marker" aria-hidden="true"></div>
            <header><div><span class="release-version">{{ note.version }}</span><h3>{{ note.title }}</h3></div><time>{{ formatDateTime(note.publishedAt) }}</time></header>
            <p>{{ note.content }}</p>
          </article>
          <el-empty v-if="!releaseNotes.length" description="暂无已发布的更新日志" />
        </section>
      </section>
      <section v-else-if="userPage==='settings'" class="user-page user-settings"><div class="user-page-head"><div><p class="eyebrow">ACCOUNT SETTINGS</p><h2>账户设置</h2><p>维护联系邮箱和登录凭据。</p></div></div><section class="user-password-block"><div class="user-password-intro"><span class="summary-icon"><User /></span><div><h3>联系邮箱</h3><p>用于接收账户相关通知。</p></div></div><el-form label-position="top" @submit.prevent="saveUserEmail"><el-form-item label="邮箱" required><el-input v-model="userProfileForm.email" type="email" autocomplete="email" maxlength="254" placeholder="name@example.com" @keyup.enter="saveUserEmail"/></el-form-item><el-button type="primary" @click="saveUserEmail">保存邮箱</el-button></el-form></section><section class="user-password-block"><div class="user-password-intro"><span class="summary-icon"><Setting /></span><div><h3>修改登录密码</h3><p>新密码长度必须为 8 至 128 个字符。</p></div></div><el-form label-position="top" @submit.prevent="changeUserPassword"><el-form-item label="当前密码"><el-input v-model="userPasswordForm.currentPassword" type="password" show-password autocomplete="current-password"/></el-form-item><el-form-item label="新密码"><el-input v-model="userPasswordForm.newPassword" type="password" show-password autocomplete="new-password"/></el-form-item><el-form-item label="确认新密码"><el-input v-model="userPasswordForm.confirmPassword" type="password" show-password autocomplete="new-password" @keyup.enter="changeUserPassword"/></el-form-item><el-button type="primary" @click="changeUserPassword">更新密码</el-button></el-form></section><section class="user-password-block github-binding-block"><div class="user-password-intro"><span class="summary-icon"><Collection /></span><div><h3>GitHub 账号绑定</h3><p v-if="githubBinding.enabled">绑定后需为 <a :href="githubRepositoryUrl(githubBinding.repository)" target="_blank" rel="noopener noreferrer">{{githubRepositoryUrl(githubBinding.repository)}}</a> 点击 Star 才能使用 API Key 调用模型。</p><p v-else-if="githubBinding.loginEnabled">绑定后可通过 GitHub 登录 AiNexus。</p><p v-else>管理员未启用 GitHub 登录或 Star 准入。</p></div></div><div class="github-binding-state"><template v-if="githubBinding.bound"><div><span class="binding-label">已绑定 GitHub</span><b>@{{githubBinding.githubLogin}}</b><small v-if="githubBinding.starVerifiedAt">最近校验：{{formatDateTime(githubBinding.starVerifiedAt)}}</small><small v-if="githubBinding.refreshable">GitHub 授权支持自动续期</small><small v-else>当前为旧授权；OAuth App 开启可续期授权后，重新绑定即可升级。</small></div><el-button plain type="danger" @click="unbindGithub">解绑</el-button></template><template v-else><div><span class="binding-label">未绑定 GitHub</span><small v-if="githubBinding.enabled">创建或启用 API Key 时将校验 Star 状态。</small></div><el-button type="primary" :disabled="!githubBinding.enabled && !githubBinding.loginEnabled" @click="authorizeGithub">绑定 GitHub</el-button></template></div></section></section>
      <section v-else-if="userPage==='feedback'" class="user-page user-feedback">
        <div class="user-page-head">
          <div>
            <p class="eyebrow">SHARE YOUR FEEDBACK</p>
            <h2>意见反馈</h2>
            <p>提交使用中遇到的问题或改进建议，管理员回复后会显示在「我的反馈」中。</p>
          </div>
          <el-button :icon="Refresh" circle plain aria-label="刷新反馈记录" @click="loadCurrent" />
        </div>
        <section class="feedback-submit-block">
          <header class="feedback-block-head">
            <div>
              <h3>提交新反馈</h3>
              <p>请尽量描述清楚使用场景与期望结果，不要填写密码或 API Key 等敏感信息。</p>
            </div>
            <span class="feedback-privacy">仅管理员可见</span>
          </header>
          <el-form label-position="top" class="feedback-form" @submit.prevent="submitFeedback">
            <div class="feedback-form-row">
              <el-form-item label="反馈类型">
                <el-select v-model="feedbackForm.category">
                  <el-option label="功能建议" value="SUGGESTION" />
                  <el-option label="问题反馈" value="BUG" />
                  <el-option label="性能体验" value="PERFORMANCE" />
                  <el-option label="其他" value="OTHER" />
                </el-select>
              </el-form-item>
              <el-form-item label="联系方式（选填）">
                <el-input v-model="feedbackForm.contact" maxlength="128" placeholder="邮箱或企业微信，便于进一步沟通" />
              </el-form-item>
            </div>
            <el-form-item label="反馈内容">
              <el-input v-model="feedbackForm.content" type="textarea" :rows="5" maxlength="2000" show-word-limit placeholder="例如：希望模型广场支持按厂商筛选；或在调用某个模型时遇到的报错信息与复现步骤。" />
            </el-form-item>
            <div class="feedback-form-actions">
              <small>提交后会出现在下方列表，可随时查看管理员回复。</small>
              <el-button type="primary" :loading="feedbackSubmitting" @click="submitFeedback">提交反馈</el-button>
            </div>
          </el-form>
        </section>
        <section class="feedback-history">
          <div class="feedback-history-head">
            <div>
              <p class="eyebrow">MY FEEDBACK</p>
              <h3>我的反馈</h3>
            </div>
            <span>{{ feedbacks.length }} 条 · 待回复 {{ feedbackPendingCount }} 条</span>
          </div>
          <article v-for="item in feedbacks" :key="item.id" class="feedback-card">
            <header>
              <div class="feedback-card-meta">
                <el-tag size="small" effect="plain">{{ feedbackCategoryLabel(item.category) }}</el-tag>
                <span>{{ formatDateTime(item.createTime) }}</span>
                <span v-if="item.contact" class="feedback-card-contact">联系方式：{{ item.contact }}</span>
              </div>
              <el-tag size="small" :type="item.status==='REPLIED'?'success':'warning'">{{ feedbackStatusLabel(item.status) }}</el-tag>
            </header>
            <p class="feedback-card-content">{{ item.content }}</p>
            <div v-if="item.replyContent" class="feedback-card-reply">
              <span class="feedback-reply-label">管理员回复<template v-if="item.repliedAt"> · {{ formatDateTime(item.repliedAt) }}</template></span>
              <p>{{ item.replyContent }}</p>
            </div>
            <p v-else class="feedback-card-waiting">管理员还没有回复这条反馈。</p>
          </article>
          <el-empty v-if="!feedbacks.length" description="还没有提交过反馈" />
        </section>
      </section>
      <section v-else class="user-page user-usage"><div class="user-page-head"><div><p class="eyebrow">PERSONAL API CONSUMPTION</p><h2>用量统计</h2><p>按凭据和模型查看当前账户的调用消耗与可用额度。</p></div><el-button :icon="Refresh" circle plain aria-label="刷新用量" @click="loadCurrent"/></div><section class="usage-filter-block"><span>筛选范围</span><el-select v-model="userUsageFilter.apiKey" clearable filterable placeholder="全部 API Key" @change="loadCurrent"><el-option v-for="item in usage.apiKeys" :key="item" :label="item" :value="item"/></el-select><el-select v-model="userUsageFilter.model" clearable filterable placeholder="全部模型" @change="loadCurrent"><el-option v-for="item in usage.models" :key="item" :label="item" :value="item"/></el-select><el-button plain @click="Object.assign(userUsageFilter,{apiKey:'',model:''});loadCurrent()">重置</el-button></section><div class="usage-stat-grid"><article><span>请求量</span><strong>{{usage.requests.toLocaleString()}}</strong></article><article class="tone-brown"><span>异常调用</span><strong>{{usage.errors.toLocaleString()}}</strong></article><article><span>输入 Token</span><strong>{{usage.inputTokens.toLocaleString()}}</strong></article><article><span>输出 Token</span><strong>{{usage.outputTokens.toLocaleString()}}</strong></article><article class="tone-green"><span>总 Token</span><strong>{{usage.totalTokens.toLocaleString()}}</strong></article><article><span>缓存 Token</span><strong>{{usage.cacheTokens.toLocaleString()}}</strong><small>命中率 {{usage.cacheHitRate.toFixed(2)}}%</small></article></div><section v-if="usage.quotas.length" class="user-quota-panel"><div class="token-activity-head"><div><p class="eyebrow">GROUP QUOTA</p><h3>用户组额度</h3></div></div><div class="quota-progress-list"><article v-for="quota in usage.quotas" :key="quota.userGroup" class="quota-progress"><div class="quota-progress-head"><span>{{quota.userGroup}} · {{quotaPeriodLabel(quota.period)}}</span><b v-if="quota.effectiveGroupQuota">当前时段 {{(quota.groupRemaining ?? 0).toLocaleString()}} / {{quota.effectiveGroupQuota.toLocaleString()}} Token</b><b v-else>组额度不限制</b></div><small v-if="quota.effectiveGroupQuota">当日总额度 {{(quota.dailyTotalGroupQuota ?? quota.effectiveGroupQuota).toLocaleString()}} Token · 当前已用 {{quota.groupUsed.toLocaleString()}} Token<span v-if="quota.nextQuotaActivationTime"> · 下次追加 {{quota.nextQuotaActivationTime}}</span></small></article></div></section><section class="token-activity user-token-activity"><div class="token-activity-head"><div><p class="eyebrow">DAILY TOKEN ACTIVITY</p><h3>每日 Token 活跃度</h3></div><div class="activity-summary"><b>{{userTokenActivity.activeDays}}</b><span>活跃日 · {{userTokenActivity.totalTokens.toLocaleString()}} Token</span></div></div><div class="activity-scroll"><div class="activity-grid"><div v-for="(week, weekIndex) in activityWeeks(userTokenActivity)" :key="weekIndex" class="activity-week"><el-tooltip v-for="day in week" :key="day.date" :content="activityTooltip(day)" placement="top"><span class="activity-cell" :class="`level-${activityLevel(day.totalTokens, userTokenActivity)}`" :aria-label="activityTooltip(day)"></span></el-tooltip></div></div></div><div class="activity-legend"><span>少</span><i class="level-0"></i><i class="level-1"></i><i class="level-2"></i><i class="level-3"></i><i class="level-4"></i><span>多</span></div></section><section class="quota-panel user-quota-panel"><div class="quota-heading"><div><p class="eyebrow">CURRENT PERIOD QUOTA</p><h3>剩余配额</h3></div><span>按用户组周期结算</span></div><div class="quota-list"><article v-for="row in usage.quotas" :key="row.userGroup"><div class="quota-group-name"><b>{{row.userGroup}}</b><span>{{row.period}}</span></div><div class="quota-dimensions"><div class="quota-dimension"><div class="quota-dimension-head"><span>个人配额</span><b>{{row.personalRemaining === null || row.personalRemaining === undefined ? '不限制' : `${row.personalRemaining.toLocaleString()} 剩余`}}</b></div><div class="quota-bar"><i :style="{width: row.personalQuota ? `${Math.min(100, row.personalUsed / row.personalQuota * 100)}%` : '0%'}"></i></div><small>{{row.personalQuota ? `${row.personalUsed.toLocaleString()} / ${row.personalQuota.toLocaleString()} Token` : '未设置个人额度'}}</small></div><div class="quota-dimension"><div class="quota-dimension-head"><span>组共享配额</span><b>{{row.groupRemaining === null || row.groupRemaining === undefined ? '不限制' : `${row.groupRemaining.toLocaleString()} 剩余`}}</b></div><div class="quota-bar"><i :style="{width: row.groupQuota ? `${Math.min(100, row.groupUsed / row.groupQuota * 100)}%` : '0%'}"></i></div><small>{{row.groupQuota ? `${row.groupUsed.toLocaleString()} / ${row.groupQuota.toLocaleString()} Token` : '未设置组额度'}}</small></div></div></article><p v-if="!usage.quotas.length" class="empty-note">当前未分配用户组配额。</p></div></section></section>
    </section>

    <el-drawer v-model="logDetailDrawer" title="调用详情" size="620px"><template v-if="selectedLog"><div class="log-request-id">Request ID: <code>{{detailValue(selectedLog.requestId)}}</code></div><section v-if="logDiagnostic(selectedLog)" class="log-section log-diagnostic" role="alert"><h3>错误诊断</h3><p>{{logDiagnostic(selectedLog)?.message}}</p><p v-if="logDiagnostic(selectedLog)?.code">错误代码：<code>{{logDiagnostic(selectedLog)?.code}}</code></p><p>网关状态：{{selectedLog.statusCode || '处理中'}} · 上游状态：{{detailValue(selectedLog.upstreamStatusCode)}}</p><template v-if="logDiagnostic(selectedLog)?.io"><p>异常类型：{{logDiagnostic(selectedLog)?.io?.category}} · 阶段：{{logDiagnostic(selectedLog)?.io?.stage}}</p><p>流式：{{logDiagnostic(selectedLog)?.io?.stream ? '是' : '否'}} · 诊断 HTTP 状态：{{logDiagnostic(selectedLog)?.io?.httpStatus ?? '未知'}}</p><p>请求体字节：{{logDiagnostic(selectedLog)?.io?.bodyBytes}} · 消息数：{{logDiagnostic(selectedLog)?.io?.messages === -1 ? '未知' : logDiagnostic(selectedLog)?.io?.messages}} · 工具数：{{logDiagnostic(selectedLog)?.io?.tools === -1 ? '未知' : logDiagnostic(selectedLog)?.io?.tools}}</p></template><small>为保护敏感信息，不显示原始错误内容。</small></section><section class="log-section"><h3>基本信息</h3><el-descriptions :column="1" border><el-descriptions-item label="用户">{{detailValue(selectedLog.userName)}}</el-descriptions-item><el-descriptions-item label="用户组">{{detailValue(selectedLog.userGroupNames)}}</el-descriptions-item><el-descriptions-item label="API Key">{{detailValue(selectedLog.apiKeyName)}}</el-descriptions-item><el-descriptions-item label="模型组">{{detailValue(selectedLog.modelGroupNames)}}</el-descriptions-item><el-descriptions-item label="调用时间">{{formatDateTime(selectedLog.createTime)}}</el-descriptions-item></el-descriptions></section><section class="log-section"><h3>模型详情</h3><el-descriptions :column="1" border><el-descriptions-item label="上游账号">{{detailValue(selectedLog.upstreamAccount)}}</el-descriptions-item><el-descriptions-item label="请求模型">{{detailValue(selectedLog.requestModel)}}</el-descriptions-item><el-descriptions-item label="上游模型">{{detailValue(selectedLog.upstreamModel)}}</el-descriptions-item><el-descriptions-item label="流式类型">{{selectedLog.stream ? '流式' : '非流式'}}</el-descriptions-item><el-descriptions-item label="上游端点">{{detailValue(selectedLog.upstreamEndpoint)}}</el-descriptions-item><el-descriptions-item label="协议路径">{{detailValue(selectedLog.protocolPath)}}</el-descriptions-item></el-descriptions></section><section class="log-section"><h3>Token 用量</h3><el-descriptions :column="2" border><el-descriptions-item label="总 Token">{{detailValue(selectedLog.totalTokens)}}</el-descriptions-item><el-descriptions-item label="输入">{{detailValue(selectedLog.inputTokens)}}</el-descriptions-item><el-descriptions-item label="输出">{{detailValue(selectedLog.outputTokens)}}</el-descriptions-item><el-descriptions-item label="缓存">{{detailValue(selectedLog.cacheTokens)}}</el-descriptions-item></el-descriptions></section><section class="log-section"><h3>状态</h3><el-descriptions :column="1" border><el-descriptions-item label="结果"><el-tag :type="selectedLog.statusCode<400?'success':'danger'">{{selectedLog.statusCode<400?'成功':'失败'}}</el-tag></el-descriptions-item><el-descriptions-item label="上游状态码">{{detailValue(selectedLog.upstreamStatusCode)}}</el-descriptions-item><el-descriptions-item label="总耗时">{{detailValue(selectedLog.latencyMs)}} ms</el-descriptions-item><el-descriptions-item label="首字耗时">{{detailValue(selectedLog.firstTokenMs)}} ms</el-descriptions-item><el-descriptions-item label="排队耗时">{{detailValue(selectedLog.queueMs)}} ms</el-descriptions-item><el-descriptions-item label="上游累计耗时">{{detailValue(selectedLog.upstreamLatencyMs)}} ms</el-descriptions-item><el-descriptions-item label="错误码">{{detailValue(selectedLog.errorCode)}}</el-descriptions-item><el-descriptions-item label="错误信息">{{detailValue(selectedLog.errorMsg)}}</el-descriptions-item></el-descriptions></section></template></el-drawer>
    <el-drawer v-model="feedbackReplyDrawer" :title="replyingFeedback?.replyContent ? '修改回复' : '回复用户反馈'" size="520px">
      <template v-if="replyingFeedback">
        <section class="feedback-reply-context">
          <span class="feedback-reply-label">{{ replyingFeedback.username }} · {{ feedbackCategoryLabel(replyingFeedback.category) }} · {{ formatDateTime(replyingFeedback.createTime) }}</span>
          <p>{{ replyingFeedback.content }}</p>
          <small v-if="replyingFeedback.contact">联系方式：{{ replyingFeedback.contact }}</small>
        </section>
        <el-form label-position="top">
          <el-form-item label="回复内容">
            <el-input v-model="feedbackReplyContent" type="textarea" :rows="6" maxlength="2000" show-word-limit placeholder="回复会显示在用户端的「我的反馈」中，请避免包含敏感信息。" />
          </el-form-item>
        </el-form>
      </template>
      <template #footer>
        <el-button @click="feedbackReplyDrawer=false">取消</el-button>
        <el-button type="primary" :loading="feedbackReplySaving" @click="saveFeedbackReply">保存回复</el-button>
      </template>
    </el-drawer>
    <el-drawer v-model="releaseNoteDialog" :title="editingReleaseNote ? '编辑更新日志' : '新增更新日志'" size="580px">
      <el-form label-position="top" @submit.prevent="saveReleaseNote">
        <el-form-item label="版本号"><el-input v-model="releaseNoteForm.version" maxlength="64" placeholder="例如：v0.2.0" /></el-form-item>
        <el-form-item label="标题"><el-input v-model="releaseNoteForm.title" maxlength="160" placeholder="例如：更新日志功能上线" /></el-form-item>
        <el-form-item label="发布状态"><el-radio-group v-model="releaseNoteForm.status"><el-radio-button value="DRAFT">保存草稿</el-radio-button><el-radio-button value="PUBLISHED">立即发布</el-radio-button></el-radio-group></el-form-item>
        <el-form-item label="更新内容"><el-input v-model="releaseNoteForm.content" type="textarea" :rows="10" maxlength="10000" show-word-limit placeholder="按行描述本次新增、优化或修复内容。" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="releaseNoteDialog=false">取消</el-button><el-button type="primary" :loading="releaseNoteSaving" @click="saveReleaseNote">{{ releaseNoteForm.status==='PUBLISHED' ? '发布更新' : '保存草稿' }}</el-button></template>
    </el-drawer>
    <el-drawer v-model="userGroupDialog" :title="editingUserGroup?'编辑用户组':'新增用户组'" size="620px"><el-form label-position="top" class="user-group-form"><el-form-item label="名称"><el-input v-model="userGroupForm.name" maxlength="128" show-word-limit/></el-form-item><el-form-item label="组最大并发"><el-input-number v-model="userGroupForm.maxConcurrent" :min="0"/><small>0 表示不限制。</small></el-form-item><el-form-item label="单 API Key 最大并发"><el-input-number v-model="userGroupForm.apiKeyMaxConcurrent" :min="0"/><small>0 表示不限制。</small></el-form-item><el-form-item label="基础 Token 配额"><el-input-number v-model="userGroupForm.tokenQuota" :min="0" :step="1000"/><small>0 表示不限制；按日周期可配置分时追加。</small></el-form-item><el-form-item label="Token 配额更新周期"><el-select v-model="userGroupForm.quotaPeriod"><el-option label="日" value="DAY"/><el-option label="周" value="WEEK"/><el-option label="月" value="MONTH"/><el-option label="年" value="YEAR"/></el-select></el-form-item><section class="span-2 settings-section quota-schedule-editor"><div><h3>分时追加额度</h3><p>到达设定时间后，额度会在当日基础额度上追加；当日已用量不清零。</p></div><div v-if="userGroupForm.quotaPeriod !== 'DAY'" class="sub">仅日周期可用，请先将配额更新周期设为“日”。</div><template v-else><div v-for="(slot,index) in userGroupForm.quotaSchedule" :key="index" class="quota-slot-row"><el-time-picker v-model="slot.time" format="HH:mm" value-format="HH:mm" placeholder="生效时间" style="width:150px"/><el-input-number v-model="slot.amount" :min="0" :step="1000" controls-position="right"/><span>Token</span><el-button :icon="Close" circle plain aria-label="删除额度时段" @click="removeQuotaSlot(index)"/></div><el-button :icon="Plus" plain @click="addQuotaSlot">新增时段</el-button><small>例如：基础 10,000 + 12:00 追加 5,000 + 18:00 追加 5,000。</small></template></section><el-form-item label="组内成员最大 Token 配额"><el-input-number v-model="userGroupForm.memberTokenQuota" :min="0" :step="1000"/><small>0 表示不限制。</small></el-form-item><el-form-item label="组内成员最大并发"><el-input-number v-model="userGroupForm.memberMaxConcurrent" :min="0"/><small>0 表示不限制。</small></el-form-item><el-form-item label="允许调用时间" class="span-2"><div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap"><el-time-picker v-model="userGroupForm.allowTimeStart" format="HH:mm" value-format="HH:mm" placeholder="开始时间" clearable style="width:140px"/><span>至</span><el-time-picker v-model="userGroupForm.allowTimeEnd" format="HH:mm" value-format="HH:mm" placeholder="结束时间" clearable style="width:140px"/><el-button link type="primary" @click="clearAllowTime">全天不限</el-button></div><small>仅在该时间段内允许该用户组发起调用；结束时间不晚于开始时间表示跨夜（如 22:00 至 06:00）；留空表示全天不限，时间以网关服务器时区为准。</small></el-form-item><el-form-item label="组内成员" class="span-2"><el-select v-model="userGroupForm.memberIds" multiple filterable collapse-tags collapse-tags-tooltip placeholder="选择普通用户" style="width:100%"><el-option v-for="member in availableGroupMembers" :key="member.id" :label="member.name" :value="member.id"/></el-select><small>组级和成员级配额将作用于这些成员。</small></el-form-item><el-form-item label="授权模型组" class="span-2"><el-select v-model="userGroupForm.modelGroupIds" multiple filterable collapse-tags collapse-tags-tooltip placeholder="选择可调用的模型组" style="width:100%"><el-option v-for="group in availableAuthorizedModelGroups" :key="group.id" :label="group.name" :value="group.id"/></el-select><small>成员仅允许调用这些模型组内的模型。</small></el-form-item><el-form-item label="备注" class="span-2"><el-input v-model="userGroupForm.remark" type="textarea" :rows="3" maxlength="512" show-word-limit/></el-form-item></el-form><template #footer><el-button @click="userGroupDialog=false">取消</el-button><el-button type="primary" @click="saveUserGroup">保存</el-button></template></el-drawer>
    <el-drawer v-model="modelGroupDialog" :title="editingModelGroup?'编辑模型组':'新增模型组'" size="560px"><el-form label-position="top"><el-form-item label="名称"><el-input v-model="modelGroupForm.name" maxlength="128" show-word-limit /></el-form-item><el-form-item label="模型"><el-select v-model="modelGroupForm.models" multiple filterable collapse-tags collapse-tags-tooltip placeholder="从已有模型中选择" style="width:100%"><el-option v-for="model in availableGroupModels" :key="model" :label="model" :value="model" /></el-select><small class="form-note">仅显示当前网关已可路由的模型。</small></el-form-item><el-form-item label="备注"><el-input v-model="modelGroupForm.remark" type="textarea" :rows="3" maxlength="512" show-word-limit /></el-form-item></el-form><template #footer><el-button @click="modelGroupDialog=false">取消</el-button><el-button type="primary" @click="saveModelGroup">保存</el-button></template></el-drawer>
    <el-drawer v-model="channelDialog" :title="editingChannel?'编辑渠道':'新增渠道'" size="620px"><el-form label-position="top" class="channel-form"><el-form-item label="渠道名称"><el-input v-model="channelForm.name" /></el-form-item><el-form-item label="供应商"><el-input v-model="channelForm.provider" /></el-form-item><el-form-item label="Base URL"><el-input v-model="channelForm.baseUrl" placeholder="https://api.example.com" /></el-form-item><el-form-item label="API Key"><el-input v-model="channelForm.apiKey" type="password" show-password :placeholder="editingChannel?'留空则保留当前密钥':''" /></el-form-item><el-form-item label="主协议"><el-select v-model="channelForm.protocol" @change="changeChannelPrimaryProtocol"><el-option label="OpenAI Chat Completions" value="openai-completions"/><el-option label="OpenAI Responses" value="openai-responses"/><el-option label="Anthropic Messages" value="anthropic-messages"/></el-select></el-form-item><el-form-item label="支持协议"><el-checkbox-group v-model="channelForm.supportedProtocols" @change="ensureChannelProtocol"><el-checkbox value="openai-completions">OpenAI Chat Completions</el-checkbox><el-checkbox value="openai-responses">OpenAI Responses</el-checkbox><el-checkbox value="anthropic-messages">Anthropic Messages</el-checkbox></el-checkbox-group><small>主协议决定生产请求格式。</small></el-form-item><el-form-item label="优先级"><el-input-number v-model="channelForm.priority" :min="0" /></el-form-item><el-form-item label="权重"><el-input-number v-model="channelForm.weight" :min="1" /></el-form-item><el-form-item label="最大并发"><el-input-number v-model="channelForm.maxConcurrent" :min="0" /></el-form-item><el-form-item label="默认测试模型"><el-input v-model="channelForm.defaultTestModel" /></el-form-item><el-form-item label="状态"><el-switch v-model="channelForm.status" :active-value="1" :inactive-value="0" /></el-form-item><el-form-item label="备注"><el-input v-model="channelForm.remark" /></el-form-item></el-form><div class="binding-head"><h3>模型绑定</h3><div><el-button text type="primary" :loading="discoveringModels" @click="discoverUpstreamModels">获取上游模型</el-button><el-button text type="primary" :icon="Plus" @click="addChannelModel">手动添加</el-button></div></div><p class="binding-note">获取模型会请求当前 Base URL 的 <code>/v1/models</code>，勾选后追加到表单，保存渠道后才写入数据库。</p><div v-for="(model,index) in channelForm.models" :key="index" class="binding-row"><el-input v-model="model.modelName" placeholder="对外模型名"/><el-input v-model="model.upstreamModelName" placeholder="上游模型名"/><el-button text type="danger" @click="removeChannelModel(index)">移除</el-button></div><template #footer><el-button @click="channelDialog=false">取消</el-button><el-button type="primary" @click="saveChannel">保存并刷新路由</el-button></template></el-drawer>
    <el-dialog v-model="modelPickerDialog" title="从上游选择模型" width="640px" :close-on-click-modal="false"><p class="model-picker-hint">已发现 {{ discoveredModels.length }} 个模型。勾选后追加到当前渠道的模型绑定，保存渠道后才写入数据库。</p><el-checkbox-group v-model="selectedDiscoveredModels" class="model-picker-list"><el-checkbox v-for="model in discoveredModels" :key="model.id" :value="model.id" class="model-picker-item"><span>{{model.id}}</span><small v-if="model.ownedBy">{{model.ownedBy}}</small></el-checkbox></el-checkbox-group><template #footer><el-button @click="modelPickerDialog=false">取消</el-button><el-button type="primary" :disabled="!selectedDiscoveredModels.length" @click="appendSelectedModels">添加已勾选模型</el-button></template></el-dialog>
    <el-dialog v-model="testingDialog" :title="`测试渠道：${testingChannel?.name ?? ''}`" width="760px"><el-form label-position="top"><el-form-item label="测试提示词"><el-input v-model="testPrompt" maxlength="500" show-word-limit/></el-form-item><el-form-item label="流式测试"><el-switch v-model="testStream" :disabled="testing" aria-label="流式测试"/><small>开启后测试上游流式响应；结果将在测试完成后展示。</small></el-form-item><el-form-item label="选择模型"><div class="test-controls"><el-button text type="primary" @click="testModels=testingChannel?.models.map(model=>model.modelName) ?? []">全选</el-button><el-button text @click="testModels=[]">清空</el-button><small>单批最多 20 个，最多 4 个并发。</small></div><el-checkbox-group v-model="testModels" class="test-models"><el-checkbox v-for="model in testingChannel?.models ?? []" :key="model.id" :value="model.modelName">{{model.modelName}}</el-checkbox></el-checkbox-group></el-form-item></el-form><div v-if="testResults.length" class="test-results"><h3>测试结果（{{resultStream ? '流式' : '非流式'}}）</h3><el-table :data="testResults" class="dense-table" size="small"><el-table-column prop="modelName" label="模型" min-width="160"/><el-table-column label="状态" width="110"><template #default="{row}"><el-tag :type="row.success?'success':'danger'">{{row.success?'可用':'失败'}} {{row.statusCode ?? ''}}</el-tag></template></el-table-column><el-table-column prop="latencyMs" label="耗时(ms)" width="110"/><el-table-column label="回答 / 错误" min-width="260" show-overflow-tooltip><template #default="{row}">{{row.success?row.responsePreview:row.errorMessage}}</template></el-table-column></el-table></div><template #footer><el-button @click="testingDialog=false">关闭</el-button><el-button type="primary" :loading="testing" :disabled="!testModels.length" @click="runChannelTest">{{testModels.length>1?`批量测试 ${testModels.length} 个模型`:'测试模型'}}</el-button></template></el-dialog>
    <el-drawer v-model="userDialog" :title="editingUser?'编辑用户':'新增用户'" size="480px"><el-form label-position="top"><el-form-item label="用户名"><el-input v-model="userForm.username" :disabled="!!editingUser" /></el-form-item><el-form-item v-if="!editingUser" label="邮箱" required><el-input v-model="userForm.email" type="email" autocomplete="email" maxlength="254" placeholder="name@example.com" /></el-form-item><el-form-item label="密码"><el-input v-model="userForm.password" type="password" show-password :placeholder="editingUser?'留空则不修改':''" /></el-form-item><el-form-item label="确认密码"><el-input v-model="userForm.confirmPassword" type="password" show-password /></el-form-item><el-form-item label="备注"><el-input v-model="userForm.remark" /></el-form-item><el-form-item label="状态"><el-switch v-model="userForm.status" :active-value="1" :inactive-value="0" active-text="启用" inactive-text="停用" /></el-form-item></el-form><template #footer><el-button @click="userDialog=false">取消</el-button><el-button type="primary" @click="saveUser">保存</el-button></template></el-drawer>
    <el-dialog v-model="keyDialog" title="创建 API Key" width="440px"><el-form label-position="top"><el-form-item label="备注"><el-input v-model="keyRemark" placeholder="例如：本地开发" /></el-form-item></el-form><template #footer><el-button @click="keyDialog=false">取消</el-button><el-button type="primary" @click="createKey">创建</el-button></template></el-dialog>
    <el-dialog v-model="keyRevealDialog" title="请立即保存 API Key" width="560px" :close-on-click-modal="false"><p class="token-warning">该明文仅显示一次。</p><div class="token-reveal"><code>{{revealedKey}}</code><el-button @click="copyKey">复制</el-button></div></el-dialog>
  </main>

  <el-dialog v-model="releaseNoticeDialog" width="540px" class="release-notice-dialog" :close-on-click-modal="false" :close-on-press-escape="false" :show-close="false" append-to-body>
    <template #header><div class="release-notice-heading"><span>NEW RELEASE</span><b>{{ latestReleaseNote?.version }}</b></div></template>
    <template v-if="latestReleaseNote"><section class="release-notice-content"><h2>{{ latestReleaseNote.title }}</h2><time>发布于 {{ formatDateTime(latestReleaseNote.publishedAt) }}</time><p>{{ latestReleaseNote.content }}</p></section></template>
    <template #footer><div class="release-notice-actions"><el-button link type="primary" @click="openLatestReleaseNotes">查看完整日志</el-button><el-button type="primary" @click="confirmLatestReleaseNote">我知道了</el-button></div></template>
  </el-dialog>

  <el-dialog v-model="adContactDialog" title="商业合作联系" width="420px" append-to-body>
    <div class="promo-contact">
      <template v-if="ads.contact.type === 'QR'">
        <img v-if="ads.contact.value" class="promo-contact-qr" :src="ads.contact.value" alt="招商二维码" />
        <small>扫码添加管理员，洽谈广告位合作。</small>
      </template>
      <template v-else>
        <span class="promo-contact-label">{{ adContactLabel(ads.contact.type) }}</span>
        <code class="promo-contact-value">{{ ads.contact.value }}</code>
        <el-button type="primary" plain @click="copyText(ads.contact.value ?? '', adContactLabel(ads.contact.type))">复制</el-button>
      </template>
    </div>
  </el-dialog>
</template>
