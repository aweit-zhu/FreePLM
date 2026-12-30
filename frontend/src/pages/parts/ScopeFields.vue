<script setup lang="ts">
import type { Option, PartScope } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { searchProducts } from '@/pages/products/kinds'
import { SCOPES, toOptions } from './parts'

/** 零件歸屬：共用，或指定一至多個適用產品。 */
defineProps<{ errors: Record<string, string>; disable?: boolean }>()
const scope = defineModel<PartScope>('scope', { required: true })
const products = defineModel<Option[]>('products', { required: true })
</script>

<template>
  <div role="group" aria-label="歸屬">
    <div class="text-caption text-grey-8">歸屬</div>
    <q-option-group v-model="scope" inline :options="toOptions(SCOPES)" :disable="disable" />
    <div v-if="errors.scope" class="text-caption text-negative">{{ errors.scope }}</div>
  </div>
  <remote-select
    v-if="scope === 'DEDICATED' && !disable"
    v-model="products"
    multiple
    label="適用產品"
    :search="searchProducts"
    :error="errors.productIds"
  />
</template>
