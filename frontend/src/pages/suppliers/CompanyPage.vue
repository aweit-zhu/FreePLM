<script setup lang="ts">
import type { QTableColumn } from 'quasar'
import { onMounted, ref } from 'vue'
import { ApiError, api } from '@/api/client'
import type { Company, CompanyPart, Page } from '@/api/types'
import AuditHistory from '@/components/AuditHistory.vue'
import PageHeader from '@/components/PageHeader.vue'
import MessagePage from '@/pages/MessagePage.vue'
import { useAuthStore } from '@/stores/auth'
import { notifyError } from '@/utils/notify'
import CompanyDialog from './CompanyDialog.vue'
import { MPN_STATUSES, kindsOf } from './suppliers'

const props = defineProps<{ id: number }>()
const auth = useAuthStore()
const company = ref<Company | null>(null)
const missing = ref(false)
const editing = ref(false)
const tab = ref('parts')
const rows = ref<CompanyPart[]>([])
const loading = ref(false)
const pagination = ref({ page: 1, rowsPerPage: 20, rowsNumber: 0 })

const columns: QTableColumn<CompanyPart>[] = [
  { name: 'partNumber', label: '料號', field: 'partNumber', align: 'left' },
  { name: 'partName', label: '名稱', field: 'partName', align: 'left', style: 'white-space: normal; min-width: 160px' },
  { name: 'mpn', label: '製造商料號', field: (r) => `${r.manufacturerName} ${r.mpn}`, align: 'left', style: 'white-space: normal' },
  { name: 'status', label: '狀態', field: 'status', align: 'left' },
  { name: 'supplied', label: '這家的報價', field: (r) => (r.supplied ? '有' : '—'), align: 'left' },
]

async function loadParts(page = 1, size = pagination.value.rowsPerPage) {
  loading.value = true
  try {
    const result = await api.get<Page<CompanyPart>>(`/companies/${props.id}/parts`, { page, size })
    rows.value = result.items
    pagination.value = { page: result.page, rowsPerPage: result.size, rowsNumber: result.total }
  } catch (e) {
    notifyError(e)
  } finally {
    loading.value = false
  }
}

onMounted(async () => {
  try {
    company.value = await api.get<Company>(`/companies/${props.id}`)
    void loadParts()
  } catch (e) {
    if (e instanceof ApiError && e.status === 404) missing.value = true
    else notifyError(e)
  }
})
</script>

<template>
  <message-page v-if="missing" icon="search_off" title="找不到廠商" text="網址可能不正確，請從廠商清單重新選擇。" />
  <template v-else-if="company">
    <router-link to="/suppliers">← 廠商</router-link>
    <page-header class="q-mt-xs" :title="`${company.code} ${company.name}`">
      <q-btn v-if="auth.can('supplier.manage')" outline color="primary" label="編輯" @click="editing = true" />
    </page-header>
    <q-card flat bordered class="q-pa-md q-mb-md">
      <dl class="fields">
        <dt>種類</dt>
        <dd>{{ kindsOf(company) }}</dd>
        <dt>狀態</dt>
        <dd><q-badge :color="company.active ? 'positive' : 'grey-9'" :label="company.active ? '啟用' : '已停用'" /></dd>
        <dt>聯絡資訊</dt>
        <dd class="prewrap">{{ company.contact || '—' }}</dd>
      </dl>
    </q-card>
    <q-card flat bordered>
      <q-tabs v-model="tab" align="left" active-color="primary" no-caps>
        <q-tab name="parts" label="零件" />
        <q-tab name="history" label="異動歷程" />
      </q-tabs>
      <q-separator />
      <q-tab-panels v-model="tab" animated keep-alive>
        <q-tab-panel name="parts">
          <q-table
            v-model:pagination="pagination"
            flat
            :rows="rows"
            :columns="columns"
            :row-key="(r: CompanyPart) => `${r.partId}-${r.manufacturerName}-${r.mpn}`"
            :loading="loading"
            :rows-per-page-options="[20, 50, 100]"
            no-data-label="還沒有零件使用這家廠商。請由採購在外購零件的「製造商料號」分頁加入"
            @request="loadParts($event.pagination.page, $event.pagination.rowsPerPage)"
          >
            <template #body-cell-partNumber="{ row }">
              <q-td><router-link :to="{ path: `/parts/${row.partId}`, query: { tab: 'mpns' } }">{{ row.partNumber }}</router-link></q-td>
            </template>
            <template #body-cell-status="{ row }">
              <q-td><q-badge :color="MPN_STATUSES[(row as CompanyPart).status].color" :label="MPN_STATUSES[(row as CompanyPart).status].label" /></q-td>
            </template>
          </q-table>
        </q-tab-panel>
        <q-tab-panel name="history"><audit-history :key="company.version" subject-type="SUPPLIER" :subject-id="id" /></q-tab-panel>
      </q-tab-panels>
    </q-card>
    <company-dialog v-if="editing" :company="company" @close="editing = false" @saved="((company = $event), loadParts())" />
  </template>
</template>
