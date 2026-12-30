<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '@/api/client'
import type { Phase, PhaseProgress } from '@/api/types'
import type { Kind } from '@/pages/products/kinds'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'

const props = defineProps<{ kind: Kind; id: number; progress: PhaseProgress; targets: Phase[] }>()
const emit = defineEmits<{ close: [] }>()
const router = useRouter()

const order = (id: number) => props.progress.phases.findIndex((p) => p.id === id)
const backward = (id: number) => order(id) < order(props.progress.currentId)
const targetId = ref(props.targets[0]!.id)
const note = ref('')
const errors = ref<Record<string, string>>({})
const busy = ref(false)
const options = computed(() =>
  props.targets.map((p) => ({ value: p.id, label: backward(p.id) ? `退回「${p.label}」` : `進入「${p.label}」` })),
)

async function submit() {
  busy.value = true
  errors.value = {}
  try {
    const { formId } = await api.post<{ formId: number }>(`/phase-reviews/subjects/${props.kind}/${props.id}`, {
      targetPhaseId: targetId.value,
      note: note.value,
    })
    notifySuccess('已建立階段審查單')
    emit('close')
    await router.push(`/forms/${formId}?tab=review`)
  } catch (e) {
    errors.value = fieldErrors(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <q-dialog model-value persistent @hide="emit('close')">
    <q-card style="width: 480px">
      <q-form @submit="submit">
        <q-card-section>
          <h2 class="text-h6 q-my-none">建立階段審查</h2>
          <p class="text-body2 text-grey-8 q-mt-xs q-mb-none">建立後由負責的角色確認檢查項目，再送簽。核准後才會改變階段。</p>
        </q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <q-option-group v-model="targetId" :options="options" aria-label="目標階段" />
          <div v-if="errors.targetPhaseId" class="text-negative text-caption" role="alert">{{ errors.targetPhaseId }}</div>
          <q-input
            v-model="note"
            outlined
            type="textarea"
            autogrow
            maxlength="5000"
            :label="backward(targetId) ? '退回原因（送簽前必填）' : '未完成事項說明（可稍後填寫）'"
          />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="建立" :loading="busy" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
