<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { api } from '@/api/client'
import type { BomDetail, BomLine, BomWarning, Option, Page, PartRow } from '@/api/types'
import AttributeInputs from '@/components/AttributeInputs.vue'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { isReleased } from '@/pages/parts/parts'
import { toInputs } from '@/utils/attributes'
import { notifyError } from '@/utils/notify'
import { type EditLine, isPositiveInteger, isQuantity, nextLineNo, sortLines, toBody, toEditLine } from './structure'

/** 出庫者的明細編輯畫面。內容有誤或未填完時 change 為 null。 */
const props = defineProps<{ detail: BomDetail; errors: Record<string, string>; warnings: BomWarning[] }>()
const emit = defineEmits<{ change: [body: Record<string, unknown> | null] }>()

const { content } = props.detail
const header = reactive({
  description: content.description,
  baseQuantity: String(content.baseQuantity),
  attributes: toInputs(content.attributes),
})
const lines = ref<EditLine[]>(content.lines.map(toEditLine))
const opened = ref(new Set<number>())
const parts = reactive(
  new Map(props.detail.components.map((c) => [c.id, { partNumber: c.partNumber, name: c.name, uomCode: c.uomCode, obsolete: !!c.obsoleteFrom }])),
)
const partOf = (id: number) => parts.get(id) ?? { partNumber: '（找不到零件）', name: '', uomCode: '', obsolete: false }
/** 移除後可以復原的內容：前一個已發行版次，尚未發行過時為開始編輯時的內容。 */
const base = ref<BomLine[]>(content.lines)
const removed = computed(() => base.value.filter((b) => !lines.value.some((l) => l.partId === b.partId)))
onMounted(async () => {
  const previous = props.detail.revisions.slice(1).find(isReleased)
  if (!previous) return
  try {
    const found = await api.get<BomDetail>(`/boms/${props.detail.bom.id}`, { revisionId: previous.id })
    for (const c of found.components) {
      if (!parts.has(c.id)) parts.set(c.id, { partNumber: c.partNumber, name: c.name, uomCode: c.uomCode, obsolete: !!c.obsoleteFrom })
    }
    base.value = found.content.lines
  } catch (e) {
    notifyError(e)
  }
})

/** 項次已被使用時接在最後。 */
function restore(line: BomLine) {
  const used = lines.value.some((l) => Number(l.lineNo) === line.lineNo)
  lines.value = sortLines([...lines.value, toEditLine({ ...line, lineNo: used ? nextLineNo(lines.value) : line.lineNo })])
}

const adding = ref<Option | null>(null)
const addingSubstitute = ref<Option | null>(null)

const body = computed(() => toBody(header, lines.value, props.detail.attributes, props.detail.lineAttributes))
watch(
  () => JSON.stringify(body.value),
  () => emit('change', body.value),
)

/** 後端回報的錯誤以項次排序後的順序對應到明細。 */
const errorsByLine = computed(() => {
  const sorted = sortLines(lines.value)
  const result = new Map<number, Record<string, string>>()
  for (const [field, message] of Object.entries(props.errors)) {
    const [, index, name] = /^lines\[(\d+)\]\.(.+)$/.exec(field) ?? []
    const line = index === undefined ? undefined : sorted[Number(index)]
    if (line) result.set(line.key, { ...result.get(line.key), [name!]: message })
  }
  return result
})
const errorOf = (l: EditLine, field: string) => errorsByLine.value.get(l.key)?.[field]
const quantityError = (text: string, found?: string) => (isQuantity(text) ? found : '請輸入數字')
/** 收合時也要看得到下方欄位的錯誤。 */
const hiddenErrors = (l: EditLine) =>
  Object.entries(errorsByLine.value.get(l.key) ?? {})
    .filter(([field]) => field.startsWith('substitutes') || field.startsWith('attributes'))
    .map(([, message]) => message)
const warningOf = (l: EditLine) => props.warnings.find((w) => w.partId === l.partId)?.message

async function search(keyword: string): Promise<Option[]> {
  const { items } = await api.get<Page<PartRow>>('/parts', { keyword })
  return items
    .filter((p) => p.id !== props.detail.bom.partId)
    .map((p) => {
      parts.set(p.id, { partNumber: p.partNumber, name: p.name, uomCode: p.uomCode, obsolete: !!p.obsoleteFrom })
      return { value: p.id, label: `${p.partNumber} ${p.name}` }
    })
}

