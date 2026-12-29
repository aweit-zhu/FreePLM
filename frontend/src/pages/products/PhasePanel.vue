<script setup lang="ts">
import { computed } from 'vue'
import type { PhaseProgress } from '@/api/types'
import { formatTime } from '@/utils/audit'

const props = defineProps<{ progress: PhaseProgress }>()
const currentIndex = computed(() => props.progress.phases.findIndex((p) => p.id === props.progress.currentId))
</script>

<template>
  <p class="text-body2 text-grey-8">階段不能直接修改，須經由階段審查單核准後推進。</p>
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
      </tr>
    </thead>
    <tbody>
      <tr v-for="h in progress.history" :key="h.id">
        <td>{{ h.label }}</td>
        <td>{{ formatTime(h.enteredAt) }}</td>
      </tr>
    </tbody>
  </q-markup-table>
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
