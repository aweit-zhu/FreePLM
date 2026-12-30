<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { DashboardStats, Option } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { CATEGORIES } from '@/pages/forms/forms'
import { searchProducts, searchProjects } from '@/pages/products/kinds'
import { notifyError } from '@/utils/notify'
import TrendChart from './TrendChart.vue'
import { PERIODS, formatDays, periodStart } from './dashboard'

/** 變更案件的件數、趨勢與平均簽核天數。點選件數開啟條件相同的單據清單。 */
const stats = ref<DashboardStats | null>(null)
const product = ref<Option | null>(null)
const project = ref<Option | null>(null)
const days = ref(365)
const loading = ref(false)
const scope = computed(() => ({ relatedProduct: product.value?.value, relatedProject: project.value?.value }))

let latest = 0
async function load() {
  const request = ++latest
  loading.value = true
  try {
    const found = await api.get<DashboardStats>('/dashboard/stats', {
      productId: product.value?.value,
      projectId: project.value?.value,
      from: periodStart(days.value),
    })
    if (request === latest) stats.value = found
  } catch (e) {
    notifyError(e)
  } finally {
    if (request === latest) loading.value = false
  }
}

/** 產品與專案擇一篩選。 */
function selectProduct() {
  if (product.value) project.value = null
  void load()
}
function selectProject() {
  if (project.value) product.value = null
  void load()
}

onMounted(load)
</script>

<template>
  <q-card flat bordered>
    <q-card-section>
      <h2 class="text-h6 q-mt-none q-mb-sm">變更案件</h2>
      <div class="row q-col-gutter-sm">
        <remote-select
          v-model="product"
          class="col-12 col-sm-4"
          dense
          hide-bottom-space
          clearable
          label="產品（負責或受影響）"
          :search="searchProducts"
          @update:model-value="selectProduct"
        />
        <remote-select
          v-model="project"
          class="col-12 col-sm-4"
          dense
          hide-bottom-space
          clearable
          label="專案（含其產品）"
          :search="searchProjects"
          @update:model-value="selectProject"
        />
        <q-select v-model="days" class="col-12 col-sm-4" dense outlined emit-value map-options label="平均簽核天數的期間" :options="PERIODS" @update:model-value="load" />
      </div>
    </q-card-section>
    <q-linear-progress :indeterminate="loading" size="2px" :class="{ invisible: !loading }" />
    <template v-if="stats">
      <div class="row">
        <q-card-section class="col-12 col-md-3">
          <div class="text-body2 text-grey-8">平均簽核天數</div>
          <div class="text-h4 q-my-xs">{{ formatDays(stats.averageDays) }}</div>
          <div class="text-caption text-grey-8">
            {{ stats.approved ? `由首次送簽到核准，共 ${stats.approved} 張` : '所選期間沒有核准的單據' }}
          </div>
        </q-card-section>
        <q-card-section class="col-12 col-md-9">
          <div class="text-body2 text-grey-8">近 12 個月每月件數（結案包含完成、否決與取消）</div>
          <trend-chart :months="stats.months" />
        </q-card-section>
      </div>
      <q-separator />
      <q-card-section v-if="!stats.types.length" class="text-grey-8">
        {{ product || project ? '沒有符合的單據，請改選其他產品或專案。' : '還沒有單據。從左側「單據」建立後，這裡會顯示各狀態的件數。' }}
      </q-card-section>
      <q-markup-table v-else flat wrap-cells>
        <thead>
          <tr>
            <th class="text-left">單據類型</th>
            <th class="text-left">各狀態件數</th>
            <th class="text-right">平均簽核天數</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="t in stats.types" :key="t.typeId">
            <td>{{ t.typeName }}</td>
            <td>
              <q-btn
                v-for="s in t.states"
                :key="s.state"
                class="q-mr-sm q-my-xs q-px-sm"
                outline
                dense
                no-caps
                :color="CATEGORIES[s.category].color"
                :to="{ path: '/forms', query: { type: t.typeId, state: s.state, ...scope } }"
                :aria-label="`${t.typeName} ${s.label} ${s.count} 件，開啟清單`"
              >
                {{ s.label }}<strong class="q-ml-xs">{{ s.count }}</strong>
              </q-btn>
            </td>
            <td class="text-right">{{ formatDays(t.averageDays) }}</td>
          </tr>
        </tbody>
      </q-markup-table>
    </template>
  </q-card>
</template>
