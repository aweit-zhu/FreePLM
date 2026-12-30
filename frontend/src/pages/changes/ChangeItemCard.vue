<script setup lang="ts">
import { useQuasar } from 'quasar'
import { computed, ref } from 'vue'
import { api } from '@/api/client'
import type { ChangeItem, ChangeView, StockDisposition } from '@/api/types'
import ComparisonView from '@/components/ComparisonView.vue'
import { KIND_LABELS } from '@/components/versions'
import { toOptions } from '@/pages/parts/parts'
import { notifyError } from '@/utils/notify'
import BomWork from './BomWork.vue'
import DocumentWork from './DocumentWork.vue'
import PartWork from './PartWork.vue'
import { ACTIONS, STOCK, pathOf } from './changes'

const props = defineProps<{ formId: number; item: ChangeItem; canEdit: boolean }>()
const emit = defineEmits<{ changed: [view?: ChangeView] }>()
const $q = useQuasar()
const WORKS = { PART: PartWork, BOM: BomWork, DOCUMENT: DocumentWork }

const editing = ref(false)
const work = ref<{ flush: () => Promise<boolean> } | null>(null)
const busy = ref(false)
/** 草稿可以在單據中編輯；是否能出庫由各項目自行判斷，因此不限申請人。 */
const editable = computed(() => props.item.status === 'DRAFT')
const label = computed(() => props.item.number + (props.item.kind === 'BOM' ? ' 的 BOM' : ''))
const needsStock = computed(() => props.item.kind === 'PART' && props.item.action !== 'RELEASE')

async function toggle() {
  if (editing.value && work.value && !(await work.value.flush())) {
    notifyError(new Error('還有內容未儲存，請先修正畫面上標示的欄位'))
    return
  }
  editing.value = !editing.value
}

async function run(action: () => Promise<ChangeView>) {
  busy.value = true
  try {
    emit('changed', await action())
  } catch (e) {
    notifyError(e)
  } finally {
    busy.value = false
  }
}

const setStock = (value: StockDisposition) =>
  run(() => api.put<ChangeView>(`/changes/${props.formId}/items/${props.item.id}`, { stockDisposition: value }))

function remove() {
  $q.dialog({
    title: `移除 ${label.value}`,
    message:
      props.item.action === 'REVISE' ? '這張單據建立的草稿版次會一併刪除，修改的內容無法復原。' : '只會從單據移除，資料本身不受影響。',
    cancel: { flat: true, label: '返回' },
    ok: { label: '移除', color: 'negative' },
  }).onOk(() => run(() => api.delete<ChangeView>(`/changes/${props.formId}/items/${props.item.id}`)))
}
</script>

<template>
  <q-card flat bordered class="q-mb-md" role="region" :aria-label="label">
    <q-card-section class="row items-center q-gutter-sm q-pb-sm">
      <q-badge :color="ACTIONS[item.action].color" :label="ACTIONS[item.action].label" />
      <div class="col">
        <router-link :to="pathOf(item.kind, item.subjectId)" class="text-weight-medium">{{ item.number }}</router-link>
        {{ item.name }}
        <span v-if="item.diff" class="text-grey-8">（{{ KIND_LABELS[item.kind] }} {{ item.diff.version }}）</span>
        <div v-if="item.heldBy" class="text-caption text-primary">{{ item.heldBy }}</div>
      </div>
      <q-select
        v-if="needsStock && canEdit"
        :model-value="item.stockDisposition"
        dense
        outlined
        emit-value
        map-options
        label="庫存處置"
        style="min-width: 150px"
        :aria-label="`${label} 的庫存處置`"
        :options="toOptions(STOCK)"
        :disable="busy"
        @update:model-value="setStock"
      />
      <span v-else-if="needsStock">庫存處置：{{ item.stockDisposition ? STOCK[item.stockDisposition] : '尚未指定' }}</span>
      <q-btn
        v-if="editable"
        flat
        color="primary"
        :label="editing ? '收合' : '修改內容'"
        :aria-label="`${editing ? '收合' : '修改內容'} ${label}`"
        :aria-expanded="editing"
        @click="toggle"
      />
      <q-btn v-if="canEdit" flat color="negative" label="移除" :aria-label="`移除 ${label}`" :disable="busy" @click="remove" />
    </q-card-section>
    <q-card-section v-if="editable && editing" class="q-pt-none">
      <component :is="WORKS[item.kind]" :id="item.subjectId" ref="work" @changed="emit('changed')" />
    </q-card-section>
    <q-card-section v-if="item.diff" class="q-pt-none">
      <div class="text-body2 text-weight-medium q-mb-xs">
        {{ item.diff.previous ? `與 ${item.diff.previous} 版的差異` : '首次發行的內容' }}<template v-if="item.heldBy">（不含尚未入庫的修改）</template>
      </div>
      <comparison-view
        :comparison="item.diff.comparison"
        :left="item.diff.previous ?? '（尚未發行）'"
        :right="item.diff.version"
        :all="false"
      />
    </q-card-section>
  </q-card>
</template>
