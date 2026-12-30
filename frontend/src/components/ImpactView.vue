<script setup lang="ts">
import type { Impact } from '@/api/types'

/** 受影響項目的上層零件與產品，ECR 與 ECN 共用。 */
defineProps<{ impact: Impact }>()
</script>

<template>
  <section class="q-mt-lg" aria-label="影響範圍">
    <h2 class="text-subtitle1 text-weight-medium q-mb-xs">影響範圍</h2>
    <p class="text-body2 text-grey-8">依目前的 BOM（包含替代料）計算，一路追溯到最上層。</p>
    <p>
      <span class="text-weight-medium">受影響的產品：</span>
      <template v-if="impact.products.length">
        <router-link v-for="p in impact.products" :key="p.id" :to="`/products/${p.id}`" class="q-mr-md">{{ p.code }} {{ p.name }}</router-link>
      </template>
      <span v-else>無</span>
    </p>
    <q-markup-table v-if="impact.uppers.length" flat bordered wrap-cells dense>
      <thead>
        <tr>
          <th class="text-left">上層零件</th>
          <th class="text-left">經由</th>
          <th class="text-left">成品所屬產品</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="u in impact.uppers" :key="u.partId">
          <td>
            <router-link :to="`/parts/${u.partId}`">{{ u.partNumber }}</router-link> {{ u.name }}
            <q-badge v-if="u.draftOnly" outline color="blue-grey" label="只有草稿 BOM" class="q-ml-xs" />
          </td>
          <td>{{ u.via }}</td>
          <td>{{ u.products ?? '—' }}</td>
        </tr>
      </tbody>
    </q-markup-table>
    <p v-else class="text-body2">沒有上層零件使用這些項目。</p>
  </section>
</template>
