<script setup lang="ts">
import type { QTableColumn } from 'quasar'
import { ref, watch } from 'vue'
import { api } from '@/api/client'
import type { Ref, Usage } from '@/api/types'
import { formatQuantity } from '@/components/versions'
import StateBadge from '@/pages/parts/StateBadge.vue'
import { notifyError } from '@/utils/notify'
import { byDistance } from './structure'

/** 零件被哪些 BOM 使用，包含草稿、現行與已排定生效的版次。 */
const props = defineProps<{ partId: number }>()
type Row = Usage & { level: number }
const multi = ref(false)
const rows = ref<Row[]>([])
const products = ref<Ref[]>([])
const loading = ref(false)
/** 上層零件的料號，用來顯示經由哪個零件使用。 */
const numbers = ref(new Map<number, string>())

const columns: QTableColumn<Row>[] = [
  { name: 'level', label: '階', field: 'level', align: 'left' },
  { name: 'part', label: '上層零件', field: 'partNumber', align: 'left', style: 'white-space: normal; min-width: 180px' },
  { name: 'via', label: '經由', field: (r) => numbers.value.get(r.childId) ?? '直接使用', align: 'left' },
  { name: 'version', label: 'BOM 版次', field: 'version', align: 'left' },
  { name: 'quantity', label: '用量', field: 'quantity', align: 'right' },
  { name: 'substitute', label: '用途', field: 'substitute', align: 'left' },
  { name: 'product', label: '成品所屬產品', field: (r) => r.productItemOf ?? '—', align: 'left' },
]

let latest = 0
async function load() {
  const request = ++latest
  loading.value = true
  try {
    const result = await api.get<{ usages: Usage[]; products: Ref[] }>(`/parts/${props.partId}/where-used`, { multi: multi.value })
    if (request !== latest) return
    numbers.value = new Map(result.usages.map((u) => [u.partId, u.partNumber]))
    rows.value = byDistance(result.usages, props.partId)
    products.value = result.products
  } catch (e) {
    notifyError(e)
  } finally {
    if (request === latest) loading.value = false
  }
}

watch(multi, load, { immediate: true })
</script>

<template>
  <div class="q-mb-sm">
    <span class="text-weight-medium">受影響的產品：</span>
    <template v-if="products.length">
      <router-link v-for="p in products" :key="p.id" :to="`/products/${p.id}`" class="q-mr-md">{{ p.code }} {{ p.name }}</router-link>
    </template>
    <span v-else>無</span>
  </div>
  <q-toggle v-model="multi" label="一路追溯到最上層" />
  <q-table
    flat
    bordered
    dense
    :rows="rows"
    :columns="columns"
    :row-key="(r: Row) => `${r.childId}-${r.bomId}-${r.version}-${r.substitute}`"
    :loading="loading"
    :rows-per-page-options="[50, 100, 0]"
    no-data-label="沒有 BOM 使用這個零件"
  >
    <template #body-cell-part="{ row }">
      <q-td>
        <router-link :to="`/parts/${row.partId}`">{{ row.partNumber }}</router-link> {{ row.name }}
      </q-td>
    </template>
    <template #body-cell-version="{ row }">
      <q-td>
        <router-link :to="`/boms/${row.bomId}`">{{ row.version }}</router-link>
        <state-badge class="q-ml-sm" :state="row.state" />
      </q-td>
    </template>
    <template #body-cell-quantity="{ row }">
      <q-td class="text-right">
        {{ formatQuantity(row.quantity) }}<span v-if="row.baseQuantity > 1" class="text-grey-8"> / 基準 {{ row.baseQuantity }}</span>
      </q-td>
    </template>
    <template #body-cell-substitute="{ row }">
      <q-td><q-badge v-if="row.substitute" color="deep-purple" label="替代料" /><template v-else>主料</template></q-td>
    </template>
  </q-table>
</template>
