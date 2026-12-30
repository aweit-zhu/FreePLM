<script setup lang="ts">
import { ref } from 'vue'
import { ApiError, api } from '@/api/client'
import type { Project } from '@/api/types'
import { notifyError, notifySuccess } from '@/utils/notify'
import { RUN_STATES } from './kinds'

/** 專案經理暫停、恢復或取消專案，都必須填寫原因。 */
const props = defineProps<{ project: Project; targets: string[] }>()
const emit = defineEmits<{ changed: [] }>()

const ACTIONS: Record<string, { label: string; color: string; message: string }> = {
  PAUSED: { label: '暫停專案', color: 'primary', message: '暫停期間，只屬於專案團隊的成員不能編輯專用零件，之後可以恢復。' },
  ACTIVE: { label: '恢復專案', color: 'primary', message: '恢復後，專案團隊的成員可以繼續編輯專用零件。' },
  CANCELLED: { label: '取消專案', color: 'negative', message: '取消後不能恢復，也不能再用於新單據。' },
}
const target = ref<string | null>(null)
const reason = ref('')
const problem = ref('')
/** 取消前需先處理的單據。 */
const openForms = ref<string[]>([])
const busy = ref(false)

function open(state: string) {
  reason.value = ''
  problem.value = ''
  openForms.value = []
  target.value = state
}

async function submit() {
  busy.value = true
  problem.value = ''
  openForms.value = []
  try {
    await api.post(`/projects/${props.project.id}/run-state`, { state: target.value, reason: reason.value })
    notifySuccess(`專案狀態已改為「${RUN_STATES[target.value!]!.label}」`)
    target.value = null
    emit('changed')
  } catch (e) {
    if (e instanceof ApiError && e.code === 'open_forms') {
      problem.value = e.message
      openForms.value = e.errors.map((x) => x.message)
    } else notifyError(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <q-btn v-for="s in targets" :key="s" outline :color="ACTIONS[s]!.color" :label="ACTIONS[s]!.label" @click="open(s)" />
  <q-dialog :model-value="target !== null" persistent @hide="target = null">
    <q-card v-if="target" style="width: 480px">
      <q-form @submit="submit">
        <q-card-section>
          <h2 class="text-h6 q-my-none">{{ ACTIONS[target]!.label }} {{ project.code }}</h2>
          <p class="text-body2 text-grey-8 q-mt-xs q-mb-none">{{ ACTIONS[target]!.message }}</p>
        </q-card-section>
        <q-card-section class="q-pt-none">
          <div v-if="problem" class="text-negative q-mb-md" role="alert">
            {{ problem }}：
            <ul class="q-my-none q-pl-lg">
              <li v-for="f in openForms" :key="f">{{ f }}</li>
            </ul>
          </div>
          <q-input v-model="reason" outlined autofocus type="textarea" autogrow label="原因" maxlength="500" />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn flat label="返回" @click="target = null" />
          <q-btn type="submit" :color="ACTIONS[target]!.color" :label="ACTIONS[target]!.label" :loading="busy" :disable="!reason.trim()" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
