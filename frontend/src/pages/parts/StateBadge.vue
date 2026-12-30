<script setup lang="ts">
import type { RevisionState } from '@/api/types'
import { STATES } from './parts'

defineProps<{ state: RevisionState | 'OBSOLETE' }>()
</script>

<template>
  <q-badge :color="STATES[state].color" :label="STATES[state].label" />
</template>
