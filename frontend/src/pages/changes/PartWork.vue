<script setup lang="ts">
import { onMounted } from 'vue'
import CheckoutBar from '@/components/CheckoutBar.vue'
import PartEditor from '@/pages/parts/PartEditor.vue'
import { usePart } from '@/pages/parts/work'

/** 單據內的零件編輯，與零件頁使用同一份工作副本。changed 於出庫狀態改變後觸發。 */
const props = defineProps<{ id: number }>()
const emit = defineEmits<{ changed: [] }>()
const { detail, loaded, autosave, load } = usePart(() => props.id)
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
      kind="PART"
      :subject-id="id"
      :label="detail.part.partNumber"
      :revision-id="detail.revisions[0]!.id"
      :checkout="detail.checkout"
      :save-label="saveLabel"
      :before-checkin="autosave.flush"
      @changed="changed"
    />
    <part-editor
      v-if="detail.checkout.mine"
      :key="loaded"
      :detail="detail"
      :content="detail.checkout.workingCopy!"
      :errors="errors"
      @change="autosave.change"
    />
  </template>
</template>
