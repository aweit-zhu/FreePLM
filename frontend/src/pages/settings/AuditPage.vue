<script setup lang="ts">
import type { QTableColumn } from 'quasar'
import { onMounted, reactive, ref } from 'vue'
import { api } from '@/api/client'
import type { AuditEntry, Page } from '@/api/types'
import AuditChanges from '@/components/AuditChanges.vue'
import PageHeader from '@/components/PageHeader.vue'
import { ACTION_LABELS, SUBJECT_LABELS, dayStart, formatTime } from '@/utils/audit'
import { notifyError } from '@/utils/notify'

const entries = ref<AuditEntry[]>([])
const loading = ref(false)
const pagination = ref({ page: 1, rowsPerPage: 20, rowsNumber: 0 })
const empty = { actor: '', subjectType: null as string | null, subject: '', action: null as string | null, from: '', to: '' }
const filter = reactive({ ...empty })

const toOptions = (labels: Record<string, string>) => Object.entries(labels).map(([value, label]) => ({ value, label }))
const columns: QTableColumn<AuditEntry>[] = [
  { name: 'time', label: '時間', field: (e) => formatTime(e.occurredAt), align: 'left' },
  { name: 'actor', label: '操作者', field: (e) => e.actorName ?? '—', align: 'left' },
  { name: 'action', label: '動作', field: (e) => ACTION_LABELS[e.action] ?? e.action, align: 'left' },
  {
    name: 'subject',
    label: '對象',
    field: (e) => `${SUBJECT_LABELS[e.subjectType] ?? e.subjectType}：${e.subjectLabel}`,
    align: 'left',
  },
  { name: 'changes', label: '內容', field: 'id', align: 'left' },
]

async function load(page = 1, size = pagination.value.rowsPerPage) {
  loading.value = true
  try {
    const result = await api.get<Page<AuditEntry>>('/audit-logs', {
      actor: filter.actor,
      subjectType: filter.subjectType,
      subject: filter.subject,
      action: filter.action,
      from: dayStart(filter.from),
      to: dayStart(filter.to, 1),
      page,
      size,
    })
    entries.value = result.items
    pagination.value = { page: result.page, rowsPerPage: result.size, rowsNumber: result.total }
  } catch (e) {
    notifyError(e)
  } finally {
    loading.value = false
  }
}

function clear() {
  Object.assign(filter, empty)
  void load()
}

onMounted(() => load())
</script>

<template>
  <page-header title="稽核紀錄" caption="紀錄只能新增，不能修改或刪除。時間為台北時間。" />
  <q-card flat bordered>
    <q-form class="row q-col-gutter-sm q-pa-md items-center" @submit="load()">
      <q-input v-model="filter.actor" class="col-12 col-sm-4 col-md-3" dense outlined label="操作者帳號或姓名" />
      <q-select
        v-model="filter.subjectType"
        class="col-6 col-sm-4 col-md-3"
        dense
        outlined
        clearable
        emit-value
        map-options
        label="對象類型"
        :options="toOptions(SUBJECT_LABELS)"
      />
      <q-input v-model="filter.subject" class="col-6 col-sm-4 col-md-3" dense outlined label="對象名稱" />
      <q-select
        v-model="filter.action"
        class="col-12 col-sm-4 col-md-3"
        dense
        outlined
        clearable
        emit-value
        map-options
        label="動作"
        :options="toOptions(ACTION_LABELS)"
      />
      <q-input v-model="filter.from" class="col-6 col-sm-4 col-md-3" dense outlined type="date" stack-label label="開始日期" />
      <q-input v-model="filter.to" class="col-6 col-sm-4 col-md-3" dense outlined type="date" stack-label label="結束日期" />
      <div class="col-12 col-md-6 q-gutter-sm">
        <q-btn color="primary" type="submit" label="查詢" />
        <q-btn flat label="清除條件" @click="clear" />
      </div>
    </q-form>
    <q-table
      v-model:pagination="pagination"
      flat
      :rows="entries"
      :columns="columns"
      row-key="id"
      :loading="loading"
      :rows-per-page-options="[20, 50, 100]"
      no-data-label="沒有符合條件的紀錄"
      @request="load($event.pagination.page, $event.pagination.rowsPerPage)"
    >
      <template #body-cell-changes="{ row }">
        <q-td style="white-space: normal; min-width: 260px"><audit-changes :entry="row" /></q-td>
      </template>
    </q-table>
  </q-card>
</template>
