<script setup lang="ts">
import { ref, watch } from 'vue'
import { api } from '@/api/client'
import type { ChangeAction, ChangeView, Option } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { KIND_LABELS } from '@/components/versions'
import { notifyError } from '@/utils/notify'
import ChangeItemCard from './ChangeItemCard.vue'
import { ACTIONS, SEARCH, reference } from './changes'

/** 單據的受影響項目。changed 傳回最新內容；只有出庫狀態改變時不帶內容，由上層重新載入。 */
const props = defineProps<{ formId: number; change: ChangeView }>()
const emit = defineEmits<{ changed: [view?: ChangeView] }>()

const selected = ref<Option | null>(null)
const options = ref<{ actions: ChangeAction[]; problem: string | null } | null>(null)
const adding = ref<ChangeAction | null>(null)

watch(selected, async (option) => {
  options.value = null
  if (!option) return
  try {
    const found = await api.get<{ actions: ChangeAction[]; problem: string | null }>(
      `/changes/${props.formId}/options`,
      reference(props.change.kind, option.value),
    )
    if (selected.value === option) options.value = found
  } catch (e) {
    notifyError(e)
  }
})

async function add(action: ChangeAction) {
  adding.value = action
  try {
    const view = await api.post<ChangeView>(`/changes/${props.formId}/items`, {
      kind: props.change.kind,
      ...reference(props.change.kind, selected.value!.value),
      action,
    })
    selected.value = null
    emit('changed', view)
  } catch (e) {
    notifyError(e)
  } finally {
    adding.value = null
  }
}
</script>

<template>
  <p v-if="change.effectiveDate" class="q-mb-md">
    <template v-if="change.released">生效日：<b>{{ change.effectiveDate }}</b></template>
    <template v-else>現在完成簽核的話，將於 <b>{{ change.effectiveDate }}</b> 生效。</template>
  </p>
  <div v-if="change.canEdit" class="q-mb-md" role="region" aria-label="加入項目">
    <remote-select
      v-model="selected"
      clearable
      hide-bottom-space
      :label="change.kind === 'BOM' ? '加入 BOM（輸入上層零件的料號或名稱）' : `加入${KIND_LABELS[change.kind]}（輸入編號或名稱）`"
      :search="SEARCH[change.kind]"
    />
    <div v-if="options" class="q-mt-sm">
      <p v-if="options.problem" class="text-negative q-mb-none" role="alert">{{ options.problem }}</p>
      <div v-else class="q-gutter-sm">
        <q-btn
          v-for="a in options.actions"
          :key="a"
          outline
          no-caps
          :color="ACTIONS[a].color"
          :label="`以「${ACTIONS[a].label}」加入`"
          :loading="adding === a"
          :disable="!!adding"
          @click="add(a)"
        >
          <q-tooltip>{{ ACTIONS[a].hint }}</q-tooltip>
        </q-btn>
      </div>
    </div>
  </div>
  <p v-if="!change.items.length" class="text-grey-8">還沒有項目。</p>
  <change-item-card
    v-for="i in change.items"
    :key="i.id"
    :form-id="formId"
    :item="i"
    :can-edit="change.canEdit"
    @changed="emit('changed', $event)"
  />
</template>
