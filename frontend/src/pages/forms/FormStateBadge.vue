<script setup lang="ts">
import type { StateCategory } from '@/api/types'
import { CATEGORIES } from './forms'

defineProps<{ category: StateCategory; label: string }>()
</script>

<template>
  <q-badge :color="CATEGORIES[category].color" :label="label" />
</template>
