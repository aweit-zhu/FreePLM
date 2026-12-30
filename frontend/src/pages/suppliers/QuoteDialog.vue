<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { api } from '@/api/client'
import type { ManufacturerPart, Option, PartMpns, Quote } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'
import { searchCompanies } from './suppliers'

const props = defineProps<{ mpn: ManufacturerPart; quote: Quote | null }>()
const emit = defineEmits<{ close: []; saved: [result: PartMpns] }>()
const supplier = ref<Option | null>(props.quote ? { value: props.quote.supplierId, label: props.quote.supplierName } : null)
const form = reactive({
  unitPrice: props.quote?.unitPrice ?? '',
  currency: props.quote?.currency ?? 'TWD',
  minOrderQty: props.quote?.minOrderQty ?? '1',
  leadTimeDays: props.quote ? String(props.quote.leadTimeDays) : '',
  validFrom: props.quote?.validFrom ?? new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Taipei' }),
  validTo: props.quote?.validTo ?? '',
})
const errors = ref<Record<string, string>>({})
const busy = ref(false)
const complete = computed(() => !!supplier.value && !!form.unitPrice && !!form.currency && !!form.minOrderQty && !!form.leadTimeDays && !!form.validFrom)

const number = (v: string) => /^\d{1,12}(\.\d{1,6})?$/.test(v) || '請輸入數字，最多 6 位小數'

async function submit() {
  busy.value = true
  errors.value = {}
  const body = { ...form, currency: form.currency.trim().toUpperCase(), validTo: form.validTo || null, supplierId: supplier.value!.value }
  try {
    const result = props.quote
      ? await api.put<PartMpns>(`/supplier-quotes/${props.quote.id}`, { ...body, version: props.quote.version })
      : await api.post<PartMpns>(`/manufacturer-parts/${props.mpn.id}/quotes`, body)
    notifySuccess('已儲存')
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
    <q-card style="width: 520px; max-width: 95vw">
      <q-form @submit="submit">
        <q-card-section>
          <h2 class="text-h6 q-my-none">{{ quote ? '編輯報價' : '新增報價' }}</h2>
          <div class="text-body2 text-grey-8">{{ mpn.manufacturerName }} {{ mpn.mpn }}</div>
        </q-card-section>
        <q-card-section class="q-pt-none">
          <remote-select v-model="supplier" label="供應商" :search="searchCompanies('SUPPLIER')" :error="errors.supplierId" />
          <div class="row q-col-gutter-sm">
            <q-input
              v-model="form.unitPrice"
              class="col-8"
              outlined
              label="單價"
              inputmode="decimal"
              autocomplete="off"
              :rules="[number]"
              lazy-rules
              :error="errors.unitPrice ? true : undefined"
              :error-message="errors.unitPrice"
            />
            <q-input
              v-model="form.currency"
              class="col-4"
              outlined
              label="幣別"
              maxlength="3"
              :rules="[(v: string) => /^[A-Za-z]{3}$/.test(v) || '例如 TWD']"
              lazy-rules
            />
            <q-input v-model="form.minOrderQty" class="col-6" outlined label="最小訂購量" inputmode="decimal" :rules="[number]" lazy-rules />
            <q-input
              v-model="form.leadTimeDays"
              class="col-6"
              outlined
              label="交期"
              suffix="天"
              inputmode="numeric"
              :rules="[(v: string) => /^\d{1,4}$/.test(v) || '請輸入天數']"
              lazy-rules
            />
            <q-input v-model="form.validFrom" class="col-6" outlined stack-label type="date" label="開始日" />
            <q-input
              v-model="form.validTo"
              class="col-6"
              outlined
              stack-label
              type="date"
              label="結束日（可留空）"
              :error="!!errors.validTo"
              :error-message="errors.validTo"
            />
          </div>
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="儲存" :loading="busy" :disable="!complete" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
