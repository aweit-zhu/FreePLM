<script setup lang="ts">
import { ref } from 'vue'
import { api } from '@/api/client'
import type { DocumentDetail, Option } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { searchParts } from '@/pages/parts/parts'
import { notifyError, notifySuccess } from '@/utils/notify'

/** 關聯零件不屬於版次，變更後立即生效，不需要出庫。 */
const props = defineProps<{ detail: DocumentDetail }>()
const emit = defineEmits<{ changed: [] }>()
const part = ref<Option | null>(null)
const busy = ref(false)

async function run(action: () => Promise<unknown>, message: string) {
  busy.value = true
  try {
    await action()
    notifySuccess(message)
    part.value = null
    emit('changed')
  } catch (e) {
    notifyError(e)
  } finally {
    busy.value = false
  }
}

const uri = (id: number) => `/documents/${props.detail.document.id}/parts/${id}`
</script>

<template>
  <p class="text-body2 text-grey-8">關聯後，零件頁會顯示這份文件的現行版次。關聯立即生效，不需要出庫。</p>
  <div v-if="detail.canLink" class="row q-col-gutter-sm items-start q-mb-md">
    <remote-select v-model="part" class="col-12 col-sm-6" dense clearable label="選擇零件" :search="searchParts" />
    <div class="col-auto">
      <q-btn
        color="primary"
        icon="add"
        label="加入關聯"
        :loading="busy"
        :disable="!part"
        @click="run(() => api.put(uri(part!.value)), '已加入關聯零件')"
      />
    </div>
  </div>
  <q-markup-table v-if="detail.parts.length" flat bordered wrap-cells>
    <thead>
      <tr>
        <th class="text-left">料號</th>
        <th class="text-left">名稱</th>
        <th class="text-left">歸屬</th>
        <th v-if="detail.canLink" class="text-right">操作</th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="p in detail.parts" :key="p.id">
        <td><router-link :to="`/parts/${p.id}`">{{ p.partNumber }}</router-link></td>
        <td>{{ p.name }}</td>
        <td>{{ p.common ? '共用' : '產品專用' }}</td>
        <td v-if="detail.canLink" class="text-right">
          <q-btn
            flat
            dense
            color="negative"
            label="移除"
            :aria-label="`移除關聯 ${p.partNumber}`"
            :disable="busy"
            @click="run(() => api.delete(uri(p.id)), '已移除關聯零件')"
          />
        </td>
      </tr>
    </tbody>
  </q-markup-table>
  <p v-else class="text-grey-8">還沒有關聯零件。</p>
</template>
