<script setup lang="ts">
import type { AttributeField } from '@/api/types'

/** 自訂屬性的輸入欄位，用於零件、BOM 與文件。內容以屬性 id 為鍵，一律為文字。 */
defineProps<{ fields: AttributeField[]; errors?: Record<string, string> }>()
const model = defineModel<Record<string, string>>({ required: true })

const set = (id: number, value: unknown) => (model.value = { ...model.value, [id]: value === null ? '' : String(value) })
const labelOf = (f: AttributeField) => (f.required ? `${f.label}（送簽前必填）` : f.label)
</script>

<template>
  <template v-for="f in fields" :key="f.id">
    <template v-if="f.editable">
      <q-select
        v-if="f.dataType === 'SELECT'"
        :model-value="model[f.id] || null"
        outlined
        clearable
        :label="labelOf(f)"
        :options="f.options"
        :error="!!errors?.[`attributes.${f.id}`]"
        :error-message="errors?.[`attributes.${f.id}`]"
        @update:model-value="set(f.id, $event)"
      />
      <q-input
        v-else
        :model-value="model[f.id] ?? ''"
        outlined
        :type="f.dataType === 'DATE' ? 'date' : 'text'"
        :stack-label="f.dataType === 'DATE'"
        :inputmode="f.dataType === 'NUMBER' ? 'decimal' : undefined"
        :label="labelOf(f)"
        maxlength="1000"
        autocomplete="off"
        :error="!!errors?.[`attributes.${f.id}`]"
        :error-message="errors?.[`attributes.${f.id}`]"
        @update:model-value="set(f.id, $event)"
      />
    </template>
  </template>
</template>
