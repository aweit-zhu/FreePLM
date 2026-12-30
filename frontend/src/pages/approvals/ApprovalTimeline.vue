<script setup lang="ts">
import { useQuasar } from 'quasar'
import { ref } from 'vue'
import { api } from '@/api/client'
import type { ApprovalStep, ApprovalTask, FormApproval } from '@/api/types'
import { formatTime } from '@/utils/audit'
import { notifyError, notifySuccess } from '@/utils/notify'
import ReassignDialog from './ReassignDialog.vue'
import ResolveDialog from './ResolveDialog.vue'
import { ROUND_LABELS, STEP_STATUSES, TASK_LABELS, callText, personOf, stepCaption } from './approvals'

/** 每次送簽的關卡、簽核人與意見，最近一次在最上面。 */
defineProps<{ approval: FormApproval }>()
const emit = defineEmits<{ changed: [] }>()
const $q = useQuasar()
const reassigning = ref<ApprovalTask | null>(null)
const resolving = ref<ApprovalStep | null>(null)

const open = (t: ApprovalTask) => t.status === 'PENDING' || t.status === 'WAITING'

function retry(step: ApprovalStep) {
  $q.dialog({
    title: '重新呼叫程式',
    message: `確定要重新執行「${step.name}」嗎？`,
    cancel: { flat: true, label: '返回' },
    ok: { label: '重新呼叫', color: 'primary' },
  }).onOk(async () => {
    try {
      await api.post(`/approval-steps/${step.id}/retry`)
      notifySuccess('已重新呼叫')
    } catch (e) {
      notifyError(e)
    }
    emit('changed')
  })
}
</script>

<template>
  <p v-if="!approval.rounds.length" class="text-grey-8">尚未送簽。</p>
  <section v-for="(r, i) in approval.rounds" :key="r.roundNo" class="q-mb-md">
    <h3 class="text-subtitle1 text-weight-medium q-my-none">第 {{ r.roundNo }} 次送簽：{{ ROUND_LABELS[r.status] }}</h3>
    <p class="text-caption text-grey-8 q-mb-none">
      {{ r.applicantName }} 於 {{ formatTime(r.submittedAt) }} 送簽<template v-if="r.finishedAt">，{{ formatTime(r.finishedAt) }} 結束</template>
    </p>
    <q-timeline color="primary" class="q-mt-none">
      <q-timeline-entry
        v-for="s in r.steps"
        :key="s.id"
        :color="STEP_STATUSES[s.status].color"
        :icon="STEP_STATUSES[s.status].icon"
      >
        <template #title>
          <span class="text-body1 text-weight-medium">{{ s.stepNo }}. {{ s.name }}</span>
          <q-badge class="q-ml-sm" :color="STEP_STATUSES[s.status].color" :label="STEP_STATUSES[s.status].label" />
          <q-badge v-if="s.overdue" class="q-ml-xs" color="negative" label="逾期" />
        </template>
        <div v-if="stepCaption(s)" class="text-caption text-grey-8">{{ stepCaption(s) }}</div>
        <div v-if="s.status === 'ACTIVE' && s.dueDate" class="text-caption text-grey-8">處理期限 {{ s.dueDate }}</div>
        <div v-if="s.note" class="prewrap" :class="{ 'text-negative': s.status === 'ERROR' }">{{ s.note }}</div>

        <template v-if="s.status !== 'SKIPPED'">
          <div v-for="t in s.tasks" :key="t.id" class="q-mt-xs">
            <span>{{ personOf(t) }}{{ t.assigneeActive || !open(t) ? '' : '（已停用）' }}</span>
            <span class="text-grey-8">：{{ TASK_LABELS[t.status] }}<template v-if="t.actedAt">，{{ formatTime(t.actedAt) }}</template></span>
            <q-btn
              v-if="i === 0 && approval.canReassign && open(t)"
              flat
              dense
              no-caps
              color="primary"
              class="q-ml-sm"
              label="改派"
              :aria-label="`改派 ${s.name} ${t.assigneeName}`"
              @click="reassigning = t"
            />
            <div v-if="t.comment" class="comment prewrap">{{ t.comment }}</div>
            <div v-if="t.reassignReason" class="comment prewrap">{{ t.actedByName }} 改派，原因：{{ t.reassignReason }}</div>
          </div>
        </template>

        <div v-for="(c, n) in s.calls" :key="n" class="q-mt-xs">
          <span>{{ callText(c) }}</span>
          <span class="text-grey-8">，{{ formatTime(c.respondedAt ?? c.createdAt) }}<template v-if="c.attempts > 1">，嘗試 {{ c.attempts }} 次</template></span>
          <div v-if="c.message" class="comment prewrap">{{ c.message }}</div>
          <div v-if="c.resolveReason" class="comment prewrap">原因：{{ c.resolveReason }}</div>
          <div v-if="c.outputs.length" class="comment">{{ c.outputs.map((o) => `${o.label}：${o.value}`).join('、') }}</div>
          <div v-if="c.lastError && c.lastError !== s.note" class="comment text-grey-8">{{ c.lastError }}</div>
        </div>
        <div v-if="i === 0 && s.status === 'ERROR'" class="q-gutter-sm q-mt-xs">
          <q-btn v-if="approval.canRetry" outline color="primary" label="重新呼叫" @click="retry(s)" />
          <q-btn v-if="approval.canResolve" outline color="primary" label="人工判定" @click="resolving = s" />
        </div>
      </q-timeline-entry>
    </q-timeline>
  </section>
  <reassign-dialog
    v-if="reassigning"
    title="改派簽核人"
    :current="reassigning.assigneeName"
    :url="`/approval-tasks/${reassigning.id}/reassign`"
    @close="reassigning = null"
    @saved="emit('changed')"
  />
  <resolve-dialog v-if="resolving" :step="resolving" @close="resolving = null" @saved="emit('changed')" />
</template>

<style scoped>
.comment {
  border-left: 3px solid rgba(0, 0, 0, 0.12);
  margin: 2px 0 2px 2px;
  padding-left: 10px;
}
.prewrap {
  white-space: pre-wrap;
}
</style>
