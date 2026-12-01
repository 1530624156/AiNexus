<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowDown, ArrowLeft, ArrowUp, Delete, DocumentCopy, Download, Plus, Refresh, View } from '@element-plus/icons-vue'
import FormFields from './FormFields.vue'
import { fieldTypes, formsApi, isLayout } from './formsApi'
import type { AdminForm, DateFilter, FormField, FormInput, FormSummary, SubmissionDetail, SubmissionSummary } from './formsApi'

type Mode = 'list' | 'editor' | 'records'
type Operation = 'save' | 'publish' | 'close'
type FieldType = FormField['type']

const statusLabels = { DRAFT: '草稿', PUBLISHED: '收集中', CLOSED: '已关闭' } as const
const statusTones = { DRAFT: 'info', PUBLISHED: 'success', CLOSED: 'warning' } as const
const questionTypes = (Object.keys(fieldTypes) as FieldType[]).filter(type => !isLayout(type))
const layoutTypes = (Object.keys(fieldTypes) as FieldType[]).filter(isLayout)
const choiceType = (type: FieldType) => type === 'RADIO' || type === 'CHECKBOX' || type === 'SELECT'
const textType = (type: FieldType) => type === 'TEXT' || type === 'TEXTAREA'
const limits = { title: 160, description: 10000, fields: 100, label: 500, options: 100, option: 200, text: 4000, number: 1e15 } as const
let disposed = false
let listRevision = 0
let exportRequest = 0

const mode = ref<Mode>('list')
const list = ref<FormSummary[]>([])
const listLoading = ref(false)
const listError = ref('')
const saved = ref<AdminForm | null>(null)
const draft = ref<FormInput>(emptyDraft())
const baseline = ref('')
const editTarget = ref<FormSummary | null>(null)
const editLoading = ref(false)
const editError = ref('')
const operation = ref<Operation | null>(null)
const validation = ref(false)
const mutationError = ref('')
const notice = ref('')
const addType = ref<FieldType>('TEXT')
const addFieldControl = ref<HTMLElement>()
let editRequest = 0
let fieldSerial = 0

const dirty = computed(() => JSON.stringify(draft.value) !== baseline.value)
const questionCount = computed(() => draft.value.fields.filter(field => !isLayout(field.type)).length)
const activeStatus = computed(() => saved.value?.status ?? 'DRAFT')
const publishLabel = computed(() => activeStatus.value === 'CLOSED' ? '重新开放' : activeStatus.value === 'PUBLISHED' ? '发布新版本' : '发布表单')
const publishHint = computed(() => !saved.value || dirty.value ? '请先保存草稿，再发布。' : !questionCount.value ? '发布前至少添加一道可作答的题目。' : '')

const previewOpen = ref(false)
const previewAnswers = ref<Record<string, string | number | string[]>>({})
const previewFields = computed(() => normalize(draft.value).fields)
const shareLink = ref('')
const shareOpen = ref(false)

