<script setup lang="ts">
import { ref } from 'vue'
import { api } from '@/api/client'
import type { ApprovalStep, ProgramResult } from '@/api/types'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'
import { RESULT_LABELS } from './approvals'

const props = defineProps<{ step: ApprovalStep }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const result = ref<ProgramResult | null>(null)
const reason = ref('')
const options = Object.entries(RESULT_LABELS).map(([value, label]) => ({ value, label }))

async function send() {
  await api.post(`/approval-steps/${props.step.id}/resolve`, { result: result.value, reason: reason.value })
  notifySuccess('已完成判定')
}
const errors = ref<Record<string, string>>({})
const busy = ref(false)

async function submit() {
  busy.value = true
  errors.value = {}
  try {
    await send()
    emit('saved')
    emit('close')
  } catch (e) {
    errors.value = fieldErrors(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <q-dialog model-value persistent @hide="emit('close')">
    <q-card style="width: 480px">
      <q-form @submit="submit">
        <q-card-section>
          <h2 class="text-h6 q-my-none">人工判定「{{ step.name }}」</h2>
          <p class="text-body2 text-grey-8 q-mt-xs q-mb-none">程式沒有得到可用的結果。確認實際情況後，由你代替程式決定。</p>
        </q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <q-select
            v-model="result"
            outlined
            emit-value
            map-options
            label="判定結果"
            :options="options"
            :error="!!errors.result"
            :error-message="errors.result"
          />
          <q-input
            v-model="reason"
            outlined
            type="textarea"
            autogrow
            label="原因"
            maxlength="500"
            :error="!!errors.reason"
            :error-message="errors.reason"
          />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="送出判定" :loading="busy" :disable="!result || !reason.trim()" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
