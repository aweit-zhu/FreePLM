<script setup lang="ts">
import { reactive, ref } from 'vue'
import { api } from '@/api/client'
import type { DocumentDetail, DocumentType } from '@/api/types'
import { toOptions } from '@/pages/parts/parts'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'
import { DOCUMENT_TYPES } from './documents'

const emit = defineEmits<{ close: []; saved: [id: number] }>()
const form = reactive({ type: 'DRAWING' as DocumentType, name: '' })
const errors = ref<Record<string, string>>({})
const busy = ref(false)

async function submit() {
  busy.value = true
  errors.value = {}
  try {
    const { document } = await api.post<DocumentDetail>('/documents', form)
    notifySuccess(`已建立 ${document.documentNumber}，出庫後可以上傳檔案`)
    emit('saved', document.id)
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
        <q-card-section><h2 class="text-h6 q-my-none">新增文件</h2></q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <q-select v-model="form.type" outlined emit-value map-options label="類型" :options="toOptions(DOCUMENT_TYPES)" />
          <q-input
            v-model="form.name"
            outlined
            autofocus
            label="名稱"
            hint="文件編號由系統產生"
            maxlength="200"
            autocomplete="off"
            :error="!!errors.name"
            :error-message="errors.name"
          />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="建立" :loading="busy" :disable="!form.name.trim()" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
