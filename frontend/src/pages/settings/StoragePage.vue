<script setup lang="ts">
import { useQuasar } from 'quasar'
import { onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { StorageLocation } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import { formatBytes } from '@/pages/documents/documents'
import { notifyError, notifySuccess } from '@/utils/notify'
import StorageDialog from './StorageDialog.vue'
import { STORAGE_STATUSES } from './storage'

const $q = useQuasar()
const locations = ref<StorageLocation[]>([])
const paths = ref<string[]>([])
/** undefined 為關閉，null 為新增。 */
const editing = ref<StorageLocation | null>()

async function load() {
  try {
    const result = await api.get<{ locations: StorageLocation[]; selectablePaths: string[] }>('/settings/storage-locations')
    locations.value = result.locations
    paths.value = result.selectablePaths
  } catch (e) {
    notifyError(e)
  }
}

function confirm(title: string, message: string, ok: { label: string; color: string }, action: () => Promise<unknown>) {
  $q.dialog({ title, message, cancel: { flat: true, label: '取消' }, ok }).onOk(async () => {
    try {
      await action()
      notifySuccess('已儲存')
    } catch (e) {
      notifyError(e)
    }
    await load()
  })
}

const makeCurrent = (l: StorageLocation) =>
  confirm('變更新檔案的存放處', `之後上傳的檔案會存到「${l.name}」。既有檔案不搬移，仍可正常下載。`, { label: '變更', color: 'primary' }, () =>
    api.post(`/settings/storage-locations/${l.id}/current`),
  )
const remove = (l: StorageLocation) =>
  confirm('刪除儲存位置', `「${l.name}」沒有檔案，刪除後可以重新加入。`, { label: '刪除', color: 'negative' }, () =>
    api.delete(`/settings/storage-locations/${l.id}`, { version: l.version }),
  )

const ratio = (l: StorageLocation) => (l.totalBytes ? l.usedBytes! / l.totalBytes : 0)

onMounted(load)
</script>

<template>
  <page-header title="儲存位置" caption="文件檔案存放的資料夾。增加硬碟後加入新位置，並設為新檔案的存放處；舊檔案不必搬移。">
    <q-btn color="primary" icon="add" label="新增位置" :disable="!paths.length" @click="editing = null" />
  </page-header>
  <q-banner v-if="!paths.length" rounded class="bg-blue-1 q-mb-md">
    核准的路徑都已加入。要增加硬碟，請先在部署設定 FREEPLM_STORAGE_PATHS 加入路徑並重新啟動系統。
  </q-banner>
  <q-card flat bordered>
    <q-markup-table flat wrap-cells>
      <thead>
        <tr>
          <th class="text-left">位置</th>
          <th class="text-left">狀態</th>
          <th class="text-left" style="min-width: 200px">使用量</th>
          <th class="text-right">檔案數</th>
          <th class="text-right">操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="l in locations" :key="l.id">
          <td>
            <span class="text-weight-medium">{{ l.name }}</span>
            <q-badge v-if="l.current" class="q-ml-sm" color="primary" label="新檔案的存放處" />
            <div class="text-caption text-grey-8 prewrap">{{ l.path }}</div>
          </td>
          <td>
            {{ STORAGE_STATUSES[l.status].label }}
            <div v-if="l.status !== 'DISABLED' && !l.available" class="text-negative">目前無法使用</div>
          </td>
          <td>
            <template v-if="l.available">
              <q-linear-progress
                rounded
                size="8px"
                :value="ratio(l)"
                :color="l.nearlyFull ? 'negative' : 'primary'"
                :aria-label="`${l.name} 的使用量`"
              />
              {{ formatBytes(l.usedBytes!) }} / {{ formatBytes(l.totalBytes!) }}（{{ Math.floor(ratio(l) * 100) }}%）
              <div v-if="l.nearlyFull" class="text-negative">已達提醒比例 {{ l.warnPercent }}%</div>
              <div v-else class="text-caption text-grey-8">{{ l.warnPercent }}% 時提醒</div>
            </template>
            <template v-else>—</template>
          </td>
          <td class="text-right">{{ l.fileCount }}</td>
          <td class="text-right">
            <q-btn
              v-if="!l.current && l.status === 'WRITABLE' && l.available"
              flat
              dense
              color="primary"
              label="設為存放處"
              :aria-label="`將 ${l.name} 設為新檔案的存放處`"
              @click="makeCurrent(l)"
            />
            <q-btn flat dense color="primary" label="編輯" :aria-label="`編輯 ${l.name}`" @click="editing = l" />
            <q-btn
              v-if="!l.current && !l.fileCount"
              flat
              dense
              color="negative"
              label="刪除"
              :aria-label="`刪除 ${l.name}`"
              @click="remove(l)"
            />
          </td>
        </tr>
        <tr v-if="!locations.length">
          <td colspan="5">還沒有儲存位置，無法上傳檔案。</td>
        </tr>
      </tbody>
    </q-markup-table>
  </q-card>
  <storage-dialog v-if="editing !== undefined" :location="editing" :paths="paths" @close="editing = undefined" @saved="load" />
</template>
