<script setup lang="ts">
import { ref } from 'vue'
import { api } from '@/api/client'
import type { RevisionState, VersionKind } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { notifyError, notifySuccess } from '@/utils/notify'

/** 清單中的出庫狀態與出庫操作。出庫成功後由 done 開啟資料。 */
const props = defineProps<{
  kind: VersionKind
  row: {
    revisionId: number
    partNumber?: string
    documentNumber?: string
    state: RevisionState
    checkedOutBy: number | null
    checkedOutByName: string | null
  }
}>()
const emit = defineEmits<{ done: [] }>()
const auth = useAuthStore()
const busy = ref(false)

async function checkout() {
  busy.value = true
  try {
    await api.post(`/versions/${props.kind}/${props.row.revisionId}/checkout`)
    notifySuccess('已出庫，只有你能修改')
    emit('done')
  } catch (e) {
    notifyError(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <span v-if="row.checkedOutBy" class="text-primary">
    {{ row.checkedOutBy === auth.me?.id ? '你已出庫' : `${row.checkedOutByName} 出庫中` }}
  </span>
  <template v-else>
    <span class="text-grey-8">在庫</span>
    <q-btn
      v-if="row.state === 'DRAFT' && auth.can(kind === 'DOCUMENT' ? 'document.edit' : 'part.edit')"
      class="q-ml-sm"
      dense
      flat
      color="primary"
      label="出庫"
      :aria-label="`出庫 ${row.partNumber ?? row.documentNumber}`"
      :loading="busy"
      @click="checkout"
    />
  </template>
</template>
