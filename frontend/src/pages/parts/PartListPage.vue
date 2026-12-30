<script setup lang="ts">
import type { QTableColumn } from 'quasar'
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '@/api/client'
import type { Category, Option, Page, PartRow, PartScope, PartSource } from '@/api/types'
import CheckoutCell from '@/components/CheckoutCell.vue'
import ExportButton from '@/components/ExportButton.vue'
import ImportDialog from '@/components/ImportDialog.vue'
import PageHeader from '@/components/PageHeader.vue'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { CHECKOUT_OPTIONS } from '@/components/versions'
import { searchProducts } from '@/pages/products/kinds'
import { useAuthStore } from '@/stores/auth'
import { notifyError } from '@/utils/notify'
import PartDialog from './PartDialog.vue'
import StateBadge from './StateBadge.vue'
import { SCOPES, SOURCES, STATES, categoryOptions, revisionLabel, selectedLabel, toOptions } from './parts'

const auth = useAuthStore()
const router = useRouter()
const rows = ref<PartRow[]>([])
const categories = ref<Category[]>([])
const filter = reactive({
  keyword: '' as string | null,
  categoryId: null as number | null,
  source: null as PartSource | null,
  scope: null as PartScope | null,
  state: null as string | null,
  checkedOut: null as boolean | null,
  includeShared: false,
})
const product = ref<Option | null>(null)
const loading = ref(false)
const creating = ref(false)
const importing = ref(false)
const pagination = ref({ page: 1, rowsPerPage: 20, rowsNumber: 0 })
const conditions = computed(() => ({ ...filter, productId: product.value?.value }))
const categoryList = computed(() => categoryOptions(categories.value))
// 已被取代的版次只出現在版次歷程
const stateOptions = Object.entries(STATES)
  .filter(([value]) => value !== 'SUPERSEDED')
  .map(([value, { label }]) => ({ value, label }))

const columns: QTableColumn<PartRow>[] = [
  { name: 'partNumber', label: '料號', field: 'partNumber', align: 'left' },
  { name: 'name', label: '名稱與規格', field: 'name', align: 'left', style: 'white-space: normal; min-width: 200px' },
  { name: 'category', label: '分類', field: 'categoryName', align: 'left' },
  { name: 'source', label: '來源', field: (r) => SOURCES[r.source], align: 'left' },
  { name: 'scope', label: '歸屬', field: (r) => (r.products ? `${r.products} 專用` : SCOPES[r.scope]), align: 'left' },
  { name: 'rev', label: '最新版次', field: 'rev', align: 'left' },
  { name: 'currentRev', label: '現行版次', field: (r) => r.currentRev ?? '—', align: 'left' },
  { name: 'checkout', label: '出庫狀態', field: 'checkedOutByName', align: 'left' },
]

let latest = 0
async function load(page = 1, size = pagination.value.rowsPerPage) {
  const request = ++latest
  loading.value = true
  try {
    const result = await api.get<Page<PartRow>>('/parts', { ...conditions.value, page, size })
    if (request !== latest) return
    rows.value = result.items
    pagination.value = { page: result.page, rowsPerPage: result.size, rowsNumber: result.total }
  } catch (e) {
    notifyError(e)
  } finally {
    if (request === latest) loading.value = false
  }
}

onMounted(async () => {
  void load()
  try {
    categories.value = await api.get<Category[]>('/part-categories')
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <page-header title="零件" caption="共用零件任何產品都能使用；專用零件只能用於指定的產品。">
    <div class="q-gutter-sm">
      <export-button path="/parts/export" :query="conditions" name="零件清單" :disable="!rows.length" />
      <template v-if="auth.can('part.edit')">
        <q-btn outline color="primary" icon="upload_file" label="匯入" @click="importing = true" />
        <q-btn color="primary" icon="add" label="新增零件" @click="creating = true" />
      </template>
    </div>
  </page-header>
  <q-card flat bordered>
    <div class="row q-col-gutter-sm q-pa-md">
      <q-input
        v-model="filter.keyword"
        class="col-12 col-sm-6 col-md-4"
        dense
        outlined
        clearable
        debounce="300"
        label="搜尋料號、名稱或規格"
        @update:model-value="load()"
      />
      <q-select
        v-model="filter.categoryId"
        class="col-12 col-sm-6 col-md-4"
        dense
        outlined
        clearable
        emit-value
        map-options
        label="分類（含下層）"
        :options="categoryList"
        :display-value="selectedLabel(categoryList, filter.categoryId)"
        @update:model-value="load()"
      />
      <remote-select
        v-model="product"
        class="col-12 col-sm-6 col-md-4"
        hide-bottom-space
        dense
        clearable
        label="適用產品"
        :search="searchProducts"
        @update:model-value="load()"
      />
      <q-select
        v-model="filter.source"
        class="col-6 col-sm-4 col-md-2"
        dense
        outlined
        clearable
        emit-value
        map-options
        label="來源"
        :options="toOptions(SOURCES)"
        @update:model-value="load()"
      />
      <q-select
        v-model="filter.scope"
        class="col-6 col-sm-4 col-md-2"
        dense
        outlined
        clearable
        emit-value
        map-options
        label="歸屬"
        :options="toOptions(SCOPES)"
        @update:model-value="load()"
      />
      <q-select
        v-model="filter.state"
        class="col-6 col-sm-4 col-md-2"
        dense
        outlined
        clearable
        emit-value
        map-options
        label="狀態"
        :options="stateOptions"
        @update:model-value="load()"
      />
      <q-select
        v-model="filter.checkedOut"
        class="col-6 col-sm-4 col-md-2"
        dense
        outlined
        clearable
        emit-value
        map-options
        label="出庫狀態"
        :options="CHECKOUT_OPTIONS"
        @update:model-value="load()"
      />
      <q-checkbox
        v-if="product"
        v-model="filter.includeShared"
        class="col-12 col-sm-8 col-md-4"
        label="一併列出 BOM 使用的共用零件"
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
      no-data-label="沒有符合條件的零件"
      @request="load($event.pagination.page, $event.pagination.rowsPerPage)"
    >
      <template #body-cell-partNumber="{ row }">
        <q-td><router-link :to="`/parts/${row.id}`">{{ row.partNumber }}</router-link></q-td>
      </template>
      <template #body-cell-name="{ row }">
        <q-td>
          {{ row.name }}
          <div class="text-caption text-grey-8">{{ row.specification }}</div>
        </q-td>
      </template>
      <template #body-cell-rev="{ row }">
        <q-td>
          <span>{{ revisionLabel(row) }}</span>
          <state-badge class="q-ml-xs" :state="row.obsolete ? 'OBSOLETE' : row.state" />
        </q-td>
      </template>
      <template #body-cell-checkout="{ row }">
        <q-td><checkout-cell kind="PART" :row="row" @done="router.push(`/parts/${row.id}`)" /></q-td>
      </template>
    </q-table>
  </q-card>
  <import-dialog v-if="importing" kind="PART" path="/parts/import" @close="importing = false" @done="load()" />
  <part-dialog v-if="creating" @close="creating = false" @saved="router.push(`/parts/${$event}`)" />
</template>
