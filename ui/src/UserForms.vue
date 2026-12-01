<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { ArrowLeft, Tickets } from '@element-plus/icons-vue'
import { isAxiosError } from 'axios'
import FormFields from './FormFields.vue'
import { formsApi, type Answers, type FormSummary, type PublishedForm } from './formsApi'

const props = defineProps<{ formId: number | null }>()
const emit = defineEmits<{ select: [id: number | null] }>()
const summaries = ref<FormSummary[]>([])
const current = ref<PublishedForm | null>(null)
const answers = ref<Answers>({})
const busy = ref(false)
const submitting = ref(false)
const errorText = ref('')
const submitted = ref(false)
const reloadNeeded = ref(false)
let revision = 0

function errorMessage(error: unknown, fallback: string) {
  return isAxiosError(error) ? error.response?.data?.error?.message ?? fallback : fallback
}

async function load(id: number | null) {
  const request = ++revision
  current.value = null
  answers.value = {}
  submitted.value = false
  reloadNeeded.value = false
  errorText.value = ''
  busy.value = true
  submitting.value = false
  try {
    if (id === null) {
      const { data } = await formsApi.list()
      if (request === revision) summaries.value = data
    } else {
      const { data } = await formsApi.detail(id)
      if (request === revision) current.value = data
    }
  } catch (error) {
    if (request === revision) errorText.value = isAxiosError(error) && error.response?.status === 404
      ? '此表单未发布、已停止收集，或链接无效。'
      : errorMessage(error, '加载表单失败，请重试。')
  } finally {
    if (request === revision) busy.value = false
  }
}

async function submit() {
  const form = current.value
  if (!form || form.publishedVersion === null || (form.onePerUser && form.alreadySubmitted) || submitting.value || reloadNeeded.value) return
  const missing = form.fields.find(field => {
    const value = answers.value[field.id]
    return field.type === 'CHECKBOX' && field.required && (!Array.isArray(value) || !value.length)
  })
  if (missing) {
    errorText.value = `请选择：${missing.label}`
    return
  }
  const request = revision
  errorText.value = ''
  submitting.value = true
  try {
    await formsApi.submit(form.id, form.publishedVersion, answers.value)
    if (request === revision) {
      submitted.value = true
      answers.value = {}
      if (form.onePerUser) form.alreadySubmitted = true
    }
  } catch (error) {
    if (request !== revision) return
    const status = isAxiosError(error) ? error.response?.status : undefined
    reloadNeeded.value = status === 409 || status === 404
    errorText.value = errorMessage(error, '提交失败，请重试。')
  } finally {
    if (request === revision) submitting.value = false
  }
}

watch(() => props.formId, id => { void load(id) }, { immediate: true })
onBeforeUnmount(() => { revision++ })
</script>

<template>
  <section class="user-page forms-portal" aria-label="用户表单" :aria-busy="busy">
    <el-button v-if="formId !== null" text :icon="ArrowLeft" class="forms-back" @click="emit('select', null)">返回表单列表</el-button>
    <header v-if="formId === null" class="forms-portal-head">
      <h2>待填写表单</h2>
      <p>在这里填写管理员发布的表单。你的答案不会向其他用户公开。</p>
    </header>
    <p v-if="busy" class="forms-state" role="status">正在加载表单…</p>
    <div v-else-if="!current && errorText" class="forms-state">
      <el-alert :title="errorText" type="error" :closable="false" show-icon />
      <el-button class="forms-retry" @click="load(formId)">重新加载</el-button>
    </div>
    <template v-else-if="formId === null">
      <ul v-if="summaries.length" class="forms-list">
        <li v-for="item in summaries" :key="item.id">
          <Tickets class="forms-row-icon" aria-hidden="true" />
          <div class="forms-row-copy"><h3>{{ item.title }}</h3><p v-if="item.description">{{ item.description }}</p></div>
          <el-button :aria-label="`填写：${item.title}`" @click="emit('select', item.id)">打开表单</el-button>
        </li>
      </ul>
      <el-empty v-else description="暂时没有开放填写的表单" />
    </template>
    <article v-else-if="current" class="forms-sheet">
      <header class="forms-portal-head">
        <h2>{{ current.title }}</h2>
        <p v-if="current.description" class="forms-description">{{ current.description }}</p>
        <p v-if="current.onePerUser">此表单每个账号只能提交一次。</p>
      </header>
      <div v-if="submitted || (current.onePerUser && current.alreadySubmitted)" class="forms-result" role="status">
        <el-alert :title="submitted ? '提交成功' : '你已填写过此表单'" type="success" :closable="false" show-icon />
        <el-button v-if="submitted && !current.onePerUser" @click="load(formId)">再填一份</el-button>
        <el-button v-else @click="emit('select', null)">返回列表</el-button>
      </div>
      <form v-else class="forms-entry" @submit.prevent="submit">
        <fieldset class="forms-inputs" :disabled="submitting">
          <FormFields v-model="answers" :fields="current.fields" />
        </fieldset>
        <el-alert v-if="errorText" :title="errorText" type="error" :closable="false" show-icon />
        <footer class="forms-submit">
          <el-button v-if="reloadNeeded" @click="load(formId)">加载最新表单</el-button>
          <el-button v-else type="primary" native-type="submit" :loading="submitting">提交答案</el-button>
        </footer>
      </form>
    </article>
  </section>
</template>

<style scoped>
/* Hallmark: existing AiNexus console, quiet centered form sheet. */
/* Use a ruled list and a single consistent reading measure. */
.forms-portal { max-width: 960px; width: 100%; margin-inline: auto; box-sizing: border-box; }
.forms-portal-head { margin: 0 0 22px; }
.forms-portal-head h2 { margin: 0 0 7px; font-size: clamp(1.4rem, 2.6vw, 1.95rem); overflow-wrap: anywhere; min-width: 0; }
.forms-portal-head p, .forms-row-copy p, .forms-state { color: var(--el-text-color-secondary); margin: 4px 0 0; line-height: 1.6; }
.forms-description, .forms-row-copy { white-space: pre-wrap; overflow-wrap: anywhere; }
.forms-back { margin: 0 0 12px; }
.forms-list { list-style: none; padding: 0; margin: 0; border-top: 1px solid var(--el-border-color); }
.forms-list li { display: grid; grid-template-columns: 24px minmax(0, 1fr) auto; gap: 14px; align-items: center; padding: 14px 4px; border-bottom: 1px solid var(--el-border-color); }
.forms-row-icon { width: 19px; color: var(--el-color-primary); }
.forms-row-copy h3 { margin: 0; font-size: 1rem; }
.forms-sheet { max-width: 700px; margin-inline: auto; padding: clamp(15px, 3vw, 32px); border: 1px solid var(--el-border-color); border-radius: 14px; background: var(--el-bg-color); }
.forms-entry { display: grid; gap: 18px; }
.forms-inputs { margin: 0; padding: 0; border: 0; min-width: 0; }
.forms-submit { padding-top: 14px; border-top: 1px solid var(--el-border-color); }
.forms-result { display: grid; justify-items: start; gap: 14px; }
.forms-retry { margin-top: 12px; }
.forms-portal :deep(button:focus-visible) { outline: 2px solid var(--el-color-primary); outline-offset: 2px; }
@media (max-width: 540px) {
  .forms-list li { grid-template-columns: 20px minmax(0, 1fr); gap: 8px; }
  .forms-list li > button { grid-column: 2; justify-self: start; }
}
</style>
