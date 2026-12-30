<script setup lang="ts">
import { useQuasar } from 'quasar'
import { ref } from 'vue'
import { api } from '@/api/client'
import type { EcnView, EcrRef, Option } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { notifyError } from '@/utils/notify'

/** ECN 的來源 ECR。 */
const props = defineProps<{ formId: number; ecn: EcnView }>()
const emit = defineEmits<{ changed: [ecn: EcnView] }>()
const $q = useQuasar()
const selected = ref<Option | null>(null)
const busy = ref(false)

const search = async (keyword: string): Promise<Option[]> =>
  (await api.get<EcrRef[]>('/ecns/candidates', { keyword })).map((e) => ({ value: e.id, label: `${e.formNumber} ${e.title}` }))

async function run(action: () => Promise<EcnView>) {
  busy.value = true
  try {
    emit('changed', await action())
    selected.value = null
  } catch (e) {
    notifyError(e)
  } finally {
    busy.value = false
  }
}

const include = () => run(() => api.put<EcnView>(`/ecns/${props.formId}/ecrs/${selected.value!.value}`))

function exclude(ecr: EcrRef) {
  $q.dialog({
    title: `移除 ${ecr.formNumber}`,
    message: '這張 ECR 會回到「已核准」，可以納入其他 ECN。已加入的變更項目會保留，不需要時請另外移除。',
    cancel: { flat: true, label: '返回' },
    ok: { label: '移除', color: 'negative' },
  }).onOk(() => run(() => api.delete<EcnView>(`/ecns/${props.formId}/ecrs/${ecr.id}`)))
}
</script>

<template>
  <div v-if="ecn.canEdit" class="row q-col-gutter-sm items-center q-mb-md" role="region" aria-label="納入 ECR">
    <remote-select
      v-model="selected"
      class="col"
      clearable
      hide-bottom-space
      label="納入已核准的 ECR（輸入編號或標題）"
      :search="search"
    />
    <div><q-btn color="primary" label="納入" :loading="busy" :disable="!selected" @click="include" /></div>
  </div>
  <p v-if="!ecn.ecrs.length" class="text-grey-8">還沒有來源 ECR，送簽前至少需要納入一張。</p>
  <q-markup-table v-else flat bordered wrap-cells>
    <thead>
      <tr>
        <th class="text-left">ECR</th>
        <th class="text-left">標題</th>
        <th class="text-left">緊急程度</th>
        <th v-if="ecn.canEdit" class="text-right">操作</th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="e in ecn.ecrs" :key="e.id">
        <td><router-link :to="`/forms/${e.id}`">{{ e.formNumber }}</router-link></td>
        <td>{{ e.title }}</td>
        <td>{{ e.urgency || '—' }}</td>
        <td v-if="ecn.canEdit" class="text-right">
          <q-btn flat dense icon="delete" color="negative" :disable="busy" :aria-label="`移除 ${e.formNumber}`" @click="exclude(e)" />
        </td>
      </tr>
    </tbody>
  </q-markup-table>
</template>
