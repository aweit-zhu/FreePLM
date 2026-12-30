<script setup lang="ts">
import PageHeader from '@/components/PageHeader.vue'
import { useAuthStore } from '@/stores/auth'
import StatsPanel from './dashboard/StatsPanel.vue'
import WorkPanel from './dashboard/WorkPanel.vue'

const auth = useAuthStore()
</script>

<template>
  <page-header :title="`${auth.me?.displayName}，你好`" />
  <work-panel />
  <stats-panel />
</template>
