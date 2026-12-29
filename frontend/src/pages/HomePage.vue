<script setup lang="ts">
import PageHeader from '@/components/PageHeader.vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
</script>

<template>
  <page-header :title="`${auth.me?.displayName}，你好`" caption="請從左側選單選擇要使用的功能。" />
</template>