const recordsForm = ref<FormSummary | null>(null)
const fromDate = ref<string | null>(null)
const toDate = ref<string | null>(null)
const appliedDates = ref<DateFilter>({})
const dateError = ref('')
const filtersDirty = computed(() => (fromDate.value || undefined) !== appliedDates.value.from || (toDate.value || undefined) !== appliedDates.value.to)
const submissions = ref<SubmissionSummary[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = 20
const recordsLoading = ref(false)
const recordsError = ref('')
const exporting = ref(false)
const exportError = ref('')
let recordsRequest = 0

const detailOpen = ref(false)
const detailTarget = ref<SubmissionSummary | null>(null)
const detailLoading = ref(false)
const detail = ref<SubmissionDetail | null>(null)
const detailError = ref('')
let detailRequest = 0

function emptyDraft(): FormInput {
  return { title: '', description: '', onePerUser: false, fields: [] }
}

function copyInput(form: FormInput): FormInput {
  return {
    title: form.title, description: form.description, onePerUser: form.onePerUser,
    fields: form.fields.map(field => ({ ...field, options: [...field.options] })),
  }
}

function normalize(form: FormInput): FormInput {
  return {
    title: form.title.trim(),
    description: form.description.trim(),
    onePerUser: form.onePerUser,
    fields: form.fields.map(field => ({
      id: field.id,
      type: field.type,
      label: field.label.trim(),
      required: !isLayout(field.type) && field.required,
      options: choiceType(field.type) ? field.options.map(option => option.trim()).filter(Boolean) : [],
      ...(field.type === 'NUMBER' || textType(field.type) ? { min: field.min ?? null, max: field.max ?? null } : {}),
    })),
  }
}

function fieldIssue(field: FormField): string {
  if (!/^[A-Za-z0-9_-]{1,64}$/.test(field.id)) return '字段标识无效，请删除后重新添加。'
  if (draft.value.fields.filter(item => item.id === field.id).length > 1) return '字段标识重复，请删除后重新添加。'
  if (field.type !== 'DIVIDER' && !field.label.trim()) return '请填写内容。'
  if (field.label.trim().length > limits.label) return `内容不能超过 ${limits.label} 个字符。`
  if (choiceType(field.type)) {
    const options = field.options.map(option => option.trim())
    if (!options.length || options.some(option => !option)) return '请填写每个选项，或删除空白选项。'
    if (options.length > limits.options) return `选项不能超过 ${limits.options} 个。`
    if (options.some(option => option.length > limits.option)) return `每个选项不能超过 ${limits.option} 个字符。`
    if (new Set(options).size !== options.length) return '选项不能重复。'
  }
  if (field.type === 'NUMBER' || textType(field.type)) {
    for (const bound of [field.min, field.max]) {
      if (bound == null) continue
      if (!Number.isFinite(bound)) return '上下限必须为有限数字。'
      if (field.type === 'NUMBER' && Math.abs(bound) > limits.number) return '数字上下限的绝对值不能超过 10¹⁵。'
      if (textType(field.type) && (!Number.isInteger(bound) || bound < 0 || bound > limits.text)) return `字数上下限必须为 0 至 ${limits.text} 的整数。`
    }
    if (field.min != null && field.max != null && field.min > field.max) return '最小值不能大于最大值。'
  }
  return ''
}

const titleIssue = computed(() => !draft.value.title.trim() ? '请填写表单标题。' : draft.value.title.trim().length > limits.title ? `标题不能超过 ${limits.title} 个字符。` : '')
const descriptionIssue = computed(() => draft.value.description.trim().length > limits.description ? `说明不能超过 ${limits.description} 个字符。` : '')

async function errorMessage(error: unknown, fallback: string): Promise<string> {
  let data = (error as { response?: { data?: unknown } })?.response?.data
  if (data instanceof Blob) {
    try { data = JSON.parse(await data.text()) } catch { return fallback }
  }
  const payload = data as { error?: { message?: unknown }; message?: unknown } | undefined
  const message = payload?.error?.message ?? payload?.message
  return typeof message === 'string' && message.trim() ? message : fallback
}

async function loadList() {
  if (listLoading.value) return
  listLoading.value = true
  listError.value = ''
  try {
    const revision = listRevision
    const { data } = await formsApi.adminList()
    if (!disposed && revision === listRevision) list.value = data
  } catch (error) {
    listError.value = await errorMessage(error, '无法加载表单列表，请重试。')
  } finally {
    listLoading.value = false
  }
}

function remember(form: AdminForm) {
  listRevision++
  saved.value = form
  draft.value = copyInput(form)
  baseline.value = JSON.stringify(draft.value)
  const index = list.value.findIndex(item => item.id === form.id)
  if (index === -1) list.value.unshift(form)
  else list.value[index] = form
}

function prepareEditor(target: FormSummary | null) {
  editRequest++
  mode.value = 'editor'
  editTarget.value = target
  editLoading.value = false
  editError.value = ''
  mutationError.value = ''
  validation.value = false
  notice.value = ''
  addType.value = 'TEXT'
  saved.value = null
  draft.value = emptyDraft()
  baseline.value = JSON.stringify(draft.value)
}

function createForm() {
  prepareEditor(null)
}

function editForm(row: FormSummary) {
  prepareEditor(row)
  void loadEditor()
}

async function loadEditor() {
  const target = editTarget.value
  if (!target || editLoading.value) return
  const request = ++editRequest
  editLoading.value = true
  editError.value = ''
  try {
    const { data } = await formsApi.adminDetail(target.id)
    if (request === editRequest) remember(data)
  } catch (error) {
    const message = await errorMessage(error, '无法加载表单，请重试。')
    if (request === editRequest) editError.value = message
  } finally {
    if (request === editRequest) editLoading.value = false
  }
}

async function confirm(message: string, title: string, confirmButtonText: string) {
  try {
    await ElMessageBox.confirm(message, title, { type: 'warning', confirmButtonText, cancelButtonText: '取消' })
    return true
  } catch {
    return false
  }
}

async function canLeave(): Promise<boolean> {
  if (operation.value || disposed) return false
  if (mode.value === 'editor' && dirty.value && !await confirm('未保存的改动将丢失。', '放弃改动？', '放弃改动')) return false
  return !operation.value && !disposed
}

defineExpose({ canLeave })

async function returnToList() {
  if (!await canLeave()) return
  editRequest++
  recordsRequest++
  exportRequest++
  closeDetail()
  previewOpen.value = false
  shareOpen.value = false
  mode.value = 'list'
}

function addField() {
  if (operation.value || draft.value.fields.length >= limits.fields) return
  const type = addType.value
  let id: string
  do {
    id = globalThis.crypto?.randomUUID?.() ?? `field-${Date.now().toString(36)}-${(++fieldSerial).toString(36)}`
  } while (draft.value.fields.some(field => field.id === id))
  draft.value.fields.push({ id, type, label: '', required: false, options: choiceType(type) ? [''] : [] })
  void nextTick(() => document.getElementById(fieldLabelId(id))?.focus())
}

function fieldLabelId(id: string) {
  return `admin-form-field-${id}`
}

function moveField(index: number, direction: -1 | 1) {
  const items = draft.value.fields
  const target = index + direction
  if (target < 0 || target >= items.length) return
  const [field] = items.splice(index, 1)
  items.splice(target, 0, field)
  void nextTick(() => document.getElementById(fieldLabelId(field.id))?.focus())
}

function removeField(index: number) {
  draft.value.fields.splice(index, 1)
  const next = draft.value.fields[index] ?? draft.value.fields[index - 1]
  void nextTick(() => (next ? document.getElementById(fieldLabelId(next.id)) : addFieldControl.value?.querySelector('input'))?.focus())
}

async function saveForm() {
  if (operation.value || editLoading.value || editError.value || (saved.value && !dirty.value)) return
  notice.value = ''
  mutationError.value = ''
  validation.value = true
  const body = normalize(draft.value)
  const invalidField = draft.value.fields.find(fieldIssue)
  if (titleIssue.value || descriptionIssue.value || !body.fields.length || body.fields.length > limits.fields || invalidField) {
    mutationError.value = !body.fields.length ? '请至少添加一个题目或布局。' : body.fields.length > limits.fields ? `题目与布局合计不能超过 ${limits.fields} 项。` : '请检查标注的内容后再保存。'
    void nextTick(() => document.getElementById(titleIssue.value ? 'admin-form-title' : descriptionIssue.value ? 'admin-form-description' : invalidField ? fieldLabelId(invalidField.id) : 'admin-form-add-type')?.focus())
    return
  }
  operation.value = 'save'
  try {
    const id = saved.value?.id
    const { data } = id == null ? await formsApi.create(body) : await formsApi.update(id, body)
    if (disposed) return
    remember(data)
    validation.value = false
    notice.value = data.status === 'PUBLISHED' ? '草稿已保存，公开版本未改变。' : '草稿已保存。'
  } catch (error) {
    mutationError.value = await errorMessage(error, '无法保存草稿，请重试。')
  } finally {
    operation.value = null
  }
}

async function changeAvailability(action: 'publish' | 'close') {
  const form = saved.value
  if (!form || operation.value || (action === 'publish' && publishHint.value) || (action === 'close' && form.status !== 'PUBLISHED')) return
  operation.value = action
  try {
    const publishing = action === 'publish'
    const prompt = publishing
      ? '保存的草稿将作为新版本开放给登录用户。已有答卷仍保留其提交时的版本。'
      : '关闭后用户不能再提交，已有答卷仍可查看和导出。'
    if (!await confirm(prompt, publishing ? publishLabel.value : '关闭表单', publishing ? publishLabel.value : '确认关闭') || disposed) return
    notice.value = ''
    mutationError.value = ''
    const { data } = publishing ? await formsApi.publish(form.id) : await formsApi.close(form.id)
    if (disposed) return
    // Closing changes availability, not the editor; keep any unsaved work.
    if (!publishing && dirty.value) {
      const pending = draft.value
      remember(data)
      draft.value = pending
    } else {
      remember(data)
    }
    notice.value = publishing ? `版本 ${data.publishedVersion} 已发布，可以复制填写链接。` : '表单已关闭，答卷仍可查看和导出。'
  } catch (error) {
    mutationError.value = await errorMessage(error, action === 'publish' ? '发布失败，请重试。' : '关闭失败，请重试。')
  } finally {
    operation.value = null
  }
}

function showPreview() {
  previewAnswers.value = {}
  previewOpen.value = true
}

async function copyLink(form: FormSummary) {
  if (form.status !== 'PUBLISHED') return
  const url = new URL(window.location.href)
  url.hash = `form=${form.id}`
  try {
    if (!navigator.clipboard?.writeText) throw new Error('Clipboard unavailable')
    await navigator.clipboard.writeText(url.href)
    ElMessage.success('填写链接已复制，用户登录后可填写。')
  } catch {
    shareLink.value = url.href
    shareOpen.value = true
  }
}

function openRecords(row: FormSummary) {
  closeDetail()
  exportRequest++
  total.value = 0
  recordsForm.value = row
  fromDate.value = null
  toDate.value = null
  appliedDates.value = {}
  dateError.value = ''
  exportError.value = ''
  mode.value = 'records'
  void loadRecords(1)
}

function validDate(value: string | null): boolean {
  if (!value) return true
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value) || value.startsWith('0000')) return false
  const date = new Date(`${value}T00:00:00Z`)
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === value
}

