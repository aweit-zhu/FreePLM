<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { WorkItem, WorkKind } from '@/api/types'
import { formatTime } from '@/utils/audit'
import { notifyError } from '@/utils/notify'
import { WORK_KINDS, workLink } from './dashboard'

/** 需要自己處理的工作，逾期的排在最前面。 */
const SHOWN = 10
const items = ref<WorkItem[] | null>(null)
const kind = ref<WorkKind | null>(null)
const all = ref(false)
const kinds = computed(() =>
  (Object.keys(WORK_KINDS) as WorkKind[]).map((k) => ({ kind: k, count: items.value!.filter((w) => w.kind === k).length })).filter((k) => k.count),
)
const filtered = computed(() => items.value!.filter((w) => !kind.value || w.kind === kind.value))
const shown = computed(() => (all.value ? filtered.value : filtered.value.slice(0, SHOWN)))
const overdue = computed(() => items.value!.filter((w) => w.overdue).length)

onMounted(async () => {
  try {
    items.value = await api.get<WorkItem[]>('/dashboard/work')
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <q-card flat bordered class="q-mb-md">
    <q-card-section class="row items-center q-gutter-sm">
      <h2 class="text-h6 q-my-none q-mr-sm">我的待辦</h2>
      <q-badge v-if="items && overdue" color="negative" class="q-pa-xs" :label="`${overdue} 件逾期`" />
      <template v-if="items?.length">
        <q-chip
          v-for="k in kinds"
          :key="k.kind"
          clickable
          :outline="kind !== k.kind"
          :color="WORK_KINDS[k.kind].color"
          :text-color="kind === k.kind ? 'white' : undefined"
          :aria-pressed="kind === k.kind"
          @click="((kind = kind === k.kind ? null : k.kind), (all = false))"
        >
          {{ WORK_KINDS[k.kind].label }} {{ k.count }}
        </q-chip>
      </template>
    </q-card-section>
    <q-separator />
    <q-card-section v-if="items && !items.length" class="text-grey-8">
      目前沒有需要你處理的工作。輪到你簽核、有人指派執行項目，或你出庫資料、提出單據後，會顯示在這裡。
    </q-card-section>
    <q-markup-table v-else-if="items" flat wrap-cells>
      <thead>
        <tr>
          <th class="text-left">種類</th>
          <th class="text-left">單據或資料</th>
          <th class="text-left">說明</th>
          <th class="text-left">期限</th>
          <th class="text-left gt-xs">開始時間</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="(w, i) in shown" :key="`${w.kind}-${w.subjectId}-${i}`">
          <td><q-badge :color="WORK_KINDS[w.kind].color" :label="WORK_KINDS[w.kind].label" /></td>
          <td>
            <router-link :to="workLink(w)">{{ w.number }}</router-link> {{ w.title }}
          </td>
          <td>{{ w.note }}</td>
          <td>
            <template v-if="w.dueDate">{{ w.dueDate }} <q-badge v-if="w.overdue" color="negative" label="逾期" /></template>
            <template v-else>—</template>
          </td>
          <td class="gt-xs">{{ formatTime(w.since) }}</td>
        </tr>
      </tbody>
    </q-markup-table>
    <q-btn v-if="items && filtered.length > SHOWN" flat class="full-width" color="primary" :label="all ? '收合' : `顯示全部 ${filtered.length} 件`" @click="all = !all" />
  </q-card>
</template>
