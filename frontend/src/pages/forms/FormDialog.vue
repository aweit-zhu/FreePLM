<script setup lang="ts">
import { computed, ref } from 'vue'
import { api } from '@/api/client'
import type { FormDetail, FormSummary, FormType, FormValues, Option } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { type Kind, searchProducts, searchProjects } from '@/pages/products/kinds'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'
import FormFields from './FormFields.vue'
import { toAttributes } from './forms'

/** 建立或編輯單據。建立時傳入可選擇的類型，編輯時傳入 detail。ecr 為 ECN 的來源，建立後一併納入。 */
const props = defineProps<{ detail?: FormDetail; types?: FormType[]; typeId?: number | null; ecr?: FormSummary }>()
const emit = defineEmits<{ close: []; saved: [id: number] }>()

const form = props.detail?.form
/** 階段審查單建立後不能更換產品或專案。 */
const fixedTeam = form?.typeCode === 'PR'
const creatable = (props.types ?? []).filter((t) => t.canCreate)
const typeId = ref(creatable.find((t) => t.id === props.typeId)?.id ?? (creatable.length === 1 ? creatable[0]!.id : null))
/** 預先填入的標題與團隊。 */
const source = form ?? props.ecr
const title = ref(source?.title ?? '')
const teamKind = ref<Kind>(source?.projectId ? 'PROJECT' : 'PRODUCT')
const team = ref<Option | null>(
  source ? { value: (source.productId ?? source.projectId)!, label: `${source.teamCode} ${source.teamName}` } : null,
)
const values = ref<FormValues>({ ...props.detail?.values })
const errors = ref<Record<string, string>>({})
const busy = ref(false)
const fields = computed(() => props.detail?.fields ?? creatable.find((t) => t.id === typeId.value)?.fields ?? [])

function changeType() {
  values.value = {}
  errors.value = {}
}

async function submit() {
  busy.value = true
  errors.value = {}
  const body = {
    title: title.value,
    productId: teamKind.value === 'PRODUCT' ? team.value?.value : null,
    projectId: teamKind.value === 'PROJECT' ? team.value?.value : null,
    attributes: toAttributes(fields.value, values.value),
  }
  try {
    if (props.ecr) {
      const { formId } = await api.post<{ formId: number }>('/ecns', { ...body, ecrId: props.ecr.id })
      notifySuccess(`已建立 ECN 並納入 ${props.ecr.formNumber}`)
      emit('saved', formId)
      emit('close')
      return
    }
    const saved = form
      ? await api.put<FormDetail>(`/forms/${form.id}`, { ...body, version: form.version })
      : await api.post<FormDetail>('/forms', { ...body, typeId: typeId.value })
    notifySuccess(form ? '已儲存' : `已建立 ${saved.form.formNumber}`)
    emit('saved', saved.form.id)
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
        <q-card-section>
          <h2 class="text-h6 q-my-none">{{ form ? `編輯 ${form.formNumber}` : ecr ? `由 ${ecr.formNumber} 建立 ECN` : '新增單據' }}</h2>
        </q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none scroll" style="max-height: 70vh">
          <q-select
            v-if="!form && !ecr"
            v-model="typeId"
            outlined
            emit-value
            map-options
            label="單據類型"
            hint="單據編號由系統產生"
            :options="creatable.map((t) => ({ value: t.id, label: t.name }))"
            :error="!!errors.typeId"
            :error-message="errors.typeId"
            @update:model-value="changeType"
          />
          <q-input
            v-model="title"
            outlined
            label="標題"
            maxlength="200"
            autocomplete="off"
            :error="!!errors.title"
            :error-message="errors.title"
          />
          <div v-if="!fixedTeam">
            <div class="text-body2 q-mb-xs">負責團隊</div>
            <q-option-group
              v-model="teamKind"
              inline
              :options="[
                { value: 'PRODUCT', label: '產品' },
                { value: 'PROJECT', label: '專案' },
              ]"
              @update:model-value="team = null"
            />
          </div>
          <remote-select
            v-if="!fixedTeam"
            :key="teamKind"
            v-model="team"
            :label="teamKind === 'PRODUCT' ? '負責的產品' : '負責的專案'"
            :search="teamKind === 'PRODUCT' ? searchProducts : searchProjects"
            :error="errors.team"
          />
          <form-fields :key="typeId ?? 0" v-model="values" :fields="fields" :errors="errors" />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn
            color="primary"
            type="submit"
            :label="form ? '儲存' : '建立'"
            :loading="busy"
            :disable="!title.trim() || !team || (!form && !typeId)"
          />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