function applyFilters() {
  if (!validDate(fromDate.value) || !validDate(toDate.value)) {
    dateError.value = '请输入有效的 YYYY-MM-DD 日期。'
    return
  }
  if (fromDate.value && toDate.value && fromDate.value > toDate.value) {
    dateError.value = '结束日期不能早于开始日期。'
    return
  }
  dateError.value = ''
  appliedDates.value = { from: fromDate.value || undefined, to: toDate.value || undefined }
  void loadRecords(1)
}

function resetFilters() {
  fromDate.value = null
  toDate.value = null
  applyFilters()
}

async function loadRecords(nextPage: number) {
  const form = recordsForm.value
  if (!form || disposed || mode.value !== 'records') return
  closeDetail()
  const request = ++recordsRequest
  page.value = nextPage
  recordsLoading.value = true
  recordsError.value = ''
  exportError.value = ''
  submissions.value = []
  try {
    const { data } = await formsApi.submissions(form.id, { page: nextPage, size: pageSize, ...appliedDates.value })
    if (request !== recordsRequest) return
    submissions.value = data.items
    total.value = data.total
  } catch (error) {
    const message = await errorMessage(error, '无法加载答卷，请重试。')
    if (request === recordsRequest) recordsError.value = message
  } finally {
    if (request === recordsRequest) recordsLoading.value = false
  }
}

