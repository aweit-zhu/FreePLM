<script setup lang="ts">
import { computed } from 'vue'
import type { Option, SearchField, SearchOperator } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { OPERATORS, type RuleDraft, fromOption, isDays, needsValue, ruleFor, searchReference, toOption } from './advanced'

/** 一個條件：欄位、比較方式與內容。 */
const props = defineProps<{ fields: SearchField[]; index: number; error?: string }>()
const emit = defineEmits<{ remove: [] }>()
const rule = defineModel<RuleDraft>({ required: true })

const field = computed(() => props.fields.find((f) => f.key === rule.value.field))
const fieldOptions = computed(() => props.fields.map((f) => ({ value: f.key, label: f.label })))
const operators = computed(() => (field.value ? Object.entries(OPERATORS[field.value.type]).map(([value, label]) => ({ value, label })) : []))
const days = computed(() => isDays(rule.value.operator))

const set = (change: Partial<RuleDraft>) => (rule.value = { ...rule.value, ...change })

/** 日期與天數的內容不能互用。 */
const setOperator = (operator: SearchOperator) =>
  set({ operator, ...(days.value === isDays(operator) ? {} : { value: '', label: '' }) })
</script>

<template>
  <div class="row q-col-gutter-sm items-start" role="group" :aria-label="`第 ${index + 1} 個條件`">
    <q-select
      class="col-12 col-sm-4"
      dense
      outlined
      emit-value
      map-options
      label="欄位"
      :model-value="rule.field"
      :options="fieldOptions"
      :display-value="field?.label ?? (rule.field ? '（已不能搜尋的欄位）' : '')"
      :error="!!error"
      :error-message="error"
      hide-bottom-space
      @update:model-value="rule = ruleFor(fields.find((f) => f.key === $event)!)"
    />
    <q-select
      v-if="field"
      class="col-12 col-sm-3"
      dense
      outlined
      emit-value
      map-options
      label="比較方式"
      :model-value="rule.operator"
      :options="operators"
      @update:model-value="setOperator"
    />
    <template v-if="field && needsValue(rule.operator)">
      <q-select
        v-if="field.type === 'CHOICE'"
        class="col"
        dense
        outlined
        emit-value
        map-options
        label="內容"
        :model-value="rule.value || null"
        :options="field.choices ?? []"
        @update:model-value="set({ value: $event })"
      />
      <remote-select
        v-else-if="field.reference"
        :key="field.key"
        class="col"
        dense
        hide-bottom-space
        label="內容"
        :model-value="toOption(rule)"
        :search="searchReference(field.reference)"
        @update:model-value="set(fromOption($event as Option | null))"
      />
      <q-input
        v-else
        class="col"
        dense
        outlined
        stack-label
        :label="days ? '天數' : '內容'"
        maxlength="200"
        autocomplete="off"
        :type="field.type === 'DATE' && !days ? 'date' : 'text'"
        :inputmode="days ? 'numeric' : field.type === 'NUMBER' ? 'decimal' : undefined"
        :suffix="days ? '天' : undefined"
        :model-value="rule.value"
        @update:model-value="set({ value: String($event ?? '') })"
      />
    </template>
    <div class="col-auto">
      <q-btn flat round dense icon="close" class="q-mt-xs" :aria-label="`移除第 ${index + 1} 個條件`" @click="emit('remove')" />
    </div>
  </div>
</template>
