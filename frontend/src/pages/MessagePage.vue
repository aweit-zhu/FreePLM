<script setup lang="ts">
defineProps<{ icon: string; title: string; text: string }>()
</script>

<template>
  <div class="column items-center text-center q-pa-xl">
    <q-icon :name="icon" size="56px" color="grey-6" />
    <h1 class="text-h5 q-mt-md q-mb-sm">{{ title }}</h1>
    <p>{{ text }}</p>
    <q-btn color="primary" to="/" label="回到首頁" />
  </div>
</template>
