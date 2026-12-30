<script setup lang="ts">
import type { QTableColumn } from 'quasar'
import { onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { FormRow, Page } from '@/api/types'
import FormStateBadge from '@/pages/forms/FormStateBadge.vue'
import { formatTime } from '@/utils/audit'
import { notifyError } from '@/utils/notify'
import type { Kind } from './kinds'

/** 產品負責或受影響的單據；專案包含對應產品的單據。預設只列出進行中的單據。 */
const props = defineProps<{ kind: Kind; id: number }>()
const rows = ref<FormRow[]>([])
const open = ref(true)
const loading = ref(false)
const pagination = ref({ page: 1, rowsPerPage: 20, rowsNumber: 0 })

const product = props.kind === 'PRODUCT'
const relation = ({ form }: FormRow) =>
  (product ? form.productId : form.projectId) === props.id ? '負責' : product ? '受影響' : '對應產品'

const columns: QTableColumn<FormRow>[] = [
  { name: 'formNumber', label: '單據編號', field: (r) => r.form.formNumber, align: 'left' },
  { name: 'title', label: '標題', field: (r) => r.form.title, align: 'left', style: 'white-space: normal; min-width: 200px' },
  { name: 'type', label: '類型', field: (r) => r.form.typeName, align: 'left' },
  { name: 'relation', label: '關係', field: relation, align: 'left' },
  { name: 'state', label: '狀態', field: (r) => r.form.stateLabel, align: 'left' },
  { name: 'owner', label: '申請人', field: (r) => r.form.ownerName, align: 'left' },
  { name: 'updatedAt', label: '更新時間', field: (r) => formatTime(r.form.updatedAt), align: 'left' },
]

let latest = 0
async function load(page = 1, size = pagination.value.rowsPerPage) {
  const request = ++latest
  loading.value = true
  try {
    const result = await api.get<Page<FormRow>>('/forms', {
      [product ? 'relatedProductId' : 'relatedProjectId']: props.id,
      open: open.value || undefined,
      page,
      size,
    })
    if (request !== latest) return
    rows.value = result.items
    pagination.value = { page: result.page, rowsPerPage: result.size, rowsNumber: result.total }
  } catch (e) {
    notifyError(e)
  } finally {
    if (request === latest) loading.value = false
  }
}

onMounted(() => load())
</script>

<template>
  <div class="row items-center q-gutter-sm q-mb-sm">
    <span class="col text-body2 text-grey-8">
      {{ product ? '由這個產品負責，或影響這個產品的單據。' : '由這個專案負責，以及對應產品負責或受影響的單據。' }}
    </span>
    <q-btn-toggle
      v-model="open"
      no-caps
      unelevated
      toggle-color="primary"
      color="grey-3"
      text-color="grey-9"
      :options="[
        { label: '進行中', value: true },
        { label: '全部', value: false },
      ]"
      @update:model-value="load()"
    />
  </div>
  <q-table
    v-model:pagination="pagination"
    flat
    bordered
    :rows="rows"
    :columns="columns"
    :row-key="(r: FormRow) => r.form.id"
    :loading="loading"
    :rows-per-page-options="[20, 50, 100]"
    :no-data-label="open ? '沒有進行中的單據' : '還沒有單據'"
    @request="load($event.pagination.page, $event.pagination.rowsPerPage)"
  >
    <template #body-cell-formNumber="{ row }">
      <q-td><router-link :to="`/forms/${row.form.id}`">{{ row.form.formNumber }}</router-link></q-td>
    </template>
    <template #body-cell-state="{ row }">
      <q-td><form-state-badge :category="row.form.category" :label="row.form.stateLabel" /></q-td>
    </template>
  </q-table>
</template>
