<script setup lang="ts">
import { ref } from 'vue'
import type { Option } from '@/api/types'
import { notifyError } from '@/utils/notify'

/** 輸入文字向伺服器搜尋的選單，適用於人員、產品等筆數較多的資料。 */
const props = defineProps<{ label: string; search: (keyword: string) => Promise<Option[]>; multiple?: boolean; error?: string }>()
const model = defineModel<Option | Option[] | null>({ required: true })
const options = ref<Option[]>([])
let latest = 0
let cancelPending: (() => void) | null = null
let justSelected = false

async function filter(keyword: string, update: (fn: () => void) => void, abort: () => void) {
  if (justSelected) return abort()
  const request = ++latest
  cancelPending = abort
  // 不使用 q-select 的 input-debounce：選定後它仍會觸發搜尋並打開選單
  if (keyword) await new Promise((resolve) => setTimeout(resolve, 250))
  if (request !== latest) return
  try {
    const found = await props.search(keyword)
    // 已有較新的搜尋時直接忽略；此時呼叫 abort 會關閉新結果的選單
    if (request !== latest) return
    update(() => (options.value = found))
  } catch (e) {
    if (request !== latest) return
    notifyError(e)
    abort()
  }
  cancelPending = null
}

/** 單選時選定後放棄進行中的搜尋，避免結果回來後又打開選單。 */
function onSelect() {
  if (props.multiple) return
  // 剛輸入就點選時，q-select 已排入的搜尋會在選定後才開始，也要放棄
  justSelected = true
  setTimeout(() => (justSelected = false))
  if (!cancelPending) return
  latest++
  cancelPending()
  cancelPending = null
}
</script>

<template>
  <q-select
    v-model="model"
    outlined
    use-input
    input-debounce="0"
    :fill-input="!multiple"
    :hide-selected="!multiple"
    :multiple="multiple"
    :use-chips="multiple"
    :label="label"
    :options="options"
    :option-value="(o: Option) => o?.value"
    :error="!!error"
    :error-message="error"
    @filter="filter"
    @update:model-value="onSelect"
  >
    <template #no-option>
      <q-item><q-item-section class="text-grey-8">找不到符合的資料</q-item-section></q-item>
    </template>
  </q-select>
</template>
