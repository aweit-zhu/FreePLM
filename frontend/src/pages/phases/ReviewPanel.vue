<script setup lang="ts">
import { useQuasar } from 'quasar'
import { ref } from 'vue'
import { api } from '@/api/client'
import type { PhaseCheck, PhaseReview } from '@/api/types'
import { formatTime } from '@/utils/audit'
import { notifyError, notifySuccess } from '@/utils/notify'

/** 進入目標階段的檢查項目。人工項目由團隊中負責的角色確認。 */
const props = defineProps<{ formId: number; review: PhaseReview; editable: boolean }>()
const emit = defineEmits<{ changed: [review: PhaseReview] }>()
const $q = useQuasar()
const busy = ref<number | null>(null)

async function run(check: PhaseCheck, action: () => Promise<PhaseReview>, message: string) {
  busy.value = check.itemId
  try {
    emit('changed', await action())
    notifySuccess(message)
  } catch (e) {
    notifyError(e)
  } finally {
    busy.value = null
  }
}

const path = (check: PhaseCheck) => `/phase-reviews/${props.formId}/checks/${check.itemId}`

function confirm(check: PhaseCheck) {
  $q.dialog({
    title: '確認檢查項目',
    message: check.description,
    prompt: { model: '', type: 'textarea', label: '說明（選填，例如測試報告的文件編號）', outlined: true, maxlength: 500 },
    cancel: { flat: true, label: '返回' },
    ok: { label: '確認已完成', color: 'primary' },
    persistent: true,
  }).onOk((note: string) => run(check, () => api.put<PhaseReview>(path(check), { note }), '已確認'))
}

const unconfirm = (check: PhaseCheck) => run(check, () => api.delete<PhaseReview>(path(check)), '已取消確認')
</script>

<template>
  <p class="text-body1 q-mb-xs">
    {{ review.fromLabel }} <q-icon name="arrow_forward" class="q-mx-xs" aria-hidden="true" /><span class="sr-only">到</span>
    <strong>{{ review.toLabel }}</strong><template v-if="review.backward">（退回前一階段）</template>
  </p>
  <p v-if="review.toRequiresEc" class="text-body2 text-grey-8">進入「{{ review.toLabel }}」後，相關的零件、BOM 與文件變更必須走 ECR 與 ECN。</p>
  <p v-if="editable" class="text-body2 text-grey-8">必要項目全部通過才能送簽；其他項目未完成時，請在單據填寫說明。</p>
  <q-markup-table flat bordered wrap-cells>
    <thead>
      <tr>
        <th class="text-left">檢查項目</th>
        <th class="text-left">結果</th>
        <th class="text-left">確認</th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="{ result: c, canConfirm } in review.checks" :key="c.itemId">
        <td>
          {{ c.description }}
          <q-badge outline :color="c.required ? 'primary' : 'grey-7'" :label="c.required ? '必要' : '非必要'" class="q-ml-xs" />
        </td>
        <td>
          <q-badge
            :color="c.passed ? 'positive' : c.required ? 'negative' : 'grey-7'"
            :label="c.passed ? '通過' : c.kind === 'AUTO' ? '未通過' : '未確認'"
          />
          <div v-for="p in c.problems" :key="p" class="text-caption">{{ p }}</div>
        </td>
        <td>
          <template v-if="c.kind === 'AUTO'"><span class="text-grey-8">系統自動檢查</span></template>
          <template v-else>
            <div v-if="c.confirmedBy">{{ c.confirmedBy }}，{{ formatTime(c.confirmedAt!) }}</div>
            <div v-else class="text-grey-8">由{{ c.teamRole }}確認</div>
            <div v-if="c.note" class="text-caption prewrap">{{ c.note }}</div>
            <q-btn
              v-if="canConfirm"
              dense
              flat
              no-caps
              color="primary"
              :loading="busy === c.itemId"
              :label="c.passed ? '取消確認' : '確認已完成'"
              :aria-label="`${c.passed ? '取消確認' : '確認已完成'}：${c.description}`"
              @click="c.passed ? unconfirm(c) : confirm(c)"
            />
          </template>
        </td>
      </tr>
      <tr v-if="!review.checks.length">
        <td colspan="3" class="text-grey-8">這個階段沒有設定檢查項目。</td>
      </tr>
    </tbody>
  </q-markup-table>
  <section v-if="review.retiring" class="q-mt-lg">
    <h2 class="text-subtitle1 text-weight-medium q-mb-xs">只適用於這個產品的專用零件</h2>
    <p class="text-body2 text-grey-8">停產不會自動停用零件。請評估下列零件是否停用，停用須透過 ECN。</p>
    <q-markup-table v-if="review.retiring.length" flat bordered wrap-cells dense>
      <thead>
        <tr>
          <th class="text-left">料號</th>
          <th class="text-left">名稱</th>
          <th class="text-left">最新版次</th>
          <th class="text-left">狀態</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="p in review.retiring" :key="p.id">
          <td><router-link :to="`/parts/${p.id}`">{{ p.partNumber }}</router-link></td>
          <td>{{ p.name }}</td>
          <td>{{ p.rev }}</td>
          <td>{{ p.obsoleteFrom ? `${p.obsoleteFrom} 起停用` : p.released ? '使用中' : '尚未發行' }}</td>
        </tr>
      </tbody>
    </q-markup-table>
    <p v-else class="text-body2">沒有這樣的零件。</p>
  </section>
</template>

<style scoped>
.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
}
</style>
