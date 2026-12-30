<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { api } from '@/api/client'
import type { AttributeField, Category, Option, PartDetail, PartMatch, PartScope, PartSource, Uom } from '@/api/types'
import AttributeInputs from '@/components/AttributeInputs.vue'
import { toInputs, toSubmit } from '@/utils/attributes'
import { fieldErrors } from '@/utils/form'
import { notifyError, notifySuccess } from '@/utils/notify'
import ScopeFields from './ScopeFields.vue'
import { SOURCES, categoryOptions, isReleased, selectedLabel, toOptions } from './parts'

const props = defineProps<{ detail: PartDetail | null }>()
const emit = defineEmits<{ close: []; saved: [id: number] }>()

const part = props.detail?.part
const draft = props.detail?.revisions[0]
/** 發行過的零件，單位、分類與歸屬不能在改版時修改。 */
const fixed = props.detail?.revisions.some(isReleased) ?? false

const form = reactive({
  partNumber: part?.partNumber ?? '',
  categoryId: part?.categoryId ?? null,
  uomId: part?.uomId ?? null,
  scope: (part?.scope ?? 'COMMON') as PartScope,
  name: draft?.name ?? '',
  specification: draft?.specification ?? '',
  source: (draft?.source ?? null) as PartSource | null,
})
const products = ref<Option[]>(props.detail?.products.map((p) => ({ value: p.id, label: `${p.code} ${p.name}` })) ?? [])
const attributes = ref(toInputs(draft?.attributes ?? {}))
const fields = ref<AttributeField[]>([])
const categories = ref<Category[]>([])
const uoms = ref<Uom[]>([])
const matches = ref<PartMatch[]>([])
const errors = ref<Record<string, string>>({})
const busy = ref(false)

const categoryList = computed(() => categoryOptions(categories.value).filter((c) => c.active || c.value === part?.categoryId))
const uomList = computed(() =>
  uoms.value
    .filter((u) => u.active || u.id === part?.uomId)
    .map((u) => ({ value: u.id, label: `${u.code} ${u.name}` })),
)
const exact = computed(() => matches.value.filter((m) => m.kind === 'EXACT'))
const similar = computed(() => matches.value.filter((m) => m.kind === 'SIMILAR'))
const complete = computed(
  () =>
    !!form.name.trim() &&
    !!form.categoryId &&
    !!form.uomId &&
    !!form.source &&
    (form.scope === 'COMMON' || products.value.length > 0),
)

watch(
  () => form.categoryId,
  async (categoryId) => {
    if (!categoryId) return
    try {
      const found = await api.get<AttributeField[]>('/attributes', { target: 'PART', categoryId })
      if (categoryId === form.categoryId) fields.value = found
    } catch (e) {
      notifyError(e)
    }
  },
  { immediate: true },
)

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
        partId: part?.id,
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

async function submit() {
  busy.value = true
  errors.value = {}
  try {
    const { partNumber, ...rest } = form
    const body = {
      ...rest,
      productIds: form.scope === 'DEDICATED' ? products.value.map((p) => p.value) : [],
      attributes: toSubmit(fields.value, attributes.value),
    }
    const saved = part
      ? await api.put<PartDetail>(`/parts/${part.id}`, { ...body, version: part.version })
      : await api.post<PartDetail>('/parts', { ...body, partNumber })
    notifySuccess(part ? '已儲存' : `已建立 ${saved.part.partNumber}`)
    emit('saved', saved.part.id)
    emit('close')
  } catch (e) {
    errors.value = fieldErrors(e)
  } finally {
    busy.value = false
  }
}

onMounted(async () => {
  try {
    ;[categories.value, uoms.value] = await Promise.all([api.get<Category[]>('/part-categories'), api.get<Uom[]>('/uoms')])
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <q-dialog model-value persistent @hide="emit('close')">
    <q-card style="width: 640px; max-width: 95vw">
      <q-form @submit="submit">
        <q-card-section>
          <h2 class="text-h6 q-my-none">{{ part ? `編輯 ${part.partNumber}` : '新增零件' }}</h2>
        </q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <q-input
            v-if="!part"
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
            已有完全相同的零件，不能重複建立。確實需要兩個料號時，請文管到該零件的「相似零件」放行給你。
            <div v-for="m in exact" :key="m.id">
              <router-link :to="`/parts/${m.id}`" target="_blank">{{ m.partNumber }}</router-link> {{ m.name }} {{ m.specification }}
            </div>
          </q-banner>
          <q-banner v-else-if="similar.length" rounded class="bg-orange-1 text-brown-10 q-mb-md" role="status">
            找到相似零件，請先確認能否沿用。繼續建立時，送簽前必須說明理由。
            <div v-for="m in similar" :key="m.id">
              <router-link :to="`/parts/${m.id}`" target="_blank">{{ m.partNumber }}</router-link> {{ m.name }} {{ m.specification }}
            </div>
          </q-banner>
          <scope-fields v-model:scope="form.scope" v-model:products="products" :errors="errors" :disable="fixed" />
          <attribute-inputs v-model="attributes" :fields="fields" :errors="errors" />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" :label="part ? '儲存' : '建立'" :loading="busy" :disable="!complete" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
