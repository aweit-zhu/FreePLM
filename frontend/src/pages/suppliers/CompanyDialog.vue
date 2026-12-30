<script setup lang="ts">
import { reactive, ref } from 'vue'
import { api } from '@/api/client'
import type { Company } from '@/api/types'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'

const props = defineProps<{ company: Company | null }>()
const emit = defineEmits<{ close: []; saved: [company: Company] }>()
const form = reactive({
  code: props.company?.code ?? '',
  name: props.company?.name ?? '',
  manufacturer: props.company?.manufacturer ?? true,
  supplier: props.company?.supplier ?? false,
  contact: props.company?.contact ?? '',
  active: props.company?.active ?? true,
})
const errors = ref<Record<string, string>>({})
const busy = ref(false)

async function submit() {
  busy.value = true
  errors.value = {}
  const { code, active, ...content } = form
  try {
    const saved = props.company
      ? await api.put<Company>(`/companies/${props.company.id}`, { ...content, active, version: props.company.version })
      : await api.post<Company>('/companies', { ...content, code })
    notifySuccess(props.company ? '已儲存' : '已建立廠商')
    emit('saved', saved)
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
          <h2 class="text-h6 q-my-none">{{ company ? '編輯廠商' : '新增廠商' }}</h2>
        </q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <q-input
            v-model="form.code"
            outlined
            label="代碼"
            maxlength="20"
            autocomplete="off"
            :readonly="!!company"
            :autofocus="!company"
            hint="英數字、點、底線或連字號，建立後不能修改"
            :error="!!errors.code"
            :error-message="errors.code"
          />
          <q-input v-model="form.name" outlined label="名稱" maxlength="200" :error="!!errors.name" :error-message="errors.name" />
          <div>
            <q-checkbox v-model="form.manufacturer" label="製造商" />
            <q-checkbox v-model="form.supplier" label="供應商" class="q-ml-md" />
            <div class="text-caption" :class="errors.manufacturer || errors.supplier ? 'text-negative' : 'text-grey-8'">
              {{ errors.manufacturer || errors.supplier || '製造商提供製造商料號，供應商提供報價，至少選擇一種' }}
            </div>
          </div>
          <q-input
            v-model="form.contact"
            outlined
            type="textarea"
            rows="3"
            label="聯絡資訊"
            maxlength="2000"
            :error="!!errors.contact"
            :error-message="errors.contact"
          />
          <template v-if="company">
            <q-toggle v-model="form.active" label="啟用" />
            <p v-if="!form.active" class="text-caption text-grey-8 q-mb-none">停用後不能再用於新的製造商料號與報價，既有的資料會保留。</p>
          </template>
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn
            color="primary"
            type="submit"
            :label="company ? '儲存' : '建立'"
            :loading="busy"
            :disable="!form.code.trim() || !form.name.trim() || (!form.manufacturer && !form.supplier)"
          />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
