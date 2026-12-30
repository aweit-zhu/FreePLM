<script setup lang="ts">
import { computed, ref } from 'vue'
import type { Adoption, AdoptionConfirm } from '@/api/types'
import ReassignDialog from '@/pages/approvals/ReassignDialog.vue'
import { formatTime } from '@/utils/audit'
import { CONFIRM_LABELS } from './changes'

/** 每次送簽的 BOM 採用確認結果，最近一次在最上面。 */
const props = defineProps<{ formId: number; adoption: Adoption }>()
const emit = defineEmits<{ changed: [] }>()
const reassigning = ref<AdoptionConfirm | null>(null)
const rounds = computed(() => [...new Set(props.adoption.confirms.map((c) => c.roundNo))])
const COLORS = { PENDING: 'orange-9', AGREED: 'positive', DISAGREED: 'negative', CANCELLED: 'grey-6', REASSIGNED: 'grey-6' }
</script>

<template>
  <section v-for="r in rounds" :key="r" class="q-mb-md">
    <h3 class="text-subtitle1 text-weight-medium q-mt-none q-mb-sm">BOM 採用確認（第 {{ r }} 次送簽）</h3>
    <q-markup-table flat bordered wrap-cells dense>
      <thead>
        <tr>
          <th class="text-left">使用處</th>
          <th class="text-left">改版零件</th>
          <th class="text-left">確認人</th>
          <th class="text-left">結果</th>
          <th class="text-left">原因</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="c in adoption.confirms.filter((x) => x.roundNo === r)" :key="c.id">
          <td><router-link :to="`/boms/${c.bomId}`">{{ c.bomPartNumber }} 的 BOM</router-link></td>
          <td>{{ c.partNumber }}</td>
          <td>
            {{ c.actedByName && c.actedBy !== c.assigneeId && c.result !== 'REASSIGNED' ? `${c.actedByName}（代 ${c.assigneeName}）` : c.assigneeName
            }}{{ c.result === 'PENDING' && !c.assigneeActive ? '（已停用）' : '' }}
            <q-btn
              v-if="adoption.canReassign && c.result === 'PENDING'"
              flat
              dense
              no-caps
              color="primary"
              label="改派"
              :aria-label="`改派 ${c.assigneeName} 的 BOM 採用確認`"
              @click="reassigning = c"
            />
          </td>
          <td>
            <q-badge :color="COLORS[c.result]" :label="CONFIRM_LABELS[c.result]" />
            <span v-if="c.actedAt" class="text-grey-8 q-ml-xs">{{ formatTime(c.actedAt) }}</span>
          </td>
          <td class="prewrap">{{ c.comment || '—' }}</td>
        </tr>
      </tbody>
    </q-markup-table>
  </section>
  <reassign-dialog
    v-if="reassigning"
    title="改派確認人"
    :current="reassigning.assigneeName"
    :url="`/forms/${formId}/adoption/reassign`"
    :body="{ assigneeId: reassigning.assigneeId }"
    note="同一位確認人在這張單據的所有 BOM 會一起改派。"
    @close="reassigning = null"
    @saved="emit('changed')"
  />
</template>
