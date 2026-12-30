<script setup lang="ts">
import { ref } from 'vue'
import { api } from '@/api/client'
import type { AdvancedQuery, SavedSearch } from '@/api/types'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'

/** 儲存搜尋。saved 為要更新的搜尋，省略時另存為新的搜尋。 */
const props = defineProps<{ query: AdvancedQuery; saved: SavedSearch | null }>()
const emit = defineEmits<{ close: []; saved: [search: SavedSearch]; invalid: [errors: Record<string, string>] }>()
const name = ref(props.saved?.name ?? '')
const shared = ref(props.saved?.shared ?? false)
const errors = ref<Record<string, string>>({})
const busy = ref(false)

async function submit() {
  busy.value = true
  errors.value = {}
  const body = { name: name.value, shared: shared.value, query: props.query, version: props.saved?.version }
  try {
    const result = props.saved
      ? await api.put<SavedSearch>(`/search/saved/${props.saved.id}`, body)
      : await api.post<SavedSearch>('/search/saved', body)
    notifySuccess('已儲存')
    emit('saved', result)
  } catch (e) {
    errors.value = fieldErrors(e)
    // 條件的錯誤顯示在條件旁
    if (Object.keys(errors.value).some((k) => k.startsWith('rules'))) emit('invalid', errors.value)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <q-dialog model-value persistent @hide="emit('close')">
    <q-card style="width: 480px; max-width: 95vw">
      <q-form @submit="submit">
        <q-card-section>
          <h2 class="text-h6 q-my-none">{{ saved ? '更新搜尋' : '儲存為新的搜尋' }}</h2>
        </q-card-section>
        <q-card-section class="q-pt-none">
          <q-input v-model="name" outlined autofocus label="名稱" maxlength="100" :error="!!errors.name" :error-message="errors.name" />
          <q-toggle v-model="shared" label="分享給其他人" />
          <p class="text-caption text-grey-8 q-mb-none">
            分享後，所有登入者都能從「儲存的搜尋」開啟，只有你可以修改或刪除。條件中的「我」會是開啟的人，不是你。
          </p>
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="儲存" :loading="busy" :disable="!name.trim()" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
