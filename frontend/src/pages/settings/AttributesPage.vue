<script setup lang="ts">
import { useQuasar } from 'quasar'
import { onMounted, ref, watch } from 'vue'
import { api } from '@/api/client'
import type { AttributeDefinition, AttributeDefinitions, AttributeTarget, Category } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import { TYPE_LABELS } from '@/utils/attributes'
import { notifyError, notifySuccess } from '@/utils/notify'
import AttributeDialog from './AttributeDialog.vue'

const TARGETS: { name: AttributeTarget; label: string }[] = [
  { name: 'PART', label: '零件' },
  { name: 'BOM', label: '整份 BOM' },
  { name: 'BOM_LINE', label: 'BOM 子零件' },
  { name: 'DOCUMENT', label: '文件' },
]

const $q = useQuasar()
const target = ref<AttributeTarget>('PART')
const data = ref<AttributeDefinitions | null>(null)
const categories = ref<Category[]>([])
/** undefined 為關閉，null 為新增。 */
const editing = ref<AttributeDefinition | null>()
const busy = ref(false)

async function load() {
  const requested = target.value
  try {
    const found = await api.get<AttributeDefinitions>('/settings/attributes', { target: requested })
    if (requested === target.value) data.value = found
  } catch (e) {
    notifyError(e)
  }
}

async function move(index: number, step: -1 | 1) {
  const ids = data.value!.attributes.map((a) => a.id)
  ;[ids[index], ids[index + step]] = [ids[index + step]!, ids[index]!]
  busy.value = true
  try {
    await api.put('/settings/attributes/order', { target: target.value, ids })
  } catch (e) {
    notifyError(e)
  }
  await load()
  busy.value = false
}

function remove(a: AttributeDefinition) {
  $q.dialog({
    title: '刪除屬性',
    message: `「${a.label}」刪除後無法復原。`,
    cancel: { flat: true, label: '取消' },
    ok: { label: '刪除', color: 'negative' },
  }).onOk(async () => {
    try {
      await api.delete(`/settings/attributes/${a.id}`, { version: a.version })
      notifySuccess('已刪除')
    } catch (e) {
      notifyError(e)
    }
    await load()
  })
}

watch(target, load, { immediate: true })
onMounted(async () => {
  try {
    categories.value = await api.get<Category[]>('/part-categories')
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <page-header title="自訂屬性" caption="增加的屬性會出現在編輯畫面。已有資料使用的屬性只能停用，既有內容會保留。">
    <q-btn color="primary" icon="add" label="新增屬性" @click="editing = null" />
  </page-header>
  <q-card flat bordered>
    <q-tabs v-model="target" align="left" active-color="primary" no-caps>
      <q-tab v-for="t in TARGETS" :key="t.name" :name="t.name" :label="t.label" />
    </q-tabs>
    <q-separator />
    <q-markup-table v-if="data" flat wrap-cells>
      <thead>
        <tr>
          <th class="text-left">屬性</th>
          <th class="text-left">類型</th>
          <th v-if="target === 'PART'" class="text-left">適用分類</th>
          <th class="text-left">必填</th>
          <th class="text-left">狀態</th>
          <th class="text-right">操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="b in data.builtin" :key="b.label" class="text-grey-8">
          <td>{{ b.label }}</td>
          <td>{{ TYPE_LABELS[b.dataType] }}</td>
          <td v-if="target === 'PART'">全部</td>
          <td>{{ b.required ? '必填' : '選填' }}</td>
          <td>內建</td>
          <td class="text-right"><q-icon name="lock" aria-label="內建屬性不能修改" role="img" /></td>
        </tr>
        <tr v-for="(a, i) in data.attributes" :key="a.id">
          <td>{{ a.label }}</td>
          <td>
            {{ TYPE_LABELS[a.dataType] }}
            <div v-if="a.options.length" class="text-caption text-grey-8">{{ a.options.join('、') }}</div>
          </td>
          <td v-if="target === 'PART'">{{ a.categories.map((c) => `${c.code} ${c.name}`).join('、') || '全部' }}</td>
          <td>{{ a.required ? '送簽時必填' : '選填' }}</td>
          <td>{{ a.active ? '啟用' : '已停用' }}</td>
          <td class="text-right no-wrap">
            <q-btn
              flat
              dense
              round
              icon="arrow_upward"
              :aria-label="`上移 ${a.label}`"
              :disable="busy || i === 0"
              @click="move(i, -1)"
            />
            <q-btn
              flat
              dense
              round
              icon="arrow_downward"
              :aria-label="`下移 ${a.label}`"
              :disable="busy || i === data.attributes.length - 1"
              @click="move(i, 1)"
            />
            <q-btn flat dense color="primary" label="編輯" :aria-label="`編輯 ${a.label}`" @click="editing = a" />
            <q-btn
              v-if="!a.inUse"
              flat
              dense
              color="negative"
              label="刪除"
              :aria-label="`刪除 ${a.label}`"
              @click="remove(a)"
            />
          </td>
        </tr>
      </tbody>
    </q-markup-table>
  </q-card>
  <attribute-dialog
    v-if="editing !== undefined"
    :attribute="editing"
    :target="target"
    :categories="categories"
    @close="editing = undefined"
    @saved="load"
  />
</template>
