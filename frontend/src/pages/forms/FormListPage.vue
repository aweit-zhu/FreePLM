<script setup lang="ts">
import type { QTableColumn } from 'quasar'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api } from '@/api/client'
import type { FormRow, FormType, Option, Page, SubjectDetail } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { CHANGE_TYPES } from '@/pages/changes/changes'
import { searchPeople, searchProducts, searchProjects } from '@/pages/products/kinds'
import { formatTime } from '@/utils/audit'
import { notifyError } from '@/utils/notify'
import FormDialog from './FormDialog.vue'
import FormStateBadge from './FormStateBadge.vue'
import { CATEGORIES } from './forms'

const route = useRoute()
const router = useRouter()
const types = ref<FormType[]>([])
const rows = ref<FormRow[]>([])
const filter = reactive({
  keyword: '' as string | null,
  state: null as string | null,
  item: '' as string | null,
  urgency: null as string | null,
  effectiveFrom: null as string | null,
  effectiveTo: null as string | null,
})
const owner = ref<Option | null>(null)
const product = ref<Option | null>(null)
const project = ref<Option | null>(null)
const affectedProduct = ref<Option | null>(null)
const loading = ref(false)
const creating = ref(false)
const pagination = ref({ page: 1, rowsPerPage: 20, rowsNumber: 0 })

/** 類型存在網址，可以直接分享某一種單據的清單。 */
const typeId = computed(() => Number(route.query.type) || null)
const type = computed(() => types.value.find((t) => t.id === typeId.value))
/** 由首頁統計開啟時，以負責或影響產品（專案）的單據篩選，條件與統計相同。 */
const related = computed(() => {
  const product = Number(route.query.relatedProduct) || undefined
  const project = Number(route.query.relatedProject) || undefined
  return { product, project }
})
const relatedLabel = ref('')

/** 選定類型時以該類型的狀態篩選，否則以共用的分類篩選。 */
const stateOptions = computed(() =>
  type.value
    ? type.value.states.map((s) => ({ value: s.code, label: s.label }))
    : Object.entries(CATEGORIES).map(([value, { label }]) => ({ value, label })),
)

/** 緊急程度只有 ECR 使用，選項取自單據設定。 */
const urgencies = computed(() =>
  type.value?.code === 'ECR' ? type.value.fields.find((f) => f.key === 'urgency')?.options.choices : undefined,
)

/** 只有發行類單據有生效日。 */
const hasEffectiveDate = computed(() => CHANGE_TYPES.includes(type.value?.code ?? ''))

const columns = computed<QTableColumn<FormRow>[]>(() => [
  { name: 'formNumber', label: '單據編號', field: (r) => r.form.formNumber, align: 'left' },
  { name: 'title', label: '標題', field: (r) => r.form.title, align: 'left', style: 'white-space: normal; min-width: 200px' },
  ...(type.value ? [] : [{ name: 'type', label: '類型', field: (r: FormRow) => r.form.typeName, align: 'left' as const }]),
  { name: 'state', label: '狀態', field: (r) => r.form.stateLabel, align: 'left' },
  ...(urgencies.value ? [{ name: 'urgency', label: '緊急程度', field: (r: FormRow) => r.form.urgency || '—', align: 'left' as const }] : []),
  { name: 'owner', label: '申請人', field: (r) => r.form.ownerName, align: 'left' },
  { name: 'team', label: '負責團隊', field: (r) => `${r.form.teamCode} ${r.form.teamName}`, align: 'left' },
  ...(type.value?.fields ?? [])
    .filter((f) => f.searchable)
    .map((f) => ({ name: f.key, label: f.label, field: (r: FormRow) => r.values[f.key]?.text ?? '—', align: 'left' as const })),
  ...(hasEffectiveDate.value
    ? [{ name: 'effectiveDate', label: '生效日', field: (r: FormRow) => r.form.effectiveDate ?? '—', align: 'left' as const }]
    : []),
  { name: 'updatedAt', label: '更新時間', field: (r) => formatTime(r.form.updatedAt), align: 'left' },
])

