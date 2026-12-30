<script setup lang="ts">
import { useQuasar } from 'quasar'
import { ref } from 'vue'
import { api } from '@/api/client'
import type { EcrItem, EcrView, Option, VersionKind } from '@/api/types'
import ImpactView from '@/components/ImpactView.vue'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { KIND_LABELS } from '@/components/versions'
import { pathOf } from '@/pages/changes/changes'
import { REFERENCES } from '@/pages/forms/forms'
import { notifyError } from '@/utils/notify'

/** ECR 的受影響項目，以及依目前 BOM 計算的影響範圍。 */
const props = defineProps<{ formId: number; ecr: EcrView }>()
const emit = defineEmits<{ changed: [ecr: EcrView] }>()
const $q = useQuasar()

const KINDS = Object.entries(KIND_LABELS).map(([value, label]) => ({ value: value as VersionKind, label }))
const kind = ref<VersionKind>('PART')
const selected = ref<Option | null>(null)
const busy = ref(false)
const path = `/ecrs/${props.formId}/items`

async function run(action: () => Promise<EcrView>) {
  busy.value = true
  try {
    emit('changed', await action())
    return true
  } catch (e) {
    notifyError(e)
    return false
  } finally {
    busy.value = false
  }
}

async function add() {
  if (await run(() => api.post<EcrView>(path, { kind: kind.value, id: selected.value!.value }))) selected.value = null
}

function editNote(item: EcrItem) {
  $q.dialog({
    title: `${item.number} 的說明`,
    prompt: { model: item.note, type: 'textarea', label: '需要變更的內容', outlined: true, maxlength: 500 },
    cancel: { flat: true, label: '返回' },
    ok: { label: '儲存', color: 'primary' },
    persistent: true,
  }).onOk((note: string) => run(() => api.put<EcrView>(`${path}/${item.id}`, { note })))
}

const remove = (item: EcrItem) => run(() => api.delete<EcrView>(`${path}/${item.id}`))
</script>

<template>
  <p v-if="ecr.ecn" class="q-mb-md">
    歸屬 ECN：<router-link :to="`/forms/${ecr.ecn.id}`">{{ ecr.ecn.formNumber }}</router-link>
  </p>
  <div v-if="ecr.canEdit" class="q-mb-md" role="region" aria-label="加入受影響項目">
    <q-option-group v-model="kind" inline :options="KINDS" aria-label="項目種類" @update:model-value="selected = null" />
    <div class="row q-col-gutter-sm items-center">
      <remote-select
        :key="kind"
        v-model="selected"
        class="col"
        clearable
        hide-bottom-space
        :label="kind === 'BOM' ? '輸入 BOM 上層零件的料號或名稱' : '輸入編號或名稱'"
        :search="REFERENCES[kind]!.search"
      />
      <div><q-btn color="primary" label="加入" :loading="busy" :disable="!selected" @click="add" /></div>
    </div>
  </div>
  <p v-if="!ecr.items.length" class="text-grey-8">還沒有受影響項目，送簽前至少需要一個。</p>
  <q-markup-table v-else flat bordered wrap-cells>
    <thead>
      <tr>
        <th class="text-left">種類</th>
        <th class="text-left">項目</th>
        <th class="text-left">說明</th>
        <th v-if="ecr.canEdit"><span class="sr-only">操作</span></th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="i in ecr.items" :key="i.id">
        <td>{{ KIND_LABELS[i.kind] }}</td>
        <td><router-link :to="pathOf(i.kind, i.subjectId)">{{ i.number }}</router-link> {{ i.name }}</td>
        <td class="prewrap">{{ i.note || '—' }}</td>
        <td v-if="ecr.canEdit" class="text-right">
          <q-btn flat dense icon="edit" :disable="busy" :aria-label="`編輯 ${i.number} 的說明`" @click="editNote(i)" />
          <q-btn flat dense icon="delete" color="negative" :disable="busy" :aria-label="`移除 ${i.number}`" @click="remove(i)" />
        </td>
      </tr>
    </tbody>
  </q-markup-table>

  <impact-view v-if="ecr.items.length" :impact="ecr.impact" />
</template>

<style scoped>
.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
}
</style>
