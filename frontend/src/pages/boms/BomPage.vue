<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import AuditHistory from '@/components/AuditHistory.vue'
import CheckoutBar from '@/components/CheckoutBar.vue'
import ImportDialog from '@/components/ImportDialog.vue'
import IterationPanel from '@/components/IterationPanel.vue'
import PageHeader from '@/components/PageHeader.vue'
import MessagePage from '@/pages/MessagePage.vue'
import StateBadge from '@/pages/parts/StateBadge.vue'
import { STATES, revisionLabel } from '@/pages/parts/parts'
import { notifyError } from '@/utils/notify'
import BomContentView from './BomContentView.vue'
import BomEditor from './BomEditor.vue'
import StructurePanel from './StructurePanel.vue'
import { useBom } from './work'

/** openRevision 為開啟時顯示的版次，省略時為最新版次。 */
const props = defineProps<{ id: number; openRevision?: number }>()
const { detail, missing, warnings, loaded, autosave, load } = useBom(() => props.id)
const tab = ref('lines')
const importing = ref(false)
const { errors, label: saveLabel } = autosave

const revision = computed(() => detail.value?.revisions.find((r) => r.id === detail.value?.revisionId))
const isLatest = computed(() => detail.value?.revisionId === detail.value?.revisions[0]!.id)
const revisionOptions = computed(() =>
  detail.value?.revisions.map((r) => ({ value: r.id, label: `${revisionLabel(r)}（${STATES[r.state].label}）` })),
)

/** 切換到其他版次前先儲存修改。 */
async function show(revisionId: number) {
  if (await autosave.flush()) await load(revisionId)
  else notifyError(new Error('還有內容未儲存，請先修正畫面上標示的欄位'))
}

/** 先儲存畫面上的修改，差異才會是與最新內容的比對。 */
async function openImport() {
  if (await autosave.flush()) importing.value = true
  else notifyError(new Error('還有內容未儲存，請先修正畫面上標示的欄位'))
}

function restored() {
  tab.value = 'lines'
  void load()
}

onMounted(() => load(props.openRevision))
</script>

<template>
  <message-page v-if="missing" icon="search_off" title="找不到 BOM" text="它可能已被刪除，請回到清單重新選擇。" />
  <template v-else-if="detail && revision">
    <router-link to="/boms" class="text-body2">← BOM 清單</router-link>
    <page-header class="q-mt-xs" :title="`${detail.bom.partNumber} 的 BOM`" :caption="detail.bom.name">
      <q-btn outline color="primary" label="開啟零件" :to="`/parts/${detail.bom.partId}`" />
    </page-header>
    <checkout-bar
      kind="BOM"
      :subject-id="id"
      :label="`${detail.bom.partNumber} 的 BOM`"
      :revision-id="detail.revisions[0]!.id"
      :checkout="detail.checkout"
      :save-label="saveLabel"
      :before-checkin="autosave.flush"
      @changed="load()"
    />
    <q-card flat bordered>
      <q-tabs v-model="tab" align="left" active-color="primary" no-caps>
        <q-tab name="lines" label="明細" />
        <q-tab name="structure" label="多階展開" />
        <q-tab name="iterations" label="版本歷程" />
        <q-tab name="history" label="異動歷程" />
      </q-tabs>
      <q-separator />
      <q-tab-panels v-model="tab" animated keep-alive>
        <q-tab-panel name="lines">
          <div class="row items-center q-gutter-sm q-mb-md">
            <q-select
              :model-value="detail.revisionId"
              dense
              outlined
              emit-value
              map-options
              label="版次"
              style="min-width: 180px"
              :options="revisionOptions"
              @update:model-value="show"
            />
            <state-badge :state="detail.bom.obsolete ? 'OBSOLETE' : revision.state" />
            <span v-if="revision.effectiveFrom">{{ revision.effectiveFrom }} 生效</span>
            <router-link v-if="revision.releasedFormId" :to="`/forms/${revision.releasedFormId}`">{{ revision.releasedFormNumber }}</router-link>
            <span v-if="detail.bom.obsoleteFrom">
              {{ detail.bom.obsoleteFrom }} 停用
              <router-link v-if="detail.bom.obsoleteFormId" :to="`/forms/${detail.bom.obsoleteFormId}`">{{ detail.bom.obsoleteFormNumber }}</router-link>
            </span>
            <q-space />
            <q-btn v-if="detail.checkout.mine && isLatest" outline color="primary" icon="upload_file" label="匯入明細" @click="openImport" />
          </div>
          <bom-editor
            v-if="detail.checkout.mine && isLatest"
            :key="loaded"
            :detail="detail"
            :errors="errors"
            :warnings="warnings"
            @change="autosave.change"
          />
          <bom-content-view v-else :detail="detail" />
        </q-tab-panel>
        <q-tab-panel name="structure"><structure-panel :key="loaded" :part-id="detail.bom.partId" /></q-tab-panel>
        <q-tab-panel name="iterations">
          <iteration-panel
            :key="loaded"
            kind="BOM"
            :subject-id="id"
            :revision-id="detail.revisions[0]!.id"
            :editing="detail.checkout.mine"
            @restored="restored"
          />
        </q-tab-panel>
        <q-tab-panel name="history"><audit-history :key="loaded" subject-type="BOM" :subject-id="id" /></q-tab-panel>
      </q-tab-panels>
    </q-card>
    <import-dialog v-if="importing" kind="BOM" :path="`/boms/${id}/import`" @close="importing = false" @done="load()" />
  </template>
</template>
