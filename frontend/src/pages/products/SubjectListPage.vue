<script setup lang="ts">
import type { QTableColumn } from 'quasar'
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '@/api/client'
import type { Page, Phase, Product, Project, Ref } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import { useAuthStore } from '@/stores/auth'
import { notifyError } from '@/utils/notify'
import { type Kind, KINDS, RUN_STATES } from './kinds'
import SubjectDialog from './SubjectDialog.vue'

type Row = (Product | Project) & { products?: Ref[] }

const props = defineProps<{ kind: Kind }>()
const auth = useAuthStore()
const router = useRouter()
const config = computed(() => KINDS[props.kind])
const isProject = computed(() => props.kind === 'PROJECT')
const rows = ref<Row[]>([])
const phases = ref<Phase[]>([])
const keyword = ref('')
const phase = ref<string | null>(null)
const loading = ref(false)
const creating = ref(false)
const pagination = ref({ page: 1, rowsPerPage: 20, rowsNumber: 0 })

const columns = computed<QTableColumn<Row>[]>(() => [
  { name: 'code', label: '代碼', field: 'code', align: 'left' },
  { name: 'name', label: '名稱', field: 'name', align: 'left', style: 'white-space: normal' },
  { name: 'phase', label: '階段', field: 'phaseLabel', align: 'left' },
  ...(isProject.value
    ? ([
        { name: 'state', label: '狀態', field: 'id', align: 'left' },
        { name: 'products', label: '對應產品', field: (r) => r.products?.map((p) => p.code).join('、'), align: 'left' },
        { name: 'period', label: '起訖日期', field: (r) => ('startDate' in r ? `${r.startDate} 至 ${r.endDate}` : ''), align: 'left' },
      ] satisfies QTableColumn<Row>[])
    : []),
  { name: 'managers', label: config.value.manager, field: 'managers', align: 'left' },
])

async function load(page = 1, size = pagination.value.rowsPerPage) {
  loading.value = true
  try {
    const result = await api.get<Page<Product | { project: Project; products: Ref[] }>>(config.value.path, {
      keyword: keyword.value,
      phase: phase.value,
      page,
      size,
    })
    rows.value = result.items.map((r) => ('project' in r ? { ...r.project, products: r.products } : r))
    pagination.value = { page: result.page, rowsPerPage: result.size, rowsNumber: result.total }
  } catch (e) {
    notifyError(e)
  } finally {
    loading.value = false
  }
}

onMounted(async () => {
  void load()
  try {
    phases.value = await api.get<Phase[]>(`/teams/${props.kind}/phases`)
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <page-header :title="config.label" :caption="config.caption">
    <q-btn
      v-if="auth.can('product.manage')"
      color="primary"
      icon="add"
      :label="`新增${config.label}`"
      @click="creating = true"
    />
  </page-header>
  <q-card flat bordered>
    <div class="row q-col-gutter-sm q-pa-md">
      <q-input
        v-model="keyword"
        class="col-12 col-sm-5"
        dense
        outlined
        clearable
        debounce="300"
        label="搜尋代碼或名稱"
        @update:model-value="load()"
      />
      <q-select
        v-model="phase"
        class="col-12 col-sm-3"
        dense
        outlined
        clearable
        emit-value
        map-options
        label="階段"
        :options="phases"
        option-value="code"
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
      :no-data-label="`沒有符合條件的${config.label}`"
      @request="load($event.pagination.page, $event.pagination.rowsPerPage)"
    >
      <template #body-cell-code="{ row }">
        <q-td><router-link :to="`${config.path}/${row.id}`">{{ row.code }}</router-link></q-td>
      </template>
      <template #body-cell-phase="{ row }">
        <q-td><q-badge outline color="primary" :label="row.phaseLabel" /></q-td>
      </template>
      <template #body-cell-state="{ row }">
        <q-td><q-badge :color="RUN_STATES[row.runState]?.color" :label="RUN_STATES[row.runState]?.label" /></q-td>
      </template>
    </q-table>
  </q-card>
  <subject-dialog
    v-if="creating"
    :kind="kind"
    :detail="null"
    @close="creating = false"
    @saved="router.push(`${config.path}/${$event}`)"
  />
</template>
