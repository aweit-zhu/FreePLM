<script setup lang="ts">
import { ref } from 'vue'
import { api } from '@/api/client'
import type { EcnTask, EcnView, Option } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { searchPeople } from '@/pages/products/kinds'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'

/** 新增或編輯執行項目；task 為 null 時新增。 */
const props = defineProps<{ path: string; task: EcnTask | null }>()
const emit = defineEmits<{ close: []; saved: [ecn: EcnView] }>()

const description = ref(props.task?.description ?? '')
const assignee = ref<Option | null>(props.task ? { value: props.task.assigneeId, label: props.task.assigneeName } : null)
const dueDate = ref(props.task?.dueDate ?? '')
const errors = ref<Record<string, string>>({})
const busy = ref(false)

async function submit() {
  busy.value = true
  errors.value = {}
  const body = { description: description.value, assigneeId: assignee.value!.value, dueDate: dueDate.value }
  try {
    emit('saved', props.task ? await api.put<EcnView>(`${props.path}/${props.task.id}`, body) : await api.post<EcnView>(props.path, body))
    notifySuccess('已儲存')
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
    <q-card style="width: 520px; max-width: 95vw">
      <q-form @submit="submit">
        <q-card-section>
          <h2 class="text-h6 q-my-none">{{ task ? '編輯執行項目' : '新增執行項目' }}</h2>
        </q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <q-input
            v-model="description"
            outlined
            autogrow
            label="要做的事"
            maxlength="500"
            :error="!!errors.description"
            :error-message="errors.description"
          />
          <remote-select v-model="assignee" label="負責人" :search="searchPeople" :error="errors.assigneeId" />
          <q-input
            v-model="dueDate"
            outlined
            stack-label
            type="date"
            label="期限"
            :error="!!errors.dueDate"
            :error-message="errors.dueDate"
          />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="儲存" :loading="busy" :disable="!description.trim() || !assignee || !dueDate" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
