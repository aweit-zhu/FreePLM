<script setup lang="ts">
import { useQuasar } from 'quasar'
import { onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { ManufacturerPart, PartMpns, Quote } from '@/api/types'
import { formatTime } from '@/utils/audit'
import { notifyError, notifySuccess } from '@/utils/notify'
import MpnDialog from './MpnDialog.vue'
import MpnStatusDialog from './MpnStatusDialog.vue'
import QuoteDialog from './QuoteDialog.vue'
import { MPN_STATUSES, quoteState } from './suppliers'

/** 零件頁的製造商料號與報價。 */
const props = defineProps<{ partId: number }>()
const emit = defineEmits<{ changed: [] }>()
const $q = useQuasar()
const data = ref<PartMpns | null>(null)
const editing = ref<ManufacturerPart | 'new' | null>(null)
const deciding = ref<{ mpn: ManufacturerPart; status: 'APPROVED' | 'DISABLED' } | null>(null)
const quoting = ref<{ mpn: ManufacturerPart; quote: Quote | null } | null>(null)

function saved(result: PartMpns) {
  data.value = result
  emit('changed')
}

function remove(title: string, message: string, path: string, version: number) {
  $q.dialog({ title, message, cancel: '取消', ok: { label: '刪除', color: 'negative' } }).onOk(async () => {
    try {
      saved(await api.delete<PartMpns>(path, { version }))
      notifySuccess('已刪除')
    } catch (e) {
      notifyError(e)
    }
  })
}

const removeMpn = (m: ManufacturerPart) =>
  remove('刪除製造商料號', `刪除 ${m.manufacturerName} ${m.mpn} 與它的報價？`, `/manufacturer-parts/${m.id}`, m.version)
const removeQuote = (q: Quote) =>
  remove('刪除報價', `刪除 ${q.supplierName} 的報價？價格改變時，建議新增一筆並保留舊的報價。`, `/supplier-quotes/${q.id}`, q.version)

onMounted(async () => {
  try {
    data.value = await api.get<PartMpns>(`/parts/${props.partId}/manufacturer-parts`)
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <template v-if="data">
    <div class="row items-center q-mb-md">
      <p class="col text-body2 text-grey-8 q-mb-none">這顆零件可以購買的製造商與型號。由採購維護，經品保核准後才能使用，數字越小越優先。</p>
      <q-btn v-if="data.canManage && data.purchased" color="primary" icon="add" label="新增製造商料號" @click="editing = 'new'" />
    </div>
    <q-banner v-if="!data.purchased" rounded class="bg-blue-1 q-mb-md">製造商料號只適用於外購零件，這個零件目前是自製，因此不能新增。</q-banner>
    <p v-else-if="!data.items.length" class="text-grey-8">
      還沒有製造商料號。{{ data.canManage ? '按「新增製造商料號」加入，再請品保核准。' : '請採購加入。' }}
    </p>
    <q-card v-for="{ mpn: m, quotes } in data.items" :key="m.id" flat bordered class="q-mb-md">
      <q-card-section class="row items-start q-gutter-y-sm">
        <div class="col-12 col-sm">
          <h3 class="text-subtitle1 text-weight-medium q-my-none">
            {{ m.mpn }}
            <q-badge class="q-ml-sm" :color="MPN_STATUSES[m.status].color" :label="MPN_STATUSES[m.status].label" />
          </h3>
          <div>
            <router-link :to="`/suppliers/${m.manufacturerId}`">{{ m.manufacturerCode }} {{ m.manufacturerName }}</router-link>
            <q-badge v-if="!m.manufacturerActive" class="q-ml-sm" color="grey-9" label="廠商已停用" />
            <span class="text-grey-8 q-ml-sm">優先順序 {{ m.priority }}</span>
          </div>
          <div v-if="m.statusAt" class="text-caption text-grey-8">
            {{ MPN_STATUSES[m.status].label }}：{{ m.statusReason }}（{{ m.statusByName }}，{{ formatTime(m.statusAt) }}）
          </div>
        </div>
        <div class="q-gutter-x-xs">
          <template v-if="data.canApprove">
            <q-btn v-if="m.status !== 'APPROVED'" outline dense class="q-px-sm" color="positive" label="核准" @click="deciding = { mpn: m, status: 'APPROVED' }" />
            <q-btn v-if="m.status !== 'DISABLED'" outline dense class="q-px-sm" color="negative" label="停用" @click="deciding = { mpn: m, status: 'DISABLED' }" />
          </template>
          <template v-if="data.canManage">
            <q-btn flat dense class="q-px-sm" color="primary" label="編輯" @click="editing = m" />
            <q-btn v-if="m.status === 'EVALUATING'" flat dense class="q-px-sm" color="negative" label="刪除" @click="removeMpn(m)" />
          </template>
        </div>
      </q-card-section>
      <q-separator />
      <q-card-section>
        <q-markup-table v-if="quotes.length" flat dense>
          <thead>
            <tr>
              <th class="text-left">供應商</th>
              <th class="text-right">單價</th>
              <th class="text-right">最小訂購量</th>
              <th class="text-right">交期</th>
              <th class="text-left">有效期間</th>
              <th v-if="data.canManage" class="text-right">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="q in quotes" :key="q.id" :class="{ 'text-grey-7': q.expired }">
              <td>
                {{ q.supplierName }}
                <q-badge v-if="!q.supplierActive" color="grey-9" label="已停用" />
              </td>
              <td class="text-right">{{ q.currency }} {{ q.unitPrice }}</td>
              <td class="text-right">{{ q.minOrderQty }}</td>
              <td class="text-right">{{ q.leadTimeDays }} 天</td>
              <td>
                {{ q.validFrom }}～{{ q.validTo ?? '' }}
                <q-badge class="q-ml-xs" :color="quoteState(q).color" :label="quoteState(q).label" />
              </td>
              <td v-if="data.canManage" class="text-right">
                <q-btn flat dense color="primary" label="編輯" :aria-label="`編輯 ${q.supplierName} 的報價`" @click="quoting = { mpn: m, quote: q }" />
                <q-btn flat dense color="negative" label="刪除" :aria-label="`刪除 ${q.supplierName} 的報價`" @click="removeQuote(q)" />
              </td>
            </tr>
          </tbody>
        </q-markup-table>
        <p v-else class="text-grey-8 q-mb-none">還沒有報價。</p>
        <q-btn
          v-if="data.canManage && m.status !== 'DISABLED'"
          class="q-mt-sm"
          flat
          dense
          color="primary"
          icon="add"
          label="新增報價"
          @click="quoting = { mpn: m, quote: null }"
        />
      </q-card-section>
    </q-card>
    <mpn-dialog v-if="editing" :part-id="partId" :mpn="editing === 'new' ? null : editing" @close="editing = null" @saved="saved" />
    <mpn-status-dialog v-if="deciding" v-bind="deciding" @close="deciding = null" @saved="saved" />
    <quote-dialog v-if="quoting" v-bind="quoting" @close="quoting = null" @saved="saved" />
  </template>
</template>
