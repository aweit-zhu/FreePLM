<script setup lang="ts">
import type { QTableColumn } from 'quasar'
import { onMounted, reactive, ref } from 'vue'
import { api } from '@/api/client'
import type { Delivery, Page, Program } from '@/api/types'
import { formatTime } from '@/utils/audit'
import { notifyError, notifySuccess } from '@/utils/notify'
import { ACTION_EVENTS } from './formTypes'
import { DELIVERY_STATUSES, canResend, resultText } from './programs'

/** 單據動作的外部呼叫紀錄與重送。 */
defineProps<{ programs: Program[] }>()

const rows = ref<Delivery[]>([])
const loading = ref(false)
const pagination = ref({ page: 1, rowsPerPage: 20, rowsNumber: 0 })
const filter = reactive({ status: null as string | null, endpointId: null as number | null, keyword: '' })
const detail = ref<{ delivery: Delivery; payload: unknown } | null>(null)
const reason = ref('')
const busy = ref(false)

const statusOptions = Object.entries(DELIVERY_STATUSES).map(([value, s]) => ({ value, label: s.label }))
const columns: QTableColumn<Delivery>[] = [
  { name: 'createdAt', label: '時間', field: (d) => formatTime(d.createdAt), align: 'left' },
  { name: 'form', label: '單據', field: 'formNumber', align: 'left' },
  { name: 'event', label: '時機', field: (d) => ACTION_EVENTS[d.event], align: 'left' },
  { name: 'program', label: '外部程式', field: 'endpointName', align: 'left' },
  { name: 'status', label: '狀態', field: 'status', align: 'left' },
  { name: 'attempts', label: '次數', field: 'attempts', align: 'right' },
  { name: 'result', label: '結果', field: resultText, align: 'left', style: 'white-space: normal; min-width: 200px' },
  { name: 'actions', label: '操作', field: 'id', align: 'right' },
]

async function load(page = 1, size = pagination.value.rowsPerPage) {
  loading.value = true
  try {
    const result = await api.get<Page<Delivery>>('/settings/program-deliveries', {
      status: filter.status,
      endpointId: filter.endpointId,
      keyword: filter.keyword.trim(),
      page,
      size,
    })
    rows.value = result.items
    pagination.value = { page: result.page, rowsPerPage: result.size, rowsNumber: result.total }
  } catch (e) {
    notifyError(e)
  } finally {
    loading.value = false
  }
}

async function open(d: Delivery) {
  try {
    reason.value = ''
    detail.value = await api.get(`/settings/program-deliveries/${d.id}`)
  } catch (e) {
    notifyError(e)
  }
}

async function resend() {
  busy.value = true
  try {
    await api.post(`/settings/program-deliveries/${detail.value!.delivery.id}/resend`, { reason: reason.value })
    notifySuccess('已排入重送，識別碼與內容不變')
    detail.value = null
    await load(pagination.value.page)
  } catch (e) {
    notifyError(e)
  } finally {
    busy.value = false
  }
}

onMounted(() => load())
</script>

<template>
  <q-form class="row q-col-gutter-sm q-pa-md items-center" @submit="load()">
    <q-input v-model="filter.keyword" class="col-12 col-md-4" dense outlined clearable label="單據編號或識別碼" @clear="filter.keyword = ''" />
    <q-select
      v-model="filter.status"
      class="col-6 col-md-3"
      dense
      outlined
      clearable
      emit-value
      map-options
      label="狀態"
      :options="statusOptions"
    />
    <q-select
      v-model="filter.endpointId"
      class="col-6 col-md-3"
      dense
      outlined
      clearable
      emit-value
      map-options
      label="外部程式"
      :options="programs"
      option-value="id"
      option-label="name"
    />
    <div class="col-auto"><q-btn color="primary" type="submit" label="查詢" /></div>
  </q-form>
  <q-table
    v-model:pagination="pagination"
    flat
    :rows="rows"
    :columns="columns"
    row-key="id"
    :loading="loading"
    :rows-per-page-options="[20, 50, 100]"
    no-data-label="沒有符合條件的呼叫紀錄"
    @request="load($event.pagination.page, $event.pagination.rowsPerPage)"
  >
    <template #body-cell-form="{ row }">
      <q-td><router-link :to="`/forms/${row.formId}`">{{ row.formNumber }}</router-link></q-td>
    </template>
    <template #body-cell-status="{ row }">
      <q-td><q-badge :color="DELIVERY_STATUSES[row.status as Delivery['status']].color" :label="DELIVERY_STATUSES[row.status as Delivery['status']].label" /></q-td>
    </template>
    <template #body-cell-actions="{ row }">
      <q-td class="text-right">
        <q-btn flat dense color="primary" label="內容與重送" :aria-label="`${row.formNumber} 的呼叫內容與重送`" @click="open(row)" />
      </q-td>
    </template>
  </q-table>
  <q-dialog :model-value="!!detail" @update:model-value="detail = null">
    <q-card v-if="detail" style="width: 680px; max-width: 95vw">
      <q-form @submit="resend">
        <q-card-section>
          <h2 class="text-h6 q-my-none">{{ detail.delivery.formNumber }} 呼叫 {{ detail.delivery.endpointName }}</h2>
          <div class="text-body2 text-grey-8">識別碼 {{ detail.delivery.eventId }}，重試與重送都不會改變。</div>
          <div v-if="resultText(detail.delivery)" class="text-body2">
            {{ DELIVERY_STATUSES[detail.delivery.status].label }}：{{ resultText(detail.delivery) }}
          </div>
        </q-card-section>
        <q-card-section class="q-pt-none">
          <pre class="payload" tabindex="0" aria-label="送出的內容">{{ JSON.stringify(detail.payload, null, 2) }}</pre>
          <q-input
            v-if="canResend(detail.delivery)"
            v-model="reason"
            outlined
            label="重送原因"
            maxlength="500"
            autocomplete="off"
            :hint="detail.delivery.status === 'SUCCEEDED' ? '對方已經收到這筆呼叫，重送會再通知一次' : undefined"
          />
          <div v-else class="text-body2">這筆呼叫還在處理中，完成或失敗後才能重送。</div>
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="關閉" />
          <q-btn v-if="canResend(detail.delivery)" color="primary" type="submit" label="重送" :loading="busy" :disable="!reason.trim()" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>

<style scoped>
.payload {
  max-height: 320px;
  margin: 0 0 16px;
  padding: 12px;
  overflow: auto;
  background: #f5f5f5;
  font-size: 12px;
}
</style>