async function openDetail(row: SubmissionSummary) {
  const form = recordsForm.value
  if (!form) return
  const request = ++detailRequest
  detailTarget.value = row
  detail.value = null
  detailError.value = ''
  detailOpen.value = true
  detailLoading.value = true
  try {
    const { data } = await formsApi.submission(form.id, row.id)
    if (request === detailRequest) detail.value = data
  } catch (error) {
    const message = await errorMessage(error, '无法加载答卷详情，请重试。')
    if (request === detailRequest) detailError.value = message
  } finally {
    if (request === detailRequest) detailLoading.value = false
  }
}

function closeDetail() {
  detailRequest++
  detailOpen.value = false
}

function displayTime(value: string) {
  const parsed = new Date(value)
  return Number.isNaN(parsed.getTime()) ? value : parsed.toLocaleString('zh-CN', { hour12: false, timeZone: 'Asia/Shanghai' })
}

async function exportCsv() {
  const form = recordsForm.value
  if (!form || exporting.value || filtersDirty.value || dateError.value) return
  const request = ++exportRequest
  const dates = { ...appliedDates.value }
  exporting.value = true
  exportError.value = ''
  try {
    const { data } = await formsApi.export(form.id, dates)
    if (disposed || request !== exportRequest) return
    const objectUrl = URL.createObjectURL(data)
    const link = document.createElement('a')
    link.href = objectUrl
    link.download = `form-${form.id}-submissions.csv`
    document.body.appendChild(link)
    try { link.click() } finally {
      link.remove()
      window.setTimeout(() => URL.revokeObjectURL(objectUrl), 10_000)
    }
  } catch (error) {
    const message = await errorMessage(error, '导出 CSV 失败，请重试。')
    if (request === exportRequest && mode.value === 'records' && recordsForm.value?.id === form.id) exportError.value = message
  } finally {
    exporting.value = false
  }
}

function beforeUnload(event: BeforeUnloadEvent) {
  if (mode.value !== 'editor' || (!dirty.value && !operation.value)) return
  event.preventDefault()
  event.returnValue = ''
}

onMounted(() => {
  window.addEventListener('beforeunload', beforeUnload)
  void loadList()
})
onBeforeUnmount(() => {
  disposed = true
  editRequest++
  recordsRequest++
  detailRequest++
  exportRequest++
  window.removeEventListener('beforeunload', beforeUnload)
})
</script>

