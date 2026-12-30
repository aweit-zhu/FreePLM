<script setup lang="ts">
import { ref } from 'vue'
import { api } from '@/api/client'
import { exportName, saveBlob } from '@/utils/files'
import { notifyError } from '@/utils/notify'

/** 以目前畫面的條件匯出 Excel。有 body 時以 POST 送出條件。 */
const props = defineProps<{
  path: string
  name: string
  query?: Record<string, string | number | boolean | null | undefined>
  body?: unknown
  disable?: boolean
}>()
const running = ref(false)

async function run() {
  running.value = true
  try {
    saveBlob(props.body ? await api.postBlob(props.path, props.body) : await api.blob(props.path, props.query), exportName(props.name))
  } catch (e) {
    notifyError(e)
  } finally {
    running.value = false
  }
}
</script>

<template>
  <q-btn outline color="primary" icon="download" label="匯出 Excel" :loading="running" :disable="disable" @click="run" />
</template>
