<script setup lang="ts">
import { computed } from 'vue'
import type { AuditEntry } from '@/api/types'
import { changesOf } from '@/utils/audit'

const props = defineProps<{ entry: AuditEntry }>()
const changes = computed(() => changesOf(props.entry))
</script>

<template>
  <div class="prewrap">
    <div v-for="c in changes" :key="c.field">
      <span class="text-grey-8">{{ c.field }}：</span>
      <template v-if="c.before !== null && c.after !== null">
        <del class="text-grey-7">{{ c.before }}</del>
        <span aria-hidden="true"> → </span>
        <ins class="text-weight-medium" style="text-decoration: none">{{ c.after }}</ins>
      </template>
      <template v-else>{{ c.after ?? c.before }}</template>
    </div>
    <div v-if="entry.reason"><span class="text-grey-8">原因：</span>{{ entry.reason }}</div>
  </div>
</template>
