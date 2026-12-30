<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { PhaseProgress, SubjectReview } from '@/api/types'
import StartReviewDialog from '@/pages/phases/StartReviewDialog.vue'
import { formatTime } from '@/utils/audit'
import { notifyError } from '@/utils/notify'
import type { Kind } from './kinds'

const props = defineProps<{ kind: Kind; id: number; progress: PhaseProgress }>()
const review = ref<SubjectReview | null>(null)
const starting = ref(false)
const currentIndex = computed(() => props.progress.phases.findIndex((p) => p.id === props.progress.currentId))

onMounted(async () => {
  try {
    review.value = await api.get<SubjectReview>(`/phase-reviews/subjects/${props.kind}/${props.id}`)
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <div class="row items-center q-gutter-sm q-mb-md">
    <p class="col text-body2 text-grey-8 q-mb-none">階段不能直接修改，須經由階段審查單核准後推進。</p>
    <div v-if="review?.open">
      進行中的審查：<router-link :to="`/forms/${review.open.formId}?tab=review`">{{ review.open.formNumber }}</router-link>（{{ review.open.stateLabel }}）
    </div>
    <q-btn v-else-if="review?.targets.length" color="primary" icon="flag" label="建立階段審查" @click="starting = true" />
  </div>
  <ol class="phases">
    <li
      v-for="(p, i) in progress.phases"
      :key="p.id"
      :class="{ done: i < currentIndex, current: i === currentIndex }"
      :aria-current="i === currentIndex ? 'step' : undefined"
    >
      <q-icon :name="i < currentIndex ? 'check_circle' : i === currentIndex ? 'radio_button_checked' : 'radio_button_unchecked'" size="22px" />
      <div class="text-weight-medium">{{ p.label }}</div>
      <div class="text-caption">{{ i === currentIndex ? '目前階段' : '' }}</div>
      <div v-if="p.requiresEc" class="text-caption">須走 EC</div>
    </li>
  </ol>
  <h2 class="text-subtitle1 text-weight-medium q-mb-sm">階段歷程</h2>
  <q-markup-table flat bordered>
    <thead>
      <tr>
        <th class="text-left">階段</th>
        <th class="text-left">進入時間</th>
        <th class="text-left">依據</th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="h in progress.history" :key="h.id">
        <td>{{ h.label }}</td>
        <td>{{ formatTime(h.enteredAt) }}</td>
        <td><router-link v-if="h.formId" :to="`/forms/${h.formId}`">{{ h.formNumber }}</router-link><template v-else>—</template></td>
      </tr>
    </tbody>
  </q-markup-table>
  <start-review-dialog
    v-if="starting && review"
    :id="id"
    :kind="kind"
    :progress="progress"
    :targets="review.targets"
    @close="starting = false"
  />
</template>

<style scoped>
.phases {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding: 0;
  margin: 0 0 24px;
  list-style: none;
}
.phases li {
  flex: 1 0 96px;
  padding: 8px;
  border-top: 3px solid #cfd8dc;
  color: #616161;
}
.phases .done,
.phases .current {
  border-color: var(--q-primary);
}
.phases .current {
  color: var(--q-primary);
}
</style>
