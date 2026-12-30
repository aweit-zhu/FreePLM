<script setup lang="ts">
import { computed, ref } from 'vue'
import { api } from '@/api/client'
import type { ChangeAction, ChangeView, EcnSuggestion, Option, VersionKind } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { KIND_LABELS } from '@/components/versions'
import { notifyError } from '@/utils/notify'
import ChangeActions from './ChangeActions.vue'
import ChangeItemCard from './ChangeItemCard.vue'
import { SEARCH, pathOf, reference } from './changes'

/**
 * 單據的受影響項目。suggestions 為來源 ECR 提出、尚未確認處理方式的項目。
 * changed 傳回最新內容；只有出庫狀態改變時不帶內容，由上層重新載入。
 */
const props = defineProps<{ formId: number; change: ChangeView; suggestions?: EcnSuggestion[] }>()
const emit = defineEmits<{ changed: [view?: ChangeView] }>()

/** 準備加入的項目；key 為提出項目的識別，由搜尋選擇時為空白。 */
interface Target {
  key: string
  kind: VersionKind
  id?: number
  partId?: number
}

const kinds = computed(() => props.change.kinds.map((value) => ({ value, label: KIND_LABELS[value] })))
const kind = ref<VersionKind>(props.change.kinds[0]!)
const selected = ref<Option | null>(null)
const target = ref<Target | null>(null)
const options = ref<{ actions: ChangeAction[]; problem: string | null } | null>(null)
const adding = ref<ChangeAction | null>(null)
const keyOf = (s: EcnSuggestion) => `${s.kind}-${s.subjectId}`

async function choose(next: Target | null) {
  target.value = next
  options.value = null
  if (!next) return
  try {
    const found = await api.get<{ actions: ChangeAction[]; problem: string | null }>(`/changes/${props.formId}/options`, {
      kind: next.kind,
      id: next.id,
      partId: next.partId,
    })
    if (target.value?.key === next.key && target.value.id === next.id && target.value.partId === next.partId) options.value = found
  } catch (e) {
    notifyError(e)
  }
}

const pick = (option: Option | Option[] | null) =>
  choose(option && !Array.isArray(option) ? { key: '', kind: kind.value, ...reference(kind.value, option.value) } : null)

function confirm(s: EcnSuggestion) {
  selected.value = null
  void choose({ key: keyOf(s), kind: s.kind, id: s.subjectId })
}

function changeKind() {
  selected.value = null
  void choose(null)
}

async function add(action: ChangeAction) {
  adding.value = action
  const { kind: k, id, partId } = target.value!
  try {
    const view = await api.post<ChangeView>(`/changes/${props.formId}/items`, { kind: k, id, partId, action })
    changeKind()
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
  <section v-if="change.canEdit && suggestions?.length" class="q-mb-md" aria-label="ECR 提出的項目">
    <h2 class="text-subtitle1 text-weight-medium q-mb-xs">ECR 提出的項目</h2>
    <p class="text-body2 text-grey-8">請確認每個項目的處理方式；不需要變更的項目可以不加入。</p>
    <q-list bordered separator>
      <q-item v-for="s in suggestions" :key="keyOf(s)">
        <q-item-section>
          <div>
            {{ KIND_LABELS[s.kind] }}
            <router-link :to="pathOf(s.kind, s.subjectId)">{{ s.number }}</router-link> {{ s.name }}
          </div>
          <div class="text-caption text-grey-8 prewrap">{{ s.ecrs }}{{ s.note ? `：${s.note}` : '' }}</div>
          <change-actions
            v-if="target?.key === keyOf(s) && options"
            class="q-mt-sm"
            :options="options"
            :adding="adding"
            @add="add"
          />
        </q-item-section>
        <q-item-section side>
          <q-btn
            v-if="target?.key !== keyOf(s)"
            outline
            color="primary"
            label="選擇處理方式"
            :disable="!!adding"
            :aria-label="`選擇 ${KIND_LABELS[s.kind]} ${s.number} 的處理方式`"
            @click="confirm(s)"
          />
        </q-item-section>
      </q-item>
    </q-list>
  </section>
  <div v-if="change.canEdit" class="q-mb-md" role="region" aria-label="加入項目">
    <q-option-group v-if="kinds.length > 1" v-model="kind" inline :options="kinds" aria-label="項目種類" @update:model-value="changeKind" />
    <remote-select
      :key="kind"
      v-model="selected"
      clearable
      hide-bottom-space
      :label="kind === 'BOM' ? '加入 BOM（輸入上層零件的料號或名稱）' : `加入${KIND_LABELS[kind]}（輸入編號或名稱）`"
      :search="SEARCH[kind]"
      @update:model-value="pick"
    />
    <change-actions v-if="target?.key === '' && options" class="q-mt-sm" :options="options" :adding="adding" @add="add" />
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
