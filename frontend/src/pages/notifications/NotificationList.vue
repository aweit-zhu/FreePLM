<script setup lang="ts">
import type { Notification } from '@/api/types'
import { useRouter } from 'vue-router'
import { formatTime } from '@/utils/audit'
import { notifyError } from '@/utils/notify'
import { NOTIFICATION_TYPES, linkOf, useNotificationStore } from './notifications'

/** 點選後標示已讀並開啟對應的單據或資料。 */
defineProps<{ items: Notification[] }>()
const emit = defineEmits<{ open: [] }>()
const store = useNotificationStore()
const router = useRouter()

async function open(n: Notification) {
  const link = linkOf(n)
  emit('open')
  if (link) void router.push(link)
  try {
    await store.markRead(n)
  } catch (e) {
    notifyError(e)
  }
}
</script>

<template>
  <q-list separator>
    <q-item v-for="n in items" :key="n.id" clickable :class="{ 'bg-blue-1': !n.readAt }" @click="open(n)">
      <q-item-section avatar style="min-width: 40px">
        <q-icon :name="NOTIFICATION_TYPES[n.type].icon" :color="NOTIFICATION_TYPES[n.type].color" />
      </q-item-section>
      <q-item-section>
        <q-item-label :class="{ 'text-weight-medium': !n.readAt }">
          {{ NOTIFICATION_TYPES[n.type].label }}
        </q-item-label>
        <q-item-label style="white-space: pre-line; overflow-wrap: anywhere">{{ n.message }}</q-item-label>
        <q-item-label caption>{{ formatTime(n.createdAt) }}</q-item-label>
      </q-item-section>
      <q-item-section v-if="!n.readAt" side><q-badge color="primary" label="未讀" /></q-item-section>
    </q-item>
  </q-list>
</template>
