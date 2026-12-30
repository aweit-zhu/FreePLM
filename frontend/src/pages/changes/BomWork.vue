<script setup lang="ts">
import { onMounted } from 'vue'
import CheckoutBar from '@/components/CheckoutBar.vue'
import BomContentView from '@/pages/boms/BomContentView.vue'
import BomEditor from '@/pages/boms/BomEditor.vue'
import { useBom } from '@/pages/boms/work'

/** 單據內的 BOM 編輯，與 BOM 頁使用同一份工作副本。changed 於出庫狀態改變後觸發。 */
const props = defineProps<{ id: number }>()
const emit = defineEmits<{ changed: [] }>()
const { detail, warnings, loaded, autosave, load } = useBom(() => props.id)
const { errors, label: saveLabel } = autosave

async function changed() {
  await load()
  emit('changed')
}

defineExpose({ flush: autosave.flush })
onMounted(() => load())
</script>

<template>
  <template v-if="detail">
    <checkout-bar
      embedded
      kind="BOM"
      :subject-id="id"
      :label="`${detail.bom.partNumber} 的 BOM`"
      :revision-id="detail.revisions[0]!.id"
      :checkout="detail.checkout"
      :save-label="saveLabel"
      :before-checkin="autosave.flush"
      @changed="changed"
    />
    <bom-editor
      v-if="detail.checkout.mine"
      :key="loaded"
      :detail="detail"
      :errors="errors"
      :warnings="warnings"
      @change="autosave.change"
    />
    <bom-content-view v-else :detail="detail" />
  </template>
</template>
