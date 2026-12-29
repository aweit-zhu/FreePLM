<script setup lang="ts">
import { ref, watch } from 'vue'
import { api } from '@/api/client'
import type { AuditEntry, Page } from '@/api/types'
import AuditChanges from '@/components/AuditChanges.vue'
import { ACTION_LABELS, formatTime } from '@/utils/audit'
import { notifyError } from '@/utils/notify'

/** 單筆資料的異動歷程，由新到舊，可用於任何頁面。 */
const props = defineProps<{ subjectType: string; subjectId: number }>()
const entries = ref<AuditEntry[]>([])
const total = ref(0)
const loading = ref(false)
const page = ref(0)
let current = 0

async function more() {
  const request = current
  loading.value = true
  try {
    const result = await api.get<Page<AuditEntry>>(`/audit-logs/subjects/${props.subjectType}/${props.subjectId}`, {
      page: page.value + 1,
    })
    if (request !== current) return
    page.value = result.page
    total.value = result.total
    const known = new Set(entries.value.map((e) => e.id))
    entries.value.push(...result.items.filter((e) => !known.has(e.id)))
  } catch (e) {
    notifyError(e)
  } finally {
    if (request === current) loading.value = false
  }
}

watch(
  () => [props.subjectType, props.subjectId],
  () => {
    current++
    page.value = 0
    entries.value = []
    total.value = 0
    void more()
  },
  { immediate: true },
)
</script>

<template>
  <q-timeline v-if="entries.length" color="primary" class="q-my-none">
    <q-timeline-entry
      v-for="e in entries"
      :key="e.id"
      :title="ACTION_LABELS[e.action] ?? e.action"
      :subtitle="`${formatTime(e.occurredAt)} · ${e.actorName ?? '系統'}`"
    >
      <audit-changes :entry="e" />
    </q-timeline-entry>
  </q-timeline>
  <p v-else-if="!loading" class="text-grey-8">還沒有異動紀錄。</p>
  <q-btn v-if="page * 20 < total" flat color="primary" label="載入更早的紀錄" :loading="loading" @click="more" />
  <q-linear-progress v-else-if="loading" indeterminate />
</template>
