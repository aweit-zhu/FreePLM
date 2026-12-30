<script setup lang="ts">
import { computed, ref } from 'vue'
import { api } from '@/api/client'
import type { MyTask } from '@/api/types'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'

/** 輪到自己（或由自己代理）的關卡。同時有多個任務時依序處理。notice 為核准前需要知道的事。 */
const props = defineProps<{ tasks: MyTask[]; notice?: string }>()
const emit = defineEmits<{ decided: [] }>()

const DECISIONS = {
  APPROVE: { label: '核准', done: '已核准' },
  RETURN: { label: '退回', done: '已退回給申請人' },
  REJECT: { label: '否決', done: '已否決' },
}
type Decision = keyof typeof DECISIONS

const task = computed(() => props.tasks[0]!)
const comment = ref('')
const error = ref('')
const busy = ref<Decision | null>(null)

async function decide(decision: Decision) {
  error.value = ''
  if (decision !== 'APPROVE' && !comment.value.trim()) {
    error.value = `${DECISIONS[decision].label}時必須填寫意見`
    return
  }
  busy.value = decision
  try {
    await api.post(`/approval-tasks/${task.value.id}/decide`, { decision, comment: comment.value })
    notifySuccess(DECISIONS[decision].done)
    comment.value = ''
  } catch (e) {
    error.value = fieldErrors(e).comment ?? ''
  } finally {
    busy.value = null
  }
  // 任務可能已由其他人處理，失敗時也重新載入
  if (!error.value) emit('decided')
}
</script>

<template>
  <q-card flat bordered class="q-mb-md" role="region" aria-label="簽核">
    <q-card-section class="q-pb-sm">
      <h2 class="text-subtitle1 text-weight-medium q-my-none">
        等待你簽核：{{ task.stepName }}<template v-if="task.delegator">（代 {{ task.delegator }}）</template>
      </h2>
      <p v-if="notice" class="q-mt-xs q-mb-none">{{ notice }}</p>
    </q-card-section>
    <q-card-section class="q-pt-none">
      <q-input
        v-model="comment"
        outlined
        type="textarea"
        autogrow
        label="意見（退回或否決時必填）"
        maxlength="2000"
        :error="!!error"
        :error-message="error"
        @update:model-value="error = ''"
      />
      <div class="q-gutter-sm">
        <q-btn color="primary" label="核准" :loading="busy === 'APPROVE'" :disable="!!busy" @click="decide('APPROVE')" />
        <q-btn outline color="primary" label="退回" :loading="busy === 'RETURN'" :disable="!!busy" @click="decide('RETURN')" />
        <q-btn outline color="negative" label="否決" :loading="busy === 'REJECT'" :disable="!!busy" @click="decide('REJECT')" />
      </div>
    </q-card-section>
  </q-card>
</template>
