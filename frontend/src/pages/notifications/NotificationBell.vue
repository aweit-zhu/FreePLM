<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { Notification, Page } from '@/api/types'
import { notifyError } from '@/utils/notify'
import NotificationList from './NotificationList.vue'
import { useNotificationStore } from './notifications'

/** 畫面上方的鈴鐺，每 30 秒更新未讀數；分頁不在前景時暫停。 */
const INTERVAL = 30_000
const store = useNotificationStore()
const items = ref<Notification[] | null>(null)
const opened = ref(false)

function poll() {
  if (!document.hidden) void store.refresh()
}

async function load() {
  items.value = null
  try {
    items.value = (await api.get<Page<Notification>>('/notifications', { size: 8 })).items
    void store.refresh()
  } catch (e) {
    opened.value = false
    notifyError(e)
  }
}

async function readAll() {
  try {
    await store.markAllRead(items.value![0]!.id)
    await load()
  } catch (e) {
    notifyError(e)
  }
}

let timer = 0
onMounted(() => {
  poll()
  timer = window.setInterval(poll, INTERVAL)
  document.addEventListener('visibilitychange', poll)
})
onBeforeUnmount(() => {
  window.clearInterval(timer)
  document.removeEventListener('visibilitychange', poll)
})
</script>

<template>
  <q-btn flat round icon="notifications" :aria-label="store.unread ? `通知，${store.unread} 則未讀` : '通知'">
    <q-badge v-if="store.unread" floating color="negative" :label="store.unread > 99 ? '99+' : store.unread" />
    <q-menu v-model="opened" anchor="bottom right" self="top right" @before-show="load">
      <div style="width: 400px; max-width: 95vw">
        <div class="row items-center q-px-md q-py-sm">
          <div class="text-subtitle1 text-weight-medium">通知</div>
          <q-space />
          <q-btn v-if="items?.length && store.unread" flat dense color="primary" label="全部標示已讀" @click="readAll" />
        </div>
        <q-separator />
        <div v-if="!items" class="q-pa-lg text-center"><q-spinner size="24px" color="primary" /></div>
        <p v-else-if="!items.length" class="q-pa-md q-mb-none text-grey-8">還沒有通知。輪到你簽核或單據有進度時，會顯示在這裡。</p>
        <notification-list v-else :items="items" style="max-height: 60vh; overflow-y: auto" @open="opened = false" />
        <q-separator />
        <q-btn v-close-popup flat class="full-width" color="primary" label="查看全部通知" to="/notifications" />
      </div>
    </q-menu>
  </q-btn>
</template>
