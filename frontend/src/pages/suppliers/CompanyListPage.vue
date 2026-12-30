<script setup lang="ts">
import type { QTableColumn } from 'quasar'
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '@/api/client'
import type { Company, Page } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import { useAuthStore } from '@/stores/auth'
import { notifyError } from '@/utils/notify'
import CompanyDialog from './CompanyDialog.vue'
import { kindsOf } from './suppliers'

const auth = useAuthStore()
const router = useRouter()
const rows = ref<Company[]>([])
const filter = reactive({ keyword: '' as string | null, role: null as string | null, active: null as boolean | null })
const loading = ref(false)
const creating = ref(false)
const pagination = ref({ page: 1, rowsPerPage: 20, rowsNumber: 0 })

const columns: QTableColumn<Company>[] = [
  { name: 'code', label: '代碼', field: 'code', align: 'left' },
  { name: 'name', label: '名稱', field: 'name', align: 'left', style: 'white-space: normal; min-width: 160px' },
  { name: 'kind', label: '種類', field: kindsOf, align: 'left' },
  { name: 'contact', label: '聯絡資訊', field: 'contact', align: 'left', style: 'white-space: pre-line; min-width: 180px' },
  { name: 'active', label: '狀態', field: 'active', align: 'left' },
]

let latest = 0
async function load(page = 1, size = pagination.value.rowsPerPage) {
  const request = ++latest
  loading.value = true
  try {
    const result = await api.get<Page<Company>>('/companies', { ...filter, page, size })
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
  <page-header title="廠商" caption="製造商用於外購零件的製造商料號，供應商用於報價。同一家可以兩者都是。">
    <q-btn v-if="auth.can('supplier.manage')" color="primary" icon="add" label="新增廠商" @click="creating = true" />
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
        label="搜尋代碼或名稱"
        @update:model-value="load()"
      />
      <q-select
        v-model="filter.role"
        class="col-6 col-sm-3 col-md-2"
        dense
        outlined
        clearable
        emit-value
        map-options
        label="種類"
        :options="[
          { value: 'MANUFACTURER', label: '製造商' },
          { value: 'SUPPLIER', label: '供應商' },
        ]"
        @update:model-value="load()"
      />
      <q-select
        v-model="filter.active"
        class="col-6 col-sm-3 col-md-2"
        dense
        outlined
        clearable
        emit-value
        map-options
        label="狀態"
        :options="[
          { value: true, label: '啟用' },
          { value: false, label: '已停用' },
        ]"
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
      :no-data-label="auth.can('supplier.manage') ? '沒有符合的廠商，可以按「新增廠商」建立' : '沒有符合的廠商。廠商由採購建立'"
      @request="load($event.pagination.page, $event.pagination.rowsPerPage)"
    >
      <template #body-cell-code="{ row }">
        <q-td><router-link :to="`/suppliers/${row.id}`">{{ row.code }}</router-link></q-td>
      </template>
      <template #body-cell-active="{ row }">
        <q-td><q-badge :color="row.active ? 'positive' : 'grey-9'" :label="row.active ? '啟用' : '已停用'" /></q-td>
      </template>
    </q-table>
  </q-card>
  <company-dialog v-if="creating" :company="null" @close="creating = false" @saved="router.push(`/suppliers/${$event.id}`)" />
</template>
