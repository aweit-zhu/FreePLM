<script setup lang="ts">
import { computed } from 'vue'
import type { AttributeField } from '@/api/types'
import { visibleAttributes } from '@/utils/attributes'

/** 顯示一個版次的自訂屬性，放在 dl.fields 內。editing 時提示尚未填寫的必填屬性。 */
const props = defineProps<{ fields: AttributeField[]; values: Record<string, string | number>; editing?: boolean }>()
const visible = computed(() => visibleAttributes(props.fields, props.values))
</script>

<template>
  <template v-for="f in visible" :key="f.id">
    <dt>{{ f.label }}</dt>
    <dd class="prewrap">
      <template v-if="values[f.id] !== undefined">{{ values[f.id] }}</template>
      <span v-else-if="editing && f.required" class="text-negative">尚未填寫，送簽前必填</span>
      <template v-else>—</template>
      <span v-if="!f.editable" class="text-caption text-grey-8 q-ml-sm">已停用或不適用於目前分類</span>
    </dd>
  </template>
</template>
