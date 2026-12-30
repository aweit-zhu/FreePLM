<script setup lang="ts">
import type { QTableColumn } from 'quasar'
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '@/api/client'
import type { BomRow, Page } from '@/api/types'
import CheckoutCell from '@/components/CheckoutCell.vue'
import PageHeader from '@/components/PageHeader.vue'
import { CHECKOUT_OPTIONS } from '@/components/versions'
import StateBadge from '@/pages/parts/StateBadge.vue'
import { STATES, revisionLabel } from '@/pages/parts/parts'
import { notifyError } from '@/utils/notify'

const router = useRouter()
const rows = ref<BomRow[]>([])
const filter = reactive({ keyword: '' as string | null, state: null as string | null, checkedOut: null as boolean | null })
const loading = ref(false)
const pagination = ref({ page: 1, rowsPerPage: 20, rowsNumber: 0 })
const stateOptions = Object.entries(STATES)
  .filter(([value]) => value !== 'SUPERSEDED')
  .map(([value, { label }]) => ({ value, label }))

const columns: QTableColumn<BomRow>[] = [
  { name: 'partNumber', label: '上層零件', field: 'partNumber', align: 'left' },
  { name: 'name', label: '名稱', field: 'name', align: 'left', style: 'white-space: normal' },
  { name: 'rev', label: '最新版次', field: 'rev', align: 'left' },
  { name: 'currentRev', label: '現行版次', field: (r) => r.currentRev ?? '—', align: 'left' },
  { name: 'checkout', label: '出庫狀態', field: 'checkedOutByName', align: 'left' },
]

let latest = 0
async function load(page = 1, size = pagination.value.rowsPerPage) {
  const request = ++latest
  loading.value = true
  try {
    const result = await api.get<Page<BomRow>>('/boms', { ...filter, page, size })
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
  <page-header title="BOM" caption="BOM 有自己的版次，與零件版次分開。新的 BOM 從自製零件的頁面建立。" />
  <q-card flat bordered>
    <div class="row q-col-gutter-sm q-pa-md">
      <q-input
        v-model="filter.keyword"
        class="col-12 col-sm-6"
        dense
        outlined
        clearable
        debounce="300"
        label="搜尋料號或名稱"
        @update:model-value="load()"
      />
      <q-select
        v-model="filter.state"
        class="col-6 col-sm-3"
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
      no-data-label="沒有符合條件的 BOM"
      @request="load($event.pagination.page, $event.pagination.rowsPerPage)"
    >
      <template #body-cell-partNumber="{ row }">
        <q-td><router-link :to="`/boms/${row.id}`">{{ row.partNumber }}</router-link></q-td>
      </template>
      <template #body-cell-rev="{ row }">
        <q-td>{{ revisionLabel(row) }} <state-badge class="q-ml-xs" :state="row.obsolete ? 'OBSOLETE' : row.state" /></q-td>
      </template>
      <template #body-cell-checkout="{ row }">
        <q-td><checkout-cell kind="BOM" :row="row" @done="router.push(`/boms/${row.id}`)" /></q-td>
      </template>
    </q-table>
  </q-card>
</template>
