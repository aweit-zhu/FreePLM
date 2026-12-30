<script setup lang="ts">
import type { QTableColumn } from 'quasar'
import { computed, ref, watch } from 'vue'
import { api } from '@/api/client'
import type { StructureRow } from '@/api/types'
import ExportButton from '@/components/ExportButton.vue'
import { formatQuantity } from '@/components/versions'
import { notifyError } from '@/utils/notify'
import { type StructureNode, toNodes, visibleNodes } from './structure'

/** 多階展開：依日期採用現行版次，或以工作版查看最新入庫的內容。 */
const props = defineProps<{ partId: number }>()
const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Taipei' }).format(new Date())
const mode = ref<'date' | 'working'>('date')
const date = ref(today)
const nodes = ref<StructureNode[]>([])
const collapsed = ref(new Set<number>())
const loading = ref(false)
const visible = computed(() => visibleNodes(nodes.value, collapsed.value))

const columns: QTableColumn<StructureNode>[] = [
  { name: 'part', label: '零件', field: 'partNumber', align: 'left' },
  { name: 'version', label: '零件版次', field: 'partVersion', align: 'left' },
  { name: 'bom', label: 'BOM 版次', field: 'bomVersion', align: 'left' },
  { name: 'quantity', label: '用量', field: 'quantity', align: 'right' },
  { name: 'total', label: '累計用量', field: 'totalQuantity', align: 'right' },
  { name: 'reference', label: '位號', field: 'referenceDesignator', align: 'left', style: 'white-space: normal' },
  { name: 'substitutes', label: '替代料', field: 'substitutes', align: 'left' },
]

const conditions = computed(() => (mode.value === 'working' ? { working: true } : { date: date.value }))

let latest = 0
async function load() {
  if (mode.value === 'date' && !date.value) return
  const request = ++latest
  loading.value = true
  try {
    const rows = await api.get<StructureRow[]>(`/parts/${props.partId}/structure`, conditions.value)
    if (request !== latest) return
    nodes.value = toNodes(rows)
    // 大型結構先只展開前兩階
    collapsed.value = new Set(rows.length > 200 ? nodes.value.filter((n) => n.level === 1 && n.hasChildren).map((n) => n.index) : [])
  } catch (e) {
    notifyError(e)
  } finally {
    if (request === latest) loading.value = false
  }
}

function toggle(n: StructureNode) {
  const next = new Set(collapsed.value)
  if (!next.delete(n.index)) next.add(n.index)
  collapsed.value = next
}

const setAll = (open: boolean) =>
  (collapsed.value = new Set(open ? [] : nodes.value.filter((n) => n.hasChildren).map((n) => n.index)))

watch([mode, date], load, { immediate: true })
</script>

<template>
  <div class="row q-col-gutter-sm items-center q-mb-sm">
    <q-btn-toggle
      v-model="mode"
      class="col-auto"
      no-caps
      unelevated
      toggle-color="primary"
      color="grey-3"
      text-color="grey-9"
      :options="[
        { label: '依日期', value: 'date' },
        { label: '工作版', value: 'working' },
      ]"
    />
    <q-input v-if="mode === 'date'" v-model="date" class="col-auto" dense outlined type="date" label="日期" stack-label debounce="400" />
    <span class="col text-body2 text-grey-8">
      {{ mode === 'date' ? '採用該日期的現行版次。' : '優先採用最後入庫的草稿，沒有草稿時採用最新發行的版次。' }}
    </span>
    <div class="col-auto">
      <q-btn flat dense color="primary" label="全部展開" @click="setAll(true)" />
      <q-btn flat dense color="primary" label="全部收合" class="q-ml-sm" @click="setAll(false)" />
      <export-button
        class="q-ml-sm"
        :path="`/parts/${partId}/structure/export`"
        :query="conditions"
        :name="`${nodes[0]?.partNumber ?? ''} 多階 BOM`"
        :disable="!nodes.length || (mode === 'date' && !date)"
      />
    </div>
  </div>
  <q-table
    flat
    bordered
    dense
    hide-pagination
    :rows="visible"
    :columns="columns"
    row-key="index"
    :loading="loading"
    virtual-scroll
    :rows-per-page-options="[0]"
    :style="visible.length > 30 ? 'height: 70vh' : undefined"
  >
    <template #body-cell-part="{ row }">
      <q-td>
        <div class="row no-wrap items-center" :style="{ paddingLeft: `${row.level * 20}px` }">
          <q-btn
            v-if="row.hasChildren"
            flat
            dense
            round
            size="sm"
            :icon="collapsed.has(row.index) ? 'chevron_right' : 'expand_more'"
            :aria-label="`${collapsed.has(row.index) ? '展開' : '收合'} ${row.partNumber}`"
            :aria-expanded="!collapsed.has(row.index)"
            @click="toggle(row)"
          />
          <span v-else style="width: 28px" />
          <router-link :to="`/parts/${row.partId}`" class="q-mr-sm">{{ row.partNumber }}</router-link>
          <span>{{ row.name }}</span>
          <q-badge v-if="row.obsolete" class="q-ml-sm" color="grey-9" label="已停用" />
        </div>
      </q-td>
    </template>
    <template #body-cell-version="{ row }">
      <q-td>
        <q-badge v-if="!row.partVersion" color="negative" label="無有效版次" />
        <template v-else>
          {{ row.partVersion }}<q-badge v-if="!row.partReleased" class="q-ml-xs" color="blue-grey" label="未發行" />
        </template>
      </q-td>
    </template>
    <template #body-cell-bom="{ row }">
      <q-td>
        <template v-if="row.bomId">
          <router-link :to="`/boms/${row.bomId}`">{{ row.bomVersion }}</router-link>
          <q-badge v-if="!row.bomReleased" class="q-ml-xs" color="blue-grey" label="未發行" />
          <span v-if="row.baseQuantity > 1" class="q-ml-xs text-grey-8">基準 {{ row.baseQuantity }}</span>
        </template>
        <template v-else>—</template>
      </q-td>
    </template>
    <template #body-cell-quantity="{ row }">
      <q-td class="text-right">{{ row.quantity === null ? '—' : formatQuantity(row.quantity) }}</q-td>
    </template>
    <template #body-cell-total="{ row }">
      <q-td class="text-right">{{ formatQuantity(row.totalQuantity) }} {{ row.uomCode }}</q-td>
    </template>
    <template #body-cell-substitutes="{ row }">
      <q-td>
        <div v-for="(s, i) in row.substitutes ?? []" :key="s.partId">
          {{ Number(i) + 1 }}. <router-link :to="`/parts/${s.partId}`">{{ s.partNumber }}</router-link> × {{ formatQuantity(s.quantity) }}
        </div>
      </q-td>
    </template>
  </q-table>
</template>
