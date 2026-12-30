<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ApiError, api } from '@/api/client'
import type { DocumentDetail, StoredFile } from '@/api/types'
import AttributeValues from '@/components/AttributeValues.vue'
import AuditHistory from '@/components/AuditHistory.vue'
import CheckoutBar from '@/components/CheckoutBar.vue'
import FileTable from '@/components/FileTable.vue'
import IterationPanel from '@/components/IterationPanel.vue'
import PageHeader from '@/components/PageHeader.vue'
import MessagePage from '@/pages/MessagePage.vue'
import StateBadge from '@/pages/parts/StateBadge.vue'
import { STATES, isReleased, revisionLabel } from '@/pages/parts/parts'
import { useAutosave } from '@/utils/autosave'
import { notifyError } from '@/utils/notify'
import DocumentEditor from './DocumentEditor.vue'
import DocumentPartsPanel from './DocumentPartsPanel.vue'
import { DOCUMENT_TYPES } from './documents'

/** openRevision 為開啟時顯示的版次，省略時為最新版次。 */
const props = defineProps<{ id: number; openRevision?: number }>()
const detail = ref<DocumentDetail | null>(null)
const missing = ref(false)
const tab = ref('info')
const uploading = ref(false)
let version = 0
/** 每次載入後重建編輯畫面與歷程，避免沿用舊內容。 */
const loaded = ref(0)

/** 自動儲存與檔案異動共用同一個版本，因此依序送出。 */
let queue: Promise<unknown> = Promise.resolve()
function inOrder<T>(action: () => Promise<T>): Promise<T> {
  const result = queue.then(action)
  queue = result.catch(() => undefined)
  return result
}

const autosave = useAutosave<Record<string, unknown>>((body) =>
  inOrder(async () => {
    const saved = await api.put<{ version: number }>(`/documents/${props.id}/working-copy`, { ...body, version })
    version = saved.version
  }),
)
const { errors, label: saveLabel } = autosave

const revision = computed(() => detail.value?.revisions.find((r) => r.id === detail.value?.revisionId))
const editing = computed(() => !!detail.value?.checkout.mine && detail.value.revisionId === detail.value.revisions[0]!.id)
const revisionOptions = computed(() =>
  detail.value?.revisions.map((r) => ({ value: r.id, label: `${revisionLabel(r)}（${STATES[r.state].label}）` })),
)
const versionNote = computed(() => {
  const r = revision.value
  if (!r) return ''
  const state = detail.value!.document.obsolete ? '已停用' : STATES[r.state].label
  return `${revisionLabel(r)} 版（${state}）${r.state === 'CURRENT' && !detail.value!.document.obsolete ? '' : '，不是現行版次'}`
})

async function load(revisionId?: number) {
  try {
    const found = await api.get<DocumentDetail>(`/documents/${props.id}`, { revisionId })
    autosave.reset()
    version = found.checkout.version ?? 0
    detail.value = found
    loaded.value++
  } catch (e) {
    if (e instanceof ApiError && e.status === 404) missing.value = true
    else notifyError(e)
  }
}

/** 等待上傳與儲存完成，回傳是否已沒有未儲存的內容。 */
async function settle(): Promise<boolean> {
  await queue
  return autosave.flush()
}

/** 先儲存修改再重新載入，用於切換版次與變更關聯。 */
async function reload(revisionId: number) {
  if (await settle()) await load(revisionId)
  else notifyError(new Error('還有內容未儲存，請先修正畫面上標示的欄位'))
}

type SavedFiles = { version: number; files: StoredFile[] }
async function changeFiles(action: () => Promise<SavedFiles>) {
  try {
    const saved = await inOrder(async () => {
      const result = await action()
      version = result.version
      return result
    })
    detail.value!.files = saved.files
  } catch (e) {
    notifyError(e)
  }
}

async function upload(files: File[]) {
  uploading.value = true
  for (const file of files) {
    await changeFiles(() => api.upload<SavedFiles>(`/documents/${props.id}/files`, file, { version }))
  }
  uploading.value = false
}

const remove = (file: StoredFile) =>
  changeFiles(() => api.delete<SavedFiles>(`/documents/${props.id}/files/${file.id}`, { version }))

function restored() {
  tab.value = 'info'
  void load()
}

onMounted(() => load(props.openRevision))
</script>

<template>
  <message-page v-if="missing" icon="search_off" title="找不到文件" text="請回到清單重新選擇。" />
  <template v-else-if="detail && revision">
    <router-link to="/documents" class="text-body2">← 文件清單</router-link>
    <page-header class="q-mt-xs" :title="`${detail.document.documentNumber} ${revision.name}`" />
    <checkout-bar
      kind="DOCUMENT"
      :revision-id="detail.revisions[0]!.id"
      :checkout="detail.checkout"
      :save-label="uploading ? '檔案上傳中…' : saveLabel"
      :before-checkin="settle"
      @changed="load()"
    />
    <q-card flat bordered>
      <q-tabs v-model="tab" align="left" active-color="primary" no-caps>
        <q-tab name="info" label="內容與檔案" />
        <q-tab name="parts" :label="`關聯零件（${detail.parts.length}）`" />
        <q-tab name="iterations" label="版本歷程" />
        <q-tab name="history" label="異動歷程" />
      </q-tabs>
      <q-separator />
      <q-tab-panels v-model="tab" animated keep-alive>
        <q-tab-panel name="info">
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
              @update:model-value="reload"
            />
            <state-badge :state="detail.document.obsolete ? 'OBSOLETE' : revision.state" />
            <span v-if="revision.effectiveFrom">{{ revision.effectiveFrom }} 生效</span>
          </div>
          <document-editor v-if="editing" :key="loaded" :detail="detail" :errors="errors" @change="autosave.change" />
          <dl v-else class="fields">
            <dt>名稱</dt>
            <dd>{{ detail.content.name }}</dd>
            <dt>類型</dt>
            <dd>{{ DOCUMENT_TYPES[detail.content.type] }}</dd>
            <template v-if="detail.document.obsoleteFrom">
              <dt>停用日</dt>
              <dd>{{ detail.document.obsoleteFrom }}</dd>
            </template>
            <attribute-values :fields="detail.attributes" :values="detail.content.attributes" :editing="!isReleased(revision)" />
          </dl>
          <file-table
            title="檔案"
            :source="`/document-revisions/${detail.revisionId}/files`"
            :files="detail.files"
            :editing="editing"
            :uploading="uploading"
            :note="versionNote"
            @upload="upload"
            @remove="remove"
          />
        </q-tab-panel>
        <q-tab-panel name="parts"><document-parts-panel :detail="detail" @changed="reload(detail.revisionId)" /></q-tab-panel>
        <q-tab-panel name="iterations">
          <iteration-panel
            :key="loaded"
            kind="DOCUMENT"
            :subject-id="id"
            :revision-id="detail.revisions[0]!.id"
            :editing="detail.checkout.mine"
            @restored="restored"
          />
        </q-tab-panel>
        <q-tab-panel name="history"><audit-history :key="loaded" subject-type="DOCUMENT" :subject-id="id" /></q-tab-panel>
      </q-tab-panels>
    </q-card>
  </template>
</template>
