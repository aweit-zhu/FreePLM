<script setup lang="ts">
defineProps<{ title: string; caption?: string }>()
</script>

<template>
  <div class="row items-center q-mb-md q-gutter-y-sm">
    <div class="col">
      <h1 class="text-h5 text-weight-medium q-my-none">{{ title }}</h1>
      <div v-if="caption" class="text-body2 text-grey-8 q-mt-xs">{{ caption }}</div>
    </div>
    <slot />
  </div>
</template>
