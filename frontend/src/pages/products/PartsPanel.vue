<script setup lang="ts">
import type { QTableColumn } from 'quasar'
import { onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { Page, PartRow, PartScope } from '@/api/types'
import StateBadge from '@/pages/parts/StateBadge.vue'
import { SOURCES, revisionLabel } from '@/pages/parts/parts'
import { notifyError } from '@/utils/notify'
import type { Kind } from './kinds'

/** 產品或專案所屬產品的零件：專用零件，加上其 BOM 使用的共用零件。 */
const props = defineProps<{ kind: Kind; id: number }>()
const rows = ref<PartRow[]>([])
const scope = ref<PartScope | null>(null)
const loading = ref(false)
const pagination = ref({ page: 1, rowsPerPage: 20, rowsNumber: 0 })

const columns: QTableColumn<PartRow>[] = [
  { name: 'partNumber', label: '料號', field: 'partNumber', align: 'left' },
  { name: 'name', label: '名稱與規格', field: 'name', align: 'left', style: 'white-space: normal; min-width: 200px' },
  { name: 'scope', label: '歸屬', field: 'scope', align: 'left' },
  { name: 'source', label: '來源', field: (r) => SOURCES[r.source], align: 'left' },
  { name: 'rev', label: '最新版次', field: 'rev', align: 'left' },
]

let latest = 0
async function load(page = 1, size = pagination.value.rowsPerPage) {
  const request = ++latest
  loading.value = true
  try {
    const result = await api.get<Page<PartRow>>('/parts', {
      [props.kind === 'PRODUCT' ? 'productId' : 'projectId']: props.id,
      includeShared: true,
      scope: scope.value,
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
      {{ kind === 'PRODUCT' ? '這個產品' : '對應產品' }}的專用零件，以及 BOM 中使用的共用零件。
    </span>
    <q-btn-toggle
      v-model="scope"
      no-caps
      unelevated
      toggle-color="primary"
      color="grey-3"
      text-color="grey-9"
      :options="[
        { label: '全部', value: null },
        { label: '專用', value: 'DEDICATED' },
        { label: '共用', value: 'COMMON' },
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
    row-key="id"
    :loading="loading"
    :rows-per-page-options="[20, 50, 100]"
    no-data-label="還沒有零件"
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
    <template #body-cell-scope="{ row }">
      <q-td>
        <q-badge outline :color="row.products ? 'primary' : 'grey-8'" :label="row.products ? `${row.products} 專用` : '共用'" />
      </q-td>
    </template>
    <template #body-cell-rev="{ row }">
      <q-td>{{ revisionLabel(row) }} <state-badge class="q-ml-xs" :state="row.obsolete ? 'OBSOLETE' : row.state" /></q-td>
    </template>
  </q-table>
</template>
