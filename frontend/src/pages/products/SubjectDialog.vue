<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { ApiError, api } from '@/api/client'
import type { Option, SubjectDetail } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { notifyError, notifySuccess } from '@/utils/notify'
import { type Kind, KINDS, searchPeople, searchProducts } from './kinds'

const props = defineProps<{ kind: Kind; detail: SubjectDetail | null }>()
const emit = defineEmits<{ close: []; saved: [id: number] }>()

const config = KINDS[props.kind]
const isProject = props.kind === 'PROJECT'
const { product, project } = props.detail ?? {}
const current = product ?? project
const form = reactive({
  code: current?.code ?? '',
  name: current?.name ?? '',
  description: product?.description ?? '',
  startDate: project?.startDate ?? '',
  endDate: project?.endDate ?? '',
})
const products = ref<Option[]>(props.detail?.products?.map((p) => ({ value: p.id, label: `${p.code} ${p.name}` })) ?? [])
const manager = ref<Option | null>(null)
const errors = ref<Record<string, string>>({})
const busy = ref(false)
const complete = computed(
  () =>
    !!form.code.trim() &&
    !!form.name.trim() &&
    (!!current || !!manager.value) &&
    (!isProject || (!!form.startDate && !!form.endDate && products.value.length > 0)),
)

async function submit() {
  busy.value = true
  errors.value = {}
  try {
    const { code, name, description, startDate, endDate } = form
    const fields = isProject ? { name, startDate, endDate, productIds: products.value.map((p) => p.value) } : { name, description }
    const saved = current
      ? await api.put<SubjectDetail>(`${config.path}/${current.id}`, { ...fields, version: current.version })
      : await api.post<SubjectDetail>(config.path, { ...fields, code, managerId: manager.value?.value })
    notifySuccess(current ? '已儲存' : `已建立${config.label}`)
    emit('saved', (saved.product ?? saved.project)!.id)
    emit('close')
  } catch (e) {
    if (e instanceof ApiError && e.errors.length) {
      errors.value = Object.fromEntries(e.errors.map((x) => [x.field, x.message]))
    } else notifyError(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <q-dialog model-value persistent @hide="emit('close')">
    <q-card style="width: 560px">
      <q-form @submit="submit">
        <q-card-section>
          <h2 class="text-h6 q-my-none">{{ current ? '編輯' : '新增' }}{{ config.label }}</h2>
        </q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <q-input
            v-model="form.code"
            outlined
            label="代碼"
            maxlength="40"
            autocomplete="off"
            :readonly="!!current"
            :autofocus="!current"
            hint="英數字、點、底線或連字號，建立後不能修改"
            :error="!!errors.code"
            :error-message="errors.code"
          />
          <q-input v-model="form.name" outlined label="名稱" maxlength="200" :error="!!errors.name" :error-message="errors.name" />
          <template v-if="isProject">
            <remote-select
              v-model="products"
              multiple
              label="對應產品"
              :search="searchProducts"
              :error="errors.productIds"
            />
            <div class="row q-col-gutter-sm">
              <q-input v-model="form.startDate" class="col-6" outlined type="date" stack-label label="開始日期" />
              <q-input
                v-model="form.endDate"
                class="col-6"
                outlined
                type="date"
                stack-label
                label="結束日期"
                :error="!!errors.endDate"
                :error-message="errors.endDate"
              />
            </div>
          </template>
          <q-input v-else v-model="form.description" outlined type="textarea" rows="3" label="說明" maxlength="5000" />
          <remote-select
            v-if="!current"
            v-model="manager"
            :label="config.manager"
            :search="searchPeople"
            :error="errors.managerId"
          />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" :label="current ? '儲存' : '建立'" :loading="busy" :disable="!complete" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
