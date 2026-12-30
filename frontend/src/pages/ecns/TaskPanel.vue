<script setup lang="ts">
import { useQuasar } from 'quasar'
import { ref } from 'vue'
import { api } from '@/api/client'
import type { EcnTask, EcnView } from '@/api/types'
import { formatTime } from '@/utils/audit'
import { notifyError, notifySuccess } from '@/utils/notify'
import TaskDialog from './TaskDialog.vue'

/** ECN 的執行項目。發行後由負責人標示完成。 */
const props = defineProps<{ formId: number; ecn: EcnView }>()
const emit = defineEmits<{ changed: [ecn: EcnView] }>()
const $q = useQuasar()
const busy = ref(false)
/** 編輯中的項目；null 為新增，undefined 為未開啟。 */
const editing = ref<EcnTask | null>()
const path = `/ecns/${props.formId}/tasks`
const today = new Date().toLocaleDateString('sv')

async function run(action: () => Promise<EcnView>, message: string) {
  busy.value = true
  try {
    emit('changed', await action())
    notifySuccess(message)
  } catch (e) {
    notifyError(e)
  } finally {
    busy.value = false
  }
}

function complete(task: EcnTask) {
  $q.dialog({
    title: '標示完成',
    message: task.description,
    prompt: { model: '', type: 'textarea', label: '執行結果', outlined: true, maxlength: 2000, isValid: (v: string) => !!v.trim() },
    cancel: { flat: true, label: '返回' },
    ok: { label: '完成', color: 'primary' },
    persistent: true,
  }).onOk((result: string) => run(() => api.post<EcnView>(`${path}/${task.id}/complete`, { result }), '已標示完成'))
}

function remove(task: EcnTask) {
  $q.dialog({
    title: '刪除執行項目',
    message: task.description,
    cancel: { flat: true, label: '返回' },
    ok: { label: '刪除', color: 'negative' },
  }).onOk(() => run(() => api.delete<EcnView>(`${path}/${task.id}`), '已刪除'))
}
</script>

<template>
  <div class="row items-center q-mb-md">
    <p class="col text-body2 text-grey-8 q-mb-none">ECN 發行後由負責人標示完成，全部完成才能結案。</p>
    <q-btn v-if="ecn.canPlan" color="primary" icon="add" label="新增執行項目" @click="editing = null" />
  </div>
  <p v-if="!ecn.tasks.length" class="text-grey-8">沒有執行項目。</p>
  <q-markup-table v-else flat bordered wrap-cells>
    <thead>
      <tr>
        <th class="text-left">說明</th>
        <th class="text-left">負責人</th>
        <th class="text-left">期限</th>
        <th class="text-left">結果</th>
        <th class="text-right">操作</th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="{ task: t, canComplete } in ecn.tasks" :key="t.id">
        <td class="prewrap">{{ t.description }}</td>
        <td>{{ t.assigneeName }}{{ t.assigneeActive ? '' : '（已停用）' }}</td>
        <td>
          {{ t.dueDate }}
          <q-badge v-if="!t.completedAt && t.dueDate < today" color="negative" label="逾期" />
        </td>
        <td class="prewrap">
          <template v-if="t.completedAt">
            {{ t.result }}
            <div class="text-caption text-grey-8">{{ formatTime(t.completedAt) }} 完成</div>
          </template>
          <span v-else class="text-grey-8">未完成</span>
        </td>
        <td class="text-right">
          <q-btn v-if="canComplete" outline color="primary" label="標示完成" :disable="busy" :aria-label="`標示完成 ${t.description}`" @click="complete(t)" />
          <template v-if="ecn.canPlan && !t.completedAt">
            <q-btn flat dense icon="edit" :disable="busy" :aria-label="`編輯 ${t.description}`" @click="editing = t" />
            <q-btn flat dense icon="delete" color="negative" :disable="busy" :aria-label="`刪除 ${t.description}`" @click="remove(t)" />
          </template>
        </td>
      </tr>
    </tbody>
  </q-markup-table>
  <task-dialog v-if="editing !== undefined" :path="path" :task="editing" @close="editing = undefined" @saved="emit('changed', $event)" />
</template>
