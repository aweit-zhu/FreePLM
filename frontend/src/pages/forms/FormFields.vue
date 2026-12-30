<script setup lang="ts">
import type { FormField, FormValues, Option } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { REFERENCES, inputFields } from './forms'

/** 依單據設定產生的輸入欄位。內容以屬性代碼為鍵。 */
defineProps<{ fields: FormField[]; errors: Record<string, string> }>()
const model = defineModel<FormValues>({ required: true })

function set(key: string, value: string, text: string | null = value) {
  model.value = { ...model.value, [key]: { value, text } }
}
const setText = (key: string, value: unknown) => set(key, value === null ? '' : String(value))
const setOption = (key: string, option: Option | Option[] | null) =>
  option && !Array.isArray(option) ? set(key, String(option.value), option.label) : set(key, '')

function optionOf(key: string): Option | null {
  const current = model.value[key]
  return current?.value ? { value: Number(current.value), label: current.text ?? '（資料已刪除）' } : null
}

const labelOf = (f: FormField) =>
  f.label + { CREATE: '（必填）', SUBMIT: '（送簽前必填）', OPTIONAL: '' }[f.requiredAt]

function hintOf({ dataType, options: { min, max } }: FormField) {
  if (dataType !== 'NUMBER' || (min === null && max === null)) return undefined
  return min === null ? `不能大於 ${max}` : max === null ? `不能小於 ${min}` : `${min} 至 ${max}`
}
</script>

<template>
  <template v-for="f in inputFields(fields)" :key="f.key">
    <q-select
      v-if="f.dataType === 'SELECT'"
      :model-value="model[f.key]?.value || null"
      outlined
      clearable
      :label="labelOf(f)"
      :options="f.options.choices"
      :error="!!errors[`attributes.${f.key}`]"
      :error-message="errors[`attributes.${f.key}`]"
      @update:model-value="setText(f.key, $event)"
    />
    <remote-select
      v-else-if="REFERENCES[f.dataType]"
      :model-value="optionOf(f.key)"
      clearable
      :label="labelOf(f)"
      :search="REFERENCES[f.dataType]!.search"
      :error="errors[`attributes.${f.key}`]"
      @update:model-value="setOption(f.key, $event)"
    />
    <q-input
      v-else
      :model-value="model[f.key]?.value ?? ''"
      outlined
      :type="f.dataType === 'DATE' ? 'date' : f.dataType === 'LONG_TEXT' ? 'textarea' : 'text'"
      :autogrow="f.dataType === 'LONG_TEXT'"
      :stack-label="f.dataType === 'DATE'"
      :inputmode="f.dataType === 'NUMBER' ? 'decimal' : undefined"
      :label="labelOf(f)"
      :hint="hintOf(f)"
      :maxlength="f.options.maxLength ?? (f.dataType === 'LONG_TEXT' ? 10000 : 1000)"
      autocomplete="off"
      :error="!!errors[`attributes.${f.key}`]"
      :error-message="errors[`attributes.${f.key}`]"
      @update:model-value="setText(f.key, $event)"
    />
  </template>
</template>
