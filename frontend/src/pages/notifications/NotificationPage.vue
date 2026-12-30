<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { Notification, Page } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import { notifyError } from '@/utils/notify'
import NotificationList from './NotificationList.vue'
import { useNotificationStore } from './notifications'

const SIZE = 20
const store = useNotificationStore()
const unread = ref(false)
const page = ref(1)
const result = ref<Page<Notification> | null>(null)
const pages = computed(() => Math.max(1, Math.ceil((result.value?.total ?? 0) / SIZE)))

let latest = 0
async function load(target = page.value) {
  const request = ++latest
  page.value = target
  try {
    const found = await api.get<Page<Notification>>('/notifications', { unread: unread.value, page: target, size: SIZE })
    if (request === latest) result.value = found
    void store.refresh()
  } catch (e) {
    notifyError(e)
  }
}

async function readAll() {
  try {
    // 第一頁的第一筆是最新的通知
    const newest = page.value === 1 ? result.value!.items[0] : (await api.get<Page<Notification>>('/notifications', { size: 1 })).items[0]
    if (newest) await store.markAllRead(newest.id)
    await load(1)
  } catch (e) {
    notifyError(e)
  }
}

onMounted(() => load())
</script>

<template>
  <page-header title="通知" caption="點選後開啟對應的單據或資料，並標示為已讀。">
    <q-btn v-if="store.unread" outline color="primary" label="全部標示已讀" @click="readAll" />
  </page-header>
  <q-card flat bordered>
    <div class="q-pa-sm"><q-toggle v-model="unread" label="只顯示未讀" @update:model-value="load(1)" /></div>
    <q-separator />
    <template v-if="result">
      <p v-if="!result.items.length" class="q-pa-md q-mb-none text-grey-8">
        {{ unread ? '沒有未讀的通知。' : '還沒有通知。輪到你簽核或單據有進度時，會顯示在這裡。' }}
      </p>
      <notification-list v-else :items="result.items" />
      <div v-if="pages > 1" class="row justify-center q-pa-md">
        <q-pagination :model-value="page" :max="pages" :max-pages="7" direction-links @update:model-value="load($event)" />
      </div>
    </template>
  </q-card>
</template>
