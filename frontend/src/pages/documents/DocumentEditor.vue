<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import type { DocumentDetail } from '@/api/types'
import AttributeInputs from '@/components/AttributeInputs.vue'
import { isReleased, toOptions } from '@/pages/parts/parts'
import { toInputs, toSubmit } from '@/utils/attributes'
import { DOCUMENT_TYPES } from './documents'

/** 出庫者編輯文件的名稱、類型與自訂屬性；檔案上傳後立即儲存，不在這裡處理。 */
const props = defineProps<{ detail: DocumentDetail; errors: Record<string, string> }>()
const emit = defineEmits<{ change: [body: Record<string, unknown> | null] }>()
const form = reactive({ type: props.detail.content.type, name: props.detail.content.name })
const attributes = ref(toInputs(props.detail.content.attributes))

watch([form, attributes], () =>
  emit('change', form.name.trim() ? { ...form, attributes: toSubmit(props.detail.attributes, attributes.value) } : null),
)
</script>

<template>
  <div class="q-gutter-y-sm" style="max-width: 720px">
    <q-input
      v-model="form.name"
      outlined
      label="名稱"
      maxlength="200"
      autocomplete="off"
      :error="!form.name.trim() || !!errors.name"
      :error-message="errors.name ?? '請填寫名稱'"
    />
    <q-select
      v-model="form.type"
      outlined
      emit-value
      map-options
      label="類型"
      :options="toOptions(DOCUMENT_TYPES)"
      :disable="detail.revisions.some(isReleased)"
      :hint="detail.revisions.some(isReleased) ? '發行後不能變更類型' : undefined"
      :error="!!errors.type"
      :error-message="errors.type"
    />
    <attribute-inputs v-model="attributes" :fields="detail.attributes" :errors="errors" />
  </div>
</template>