<template>
  <section class="page-panel admin-forms" aria-label="表单管理">
    <template v-if="mode === 'list'">
      <header class="panel-head forms-head">
        <div><h2>表单管理</h2><p>设计表单、发布填写链接，并查看收集的答卷。</p></div>
        <div class="forms-actions">
          <el-button :icon="Refresh" :loading="listLoading" @click="loadList">刷新</el-button>
          <el-button type="primary" :icon="Plus" @click="createForm">新建表单</el-button>
        </div>
      </header>
      <el-skeleton v-if="listLoading && !list.length" :rows="5" animated aria-label="正在加载表单" />
      <div v-else-if="listError" class="forms-state" role="alert">
        <p>{{ listError }}</p><el-button @click="loadList">重新加载</el-button>
      </div>
      <el-table v-else :data="list" row-key="id" class="dense-table" aria-label="表单列表">
        <el-table-column label="表单" min-width="230">
          <template #default="{ row }">
            <b class="forms-wrap">{{ row.title }}</b>
            <small v-if="row.description" class="forms-description" :title="row.description">{{ row.description }}</small>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="105">
          <template #default="{ row }"><el-tag :type="statusTones[(row as FormSummary).status]" effect="light">{{ statusLabels[(row as FormSummary).status] }}</el-tag></template>
        </el-table-column>
        <el-table-column label="发布版本" width="105">
          <template #default="{ row }">{{ row.publishedVersion == null ? '未发布' : `版本 ${row.publishedVersion}` }}</template>
        </el-table-column>
        <el-table-column label="操作" width="245">
          <template #default="{ row }">
            <div class="forms-actions forms-row-actions">
              <el-button link type="primary" @click="editForm(row as FormSummary)">编辑</el-button>
              <el-button v-if="row.publishedVersion != null" link type="primary" @click="openRecords(row as FormSummary)">答卷记录</el-button>
              <el-button v-if="row.status === 'PUBLISHED'" link type="primary" @click="copyLink(row as FormSummary)">复制填写链接</el-button>
            </div>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty description="暂无表单" :image-size="82">
            <el-button type="primary" :icon="Plus" @click="createForm">新建表单</el-button>
          </el-empty>
        </template>
      </el-table>
    </template>

    <template v-else-if="mode === 'editor'">
      <el-button class="forms-back" link :icon="ArrowLeft" :disabled="!!operation" @click="returnToList">返回表单列表</el-button>
      <header class="panel-head forms-head">
        <div>
          <div class="forms-title-row">
            <h2>{{ saved?.title || editTarget?.title || '新建表单' }}</h2>
            <el-tag :type="statusTones[activeStatus]" effect="light">{{ statusLabels[activeStatus] }}</el-tag>
          </div>
          <p v-if="activeStatus === 'PUBLISHED'">当前开放版本 {{ saved?.publishedVersion }}。保存只更新草稿，发布新版本后用户才会看到变更。</p>
          <p v-else-if="activeStatus === 'CLOSED'">表单已停止收集，原填写链接暂不可提交。重新开放将发布一个新版本。</p>
          <p v-else>保存的草稿仅管理员可见，发布后登录用户才能填写。</p>
        </div>
        <div v-if="!editLoading && !editError" class="forms-actions">
          <el-button :icon="View" :disabled="!!operation" @click="showPreview">预览草稿</el-button>
          <el-button type="primary" :loading="operation === 'save'" :disabled="!!operation || (!!saved && !dirty)" @click="saveForm">保存草稿</el-button>
        </div>
      </header>
      <el-skeleton v-if="editLoading" :rows="6" animated aria-label="正在加载表单" />
      <div v-else-if="editError" class="forms-state" role="alert">
        <p>{{ editError }}</p><el-button @click="loadEditor">重新加载</el-button>
      </div>
      <div v-else class="forms-editor">
        <div class="forms-lifecycle">
          <div class="forms-release">
            <b>{{ dirty ? '有未保存的改动' : saved ? '草稿已保存' : '草稿尚未保存' }}</b>
            <span v-if="publishHint">{{ publishHint }}</span>
            <span v-else>发布基于已保存的草稿，不改变已有答卷。</span>
          </div>
          <div class="forms-actions">
            <el-button v-if="saved?.status === 'PUBLISHED'" :icon="DocumentCopy" :disabled="!!operation" @click="copyLink(saved)">复制填写链接</el-button>
            <el-button v-if="activeStatus === 'PUBLISHED'" type="danger" plain :loading="operation === 'close'" :disabled="!!operation" @click="changeAvailability('close')">关闭收集</el-button>
            <el-button type="primary" plain :loading="operation === 'publish'" :disabled="!!publishHint || !!operation" @click="changeAvailability('publish')">{{ publishLabel }}</el-button>
          </div>
        </div>
        <p v-if="mutationError" class="forms-feedback forms-error" role="alert">{{ mutationError }}</p>
        <p v-else-if="notice && !dirty" class="forms-feedback" role="status">{{ notice }}</p>

        <el-form class="forms-config" label-position="top" :disabled="!!operation" @submit.prevent>
          <div class="forms-basics">
            <el-form-item label="表单标题" for="admin-form-title" required :error="validation ? titleIssue : undefined">
              <el-input id="admin-form-title" v-model="draft.title" :maxlength="limits.title" show-word-limit aria-required="true" :aria-invalid="validation && !!titleIssue" />
            </el-form-item>
            <el-form-item label="表单说明（可选）" for="admin-form-description" :error="validation ? descriptionIssue : undefined">
              <el-input id="admin-form-description" v-model="draft.description" type="textarea" :rows="3" :maxlength="limits.description" show-word-limit />
            </el-form-item>
            <el-checkbox v-model="draft.onePerUser">每位用户只能提交一次</el-checkbox>
          </div>

          <div class="forms-fields-head">
            <div><h3>题目与布局</h3><p>{{ questionCount }} 道可作答题目，合计 {{ draft.fields.length }}/{{ limits.fields }} 项。标题、说明和分隔线不收集答案。</p></div>
          </div>
          <p v-if="!draft.fields.length" class="forms-no-fields">还没有内容。选择类型后添加第一项。</p>
          <ol v-else class="forms-field-list">
            <li v-for="(field, index) in draft.fields" :key="field.id" class="forms-field">
              <div class="forms-field-head">
                <div class="forms-field-name"><span class="forms-field-index">{{ index + 1 }}</span><b>{{ fieldTypes[field.type] }}</b></div>
                <div class="forms-actions forms-field-actions">
                  <el-button :icon="ArrowUp" :aria-label="`上移第 ${index + 1} 项`" title="上移" :disabled="index === 0" @click="moveField(index, -1)" />
                  <el-button :icon="ArrowDown" :aria-label="`下移第 ${index + 1} 项`" title="下移" :disabled="index === draft.fields.length - 1" @click="moveField(index, 1)" />
                  <el-button :icon="Delete" :aria-label="`删除第 ${index + 1} 项`" title="删除" @click="removeField(index)" />
                </div>
              </div>
              <el-form-item
                :label="field.type === 'DIVIDER' ? '分隔线文字（可选）' : isLayout(field.type) ? '显示文字' : '题目文字'"
                :for="fieldLabelId(field.id)" :required="field.type !== 'DIVIDER'"
              >
                <el-input :id="fieldLabelId(field.id)" v-model="field.label" :maxlength="limits.label" :type="field.type === 'NOTE' ? 'textarea' : 'text'" :aria-required="field.type !== 'DIVIDER'" :aria-invalid="validation && !!fieldIssue(field)" :aria-describedby="validation && fieldIssue(field) ? `${fieldLabelId(field.id)}-error` : undefined" />
              </el-form-item>
              <div v-if="choiceType(field.type)" class="forms-options">
                <b>选项</b>
                <div v-for="(_, optionIndex) in field.options" :key="optionIndex" class="forms-option-row">
                  <el-form-item :label="`选项 ${optionIndex + 1}`" :for="`${fieldLabelId(field.id)}-option-${optionIndex}`">
                    <el-input :id="`${fieldLabelId(field.id)}-option-${optionIndex}`" v-model="field.options[optionIndex]" :maxlength="limits.option" />
                  </el-form-item>
                  <el-button :icon="Delete" :aria-label="`删除选项 ${optionIndex + 1}`" title="删除选项" @click="field.options.splice(optionIndex, 1)" />
                </div>
                <el-button :icon="Plus" :disabled="field.options.length >= limits.options" @click="field.options.push('')">添加选项</el-button>
              </div>
              <div v-if="field.type === 'NUMBER' || textType(field.type)" class="forms-bounds">
                <el-form-item :label="textType(field.type) ? '最少字数（可选）' : '最小值（可选）'" :for="`${fieldLabelId(field.id)}-min`">
                  <el-input-number :id="`${fieldLabelId(field.id)}-min`" v-model="field.min" :min="textType(field.type) ? 0 : -limits.number" :max="textType(field.type) ? limits.text : limits.number" :controls="false" />
                </el-form-item>
                <el-form-item :label="textType(field.type) ? '最多字数（可选）' : '最大值（可选）'" :for="`${fieldLabelId(field.id)}-max`">
                  <el-input-number :id="`${fieldLabelId(field.id)}-max`" v-model="field.max" :min="textType(field.type) ? 0 : -limits.number" :max="textType(field.type) ? limits.text : limits.number" :controls="false" />
                </el-form-item>
              </div>
              <el-checkbox v-if="!isLayout(field.type)" v-model="field.required">必答题</el-checkbox>
              <p v-if="validation && fieldIssue(field)" :id="`${fieldLabelId(field.id)}-error`" class="forms-field-error">{{ fieldIssue(field) }}</p>
            </li>
          </ol>
          <div ref="addFieldControl" class="forms-add">
            <el-form-item label="添加类型" for="admin-form-add-type">
              <el-select id="admin-form-add-type" v-model="addType">
                <el-option-group label="题目">
                  <el-option v-for="type in questionTypes" :key="type" :value="type" :label="fieldTypes[type]" />
                </el-option-group>
                <el-option-group label="布局">
                  <el-option v-for="type in layoutTypes" :key="type" :value="type" :label="fieldTypes[type]" />
                </el-option-group>
              </el-select>
            </el-form-item>
            <el-button :icon="Plus" :disabled="draft.fields.length >= limits.fields" @click="addField">添加{{ isLayout(addType) ? '布局' : '题目' }}</el-button>
          </div>
        </el-form>
      </div>
    </template>

    <template v-else-if="recordsForm">
      <el-button class="forms-back" link :icon="ArrowLeft" @click="returnToList">返回表单列表</el-button>
      <header class="panel-head forms-head">
        <div><h2>答卷记录</h2><p class="forms-wrap">{{ recordsForm.title }}</p></div>
        <el-button :icon="Download" :loading="exporting" :disabled="exporting || filtersDirty || !!dateError" @click="exportCsv">导出 CSV</el-button>
      </header>
      <el-form class="forms-filter" label-position="top" @submit.prevent="applyFilters">
        <el-form-item label="开始日期" for="admin-form-from">
          <el-date-picker id="admin-form-from" v-model="fromDate" type="date" value-format="YYYY-MM-DD" placeholder="YYYY-MM-DD" />
        </el-form-item>
        <el-form-item label="结束日期" for="admin-form-to">
          <el-date-picker id="admin-form-to" v-model="toDate" type="date" value-format="YYYY-MM-DD" placeholder="YYYY-MM-DD" :aria-invalid="!!dateError" />
        </el-form-item>
        <div class="forms-actions"><el-button type="primary" native-type="submit">筛选</el-button><el-button @click="resetFilters">清除</el-button></div>
      </el-form>
      <p v-if="dateError" class="forms-field-error" role="alert">{{ dateError }}</p>
      <p class="forms-record-hint">日期范围按上海时区计算，包含开始与结束日期。导出包含已应用范围内的全部答卷，不限于当前页。</p>
      <p v-if="filtersDirty" class="forms-record-hint" role="status">日期已修改，请先点击筛选再导出。</p><p v-if="exportError" class="forms-feedback forms-error" role="alert">{{ exportError }}</p>
      <el-skeleton v-if="recordsLoading" :rows="5" animated aria-label="正在加载答卷" />
      <div v-else-if="recordsError" class="forms-state" role="alert">
        <p>{{ recordsError }}</p><el-button @click="loadRecords(page)">重新加载</el-button>
      </div>
      <template v-else>
        <el-table :data="submissions" row-key="id" class="dense-table" aria-label="答卷列表">
          <el-table-column prop="username" label="提交用户" min-width="150" show-overflow-tooltip />
          <el-table-column label="作答版本" width="105"><template #default="{ row }">版本 {{ row.version }}</template></el-table-column>
          <el-table-column label="提交时间" min-width="170"><template #default="{ row }"><time :datetime="row.submittedAt">{{ displayTime(row.submittedAt) }}</time></template></el-table-column>
          <el-table-column label="操作" width="100"><template #default="{ row }"><el-button link type="primary" @click="openDetail(row as SubmissionSummary)">查看答卷</el-button></template></el-table-column>
          <template #empty>
            <el-empty :description="appliedDates.from || appliedDates.to ? '所选日期范围内没有答卷' : '还没有用户提交答卷'" :image-size="82">
              <el-button v-if="appliedDates.from || appliedDates.to" @click="resetFilters">清除筛选</el-button>
            </el-empty>
          </template>
        </el-table>
        <div v-if="total" class="forms-pagination">
          <span>共 {{ total }} 份答卷</span>
          <el-pagination small background layout="prev, pager, next" :pager-count="5" :current-page="page" :page-size="pageSize" :total="total" @current-change="loadRecords" />
        </div>
      </template>
    </template>

    <el-dialog v-model="previewOpen" title="草稿预览" width="min(640px, 94%)" destroy-on-close append-to-body>
      <div class="forms-overlay">
        <p class="forms-preview-note">可试填，预览不会提交或保存任何答案。</p>
        <h3>{{ draft.title.trim() || '未命名表单' }}</h3>
        <p v-if="draft.description.trim()" class="forms-preview-description">{{ draft.description }}</p>
        <FormFields v-if="previewFields.length" v-model="previewAnswers" :fields="previewFields" />
        <p v-else>添加题目或布局后可在此预览。</p>
      </div>
    </el-dialog>

    <el-dialog v-model="shareOpen" title="表单填写链接" width="min(520px, 94%)" append-to-body>
      <div class="forms-overlay"><p>自动复制不可用，请选中并复制链接。用户登录后可填写。</p><el-input :model-value="shareLink" readonly aria-label="表单填写链接" /></div>
    </el-dialog>

    <el-drawer v-model="detailOpen" title="答卷详情" size="min(640px, 100%)" destroy-on-close append-to-body @close="closeDetail">
      <div class="forms-overlay">
        <el-skeleton v-if="detailLoading" :rows="5" animated aria-label="正在加载答卷详情" />
        <div v-else-if="detailError" class="forms-state" role="alert">
          <p>{{ detailError }}</p><el-button v-if="detailTarget" @click="openDetail(detailTarget)">重新加载</el-button>
        </div>
        <template v-else-if="detail">
          <dl class="forms-detail-meta">
            <div><dt>提交用户</dt><dd>{{ detail.username }}</dd></div>
            <div><dt>作答版本</dt><dd>版本 {{ detail.version }}</dd></div>
            <div><dt>提交时间</dt><dd><time :datetime="detail.submittedAt">{{ displayTime(detail.submittedAt) }}</time></dd></div>
          </dl>
          <FormFields :fields="detail.fields" :model-value="detail.answers" readonly />
        </template>
      </div>
    </el-drawer>
  </section>
