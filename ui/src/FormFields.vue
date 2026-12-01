<script setup lang="ts">
import { useId } from 'vue'
import type { Answers, FormField } from './formsApi'

defineProps<{ fields: FormField[]; readonly?: boolean }>()
const model = defineModel<Answers>({ required: true })
const prefix = useId()

function setValue(id: string, value: Answers[string] | undefined) {
  const next = { ...model.value }
  if (value === undefined || value === '' || (Array.isArray(value) && !value.length)) delete next[id]
  else next[id] = value
  model.value = next
}
function onText(field: FormField, event: Event) {
  setValue(field.id, (event.target as HTMLInputElement).value)
}
function onNumber(id: string, event: Event) {
  const value = (event.target as HTMLInputElement).valueAsNumber
  setValue(id, Number.isFinite(value) ? value : undefined)
}
function setChoice(id: string, option: string, checked: boolean) {
  const current = model.value[id]
  const choices = Array.isArray(current) ? current : []
  setValue(id, checked ? [...choices, option] : choices.filter(value => value !== option))
}
function hasChoice(id: string, option: string) {
  const value = model.value[id]
  return Array.isArray(value) && value.includes(option)
}
function display(value: Answers[string] | undefined) {
  return Array.isArray(value) ? value.join('、') || '未填写' : value ?? '未填写'
}
</script>

<template>
  <div class="form-fields">
    <template v-for="field in fields" :key="field.id">
      <h3 v-if="field.type === 'HEADING'" class="field-heading">{{ field.label }}</h3>
      <p v-else-if="field.type === 'NOTE'" class="field-note">{{ field.label }}</p>
      <hr v-else-if="field.type === 'DIVIDER'" class="field-divider" />
      <dl v-else-if="readonly" class="field-detail">
        <dt>{{ field.label }}</dt><dd>{{ display(model[field.id]) }}</dd>
      </dl>
      <fieldset v-else-if="field.type === 'RADIO' || field.type === 'CHECKBOX'" class="field-group">
        <legend>{{ field.label }} <span v-if="field.required" class="field-required">必填</span></legend>
        <label v-for="option in field.options" :key="option" class="field-choice">
          <input v-if="field.type === 'RADIO'" type="radio" :name="`${prefix}-${field.id}`" :required="field.required"
            :checked="model[field.id] === option" @change="setValue(field.id, option)" />
          <input v-else type="checkbox" :checked="hasChoice(field.id, option)"
            @change="setChoice(field.id, option, ($event.target as HTMLInputElement).checked)" />
          <span>{{ option }}</span>
        </label>
      </fieldset>
      <div v-else class="field-group">
        <label :for="`${prefix}-${field.id}`">{{ field.label }} <span v-if="field.required" class="field-required">必填</span></label>
        <textarea v-if="field.type === 'TEXTAREA'" :id="`${prefix}-${field.id}`" rows="4" :required="field.required"
          :value="model[field.id] ?? ''" :minlength="field.min ?? undefined" :maxlength="field.max ?? 4000" @input="onText(field, $event)" />
        <select v-else-if="field.type === 'SELECT'" :id="`${prefix}-${field.id}`" :value="model[field.id] ?? ''"
          :required="field.required" @change="onText(field, $event)">
          <option value="">请选择</option><option v-for="option in field.options" :key="option" :value="option">{{ option }}</option>
        </select>
        <input v-else-if="field.type === 'NUMBER'" :id="`${prefix}-${field.id}`" type="number" step="any"
          :value="model[field.id] ?? ''" :min="field.min ?? undefined" :max="field.max ?? undefined" :required="field.required" @input="onNumber(field.id, $event)" />
        <input v-else :id="`${prefix}-${field.id}`" :type="field.type === 'DATE' ? 'date' : 'text'"
          :value="model[field.id] ?? ''" :required="field.required" :minlength="field.type === 'TEXT' ? field.min ?? undefined : undefined"
          :maxlength="field.type === 'TEXT' ? field.max ?? 4000 : undefined" @input="onText(field, $event)" />
      </div>
    </template>
  </div>
</template>

<style scoped>
/* Hallmark: existing AiNexus console, restrained form sheet. */
/* Keep the question text prominent and group choices without nested surfaces. */
.form-fields { display: grid; gap: 20px; min-width: 0; }
.field-heading, .field-note, .field-detail { margin: 0; white-space: pre-wrap; overflow-wrap: anywhere; }
.field-heading { font-size: 1.15rem; }
.field-note, .field-detail dd { color: var(--el-text-color-regular); }
.field-divider { border: 0; border-top: 1px solid var(--el-border-color); width: 100%; margin: 2px 0; }
.field-group { display: grid; gap: 8px; border: 0; margin: 0; padding: 0; min-width: 0; }
.field-group > label:first-child, .field-group legend, .field-detail dt { font-weight: 650; overflow-wrap: anywhere; }
.field-group legend { margin-bottom: 8px; padding: 0; }
.field-required { margin-inline-start: 5px; color: var(--el-color-danger); font-size: .75rem; font-weight: 500; }
.field-group > input, .field-group > select, .field-group > textarea {
  width: 100%; min-width: 0; min-height: 38px; padding: 8px 11px; box-sizing: border-box; font: inherit;
  border: 1px solid var(--el-border-color); border-radius: 7px; background: var(--el-bg-color); color: var(--el-text-color-primary);
}
.field-group > textarea { resize: vertical; }
.field-group :is(input, select, textarea):focus-visible { outline: 2px solid var(--el-color-primary); outline-offset: 2px; }
.field-choice { display: flex; align-items: baseline; gap: 8px; width: fit-content; max-width: 100%; cursor: pointer; overflow-wrap: anywhere; }
.field-choice > input { margin: 0; accent-color: var(--el-color-primary); }
.field-detail dd { margin: 5px 0 0; }
</style>
