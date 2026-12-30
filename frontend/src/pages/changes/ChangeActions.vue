<script setup lang="ts">
import type { ChangeAction } from '@/api/types'
import { ACTIONS } from './changes'

/** 選擇項目後可以使用的處理方式，或不能加入的原因。 */
defineProps<{ options: { actions: ChangeAction[]; problem: string | null }; adding: ChangeAction | null }>()
const emit = defineEmits<{ add: [action: ChangeAction] }>()
</script>

<template>
  <div>
    <p v-if="options.problem" class="text-negative q-mb-none" role="alert">{{ options.problem }}</p>
    <div v-else class="q-gutter-sm">
      <q-btn
        v-for="a in options.actions"
        :key="a"
        outline
        no-caps
        :color="ACTIONS[a].color"
        :label="`以「${ACTIONS[a].label}」加入`"
        :loading="adding === a"
        :disable="!!adding"
        @click="emit('add', a)"
      >
        <q-tooltip>{{ ACTIONS[a].hint }}</q-tooltip>
      </q-btn>
    </div>
  </div>
</template>