watch(adding, (option) => {
  if (!option) return
  adding.value = null
  const existing = lines.value.find((l) => l.partId === option.value)
  if (existing) return notifyError(new Error(`${partOf(option.value).partNumber} 已在項次 ${existing.lineNo}，請直接修改用量`))
  lines.value.push(
    toEditLine({
      lineNo: nextLineNo(lines.value),
      partId: option.value,
      quantity: 1,
      referenceDesignator: '',
      attributes: {},
      remark: '',
      substitutes: [],
    }),
  )
})

function addSubstitute(line: EditLine, option: Option | null) {
  addingSubstitute.value = null
  if (option) line.substitutes.push({ partId: option.value, quantity: line.quantity })
}

function toggle(l: EditLine) {
  const next = new Set(opened.value)
  if (!next.delete(l.key)) next.add(l.key)
  opened.value = next
}

/** 與相鄰的明細交換項次。 */
function move(index: number, step: number) {
  const a = lines.value[index]!
  const b = lines.value[index + step]!
  ;[a.lineNo, b.lineNo] = [b.lineNo, a.lineNo]
  lines.value = sortLines(lines.value)
}

function moveSubstitute(line: EditLine, index: number) {
  const [moved] = line.substitutes.splice(index, 1)
  line.substitutes.splice(index - 1, 0, moved!)
}
</script>

