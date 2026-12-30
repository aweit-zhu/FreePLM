<script setup lang="ts">
import { computed, ref } from 'vue'
import { api } from '@/api/client'
import type { PartComparison, PartRevision, PartSide } from '@/api/types'
import ComparisonView from '@/components/ComparisonView.vue'
import { notifyError } from '@/utils/notify'
import { revisionLabel } from './parts'

/** 並排比較零件的兩個版次，BOM 與文件採用各版次生效當天有效的版次。 */
const props = defineProps<{ partId: number; revisions: PartRevision[] }>()
const options = computed(() => props.revisions.map((r) => ({ value: r.id, label: `${revisionLabel(r)} 版` })))
const left = ref(props.revisions[1]?.id ?? null)
const right = ref(props.revisions[0]?.id ?? null)
const result = ref<PartComparison | null>(null)
const all = ref(false)
const busy = ref(false)

const title = (s: PartSide) => `${s.version}${s.released ? ` 版（${s.effectiveFrom} 生效）` : '（未發行）'}`
const bomTitle = (s: PartSide) => (s.bom ? `BOM ${s.bom.version}${s.bom.released ? ' 版' : '（未發行）'}` : '沒有有效的 BOM')

async function compare() {
  busy.value = true
  try {
    result.value = await api.get(`/parts/${props.partId}/compare`, { left: left.value, right: right.value })
  } catch (e) {
    notifyError(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="row q-col-gutter-sm items-center">
    <q-select v-model="left" class="col-6 col-sm-3" dense outlined emit-value map-options label="版次" :options="options" />
    <q-select v-model="right" class="col-6 col-sm-3" dense outlined emit-value map-options label="與此版次比較" :options="options" />
    <div class="col-auto">
      <q-btn outline color="primary" label="比較" :loading="busy" :disable="!left || !right || left === right" @click="compare" />
    </div>
    <q-toggle v-if="result" v-model="all" class="col-auto" label="顯示全部內容" />
  </div>
  <div v-if="result" class="q-mt-md">
    <comparison-view :comparison="result.part" :left="title(result.left)" :right="title(result.right)" :all="all" />
    <h4 class="text-subtitle1 q-mt-md q-mb-sm">BOM</h4>
    <comparison-view
      v-if="result.bom"
      :comparison="result.bom"
      :left="bomTitle(result.left)"
      :right="bomTitle(result.right)"
      :all="all"
    />
    <p v-else class="text-grey-8">兩個版次都沒有 BOM。</p>
    <h4 class="text-subtitle1 q-mt-md q-mb-sm">文件</h4>
    <comparison-view
      v-if="result.documents.items.length"
      :comparison="result.documents"
      :left="title(result.left)"
      :right="title(result.right)"
      :all="all"
    />
    <p v-else class="text-grey-8">兩個版次都沒有有效的關聯文件。</p>
  </div>
</template>
