<script setup lang="ts">
import { useQuasar } from 'quasar'
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ApiError, api } from '@/api/client'
import type { SubjectDetail } from '@/api/types'
import AuditHistory from '@/components/AuditHistory.vue'
import PageHeader from '@/components/PageHeader.vue'
import MessagePage from '@/pages/MessagePage.vue'
import { notifyError, notifySuccess } from '@/utils/notify'
import FormsPanel from './FormsPanel.vue'
import ItemsPanel from './ItemsPanel.vue'
import { type Kind, KINDS, RUN_STATES } from './kinds'
import PartsPanel from './PartsPanel.vue'
import PhasePanel from './PhasePanel.vue'
import RunStateActions from './RunStateActions.vue'
import SubjectDialog from './SubjectDialog.vue'
import TeamPanel from './TeamPanel.vue'

const props = defineProps<{ kind: Kind; id: number }>()
const $q = useQuasar()
const router = useRouter()
const config = KINDS[props.kind]
const other = KINDS[props.kind === 'PRODUCT' ? 'PROJECT' : 'PRODUCT']
const detail = ref<SubjectDetail | null>(null)
const missing = ref(false)
const editing = ref(false)
const tab = ref('info')
const subject = computed(() => detail.value?.product ?? detail.value?.project)
const related = computed(() => detail.value?.projects ?? detail.value?.products ?? [])

async function load() {
  try {
    detail.value = await api.get<SubjectDetail>(`${config.path}/${props.id}`)
  } catch (e) {
    if (e instanceof ApiError && e.status === 404) missing.value = true
    else notifyError(e)
  }
}

/** 狀態改變後重新載入異動歷程。 */
const changes = ref(0)
async function changed() {
  await load()
  changes.value++
}

function remove() {
  $q.dialog({
    title: `刪除${config.label}`,
    message: `${subject.value?.code} 刪除後無法復原。已被專案或零件使用時不能刪除。`,
    cancel: { flat: true, label: '取消' },
    ok: { label: '刪除', color: 'negative' },
  }).onOk(async () => {
    try {
      await api.delete(`${config.path}/${props.id}`, { version: subject.value?.version })
      notifySuccess('已刪除')
      await router.push(config.path)
    } catch (e) {
      notifyError(e)
    }
  })
}

onMounted(load)
</script>

<template>
  <message-page v-if="missing" icon="search_off" :title="`找不到${config.label}`" text="它可能已被刪除，請回到清單重新選擇。" />
  <template v-else-if="detail && subject">
    <router-link :to="config.path" class="text-body2">← {{ config.label }}清單</router-link>
    <page-header class="q-mt-xs" :title="`${subject.code} ${subject.name}`">
      <div class="q-gutter-sm">
        <run-state-actions
          v-if="detail.project && detail.runStates?.length"
          :project="detail.project"
          :targets="detail.runStates"
          @changed="changed"
        />
        <q-btn v-if="detail.canEdit" color="primary" icon="edit" label="編輯" @click="editing = true" />
        <q-btn v-if="detail.canDelete" flat color="negative" label="刪除" @click="remove" />
      </div>
    </page-header>
    <q-card flat bordered>
      <q-tabs v-model="tab" align="left" active-color="primary" no-caps>
        <q-tab name="info" label="基本資料" />
        <q-tab v-if="kind === 'PRODUCT'" name="items" label="成品料號" />
        <q-tab name="parts" label="零件" />
        <q-tab name="forms" label="單據" />
        <q-tab name="phase" label="階段" />
        <q-tab name="team" label="團隊" />
        <q-tab name="history" label="異動歷程" />
      </q-tabs>
      <q-separator />
      <q-tab-panels v-model="tab" animated>
        <q-tab-panel name="info">
          <dl class="fields">
            <dt>目前階段</dt>
            <dd>
              <q-badge outline color="primary" :label="subject.phaseLabel" />
              <span v-if="detail.product?.requiresEc" class="q-ml-sm">變更必須走 EC</span>
            </dd>
            <dt>{{ config.manager }}</dt>
            <dd>{{ subject.managers }}</dd>
            <template v-if="detail.project">
              <dt>狀態</dt>
              <dd>
                <q-badge
                  :color="RUN_STATES[detail.project.runState]?.color"
                  :label="RUN_STATES[detail.project.runState]?.label"
                />
              </dd>
              <dt>起訖日期</dt>
              <dd>{{ detail.project.startDate }} 至 {{ detail.project.endDate }}</dd>
            </template>
            <template v-else>
              <dt>說明</dt>
              <dd class="prewrap">{{ detail.product?.description || '—' }}</dd>
            </template>
            <dt>對應{{ other.label }}</dt>
            <dd>
              <div v-for="r in related" :key="r.id">
                <router-link :to="`${other.path}/${r.id}`">{{ r.code }} {{ r.name }}</router-link>
              </div>
              <template v-if="!related.length">—</template>
            </dd>
          </dl>
        </q-tab-panel>
        <q-tab-panel name="items"><items-panel :product-id="id" /></q-tab-panel>
        <q-tab-panel name="parts"><parts-panel :id="id" :kind="kind" /></q-tab-panel>
        <q-tab-panel name="forms"><forms-panel :id="id" :kind="kind" /></q-tab-panel>
        <q-tab-panel name="phase"><phase-panel :id="id" :kind="kind" :progress="detail.progress" /></q-tab-panel>
        <q-tab-panel name="team"><team-panel :id="id" :kind="kind" @changed="load" /></q-tab-panel>
        <q-tab-panel name="history"><audit-history :key="changes" :subject-type="kind" :subject-id="id" /></q-tab-panel>
      </q-tab-panels>
    </q-card>
    <subject-dialog v-if="editing" :kind="kind" :detail="detail" @close="editing = false" @saved="load" />
  </template>
</template>
