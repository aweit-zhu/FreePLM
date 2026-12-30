<script setup lang="ts">
import { computed } from 'vue'
import type { BomDetail } from '@/api/types'
import AttributeValues from '@/components/AttributeValues.vue'
import { formatQuantity } from '@/components/versions'
import { visibleAttributes } from '@/utils/attributes'

/** 一個 BOM 版次的內容，只供查看。 */
const props = defineProps<{ detail: BomDetail }>()
const parts = computed(() => new Map(props.detail.components.map((c) => [c.id, c])))
const warnings = computed(() => new Map(props.detail.warnings.map((w) => [w.partId, w.message])))
</script>

<template>
  <dl class="fields q-mb-md">
    <dt>說明</dt>
    <dd class="prewrap">{{ detail.content.description || '—' }}</dd>
    <dt>基準數量</dt>
    <dd>{{ detail.content.baseQuantity }}</dd>
    <attribute-values :fields="detail.attributes" :values="detail.content.attributes" />
  </dl>
  <q-markup-table v-if="detail.content.lines.length" flat bordered wrap-cells>
    <thead>
      <tr>
        <th class="text-left">項次</th>
        <th class="text-left">子零件</th>
        <th class="text-right">用量</th>
        <th class="text-left">位號</th>
        <th class="text-left">替代料</th>
        <th class="text-left">備註與其他屬性</th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="l in detail.content.lines" :key="l.lineNo">
        <td>{{ l.lineNo }}</td>
        <td>
          <router-link :to="`/parts/${l.partId}`">{{ parts.get(l.partId)?.partNumber }}</router-link>
          {{ parts.get(l.partId)?.name }}
          <q-badge v-if="parts.get(l.partId)?.obsoleteFrom" color="grey-9" :label="`${parts.get(l.partId)?.obsoleteFrom} 停用`" />
          <div class="text-caption text-grey-8">{{ parts.get(l.partId)?.specification }}</div>
        </td>
        <td class="text-right">{{ formatQuantity(l.quantity) }} {{ parts.get(l.partId)?.uomCode }}</td>
        <td>
          {{ l.referenceDesignator || '—' }}
          <div v-if="warnings.has(l.partId)" class="text-orange-10 text-caption">提醒：{{ warnings.get(l.partId) }}</div>
        </td>
        <td>
          <div v-for="(s, i) in l.substitutes" :key="s.partId">
            {{ i + 1 }}. <router-link :to="`/parts/${s.partId}`">{{ parts.get(s.partId)?.partNumber }}</router-link> ×
            {{ formatQuantity(s.quantity) }} {{ parts.get(s.partId)?.uomCode }}
          </div>
          <template v-if="!l.substitutes.length">—</template>
        </td>
        <td>
          <div class="prewrap">{{ l.remark }}</div>
          <template v-for="f in visibleAttributes(detail.lineAttributes, l.attributes)" :key="f.id">
            <div v-if="l.attributes[f.id] !== undefined">{{ f.label }}：{{ l.attributes[f.id] }}</div>
          </template>
        </td>
      </tr>
    </tbody>
  </q-markup-table>
  <p v-else class="text-grey-8">這個版次還沒有子零件。</p>
</template>
