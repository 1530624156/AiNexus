<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi, api } from './api'
import type { Account, UserGroup } from './api'

const props = defineProps<{ admin: boolean }>()
type Person = { id: number; username: string }
type Activity = { id: number; title: string; description: string; scope: 'SPONSORS' | 'ALL' | 'GROUPS' | 'USERS'; startTime: string; endTime: string; drawTime: string; winnerCount: number | null; status: 'UPCOMING' | 'ACTIVE' | 'FINALIZING' | 'WAITING_DRAW' | 'DRAWN'; participantCount: number; winners: Person[]; archivedAt: string | null }
const scopeLabels = { SPONSORS: '赞助用户', ALL: '全部用户', GROUPS: '指定用户组', USERS: '指定用户' }
const statusLabels = { UPCOMING: '即将开始', ACTIVE: '进行中', FINALIZING: '统计参与者中', WAITING_DRAW: '等待开奖', DRAWN: '已开奖' }
const list = ref<Activity[]>([])
const archived = ref(false)
const changingId = ref<number | null>(null)
let loadSequence = 0
const loading = ref(false)
const error = ref('')
const saving = ref(false)
const open = ref(false)
const users = ref<Account[]>([])
const groups = ref<UserGroup[]>([])
const targetLoading = ref(false)
const targetError = ref('')
const selected = ref<Activity | null>(null)
const participants = ref<Person[]>([])
const participantsLoading = ref(false)
const participantsLoaded = ref(false)
// 服务端时间无时区，客户端时钟仅用于提示；最终由服务端校验。
const now = ref(Date.now())
let clock: ReturnType<typeof setInterval> | undefined
let refreshTimer: ReturnType<typeof setInterval> | undefined
const beforeDraw = computed(() => !!selected.value && now.value < new Date(selected.value.drawTime).getTime())
const participantError = ref('')
const winners = ref<number[]>([])
const drawing = ref(false)
const detailOpen = ref(false)
const empty = () => ({ title: '', description: '', scope: 'ALL' as Activity['scope'], groupIds: [] as number[], userIds: [] as number[], startTime: '', endTime: '', drawTime: '', winnerCount: null as number | null })
const form = ref(empty())
const message = (e: unknown, fallback: string) => { const data = (e as { response?: { data?: { error?: { message?: string }; message?: string } } })?.response?.data; return data?.error?.message || data?.message || fallback }
const fmt = (value: string) => value?.replace('T', ' ') || '—'
async function load() {
  const sequence = ++loadSequence
  loading.value = true; error.value = ''; list.value = []
  try { const response = await api.get<Activity[]>(props.admin ? '/admin/activities' : '/console/activities', props.admin ? { params: { archived: archived.value } } : undefined); if (sequence === loadSequence) list.value = response.data }
  catch (e) { if (sequence === loadSequence) error.value = message(e, '无法加载活动，请重试。') }
  finally { if (sequence === loadSequence) loading.value = false }
}
async function refreshCounts() {
  if (loading.value || document.hidden || (props.admin && archived.value)) return
  const sequence = loadSequence
  try {
    const response = await api.get<Activity[]>(props.admin ? '/admin/activities' : '/console/activities', props.admin ? { params: { archived: archived.value } } : undefined)
    if (sequence === loadSequence) list.value = response.data
  } catch { /* Keep existing data; the next refresh will retry. */ }
}
async function setArchived(item: Activity, next: boolean) {
  if (changingId.value !== null) return
  if (next) {
    try { await ElMessageBox.confirm(`确认归档活动“${item.title}”？归档后将暂停开奖，恢复后继续处理。`, '确认归档', { type: 'warning', confirmButtonText: '确认归档', cancelButtonText: '取消' }) } catch { return }
  }
  changingId.value = item.id
  try { await api.post(`/admin/activities/${item.id}/${next ? 'archive' : 'restore'}`); ElMessage.success(next ? '活动已归档' : '活动已恢复'); await load() }
  catch (e) { ElMessage.error(message(e, next ? '归档失败，请刷新后重试。' : '恢复失败，请刷新后重试。')) }
  finally { changingId.value = null }
}
async function create() {
  form.value = empty(); open.value = true; targetLoading.value = true; targetError.value = ''
  try { const [u, g] = await Promise.all([adminApi.users(), adminApi.userGroups()]); users.value = u.data; groups.value = g.data }
  catch (e) { targetError.value = message(e, '无法加载用户和用户组，请关闭后重试。') }
  finally { targetLoading.value = false }
}
async function save() {
  const f = form.value
  if (!f.title.trim() || !f.startTime || !f.endTime || !f.drawTime) { ElMessage.warning('请填写标题和三个时间。'); return }
  if (f.startTime >= f.endTime || f.drawTime < f.endTime) { ElMessage.warning('结束时间须晚于开始时间，开奖时间不能早于结束时间。'); return }
  if ((f.scope === 'GROUPS' && !f.groupIds.length) || (f.scope === 'USERS' && !f.userIds.length)) { ElMessage.warning('请选择参与范围。'); return }
  saving.value = true
  try { await api.post('/admin/activities', { ...f, title: f.title.trim(), description: f.description.trim(), groupIds: f.scope === 'GROUPS' ? f.groupIds : [], userIds: f.scope === 'USERS' ? f.userIds : [] }); open.value = false; ElMessage.success('活动已创建'); await load() }
  catch (e) { ElMessage.error(message(e, '创建活动失败。')) }
  finally { saving.value = false }
}
async function show(activity: Activity) {
  selected.value = activity; detailOpen.value = true; winners.value = []; participants.value = []; participantError.value = ''; participantsLoaded.value = false; now.value = Date.now()
  if (!props.admin) {
    try { selected.value = (await api.get<Activity>(`/console/activities/${activity.id}`)).data }
    catch (e) { participantError.value = message(e, '无法加载活动详情。') }
    return
  }
  participantsLoading.value = true
  try { participants.value = (await api.get<Person[]>(`/admin/activities/${activity.id}/participants`)).data; participantsLoaded.value = true }
  catch (e) { participantError.value = message(e, '无法加载参与者，请稍后重试。') }
  finally { participantsLoading.value = false }
}
async function draw() {
  if (!selected.value || participantsLoading.value || !participantsLoaded.value || participantError.value || beforeDraw.value) return
  if (participants.value.length && !winners.value.length) { ElMessage.warning('请至少选择一位中奖用户。'); return }
  try { await ElMessageBox.confirm(participants.value.length ? '确认公布所选中奖用户？开奖后不可更改。' : '当前没有可选参与者，确认以无人中奖结束活动？开奖后不可更改。', '确认开奖', { type: 'warning' }) } catch { return }
  drawing.value = true
  try { await api.post(`/admin/activities/${selected.value.id}/draw`, { userIds: winners.value }); detailOpen.value = false; ElMessage.success('开奖成功'); await load() }
  catch (e) { ElMessage.error(message(e, '开奖失败，请刷新后重试。')) }
  finally { drawing.value = false }
}
onMounted(() => { load(); clock = setInterval(() => { now.value = Date.now() }, 1000); refreshTimer = setInterval(refreshCounts, 15000) })
onBeforeUnmount(() => { if (clock) clearInterval(clock); if (refreshTimer) clearInterval(refreshTimer) })
</script>

