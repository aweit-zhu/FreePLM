<script setup lang="ts">
import { ref } from 'vue'
import { api } from '@/api/client'
import type { ManufacturerPart, PartMpns } from '@/api/types'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'

/** 品保核准或停用製造商料號。 */
const props = defineProps<{ mpn: ManufacturerPart; status: 'APPROVED' | 'DISABLED' }>()
const emit = defineEmits<{ close: []; saved: [result: PartMpns] }>()
const reason = ref('')
const errors = ref<Record<string, string>>({})
const busy = ref(false)
const action = props.status === 'APPROVED' ? '核准' : '停用'

async function submit() {
  busy.value = true
  errors.value = {}
  try {
    const body = { status: props.status, reason: reason.value, version: props.mpn.version }
    const result = await api.put<PartMpns>(`/manufacturer-parts/${props.mpn.id}/status`, body)
    notifySuccess(`已${action}`)
    emit('saved', result)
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
    <q-card style="width: 460px; max-width: 95vw">
      <q-form @submit="submit">
        <q-card-section>
          <h2 class="text-h6 q-my-none">{{ action }} {{ mpn.manufacturerName }} {{ mpn.mpn }}</h2>
        </q-card-section>
        <q-card-section class="q-pt-none">
          <q-input
            v-model="reason"
            outlined
            autofocus
            type="textarea"
            rows="3"
            maxlength="500"
            label="原因"
            hint="例如驗證報告編號，會記錄在零件的異動歷程"
            :error="!!errors.reason"
            :error-message="errors.reason"
          />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn :color="status === 'APPROVED' ? 'positive' : 'negative'" type="submit" :label="action" :loading="busy" :disable="!reason.trim()" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