let latest = 0
async function load(page = 1, size = pagination.value.rowsPerPage) {
  const request = ++latest
  loading.value = true
  try {
    const result = await api.get<Page<FormRow>>('/forms', {
      keyword: filter.keyword,
      typeId: typeId.value,
      [typeId.value ? 'state' : 'category']: filter.state,
      ownerId: owner.value?.value,
      productId: product.value?.value,
      projectId: project.value?.value,
      affectedProductId: affectedProduct.value?.value,
      relatedProductId: related.value.product,
      relatedProjectId: related.value.project,
      item: filter.item,
      urgency: filter.urgency,
      effectiveFrom: filter.effectiveFrom || undefined,
      effectiveTo: filter.effectiveTo || undefined,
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

const selectType = (id: number | null) =>
  router.replace({
    query: { type: id ?? undefined, relatedProduct: related.value.product, relatedProject: related.value.project },
  })
async function clearRelated() {
  await router.replace({ query: { type: typeId.value ?? undefined } })
  void load()
}
watch(typeId, () => {
  if (route.path !== '/forms') return
  filter.state = null
  filter.urgency = null
  filter.effectiveFrom = null
  filter.effectiveTo = null
  // 不同類型的屬性代碼可能相同，避免舊資料顯示在新的欄位
  rows.value = []
  void load()
})

/** 由已發行的資料提出 ECR 時，網址帶有「種類-編號」，建立後直接加入受影響項目。 */
async function created(id: number) {
  const [, kind, subjectId] = /^(PART|BOM|DOCUMENT)-(\d+)$/.exec(String(route.query.item)) ?? []
  if (kind) {
    try {
      await api.post(`/ecrs/${id}/items`, { kind, id: Number(subjectId) })
    } catch (e) {
      notifyError(e)
    }
  }
  await router.push(`/forms/${id}`)
}

onMounted(async () => {
  try {
    types.value = await api.get<FormType[]>('/form-types')
    // 其他頁面可以直接開啟指定類型的新增畫面
    creating.value = !!route.query.create && !!type.value?.canCreate
    if (type.value && typeof route.query.state === 'string') filter.state = route.query.state
    const { product: productId, project: projectId } = related.value
    if (productId || projectId) {
      const path = productId ? `/products/${productId}` : `/projects/${projectId}`
      const found = await api.get<SubjectDetail>(path)
      const subject = (found.product ?? found.project)!
      relatedLabel.value = `${productId ? '產品' : '專案'} ${subject.code} ${subject.name}`
    }
  } catch (e) {
    notifyError(e)
  }
  await load()
})
</script>

<template>
  <page-header title="單據" caption="變更申請與其他需要簽核的單據。">
    <q-btn v-if="types.some((t) => t.canCreate)" color="primary" icon="add" label="新增單據" @click="creating = true" />
  </page-header>
  <q-card flat bordered>
    <div class="row q-col-gutter-sm q-pa-md">
      <q-input
        v-model="filter.keyword"
        class="col-12 col-md-6"
        dense
        outlined
        clearable
        debounce="300"
        label="搜尋單據編號或標題"
        @update:model-value="load()"
      />
      <q-select
        :model-value="typeId"
        class="col-6 col-md-3"
        dense
        outlined
        clearable
        emit-value
        map-options
        label="類型"
        :options="types.map((t) => ({ value: t.id, label: t.active ? t.name : `${t.name}（已停用）` }))"
        @update:model-value="selectType"
      />
      <q-select
        v-model="filter.state"
        class="col-6 col-md-3"
        dense
        outlined
        clearable
        emit-value
        map-options
        label="狀態"
        :options="stateOptions"
        @update:model-value="load()"
      />
      <remote-select
        v-model="owner"
        class="col-12 col-sm-4"
        dense
        hide-bottom-space
        clearable
        label="申請人"
        :search="searchPeople"
        @update:model-value="load()"
      />
      <remote-select
        v-model="product"
        class="col-6 col-sm-4"
        dense
        hide-bottom-space
        clearable
        label="負責的產品"
        :search="searchProducts"
        @update:model-value="load()"
      />
      <remote-select
        v-model="project"
        class="col-6 col-sm-4"
        dense
        hide-bottom-space
        clearable
        label="負責的專案"
        :search="searchProjects"
        @update:model-value="load()"
      />
      <q-input
        v-model="filter.item"
        class="col-12 col-sm-4"
        dense
        outlined
        clearable
        debounce="300"
        label="受影響項目（料號或文件編號）"
        @update:model-value="load()"
      />
      <remote-select
        v-model="affectedProduct"
        class="col-6 col-sm-4"
        dense
        hide-bottom-space
        clearable
        label="受影響的產品"
        :search="searchProducts"
        @update:model-value="load()"
      />
      <q-select
        v-if="urgencies"
        v-model="filter.urgency"
        class="col-6 col-sm-4"
        dense
        outlined
        clearable
        label="緊急程度"
        :options="urgencies"
        @update:model-value="load()"
      />
      <template v-if="hasEffectiveDate">
        <q-input
          v-for="[key, label] in [['effectiveFrom', '生效日（起）'], ['effectiveTo', '生效日（迄）']] as const"
          :key="key"
          v-model="filter[key]"
          class="col-6 col-sm-4 col-md-2"
          dense
          outlined
          clearable
          stack-label
          type="date"
          debounce="300"
          :label="label"
          @update:model-value="load()"
        />
      </template>
    </div>
    <div v-if="related.product || related.project" class="q-px-md q-pb-sm">
      <q-chip removable color="blue-1" text-color="primary" remove-aria-label="取消這個條件" @remove="clearRelated">
        {{ relatedLabel }}：由它負責或受影響的單據
      </q-chip>
    </div>
    <q-table
      v-model:pagination="pagination"
      flat
      :rows="rows"
      :columns="columns"
      :row-key="(r: FormRow) => r.form.id"
      :loading="loading"
      :rows-per-page-options="[20, 50, 100]"
      no-data-label="沒有符合條件的單據"
      @request="load($event.pagination.page, $event.pagination.rowsPerPage)"
    >
      <template #body-cell-formNumber="{ row }">
        <q-td><router-link :to="`/forms/${row.form.id}`">{{ row.form.formNumber }}</router-link></q-td>
      </template>
      <template #body-cell-state="{ row }">
        <q-td><form-state-badge :category="row.form.category" :label="row.form.stateLabel" /></q-td>
      </template>
      <template #body-cell-owner="{ row }">
        <q-td>{{ row.form.ownerName }}{{ row.form.ownerActive ? '' : '（已停用）' }}</q-td>
      </template>
    </q-table>
  </q-card>
  <form-dialog
    v-if="creating"
    :types="types"
    :type-id="typeId"
    @close="creating = false"
    @saved="created"
  />
</template>
