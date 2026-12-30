<script setup lang="ts">
import { computed } from 'vue'
import type { FormAction, FormTypeOptions } from '@/api/types'
import { toOptions } from '@/pages/parts/parts'
import { ACTION_EVENTS, newAction } from './formTypes'

/** 單據事件發生時執行的內建動作與外部呼叫。 */
const props = defineProps<{ typeCode: string; options: FormTypeOptions }>()
const actions = defineModel<FormAction[]>({ required: true })

const targets = computed(() => [
  ...props.options.handlers.filter((h) => h.typeCodes.includes(props.typeCode)).map((h) => ({ value: `b:${h.code}`, label: `${h.label}（內建）` })),
  ...props.options.endpoints.map((e) => ({ value: `e:${e.id}`, label: `呼叫 ${e.label}` })),
])
const labelOf = (a: FormAction) => props.options.handlers.find((h) => h.code === a.handler)?.label ?? a.handler
const targetOf = (a: FormAction) => (a.endpointId !== null ? `e:${a.endpointId}` : a.handler ? `b:${a.handler}` : null)

/** 已停用的外部程式不在選項中，仍要看得出原本選了什麼。 */
const optionsFor = (a: FormAction) =>
  a.endpointId === null || props.options.endpoints.some((e) => e.id === a.endpointId)
    ? targets.value
    : [...targets.value, { value: `e:${a.endpointId}`, label: '已停用的外部程式' }]

function choose(a: FormAction, value: string) {
  a.endpointId = value.startsWith('e:') ? Number(value.slice(2)) : null
  a.handler = value.startsWith('b:') ? value.slice(2) : null
  a.settings = {}
}
</script>

<template>
  <p class="text-body2 text-grey-8">
    外部呼叫在單據狀態改變後於背景送出，內容包含單據編號、標題、狀態、負責團隊、所有屬性與受影響項目。呼叫失敗不影響單據，可以在「外部程式」查看與重送。
  </p>
  <div v-for="(a, i) in actions" :key="i" class="row q-col-gutter-sm items-center q-mb-sm">
    <template v-if="a.locked">
      <div class="col-4 col-md-3">{{ ACTION_EVENTS[a.event] }}後</div>
      <div class="col">{{ labelOf(a) }}</div>
      <div class="col-auto"><q-icon name="lock" size="sm" color="grey-7" role="img" aria-label="內建動作不能移除" /></div>
    </template>
    <template v-else>
      <q-select
        v-model="a.event"
        class="col-4 col-md-3"
        dense
        outlined
        emit-value
        map-options
        label="時機"
        :options="toOptions(ACTION_EVENTS)"
      />
      <q-select
        class="col"
        dense
        outlined
        emit-value
        map-options
        label="執行的內容"
        :model-value="targetOf(a)"
        :options="optionsFor(a)"
        @update:model-value="choose(a, $event)"
      >
        <template #no-option>
          <q-item><q-item-section class="text-grey-8">目前沒有可以使用的動作，請先登記外部程式</q-item-section></q-item>
        </template>
      </q-select>
      <div class="col-auto">
        <q-btn flat dense round icon="delete" color="negative" :aria-label="`刪除第 ${i + 1} 個動作`" @click="actions.splice(i, 1)" />
      </div>
    </template>
  </div>
  <q-btn flat no-caps color="primary" icon="add" label="新增動作" :disable="actions.length >= 50" @click="actions.push(newAction())" />
</template>
