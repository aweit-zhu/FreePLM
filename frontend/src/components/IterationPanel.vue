<script setup lang="ts">
import { useQuasar } from 'quasar'
import { computed, onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { Comparison, Iteration, VersionKind } from '@/api/types'
import { formatTime } from '@/utils/audit'
import { notifyError, notifySuccess } from '@/utils/notify'
import ComparisonView from './ComparisonView.vue'

/** 所有大版次的小版本：查看歷程、比對任兩個版本，出庫者可載入先前的內容。 */
const props = defineProps<{ kind: VersionKind; subjectId: number; revisionId: number; editing: boolean }>()
const emit = defineEmits<{ restored: [] }>()
const $q = useQuasar()
const iterations = ref<Iteration[]>([])
const selected = ref<number[]>([])
const result = ref<{ left: string; right: string; comparison: Comparison } | null>(null)
const all = ref(false)
const labelOf = (i: Iteration) => `${i.rev}.${i.iterationNo}`
/** 較舊的在左側。清單由新到舊，因此以清單位置判斷。 */
const pair = computed(() => iterations.value.filter((i) => selected.value.includes(i.id)).reverse())

async function compare() {
  try {
    result.value = await api.get(`/versions/${props.kind}/compare`, { left: pair.value[0]!.id, right: pair.value[1]!.id })
  } catch (e) {
    notifyError(e)
  }
}

function restore(i: Iteration) {
  $q.dialog({
    title: `載入 ${labelOf(i)} 的內容`,
    message: '目前尚未入庫的修改會被取代。入庫後才會成為新的小版本，既有歷程不變。',
    cancel: { flat: true, label: '取消' },
    ok: { label: '載入', color: 'primary' },
  }).onOk(async () => {
    try {
      await api.post(`/versions/${props.kind}/${props.revisionId}/restore`, { iterationId: i.id })
      notifySuccess(`已載入 ${labelOf(i)} 的內容`)
      emit('restored')
    } catch (e) {
      notifyError(e)
    }
  })
}

onMounted(async () => {
  try {
    iterations.value = await api.get<Iteration[]>(`/versions/${props.kind}/iterations`, { subjectId: props.subjectId })
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <div class="row items-center q-mb-sm">
    <span class="col text-body2 text-grey-8">勾選兩個版本後可以比對內容。</span>
    <q-btn outline color="primary" label="比對" :disable="pair.length !== 2" @click="compare" />
  </div>
  <q-markup-table flat bordered wrap-cells>
    <thead>
      <tr>
        <th class="text-left">比對</th>
        <th class="text-left">版本</th>
        <th class="text-left">入庫者與時間</th>
        <th class="text-left">說明</th>
        <th class="text-right">操作</th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="i in iterations" :key="i.id">
        <td>
          <q-checkbox
            v-model="selected"
            dense
            :val="i.id"
            :aria-label="`比對 ${labelOf(i)}`"
            :disable="selected.length === 2 && !selected.includes(i.id)"
          />
        </td>
        <td>{{ labelOf(i) }} <q-badge v-if="i.released" class="q-ml-sm" color="positive" :label="`發行為 ${i.rev} 版`" /></td>
        <td>{{ i.createdByName ?? '系統' }}<br />{{ formatTime(i.createdAt) }}</td>
        <td class="prewrap">{{ i.note || '—' }}</td>
        <td class="text-right">
          <q-btn
            v-if="editing && i.revisionId === revisionId"
            flat
            dense
            color="primary"
            label="載入"
            :aria-label="`載入 ${labelOf(i)}`"
            @click="restore(i)"
          />
        </td>
      </tr>
    </tbody>
  </q-markup-table>

  <q-dialog :model-value="!!result" @update:model-value="result = null">
    <q-card v-if="result" style="width: 860px; max-width: 95vw">
      <q-card-section class="row items-center">
        <h2 class="col text-h6 q-my-none">比對 {{ result.left }} 與 {{ result.right }}</h2>
        <q-toggle v-model="all" label="顯示全部內容" />
        <q-btn v-close-popup flat round icon="close" aria-label="關閉" />
      </q-card-section>
      <q-card-section class="q-pt-none">
        <comparison-view :comparison="result.comparison" :left="result.left" :right="result.right" :all="all" />
      </q-card-section>
    </q-card>
  </q-dialog>
</template>
