<script setup lang="ts">
import { ref } from 'vue'
import { api } from '@/api/client'
import type { ManufacturerPart, Option, PartMpns } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'
import { searchCompanies } from './suppliers'

const props = defineProps<{ partId: number; mpn: ManufacturerPart | null }>()
const emit = defineEmits<{ close: []; saved: [result: PartMpns] }>()
const manufacturer = ref<Option | null>(
  props.mpn ? { value: props.mpn.manufacturerId, label: `${props.mpn.manufacturerCode} ${props.mpn.manufacturerName}` } : null,
)
const number = ref(props.mpn?.mpn ?? '')
const priority = ref(props.mpn ? String(props.mpn.priority) : '')
const errors = ref<Record<string, string>>({})
const busy = ref(false)
/** 品保處理過的料號只能調整優先順序。 */
const decided = props.mpn !== null && props.mpn.status !== 'EVALUATING'

async function submit() {
  busy.value = true
  errors.value = {}
  const body = { manufacturerId: manufacturer.value!.value, mpn: number.value, priority: priority.value || null }
  try {
    const result = props.mpn
      ? await api.put<PartMpns>(`/manufacturer-parts/${props.mpn.id}`, { ...body, version: props.mpn.version })
      : await api.post<PartMpns>(`/parts/${props.partId}/manufacturer-parts`, body)
    notifySuccess(props.mpn ? '已儲存' : '已新增，狀態為評估中')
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
    <q-card style="width: 480px; max-width: 95vw">
      <q-form @submit="submit">
        <q-card-section>
          <h2 class="text-h6 q-my-none">{{ mpn ? '編輯製造商料號' : '新增製造商料號' }}</h2>
        </q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <p v-if="decided" class="text-body2 text-grey-8">品保已經處理過這個料號，只能調整優先順序。要改用其他型號時，請另外新增。</p>
          <q-input v-if="decided" :model-value="manufacturer!.label" outlined readonly label="製造商" />
          <remote-select v-else v-model="manufacturer" label="製造商" :search="searchCompanies('MANUFACTURER')" :error="errors.manufacturerId" />
          <q-input
            v-model="number"
            outlined
            label="製造商料號"
            maxlength="100"
            autocomplete="off"
            :readonly="decided"
            :error="!!errors.mpn"
            :error-message="errors.mpn"
          />
          <q-input
            v-model="priority"
            outlined
            label="優先順序"
            inputmode="numeric"
            :hint="mpn ? '1～999，數字越小越優先' : '1～999，數字越小越優先；留空時排在最後'"
            :rules="[(v: string) => (!v && !mpn) || /^[1-9]\d{0,2}$/.test(v) || '請輸入 1～999 的整數']"
          />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="儲存" :loading="busy" :disable="!manufacturer || !number.trim()" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
