<script setup lang="ts">
import { reactive, ref } from 'vue'
import { api } from '@/api/client'
import type { StorageLocation, StorageStatus } from '@/api/types'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'
import { STORAGE_STATUSES } from './storage'

/** paths 為部署時核准且尚未使用的路徑。 */
const props = defineProps<{ location: StorageLocation | null; paths: string[] }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const form = reactive({
  name: props.location?.name ?? '',
  path: props.location?.path ?? props.paths[0] ?? '',
  status: (props.location?.status ?? 'WRITABLE') as StorageStatus,
  warnPercent: String(props.location?.warnPercent ?? 80),
})
const statusOptions = Object.entries(STORAGE_STATUSES).map(([value, { label }]) => ({ value, label }))
const errors = ref<Record<string, string>>({})
const busy = ref(false)

async function submit() {
  busy.value = true
  errors.value = {}
  const { name, path, status } = form
  const warnPercent = Number(form.warnPercent)
  try {
    if (props.location) {
      await api.put(`/settings/storage-locations/${props.location.id}`, { name, status, warnPercent, version: props.location.version })
    } else {
      await api.post('/settings/storage-locations', { name, path, warnPercent })
    }
    notifySuccess('已儲存')
    emit('saved')
    emit('close')
  } catch (e) {
    errors.value = fieldErrors(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <q-dialog model-value persistent @hide="emit('close')">
    <q-card style="width: 480px">
      <q-form @submit="submit">
        <q-card-section>
          <h2 class="text-h6 q-my-none">{{ location ? '編輯儲存位置' : '新增儲存位置' }}</h2>
        </q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <q-input
            v-model="form.name"
            outlined
            label="名稱"
            maxlength="100"
            autocomplete="off"
            :error="!!errors.name"
            :error-message="errors.name"
          />
          <q-select
            v-model="form.path"
            outlined
            label="路徑"
            :options="paths"
            :disable="!!location"
            hint="只能選擇部署時核准的路徑"
            :error="!!errors.path"
            :error-message="errors.path"
          />
          <q-select
            v-if="location"
            v-model="form.status"
            outlined
            emit-value
            map-options
            label="狀態"
            :options="statusOptions"
            :hint="STORAGE_STATUSES[form.status].hint"
            :error="!!errors.status"
            :error-message="errors.status"
          />
          <q-input
            v-model="form.warnPercent"
            outlined
            type="number"
            min="1"
            max="100"
            label="使用量達到多少時提醒"
            suffix="%"
            :error="!!errors.warnPercent"
            :error-message="errors.warnPercent"
          />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="儲存" :loading="busy" :disable="!form.name.trim() || !form.path || !form.warnPercent" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
