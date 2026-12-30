<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

/** 每頁上方共用的搜尋框，按 Enter 後開啟結果頁。 */
const route = useRoute()
const router = useRouter()
const text = ref('')

// 在結果頁顯示目前的關鍵字，離開後清空
watch(
  () => (route.path === '/search' ? String(route.query.q ?? '') : ''),
  (q) => (text.value = q),
  { immediate: true },
)

function submit() {
  const q = text.value.trim()
  if (q) void router.push({ path: '/search', query: { q } })
}
</script>

<template>
  <form role="search" class="search-box" @submit.prevent="submit">
    <q-input v-model="text" dense standout="bg-white text-dark" dark type="search" maxlength="200" placeholder="搜尋編號、名稱、規格、製造商料號" aria-label="全域搜尋">
      <template #prepend><q-icon name="search" /></template>
    </q-input>
  </form>
</template>

<style scoped>
.search-box {
  flex: 1 1 120px;
  max-width: 520px;
}
</style>
