<script setup lang="ts">
import { computed } from 'vue'
import type { Comparison } from '@/api/types'

/** 兩份內容並排比對。all 為 false 時只列出差異。 */
const props = defineProps<{ comparison: Comparison; left: string; right: string; all: boolean }>()
const CHANGES = {
  SAME: { label: '相同', color: 'grey-7' },
  ADDED: { label: '新增', color: 'positive' },
  REMOVED: { label: '刪除', color: 'negative' },
  CHANGED: { label: '修改', color: 'orange-9' },
}
const rows = computed(() => {
  const visible = <T extends { changed: boolean }>(fields: T[]) => fields.filter((f) => props.all || f.changed)
  return [
    ...visible(props.comparison.fields).map((f) => ({ ...f, group: null, change: null })),
    ...props.comparison.items
      .filter((i) => props.all || i.change !== 'SAME')
      .flatMap((i) => [
        { label: i.label, left: null, right: null, changed: false, group: i.label, change: CHANGES[i.change] },
        ...visible(i.fields)
          .filter((f) => f.left !== null || f.right !== null)
          .map((f) => ({ ...f, group: null, change: null })),
      ]),
  ]
})
</script>

<template>
  <p v-if="comparison.same && !all" class="text-grey-8">沒有差異。</p>
  <q-markup-table v-else flat bordered wrap-cells dense>
    <thead>
      <tr>
        <th class="text-left" style="width: 24%">項目</th>
        <th class="text-left" style="width: 38%">{{ left }}</th>
        <th class="text-left" style="width: 38%">{{ right }}</th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="(r, i) in rows" :key="i" :class="{ 'bg-orange-1': r.changed, 'bg-grey-2': r.group }">
        <td v-if="r.group" colspan="3" class="text-weight-medium">
          {{ r.group }} <q-badge class="q-ml-sm" :color="r.change!.color" :label="r.change!.label" />
        </td>
        <template v-else>
          <td>{{ r.label }}</td>
          <td class="prewrap">{{ r.left ?? '—' }}</td>
          <td class="prewrap">{{ r.right ?? '—' }}</td>
        </template>
      </tr>
    </tbody>
  </q-markup-table>
</template>
