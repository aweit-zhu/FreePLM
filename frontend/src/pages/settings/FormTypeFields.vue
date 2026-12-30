<script setup lang="ts">
import type { FormFieldConfig, FormFieldType } from '@/api/types'
import { toOptions } from '@/pages/parts/parts'
import { moved } from './flows'
import { FIELD_TYPES, REQUIRED_AT, newField } from './formTypes'

/** 單據類型的屬性。 */
const fields = defineModel<FormFieldConfig[]>({ required: true })

const typeOptions = toOptions(FIELD_TYPES).filter((o) => o.value !== 'CORE')
/** 附件在建立單據後才能上傳。 */
const requiredOptions = (f: FormFieldConfig) =>
  toOptions(REQUIRED_AT).filter((o) => f.dataType !== 'ATTACHMENT' || o.value !== 'CREATE')

function changeType(f: FormFieldConfig, dataType: FormFieldType) {
  f.dataType = dataType
  f.options = { choices: [], maxLength: null, min: null, max: null }
  if (dataType === 'ATTACHMENT' && f.requiredAt === 'CREATE') f.requiredAt = 'SUBMIT'
}
const setChoices = (f: FormFieldConfig, text: string | number | null) =>
  (f.options.choices = String(text ?? '')
    .split('\n')
    .map((c) => c.trim())
    .filter(Boolean))
const toNumber = (v: string | number | null) => (v === null || v === '' || Number.isNaN(Number(v)) ? null : Number(v))
</script>

<template>
  <p v-if="!fields.length" class="text-body2 text-grey-8">
    還沒有屬性。每張單據都已經有標題、說明、申請人與負責團隊，這裡設定這種單據需要另外填寫的內容。
  </p>
  <q-card v-for="(f, i) in fields" :key="f.key ?? `new-${i}`" flat bordered class="q-mb-sm q-pa-sm">
    <div class="row q-col-gutter-sm items-start">
      <q-input
        v-model="f.label"
        class="col-12 col-md-4"
        dense
        outlined
        maxlength="100"
        autocomplete="off"
        :label="`第 ${i + 1} 個屬性的名稱`"
      />
      <q-select
        class="col-6 col-md-2"
        dense
        outlined
        emit-value
        map-options
        label="類型"
        :model-value="f.dataType"
        :options="f.locked ? toOptions(FIELD_TYPES) : typeOptions"
        :disable="f.locked"
        @update:model-value="changeType(f, $event)"
      />
      <q-select
        v-model="f.requiredAt"
        class="col-6 col-md-2"
        dense
        outlined
        emit-value
        map-options
        label="必填"
        :options="requiredOptions(f)"
        :disable="f.locked"
      />
      <div class="col">
        <q-checkbox v-if="f.dataType !== 'CORE' && f.dataType !== 'ATTACHMENT'" v-model="f.searchable" dense class="q-pt-sm" label="可搜尋" />
      </div>
      <div class="col-auto no-wrap">
        <q-btn flat dense round icon="arrow_upward" :aria-label="`上移 ${f.label}`" :disable="i === 0" @click="fields = moved(fields, i, i - 1)" />
        <q-btn
          flat
          dense
          round
          icon="arrow_downward"
          :aria-label="`下移 ${f.label}`"
          :disable="i === fields.length - 1"
          @click="fields = moved(fields, i, i + 1)"
        />
        <q-icon v-if="f.locked" name="lock" size="sm" color="grey-7" class="q-pa-xs" role="img" aria-label="內建屬性不能移除" />
        <q-btn v-else flat dense round icon="delete" color="negative" :aria-label="`刪除 ${f.label}`" @click="fields.splice(i, 1)" />
      </div>
    </div>
    <div v-if="!f.locked" class="row q-col-gutter-sm">
      <q-input
        v-if="f.dataType === 'SELECT'"
        class="col-12 col-md-6 q-mt-sm"
        dense
        outlined
        type="textarea"
        rows="3"
        label="選項（一行一個）"
        debounce="0"
        :model-value="f.options.choices.join('\n')"
        @change="setChoices(f, $event)"
      />
      <q-input
        v-else-if="f.dataType === 'TEXT' || f.dataType === 'LONG_TEXT'"
        class="col-6 col-md-3 q-mt-sm"
        dense
        outlined
        type="number"
        min="1"
        label="長度上限（選填）"
        :model-value="f.options.maxLength"
        @update:model-value="f.options.maxLength = toNumber($event)"
      />
      <template v-else-if="f.dataType === 'NUMBER'">
        <q-input
          class="col-6 col-md-3 q-mt-sm"
          dense
          outlined
          type="number"
          step="any"
          label="最小值（選填）"
          :model-value="f.options.min"
          @update:model-value="f.options.min = toNumber($event)"
        />
        <q-input
          class="col-6 col-md-3 q-mt-sm"
          dense
          outlined
          type="number"
          step="any"
          label="最大值（選填）"
          :model-value="f.options.max"
          @update:model-value="f.options.max = toNumber($event)"
        />
      </template>
    </div>
  </q-card>
  <q-btn flat no-caps color="primary" icon="add" label="新增屬性" :disable="fields.length >= 100" @click="fields.push(newField(fields))" />
</template>
