<script setup lang="ts">
import { ref } from 'vue'
import { api } from '@/api/client'
import type { ApprovalTask, Option } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { searchPeople } from '@/pages/products/kinds'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'

const props = defineProps<{ task: ApprovalTask }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const person = ref<Option | null>(null)
const reason = ref('')

async function send() {
  await api.post(`/approval-tasks/${props.task.id}/reassign`, { userId: person.value!.value, reason: reason.value })
  notifySuccess(`已改派給 ${person.value!.label}`)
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
          <h2 class="text-h6 q-my-none">改派簽核人</h2>
          <p class="text-body2 text-grey-8 q-mt-xs q-mb-none">目前的簽核人是 {{ task.assigneeName }}。原因會顯示在簽核歷程。</p>
        </q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <remote-select v-model="person" label="新簽核人" :search="searchPeople" :error="errors.userId" />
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
          <q-btn color="primary" type="submit" label="改派" :loading="busy" :disable="!person || !reason.trim()" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
