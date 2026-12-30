<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { PartDocument } from '@/api/types'
import { notifyError } from '@/utils/notify'
import { DOCUMENT_TYPES } from './documents'

/** 零件頁的關聯文件，顯示今天的現行版次。 */
const props = defineProps<{ partId: number }>()
const documents = ref<PartDocument[] | null>(null)

const linkTo = (d: PartDocument) => ({
  path: `/documents/${d.id}`,
  query: d.currentRevisionId ? { revision: String(d.currentRevisionId) } : {},
})

onMounted(async () => {
  try {
    documents.value = await api.get<PartDocument[]>(`/parts/${props.partId}/documents`)
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <q-markup-table v-if="documents?.length" flat bordered wrap-cells>
    <thead>
      <tr>
        <th class="text-left">文件編號</th>
        <th class="text-left">名稱</th>
        <th class="text-left">類型</th>
        <th class="text-left">現行版次</th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="d in documents" :key="d.id">
        <td><router-link :to="linkTo(d)">{{ d.documentNumber }}</router-link></td>
        <td>{{ d.name }}</td>
        <td>{{ DOCUMENT_TYPES[d.type] }}</td>
        <td>
          <q-badge v-if="d.obsolete" color="grey-9" label="已停用" />
          <template v-else-if="d.currentRev">{{ d.currentRev }}（{{ d.effectiveFrom }} 生效）</template>
          <q-badge v-else color="blue-grey" label="未發行" />
        </td>
      </tr>
    </tbody>
  </q-markup-table>
  <p v-else-if="documents" class="text-grey-8">還沒有關聯文件。可以在文件頁的「關聯零件」加入。</p>
</template>