<template>
  <div class="row q-col-gutter-sm">
    <q-input v-model="header.description" class="col-12 col-md-8" outlined label="BOM 說明" maxlength="500" hide-bottom-space />
    <q-input
      v-model="header.baseQuantity"
      class="col-12 col-md-4"
      outlined
      inputmode="numeric"
      label="基準數量"
      hint="明細的用量可以做出幾個成品"
      :error="!isPositiveInteger(header.baseQuantity) || !!errors.baseQuantity"
      :error-message="errors.baseQuantity ?? '須為大於 0 的整數'"
    />
  </div>
  <attribute-inputs v-model="header.attributes" class="q-mt-sm" :fields="detail.attributes" :errors="errors" />
  <remote-select v-model="adding" class="q-mt-md" label="加入子零件（輸入料號、名稱或規格）" :search="search" hide-bottom-space />

  <q-markup-table v-if="lines.length" class="q-mt-md bom-lines" flat bordered dense wrap-cells>
    <thead>
      <tr>
        <th class="text-left" style="width: 84px">項次</th>
        <th class="text-left">子零件</th>
        <th class="text-left" style="width: 150px">用量</th>
        <th class="text-left" style="width: 200px">位號</th>
        <th class="text-left" style="width: 180px">備註</th>
        <th class="text-right" style="width: 220px">操作</th>
      </tr>
    </thead>
    <tbody>
      <template v-for="(l, i) in lines" :key="l.key">
        <tr>
          <td>
            <q-input
              v-model="l.lineNo"
              dense
              outlined
              hide-bottom-space
              inputmode="numeric"
              :aria-label="`${partOf(l.partId).partNumber} 的項次`"
              :error="!isPositiveInteger(l.lineNo) || !!errorOf(l, 'lineNo')"
              :error-message="errorOf(l, 'lineNo') ?? '須為整數'"
              @blur="lines = sortLines(lines)"
            />
          </td>
          <td>
            <router-link :to="`/parts/${l.partId}`" target="_blank">{{ partOf(l.partId).partNumber }}</router-link>
            {{ partOf(l.partId).name }}
            <q-badge v-if="partOf(l.partId).obsolete" color="grey-9" label="已停用" />
            <div v-if="errorOf(l, 'partId')" class="text-negative text-caption" role="alert">{{ errorOf(l, 'partId') }}</div>
            <div v-if="warningOf(l)" class="text-orange-10 text-caption">提醒：{{ warningOf(l) }}</div>
            <div v-for="m in hiddenErrors(l)" :key="m" class="text-negative text-caption">{{ m }}</div>
          </td>
          <td>
            <q-input
              v-model="l.quantity"
              dense
              outlined
              hide-bottom-space
              inputmode="decimal"
              :suffix="partOf(l.partId).uomCode"
              :aria-label="`${partOf(l.partId).partNumber} 的用量`"
              :error="!!quantityError(l.quantity, errorOf(l, 'quantity'))"
              :error-message="quantityError(l.quantity, errorOf(l, 'quantity'))"
            />
          </td>
          <td>
            <q-input
              v-model="l.referenceDesignator"
              dense
              outlined
              autogrow
              maxlength="5000"
              :aria-label="`${partOf(l.partId).partNumber} 的位號`"
            />
          </td>
          <td>
            <q-input v-model="l.remark" dense outlined maxlength="1000" :aria-label="`${partOf(l.partId).partNumber} 的備註`" />
          </td>
          <td class="text-right text-no-wrap">
            <q-btn
              flat
              dense
              color="primary"
              :label="`其他（${l.substitutes.length}）`"
              :aria-label="`${partOf(l.partId).partNumber} 的替代料與其他屬性`"
              :aria-expanded="opened.has(l.key)"
              @click="toggle(l)"
            />
            <q-btn flat dense round icon="arrow_upward" aria-label="上移" :disable="!i" @click="move(i, -1)" />
            <q-btn flat dense round icon="arrow_downward" aria-label="下移" :disable="i === lines.length - 1" @click="move(i, 1)" />
            <q-btn
              flat
              dense
              round
              color="negative"
              icon="delete"
              :aria-label="`刪除 ${partOf(l.partId).partNumber}`"
              @click="lines.splice(i, 1)"
            />
          </td>
        </tr>
        <tr v-if="opened.has(l.key)" class="bg-grey-1">
          <td />
          <td colspan="5" class="q-pb-md">
            <div class="text-weight-medium q-my-sm">替代料（依優先順序）</div>
            <div v-for="(s, j) in l.substitutes" :key="s.partId" class="row q-col-gutter-sm items-center q-mb-xs">
              <div class="col">
                {{ j + 1 }}. {{ partOf(s.partId).partNumber }} {{ partOf(s.partId).name }}
                <div v-if="errorOf(l, `substitutes[${j}].partId`)" class="text-negative text-caption">
                  {{ errorOf(l, `substitutes[${j}].partId`) }}
                </div>
              </div>
              <q-input
                v-model="s.quantity"
                class="col-3"
                dense
                outlined
                hide-bottom-space
                inputmode="decimal"
                label="替代用量"
                :suffix="partOf(s.partId).uomCode"
                :error="!!quantityError(s.quantity, errorOf(l, `substitutes[${j}].quantity`))"
                :error-message="quantityError(s.quantity, errorOf(l, `substitutes[${j}].quantity`))"
              />
              <div class="col-auto">
                <q-btn flat dense round icon="arrow_upward" aria-label="提高優先順序" :disable="!j" @click="moveSubstitute(l, j)" />
                <q-btn
                  flat
                  dense
                  round
                  color="negative"
                  icon="delete"
                  :aria-label="`刪除替代料 ${partOf(s.partId).partNumber}`"
                  @click="l.substitutes.splice(j, 1)"
                />
              </div>
            </div>
            <remote-select
              v-model="addingSubstitute"
              dense
              hide-bottom-space
              label="加入替代料"
              style="max-width: 480px"
              :search="search"
              @update:model-value="addSubstitute(l, $event as Option | null)"
            />
            <div v-if="detail.lineAttributes.length" class="q-mt-md" style="max-width: 480px">
              <attribute-inputs v-model="l.attributes" :fields="detail.lineAttributes" :errors="errorsByLine.get(l.key)" />
            </div>
          </td>
        </tr>
      </template>
    </tbody>
  </q-markup-table>
  <p v-else class="text-grey-8 q-mt-md">還沒有子零件。</p>
  <section v-if="removed.length" class="q-mt-md" aria-label="已移除的子零件">
    <div class="text-weight-medium">已移除的子零件</div>
    <div v-for="r in removed" :key="r.partId" class="row items-center q-gutter-x-sm">
      <s>{{ partOf(r.partId).partNumber }} {{ partOf(r.partId).name }}，用量 {{ r.quantity }}</s>
      <q-btn flat dense color="primary" label="復原" :aria-label="`復原 ${partOf(r.partId).partNumber}`" @click="restore(r)" />
    </div>
  </section>
</template>

<style scoped>
.bom-lines td {
  vertical-align: top;
}
</style>
