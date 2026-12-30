<script setup lang="ts">
import { computed, ref } from 'vue'
import { api } from '@/api/client'
import type { Adoption, ChangeView } from '@/api/types'
import ComparisonView from '@/components/ComparisonView.vue'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'
import { groupByBom } from './changes'

/** 等待登入者（或由登入者代理）確認的 BOM，一次處理同一位確認人的所有 BOM。 */
const props = defineProps<{ formId: number; adoption: Adoption; change: ChangeView }>()
const emit = defineEmits<{ decided: [] }>()

const task = computed(() => props.adoption.tasks[0]!)
const boms = computed(() =>
  groupByBom(props.adoption.confirms.filter((c) => c.result === 'PENDING' && c.assigneeId === task.value.assigneeId)),
)
const diffOf = (partId: number) => props.change.items.find((i) => i.kind === 'PART' && i.subjectId === partId)?.diff
const comment = ref('')
const error = ref('')
const busy = ref<'agree' | 'disagree' | null>(null)

async function decide(agree: boolean) {
  error.value = ''
  if (!agree && !comment.value.trim()) {
    error.value = '不同意時必須填寫原因'
    return
  }
  busy.value = agree ? 'agree' : 'disagree'
  try {
    await api.post(`/forms/${props.formId}/adoption/decide`, { assigneeId: task.value.assigneeId, agree, comment: comment.value })
    notifySuccess(agree ? '已同意採用新版' : '已退回給申請人')
    comment.value = ''
  } catch (e) {
    error.value = fieldErrors(e).comment ?? ''
  } finally {
    busy.value = null
  }
  // 可能已由其他人處理，失敗時也重新載入
  if (!error.value) emit('decided')
}
</script>

<template>
  <q-card flat bordered class="q-mb-md" role="region" aria-label="BOM 採用確認">
    <q-card-section class="q-pb-sm">
      <h2 class="text-subtitle1 text-weight-medium q-my-none">
        等待你確認 BOM 是否採用新版零件<template v-if="task.delegator">（代 {{ task.delegator }}）</template>
      </h2>
      <p class="text-body2 text-grey-8 q-mb-none">
        下列 {{ boms.length }} 份 BOM 使用了本單改版的零件。全部確認人同意後才會發行，將於 {{ change.effectiveDate }} 生效，發行後不能撤回。
      </p>
    </q-card-section>
    <q-list bordered separator class="q-mx-md q-mb-md rounded-borders">
      <q-expansion-item v-for="b in boms" :key="b.bomId" :label="`${b.label} 的 BOM`" :caption="`使用 ${b.parts.map((p) => p.partNumber).join('、')}`">
        <div class="q-pa-md">
          <router-link :to="`/boms/${b.bomId}`" target="_blank">開啟 BOM</router-link>
          <template v-for="p in b.parts" :key="p.id">
            <div class="text-weight-medium q-mt-sm q-mb-xs">{{ p.partNumber }} 的差異</div>
            <comparison-view
              v-if="diffOf(p.partId)"
              :comparison="diffOf(p.partId)!.comparison"
              :left="diffOf(p.partId)!.previous ?? ''"
              :right="diffOf(p.partId)!.version"
              :all="false"
            />
          </template>
        </div>
      </q-expansion-item>
    </q-list>
    <q-card-section class="q-pt-none">
      <q-input
        v-model="comment"
        outlined
        type="textarea"
        autogrow
        label="原因（不同意時必填）"
        maxlength="2000"
        :error="!!error"
        :error-message="error"
        @update:model-value="error = ''"
      />
      <div class="q-gutter-sm">
        <q-btn color="primary" label="同意採用" :loading="busy === 'agree'" :disable="!!busy" @click="decide(true)" />
        <q-btn outline color="negative" label="不同意" :loading="busy === 'disagree'" :disable="!!busy" @click="decide(false)" />
      </div>
    </q-card-section>
  </q-card>
</template>
