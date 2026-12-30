<script setup lang="ts">
import { ref } from 'vue'
import { api } from '@/api/client'
import type { PartDetail } from '@/api/types'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'
import PartForm from './PartForm.vue'

/** 新增零件。既有零件須先出庫，在零件頁編輯。 */
const emit = defineEmits<{ close: []; saved: [id: number] }>()
const body = ref<Record<string, unknown> | null>(null)
const errors = ref<Record<string, string>>({})
const busy = ref(false)

async function submit() {
  busy.value = true
  errors.value = {}
  try {
    const { part } = await api.post<PartDetail>('/parts', body.value)
    notifySuccess(`已建立 ${part.partNumber}`)
    emit('saved', part.id)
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
    <q-card style="width: 640px; max-width: 95vw">
      <q-form @submit="submit">
        <q-card-section><h2 class="text-h6 q-my-none">新增零件</h2></q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <part-form :errors="errors" @change="body = $event" />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="建立" :loading="busy" :disable="!body" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
