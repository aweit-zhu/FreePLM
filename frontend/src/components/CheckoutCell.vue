<script setup lang="ts">
import { computed, ref } from 'vue'
import { api } from '@/api/client'
import type { CheckoutOptions, RevisionState, VersionKind } from '@/api/types'
import { useAuthStore } from '@/stores/auth'
import { notifyError, notifySuccess } from '@/utils/notify'
import ChangeCheckoutDialog from './ChangeCheckoutDialog.vue'

/** 清單中的出庫狀態與出庫操作。草稿直接出庫並由 done 開啟資料；其他狀態先查詢可用的方式或不能出庫的原因。 */
const props = defineProps<{
  kind: VersionKind
  row: {
    id: number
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
const options = ref<CheckoutOptions | null>(null)
const label = computed(() => (props.row.partNumber ?? props.row.documentNumber ?? '') + (props.kind === 'BOM' ? ' 的 BOM' : ''))

async function checkout() {
  busy.value = true
  try {
    if (props.row.state !== 'DRAFT') {
      options.value = await api.get<CheckoutOptions>(`/changes/checkout/${props.kind}/${props.row.id}`)
      return
    }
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
      v-if="auth.can(kind === 'DOCUMENT' ? 'document.edit' : 'part.edit')"
      class="q-ml-sm"
      dense
      flat
      color="primary"
      label="出庫"
      :aria-label="`出庫 ${label}`"
      :loading="busy"
      @click="checkout"
    />
  </template>
  <change-checkout-dialog
    v-if="options"
    :kind="kind"
    :subject-id="row.id"
    :label="label"
    :options="options"
    @close="options = null"
  />
</template>