<template>
  <section class="page-panel activity-page">
    <div class="panel-head"><div><p class="eyebrow">ACTIVITIES &amp; DRAWINGS</p><h2>{{ admin ? '活动管理' : '活动中心' }}</h2><p class="activity-intro">{{ admin ? '设置参与范围与开奖规则，追踪每场活动的进展。' : '查看活动安排与开奖结果。符合范围的用户自动参与，禁用用户不可参加。' }}</p></div><div class="workspace-actions"><el-button @click="load">刷新</el-button><el-button v-if="admin" type="primary" @click="create">创建活动</el-button></div></div>
    <el-radio-group v-if="admin" v-model="archived" aria-label="活动列表" @change="load"><el-radio-button :value="false">当前活动</el-radio-button><el-radio-button :value="true">归档列表</el-radio-button></el-radio-group>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <div v-loading="loading" class="activity-grid">
      <article v-for="item in list" :key="item.id" class="activity-card">
        <div class="activity-card-head"><span class="activity-index">ACTIVITY / {{ String(item.id).padStart(3, '0') }}</span><el-tag effect="plain" :type="item.status === 'DRAWN' ? 'success' : item.status === 'ACTIVE' ? 'primary' : 'info'">{{ statusLabels[item.status] || item.status }}</el-tag></div>
        <h3>{{ item.title }}</h3><p class="activity-description">{{ item.description || '暂无活动说明' }}</p>
        <div class="activity-meta"><div><span>参与范围</span><strong>{{ scopeLabels[item.scope] || item.scope }}</strong></div><div><span>参与人数</span><strong>{{ item.status === 'UPCOMING' ? '活动未开始' : item.status === 'FINALIZING' ? '统计中' : `${item.participantCount} 人` }}</strong></div><div><span>活动时间</span><strong>{{ fmt(item.startTime) }}<br>至 {{ fmt(item.endTime) }}</strong></div><div><span>开奖时间</span><strong>{{ fmt(item.drawTime) }}</strong></div></div>
        <div class="activity-footer"><span v-if="admin">{{ archived ? `归档于 ${fmt(item.archivedAt || '')}` : item.winnerCount == null ? '手动选择中奖用户' : `自动抽取 ${item.winnerCount} 人` }}</span><div class="activity-actions"><el-button class="activity-view" link @click="show(item)">{{ admin && !archived ? '查看与开奖' : '查看详情' }} →</el-button><el-button v-if="admin" class="activity-view" link :loading="changingId === item.id" :disabled="changingId !== null" @click="setArchived(item, !archived)">{{ archived ? '恢复' : '归档' }}</el-button></div></div>
      </article>
      <el-empty v-if="!loading && !error && !list.length" :description="admin && archived ? '暂无归档活动' : '暂无活动'" />
    </div>
    <el-dialog v-model="open" title="创建活动" width="min(620px, calc(100% - 32px))" top="5vh" append-to-body destroy-on-close>
      <el-form label-position="top" @submit.prevent="save">
        <el-form-item label="活动标题"><el-input v-model="form.title" maxlength="128" /></el-form-item>
        <el-form-item label="活动说明"><el-input v-model="form.description" type="textarea" :rows="3" /></el-form-item>
        <el-form-item label="参与范围"><el-select v-model="form.scope" style="width:100%"><el-option v-for="(label, value) in scopeLabels" :key="value" :label="label" :value="value" /></el-select><small>禁用用户不会被纳入参与者。</small></el-form-item>
        <el-alert v-if="targetError && (form.scope === 'GROUPS' || form.scope === 'USERS')" :title="targetError" type="error" :closable="false" />
        <el-form-item v-if="form.scope === 'GROUPS'" label="选择用户组"><el-select v-model="form.groupIds" multiple filterable :loading="targetLoading" placeholder="选择用户组" style="width:100%"><el-option v-for="group in groups" :key="group.id" :label="group.name" :value="group.id" /></el-select></el-form-item>
        <el-form-item v-if="form.scope === 'USERS'" label="选择用户"><el-select v-model="form.userIds" multiple filterable :loading="targetLoading" placeholder="选择用户" style="width:100%"><el-option v-for="user in users" :key="user.id" :label="user.username + (user.status !== 1 ? '（已禁用）' : '')" :value="user.id" :disabled="user.status !== 1" /></el-select></el-form-item>
        <div class="activity-dates"><el-form-item label="开始时间"><el-date-picker v-model="form.startTime" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" placeholder="选择开始时间" /></el-form-item><el-form-item label="结束时间"><el-date-picker v-model="form.endTime" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" placeholder="选择结束时间" /></el-form-item><el-form-item label="开奖时间"><el-date-picker v-model="form.drawTime" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" placeholder="选择开奖时间" /></el-form-item></div>
        <small>时间按服务器本地时区解释；开奖时间可独立于结束时间设置。</small>
        <el-form-item label="开奖方式"><el-radio-group :model-value="form.winnerCount === null ? 'manual' : 'auto'" @change="form.winnerCount = $event === 'manual' ? null : 1"><el-radio value="auto">到时自动抽取</el-radio><el-radio value="manual">到时手动选择</el-radio></el-radio-group><el-input-number v-if="form.winnerCount !== null" v-model="form.winnerCount" :min="1" :step="1" step-strictly /><small v-if="form.winnerCount !== null">中奖人数</small></el-form-item>
      </el-form>
      <template #footer><el-button @click="open = false">取消</el-button><el-button type="primary" :loading="saving" :disabled="targetLoading && (form.scope === 'GROUPS' || form.scope === 'USERS')" @click="save">创建活动</el-button></template>
    </el-dialog>
    <el-dialog v-model="detailOpen" :title="selected?.title || '活动详情'" width="min(620px, calc(100% - 32px))" top="5vh" append-to-body>
      <template v-if="selected"><p class="activity-detail-description">{{ selected.description || '暂无活动说明' }}</p><p>状态：{{ statusLabels[selected.status] || selected.status }} · {{ scopeLabels[selected.scope] }} · {{ selected.participantCount }} 人</p><p>活动：{{ fmt(selected.startTime) }} 至 {{ fmt(selected.endTime) }}<br>开奖：{{ fmt(selected.drawTime) }}</p><el-alert v-if="participantError" :title="participantError" type="error" :closable="false" />
        <div class="activity-detail-block"><strong>中奖用户</strong><p v-if="selected.winners?.length">{{ selected.winners.map(person => person.username).join('、') }}</p><p v-else>{{ selected.status === 'DRAWN' ? '无人中奖' : '尚未公布' }}</p></div>
        <div v-if="admin" v-loading="participantsLoading" class="activity-detail-block"><strong>参与者（{{ participants.length }}）</strong><template v-if="!selected.archivedAt && selected.status === 'WAITING_DRAW' && selected.winnerCount === null"><p v-if="beforeDraw">尚未到开奖时间（以服务器时间为准）。</p><p v-if="participantsLoaded && !participants.length">当前没有可选参与者，可确认无人中奖并结束活动。</p><p v-else>请选择中奖用户。禁用用户不会参与开奖。</p><el-select v-if="participants.length" v-model="winners" multiple filterable placeholder="选择中奖用户" style="width:100%"><el-option v-for="person in participants" :key="person.id" :label="person.username" :value="person.id" /></el-select><el-button type="primary" :loading="drawing" :disabled="participantsLoading || !participantsLoaded || !!participantError || beforeDraw" style="margin-top:12px" @click="draw">{{ participantsLoaded && !participants.length ? '确认无人中奖并结束' : '确认开奖' }}</el-button></template><p v-else>{{ participants.map(person => person.username).join('、') || '暂无参与者' }}</p></div>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.activity-actions{display:flex;align-items:center;flex-wrap:wrap;justify-content:flex-end}.activity-footer :deep(.el-button.activity-view),.activity-footer :deep(.el-button.activity-view:hover),.activity-footer :deep(.el-button.activity-view:focus-visible){color:#245d4e!important;background:transparent!important;box-shadow:none!important}.activity-footer :deep(.el-button.activity-view *){color:inherit!important}.activity-footer :deep(.el-button.activity-view:hover){text-decoration:underline}.activity-intro{color:var(--el-text-color-secondary);margin:8px 0 0;font-size:13px}.activity-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(min(100%,340px),1fr));gap:16px;margin-top:22px;min-height:100px}.activity-card{border:1px solid var(--el-border-color-light);border-radius:12px;padding:20px;background:var(--el-bg-color);display:flex;flex-direction:column}.activity-card-head,.activity-footer{display:flex;align-items:center;justify-content:space-between;gap:12px}.activity-index{font-size:10px;letter-spacing:.13em;color:var(--el-text-color-secondary);font-weight:700}.activity-card h3{margin:16px 0 8px;font-size:18px}.activity-description{color:var(--el-text-color-secondary);font-size:13px;line-height:1.6;min-height:42px;white-space:pre-wrap}.activity-meta{display:grid;grid-template-columns:1fr 1fr;gap:16px;padding:16px 0;border-top:1px solid var(--el-border-color-lighter);font-size:12px}.activity-meta span,.activity-meta strong{display:block}.activity-meta span{color:var(--el-text-color-secondary);margin-bottom:5px}.activity-meta strong{font-weight:500;line-height:1.5}.activity-footer{border-top:1px solid var(--el-border-color-lighter);padding-top:12px;margin-top:auto;font-size:12px;color:var(--el-text-color-secondary)}.activity-dates{display:grid;grid-template-columns:1fr 1fr;gap:0 16px}.activity-dates :deep(.el-date-editor){width:100%}.activity-detail-block{border-top:1px solid var(--el-border-color-lighter);padding-top:16px;margin-top:16px}.activity-detail-description{white-space:pre-wrap}.activity-page small{color:var(--el-text-color-secondary)}@media(max-width:600px){.activity-dates{grid-template-columns:1fr}}
</style>
