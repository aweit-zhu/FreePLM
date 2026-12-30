<script setup lang="ts">
import type { QTableColumn } from 'quasar'
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '@/api/client'
import type { DocumentRow, DocumentType, Option, Page } from '@/api/types'
import CheckoutCell from '@/components/CheckoutCell.vue'
import PageHeader from '@/components/PageHeader.vue'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { CHECKOUT_OPTIONS } from '@/components/versions'
import StateBadge from '@/pages/parts/StateBadge.vue'
import { STATES, revisionLabel, searchParts, toOptions } from '@/pages/parts/parts'
import { searchProducts } from '@/pages/products/kinds'
import { useAuthStore } from '@/stores/auth'
import { notifyError } from '@/utils/notify'
import DocumentDialog from './DocumentDialog.vue'
import { DOCUMENT_TYPES } from './documents'

const auth = useAuthStore()
const router = useRouter()
const rows = ref<DocumentRow[]>([])
const filter = reactive({
  keyword: '' as string | null,
  type: null as DocumentType | null,
  state: null as string | null,
  checkedOut: null as boolean | null,
})
const part = ref<Option | null>(null)
const product = ref<Option | null>(null)
const loading = ref(false)
const creating = ref(false)
const pagination = ref({ page: 1, rowsPerPage: 20, rowsNumber: 0 })
const stateOptions = Object.entries(STATES)
  .filter(([value]) => value !== 'SUPERSEDED')
  .map(([value, { label }]) => ({ value, label }))

const columns: QTableColumn<DocumentRow>[] = [
  { name: 'documentNumber', label: '文件編號', field: 'documentNumber', align: 'left' },
  { name: 'name', label: '名稱', field: 'name', align: 'left', style: 'white-space: normal; min-width: 200px' },
  { name: 'type', label: '類型', field: (r) => DOCUMENT_TYPES[r.type], align: 'left' },
  { name: 'rev', label: '最新版次', field: 'rev', align: 'left' },
  { name: 'currentRev', label: '現行版次', field: (r) => r.currentRev ?? '—', align: 'left' },
  { name: 'checkout', label: '出庫狀態', field: 'checkedOutByName', align: 'left' },
]

let latest = 0
async function load(page = 1, size = pagination.value.rowsPerPage) {
  const request = ++latest
  loading.value = true
  try {
    const query = { ...filter, partId: part.value?.value, productId: product.value?.value, page, size }
    const result = await api.get<Page<DocumentRow>>('/documents', query)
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
  <page-header title="文件" caption="圖面、規格書與測試報告。每份文件有自己的版次，可以關聯多個零件。">
    <q-btn v-if="auth.can('document.edit')" color="primary" icon="add" label="新增文件" @click="creating = true" />
  </page-header>
  <q-card flat bordered>
    <div class="row q-col-gutter-sm q-pa-md">
      <q-input
        v-model="filter.keyword"
        class="col-12 col-md-6"
        dense
        outlined
        clearable
        debounce="300"
        label="搜尋文件編號或名稱"
        @update:model-value="load()"
      />
      <q-select
        v-model="filter.type"
        class="col-6 col-md-3"
        dense
        outlined
        clearable
        emit-value
        map-options
        label="類型"
        :options="toOptions(DOCUMENT_TYPES)"
        @update:model-value="load()"
      />
      <q-select
        v-model="filter.state"
        class="col-6 col-md-3"
        dense
        outlined
        clearable
        emit-value
        map-options
        label="狀態"
        :options="stateOptions"
        @update:model-value="load()"
      />
      <remote-select
        v-model="part"
        class="col-12 col-sm-6 col-md-5"
        dense
        clearable
        label="關聯零件"
        :search="searchParts"
        @update:model-value="load()"
      />
      <remote-select
        v-model="product"
        class="col-6 col-sm-3 col-md-4"
        dense
        clearable
        label="零件的適用產品"
        :search="searchProducts"
        @update:model-value="load()"
      />
      <q-select
        v-model="filter.checkedOut"
        class="col-6 col-sm-3"
        dense
        outlined
        clearable
        emit-value
        map-options
        label="出庫狀態"
        :options="CHECKOUT_OPTIONS"
        @update:model-value="load()"
      />
    </div>
    <q-table
      v-model:pagination="pagination"
      flat
      :rows="rows"
      :columns="columns"
      row-key="id"
      :loading="loading"
      :rows-per-page-options="[20, 50, 100]"
      no-data-label="沒有符合條件的文件"
      @request="load($event.pagination.page, $event.pagination.rowsPerPage)"
    >
      <template #body-cell-documentNumber="{ row }">
        <q-td><router-link :to="`/documents/${row.id}`">{{ row.documentNumber }}</router-link></q-td>
      </template>
      <template #body-cell-rev="{ row }">
        <q-td>{{ revisionLabel(row) }} <state-badge class="q-ml-xs" :state="row.obsolete ? 'OBSOLETE' : row.state" /></q-td>
      </template>
      <template #body-cell-checkout="{ row }">
        <q-td><checkout-cell kind="DOCUMENT" :row="row" @done="router.push(`/documents/${row.id}`)" /></q-td>
      </template>
    </q-table>
  </q-card>
  <document-dialog v-if="creating" @close="creating = false" @saved="router.push(`/documents/${$event}`)" />
</template>
