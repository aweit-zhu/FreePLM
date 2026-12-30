<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { Option, PartContent, PartDetail, SubjectDetail } from '@/api/types'
import { notifyError } from '@/utils/notify'
import PartForm from './PartForm.vue'
import { isReleased } from './parts'

/** 出庫者的零件編輯畫面。工作副本中的產品可能尚未入庫，因此另外查詢名稱。 */
const props = defineProps<{ detail: PartDetail; content: PartContent; errors: Record<string, string> }>()
const emit = defineEmits<{ change: [body: Record<string, unknown> | null] }>()
const products = ref<Option[] | null>(null)

onMounted(async () => {
  try {
    products.value = await Promise.all(
      props.content.productIds.map(async (id) => {
        const p = props.detail.products.find((x) => x.id === id) ?? (await api.get<SubjectDetail>(`/products/${id}`)).product!
        return { value: id, label: `${p.code} ${p.name}` }
      }),
    )
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <div v-if="products" class="q-gutter-y-sm" style="max-width: 720px">
    <part-form
      :initial="content"
      :part-id="detail.part.id"
      :product-options="products"
      :fixed="detail.revisions.some(isReleased)"
      :errors="errors"
      @change="emit('change', $event)"
    />
  </div>
</template>
