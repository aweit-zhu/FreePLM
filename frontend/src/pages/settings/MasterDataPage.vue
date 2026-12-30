<script setup lang="ts">
import { useQuasar } from 'quasar'
import { computed, onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { Category, Uom } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import { categoryTree } from '@/pages/parts/parts'
import { notifyError, notifySuccess } from '@/utils/notify'
import CategoryDialog from './CategoryDialog.vue'
import UomDialog from './UomDialog.vue'

const $q = useQuasar()
const categories = ref<Category[]>([])
const uoms = ref<Uom[]>([])
const tree = computed(() => categoryTree(categories.value))
/** undefined 為關閉，null 為新增。 */
const category = ref<Category | null>()
const uom = ref<Uom | null>()

async function load() {
  try {
    ;[categories.value, uoms.value] = await Promise.all([api.get<Category[]>('/part-categories'), api.get<Uom[]>('/uoms')])
  } catch (e) {
    notifyError(e)
  }
}

function remove(kind: '分類' | '單位', path: string, item: Category | Uom) {
  $q.dialog({
    title: `刪除${kind}`,
    message: `${item.code} ${item.name} 刪除後無法復原。`,
    cancel: { flat: true, label: '取消' },
    ok: { label: '刪除', color: 'negative' },
  }).onOk(async () => {
    try {
      await api.delete(`${path}/${item.id}`, { version: item.version })
      notifySuccess('已刪除')
    } catch (e) {
      notifyError(e)
    }
    await load()
  })
}

onMounted(load)
</script>

<template>
  <page-header title="分類與單位" caption="使用中的分類與單位不能刪除，只能停用。停用後不能再選用，既有零件不受影響。" />
  <div class="row q-col-gutter-md">
    <section class="col-12 col-md-7" aria-labelledby="categories-title">
      <q-card flat bordered>
        <q-card-section class="row items-center">
          <h2 id="categories-title" class="col text-subtitle1 text-weight-medium q-my-none">零件分類</h2>
          <q-btn color="primary" icon="add" label="新增分類" @click="category = null" />
        </q-card-section>
        <q-markup-table flat wrap-cells>
          <thead>
            <tr>
              <th class="text-left">分類</th>
              <th class="text-left">代碼</th>
              <th class="text-left">狀態</th>
              <th class="text-right">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="c in tree" :key="c.id">
              <td :style="{ paddingLeft: `${16 + c.depth * 20}px` }">{{ c.name }}</td>
              <td>{{ c.code }}</td>
              <td>{{ c.active ? '啟用' : '已停用' }}</td>
              <td class="text-right no-wrap">
                <q-btn flat dense color="primary" label="編輯" :aria-label="`編輯分類 ${c.code}`" @click="category = c" />
                <q-btn
                  v-if="!c.inUse"
                  flat
                  dense
                  color="negative"
                  label="刪除"
                  :aria-label="`刪除分類 ${c.code}`"
                  @click="remove('分類', '/settings/part-categories', c)"
                />
              </td>
            </tr>
            <tr v-if="!tree.length">
              <td colspan="4">還沒有分類，建立零件前需要先新增。</td>
            </tr>
          </tbody>
        </q-markup-table>
      </q-card>
    </section>
    <section class="col-12 col-md-5" aria-labelledby="uoms-title">
      <q-card flat bordered>
        <q-card-section class="row items-center">
          <h2 id="uoms-title" class="col text-subtitle1 text-weight-medium q-my-none">計量單位</h2>
          <q-btn color="primary" icon="add" label="新增單位" @click="uom = null" />
        </q-card-section>
        <q-markup-table flat wrap-cells>
          <thead>
            <tr>
              <th class="text-left">單位</th>
              <th class="text-right">小數位數</th>
              <th class="text-left">狀態</th>
              <th class="text-right">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="u in uoms" :key="u.id">
              <td>{{ u.code }} {{ u.name }}</td>
              <td class="text-right">{{ u.decimalPlaces }}</td>
              <td>{{ u.active ? '啟用' : '已停用' }}</td>
              <td class="text-right no-wrap">
                <q-btn flat dense color="primary" label="編輯" :aria-label="`編輯單位 ${u.code}`" @click="uom = u" />
                <q-btn
                  v-if="!u.inUse"
                  flat
                  dense
                  color="negative"
                  label="刪除"
                  :aria-label="`刪除單位 ${u.code}`"
                  @click="remove('單位', '/settings/uoms', u)"
                />
              </td>
            </tr>
            <tr v-if="!uoms.length">
              <td colspan="4">還沒有單位，建立零件前需要先新增。</td>
            </tr>
          </tbody>
        </q-markup-table>
      </q-card>
    </section>
  </div>
  <category-dialog
    v-if="category !== undefined"
    :category="category"
    :categories="categories"
    @close="category = undefined"
    @saved="load"
  />
  <uom-dialog v-if="uom !== undefined" :uom="uom" @close="uom = undefined" @saved="load" />
</template>