</template>

<style scoped>
/* Hallmark · shape: app screen · genre: modern-minimal · theme: AiNexus admin · signature: draft and publication workbench · v2.0.0 */
/* Critique: Keep the saved draft separate from the live version so saving never reads as publishing. */
.admin-forms, .forms-overlay {
  --color-ink: var(--ink);
  --color-muted: var(--ink-2);
  --color-rule: var(--line);
  --color-surface: var(--el-bg-color-page);
  --color-focus: var(--el-color-primary);
  --color-error: var(--el-color-danger);
  --color-feedback: var(--el-color-primary-light-9);
  color: var(--color-ink);
  min-width: 0;
}
.forms-head, .forms-actions, .forms-title-row, .forms-field-head, .forms-field-name, .forms-pagination {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.forms-head, .forms-field-head { justify-content: space-between; }
.forms-title-row h2, .forms-head h2, .forms-wrap, .forms-overlay h3 { min-width: 0; overflow-wrap: break-word; }
.forms-head p, .forms-fields-head p, .forms-record-hint { margin: 5px 0 0; color: var(--color-muted); font-size: 13px; }
.forms-actions :deep(.el-button + .el-button) { margin-left: 0; }
.forms-row-actions { gap: 12px; }
.forms-description { display: block; overflow: clip; white-space: nowrap; text-overflow: ellipsis; color: var(--color-muted); }
.forms-back { margin-bottom: 12px; }
.forms-lifecycle { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 12px 20px; background: var(--color-surface); border-radius: var(--el-border-radius-base); padding: 12px 16px; }
.forms-release { display: grid; gap: 3px; font-size: 13px; color: var(--color-muted); }
.forms-release b { color: var(--color-ink); }
.forms-feedback { margin: 12px 0; padding: 10px 12px; border-inline-start: 3px solid var(--color-focus); background: var(--color-feedback); }
.forms-error { border-inline-start-color: var(--color-error); background: var(--el-color-danger-light-9); }
.forms-state { min-height: 150px; display: grid; align-content: center; justify-items: center; gap: 10px; text-align: center; }
.forms-state p { margin: 0; }
.forms-config { max-width: 760px; margin-top: 22px; }
.forms-basics { padding-bottom: 20px; border-bottom: 1px solid var(--color-rule); }
.forms-fields-head { margin: 20px 0 14px; }
.forms-fields-head h3, .forms-overlay h3 { margin: 0; font-size: 17px; }
.forms-no-fields { color: var(--color-muted); font-size: 13px; }
.forms-field-list { margin: 0; padding: 0; list-style: none; }
.forms-field { padding: 14px 0; border-bottom: 1px solid var(--color-rule); }
.forms-field:first-child { border-top: 1px solid var(--color-rule); }
.forms-field-head { margin-bottom: 8px; }
.forms-field-index { min-width: 24px; text-align: center; font-variant-numeric: tabular-nums; padding: 3px 4px; border-radius: var(--el-border-radius-base); font-size: 12px; background: var(--color-surface); color: var(--color-muted); }
.forms-field-actions { gap: 6px; }
.forms-field-actions :deep(.el-button) { width: 36px; min-height: 34px; padding: 0; }
.forms-field :deep(.el-form-item) { margin-bottom: 12px; }
.forms-options { margin: 8px 0; }
.forms-options > b { font-size: 13px; }
.forms-option-row { display: grid; grid-template-columns: minmax(0, 1fr) auto; justify-items: stretch; align-items: end; gap: 8px; margin: 5px 0 8px; }
.forms-option-row :deep(.el-form-item) { margin-bottom: 0; }
.forms-option-row :deep(.el-button) { width: 36px; padding: 0; }
.forms-bounds { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.forms-bounds :deep(.el-input-number) { width: 100%; }
.forms-field-error { margin: 2px 0 8px; color: var(--color-error); font-size: 13px; }
.forms-add, .forms-filter { display: flex; flex-wrap: wrap; align-items: flex-end; gap: 10px; }
.forms-add { margin-top: 16px; }
.forms-add :deep(.el-form-item), .forms-filter :deep(.el-form-item) { margin-bottom: 0; }
.forms-add :deep(.el-select), .forms-filter :deep(.el-date-editor) { width: 166px; }
.forms-record-hint { margin: 8px 0 14px; }
.forms-pagination { justify-content: flex-end; margin-top: 16px; font-size: 13px; color: var(--color-muted); }
.forms-preview-note { margin: 0 0 14px; padding: 10px 12px; background: var(--color-feedback); }
.forms-preview-description { white-space: pre-wrap; overflow-wrap: break-word; }
.forms-overlay h3 { margin-bottom: 12px; }
.forms-detail-meta { display: flex; flex-wrap: wrap; gap: 12px 24px; margin: 0 0 20px; padding-bottom: 14px; border-bottom: 1px solid var(--color-rule); }
.forms-detail-meta dt { font-size: 13px; color: var(--color-muted); }
.forms-detail-meta dd { margin: 3px 0 0; overflow-wrap: anywhere; }
.admin-forms :deep(:is(button, [role='button'], [role='switch'], a):focus-visible), .forms-overlay :deep(:is(button, input, a):focus-visible) { outline: 2px solid var(--color-focus); outline-offset: 2px; }
@media (prefers-reduced-motion: reduce) {
  .admin-forms :deep(.el-skeleton.is-animated .el-skeleton__item), .forms-overlay :deep(.el-skeleton.is-animated .el-skeleton__item) { animation: none; }
}
</style>
