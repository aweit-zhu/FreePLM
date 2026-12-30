<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { api } from '@/api/client'
import type { AttributeField, Category, Option, PartContent, PartMatch, PartScope, PartSource, Uom } from '@/api/types'
import AttributeInputs from '@/components/AttributeInputs.vue'
import { toInputs, toSubmit } from '@/utils/attributes'
import { notifyError } from '@/utils/notify'
import ScopeFields from './ScopeFields.vue'
import { SOURCES, categoryOptions, selectedLabel, toOptions } from './parts'

/** 零件的輸入欄位，用於新增與出庫後的編輯。必填欄位未填時 change 為 null。 */
const props = defineProps<{
  initial?: PartContent
  /** 編輯時的零件，相似零件的比對會排除自己。 */
  partId?: number
  productOptions?: Option[]
  /** 發行過的零件，單位、分類與歸屬不能在改版時修改。 */
  fixed?: boolean
  errors: Record<string, string>
}>()
const emit = defineEmits<{ change: [body: Record<string, unknown> | null] }>()

const form = reactive({
  partNumber: '',
  categoryId: props.initial?.categoryId ?? null,
  uomId: props.initial?.uomId ?? null,
  scope: (props.initial?.scope ?? 'COMMON') as PartScope,
  name: props.initial?.name ?? '',
  specification: props.initial?.specification ?? '',
  source: (props.initial?.source ?? null) as PartSource | null,
})
const products = ref<Option[]>(props.productOptions ?? [])
const attributes = ref(toInputs(props.initial?.attributes ?? {}))
const fields = ref<AttributeField[]>([])
/** fields 所屬的分類；與目前選擇不同時代表仍在載入。 */
const fieldsOf = ref<number | null>(null)
const categories = ref<Category[]>([])
const uoms = ref<Uom[]>([])
const matches = ref<PartMatch[]>([])
const ready = ref(false)

const categoryList = computed(() =>
  categoryOptions(categories.value).filter((c) => c.active || c.value === props.initial?.categoryId),
)
const uomList = computed(() =>
  uoms.value
    .filter((u) => u.active || u.id === props.initial?.uomId)
    .map((u) => ({ value: u.id, label: `${u.code} ${u.name}` })),
)
const exact = computed(() => matches.value.filter((m) => m.kind === 'EXACT'))
const similar = computed(() => matches.value.filter((m) => m.kind === 'SIMILAR'))

const body = computed(() => {
  const complete =
    !!form.name.trim() &&
    !!form.categoryId &&
    form.categoryId === fieldsOf.value &&
    !!form.uomId &&
    !!form.source &&
    (form.scope === 'COMMON' || products.value.length > 0)
  if (!complete) return null
  const { partNumber, ...rest } = form
  return {
    ...rest,
    ...(props.initial ? {} : { partNumber }),
    productIds: form.scope === 'DEDICATED' ? products.value.map((p) => p.value) : [],
    attributes: toSubmit(fields.value, attributes.value),
  }
})

async function loadFields() {
  const { categoryId } = form
  if (!categoryId) return
  const found = await api.get<AttributeField[]>('/attributes', { target: 'PART', categoryId })
  if (categoryId !== form.categoryId) return
  fields.value = found
  fieldsOf.value = categoryId
}

// 輸入停頓後列出相同與相似的零件
let latest = 0
watch(
  () => [form.categoryId, form.name, form.specification],
  async () => {
    const request = ++latest
    if (!form.categoryId || !form.name.trim()) {
      matches.value = []
      return
    }
    await new Promise((resolve) => setTimeout(resolve, 300))
    if (request !== latest) return
    try {
      const found = await api.post<PartMatch[]>('/parts/check-duplicates', {
        partId: props.partId,
        categoryId: form.categoryId,
        name: form.name,
        specification: form.specification,
      })
      if (request === latest) matches.value = found
    } catch (e) {
      notifyError(e)
    }
  },
  { immediate: true },
)

onMounted(async () => {
  try {
    ;[categories.value, uoms.value] = await Promise.all([
      api.get<Category[]>('/part-categories'),
      api.get<Uom[]>('/uoms'),
      loadFields(),
    ])
  } catch (e) {
    notifyError(e)
  }
  ready.value = true
  // 載入完成後才開始監看，沒有修改時不會觸發儲存
  watch(
    () => JSON.stringify(body.value),
    () => emit('change', body.value),
  )
  watch(
    () => form.categoryId,
    () => loadFields().catch(notifyError),
  )
})
</script>

<template>
  <q-linear-progress v-if="!ready" indeterminate />
  <template v-else>
    <q-input
      v-if="!initial"
      v-model="form.partNumber"
      class="q-mb-md"
      outlined
      label="料號"
      maxlength="40"
      autocomplete="off"
      hint="不填時依分類自動編號，建立後不能修改"
      :error="!!errors.partNumber"
      :error-message="errors.partNumber"
    />
    <div class="row q-col-gutter-sm">
      <q-select
        v-model="form.categoryId"
        class="col-12 col-sm-6"
        outlined
        emit-value
        map-options
        label="分類"
        :options="categoryList"
        :display-value="selectedLabel(categoryList, form.categoryId)"
        :disable="fixed"
        :error="!!errors.categoryId"
        :error-message="errors.categoryId"
      />
      <q-select
        v-model="form.uomId"
        class="col-6 col-sm-3"
        outlined
        emit-value
        map-options
        label="單位"
        :options="uomList"
        :disable="fixed"
        :error="!!errors.uomId"
        :error-message="errors.uomId"
      />
      <q-select
        v-model="form.source"
        class="col-6 col-sm-3"
        outlined
        emit-value
        map-options
        label="來源"
        :options="toOptions(SOURCES)"
      />
    </div>
    <q-input v-model="form.name" outlined label="名稱" maxlength="200" :error="!!errors.name" :error-message="errors.name" />
    <q-input v-model="form.specification" outlined type="textarea" rows="2" autogrow label="規格" maxlength="5000" />
    <q-banner v-if="exact.length" rounded class="bg-red-1 text-red-10 q-mb-md" role="alert">
      已有完全相同的零件，不能{{ initial ? '入庫' : '重複建立' }}。確實需要兩個料號時，請文管到該零件的「相似零件」放行給你。
      <div v-for="m in exact" :key="m.id">
        <router-link :to="`/parts/${m.id}`" target="_blank">{{ m.partNumber }}</router-link> {{ m.name }} {{ m.specification }}
      </div>
    </q-banner>
    <q-banner v-else-if="similar.length" rounded class="bg-orange-1 text-brown-10 q-mb-md" role="status">
      找到相似零件，請先確認能否沿用。繼續使用時，送簽前必須說明理由。
      <div v-for="m in similar" :key="m.id">
        <router-link :to="`/parts/${m.id}`" target="_blank">{{ m.partNumber }}</router-link> {{ m.name }} {{ m.specification }}
      </div>
    </q-banner>
    <scope-fields v-model:scope="form.scope" v-model:products="products" :errors="errors" :disable="fixed" />
    <attribute-inputs v-model="attributes" :fields="fields" :errors="errors" />
  </template>
</template>
