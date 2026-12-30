<script setup lang="ts">
import { useQuasar } from 'quasar'
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '@/api/client'
import AttributeValues from '@/components/AttributeValues.vue'
import AuditHistory from '@/components/AuditHistory.vue'
import CheckoutBar from '@/components/CheckoutBar.vue'
import IterationPanel from '@/components/IterationPanel.vue'
import PageHeader from '@/components/PageHeader.vue'
import MessagePage from '@/pages/MessagePage.vue'
import StructurePanel from '@/pages/boms/StructurePanel.vue'
import WhereUsedPanel from '@/pages/boms/WhereUsedPanel.vue'
import PartDocumentsPanel from '@/pages/documents/PartDocumentsPanel.vue'
import MpnPanel from '@/pages/suppliers/MpnPanel.vue'
import { formatTime } from '@/utils/audit'
import { notifyError, notifySuccess } from '@/utils/notify'
import DuplicatePanel from './DuplicatePanel.vue'
import PartComparePanel from './PartComparePanel.vue'
import PartEditor from './PartEditor.vue'
import ScopeDialog from './ScopeDialog.vue'
import StateBadge from './StateBadge.vue'
import { SCOPES, SOURCES, isReleased, revisionLabel } from './parts'
import { usePart } from './work'

/** openRevision 為開啟時顯示的版次，省略時為最新版次；openTab 為開啟時的分頁。 */
const props = defineProps<{ id: number; openRevision?: number; openTab?: 'mpns' }>()
const $q = useQuasar()
const router = useRouter()
const { detail, missing, loaded, autosave, load } = usePart(() => props.id)
const tab = ref<string>(props.openTab ?? 'info')
const changingScope = ref(false)
/** 製造商料號改變後，相似零件與異動歷程需要重新載入。 */
const mpnVersion = ref(0)
const busy = ref(false)
const revisionId = ref<number | null>(props.openRevision ?? null)
/** 預設顯示最新版次，可由版次歷程切換。 */
const revision = computed(() => detail.value?.revisions.find((r) => r.id === revisionId.value) ?? detail.value?.revisions[0])

const { errors, label: saveLabel } = autosave
const editing = computed(() => !!detail.value?.checkout.mine && revision.value?.id === detail.value.revisions[0]!.id)

/** 切換版次會關閉編輯畫面，因此先儲存並重新載入。 */
async function show(id: number | null) {
  if (editing.value && !(await autosave.flush())) {
    notifyError(new Error('還有內容未儲存，請先修正畫面上標示的欄位'))
    return
  }
  if (detail.value?.checkout.mine) await load()
  revisionId.value = id
  tab.value = 'info'
}

function restored() {
  revisionId.value = null
  tab.value = 'info'
  void load()
}

async function createBom() {
  busy.value = true
  try {
    const { bom } = await api.post<{ bom: { id: number } }>(`/parts/${props.id}/bom`)
    notifySuccess('已建立 BOM A.1')
    await router.push(`/boms/${bom.id}`)
  } catch (e) {
    notifyError(e)
  } finally {
    busy.value = false
  }
}

function remove() {
  const part = detail.value!.part
  $q.dialog({
    title: '刪除零件',
    message: `${part.partNumber} ${detail.value!.bomId ? '與它的 BOM ' : ''}刪除後無法復原。已被引用的零件不能刪除。`,
    cancel: { flat: true, label: '取消' },
    ok: { label: '刪除', color: 'negative' },
  }).onOk(async () => {
    try {
      await api.delete(`/parts/${props.id}`, { version: part.version })
      notifySuccess('已刪除')
      await router.push('/parts')
    } catch (e) {
      notifyError(e)
    }
  })
}

onMounted(load)
</script>

<template>
  <message-page v-if="missing" icon="search_off" title="找不到零件" text="它可能已被刪除，請回到清單重新選擇。" />
  <template v-else-if="detail && revision">
    <router-link to="/parts" class="text-body2">← 零件清單</router-link>
    <page-header class="q-mt-xs" :title="`${detail.part.partNumber} ${revision.name}`">
      <div class="q-gutter-x-sm">
        <q-btn v-if="detail.canChangeScope" outline color="primary" label="變更歸屬" @click="changingScope = true" />
        <q-btn v-if="detail.canDelete" flat color="negative" label="刪除" @click="remove" />
      </div>
    </page-header>
    <checkout-bar
      kind="PART"
      :subject-id="id"
      :label="detail.part.partNumber"
      :revision-id="detail.revisions[0]!.id"
      :checkout="detail.checkout"
      :save-label="saveLabel"
      :before-checkin="autosave.flush"
      @changed="load"
    />
    <q-card flat bordered>
      <q-tabs v-model="tab" align="left" active-color="primary" no-caps>
        <q-tab name="info" label="基本資料" />
        <q-tab v-if="detail.bomId || revision.source === 'MAKE'" name="bom" label="BOM" />
        <q-tab name="used" label="用在哪裡" />
        <q-tab name="mpns" label="製造商料號" />
        <q-tab name="documents" label="文件" />
        <q-tab name="revisions" label="版次歷程" />
        <q-tab name="duplicates" label="相似零件" />
        <q-tab name="history" label="異動歷程" />
      </q-tabs>
      <q-separator />
      <q-tab-panels v-model="tab" animated keep-alive>
        <q-tab-panel name="info">
          <q-banner v-if="revision.id !== detail.revisions[0]!.id" rounded class="bg-blue-1 q-mb-md">
            目前顯示 {{ revisionLabel(revision) }} 版。
            <template #action><q-btn flat color="primary" label="回到最新版次" @click="show(null)" /></template>
          </q-banner>
          <part-editor
            v-if="editing"
            :key="loaded"
            :detail="detail"
            :content="detail.checkout.workingCopy!"
            :errors="errors"
            @change="autosave.change"
          />
          <dl v-else class="fields">
            <dt>版次</dt>
            <dd>
              <span class="text-weight-medium">{{ revisionLabel(revision) }}</span>
              <state-badge :state="revision.state" class="q-ml-sm" />
              <state-badge v-if="detail.part.obsolete" state="OBSOLETE" class="q-ml-sm" />
              <span v-if="revision.effectiveFrom" class="q-ml-sm">{{ revision.effectiveFrom }} 生效</span>
            </dd>
            <template v-if="detail.part.obsoleteFrom">
              <dt>停用日</dt>
              <dd>
                {{ detail.part.obsoleteFrom }}
                <router-link v-if="detail.part.obsoleteFormId" class="q-ml-sm" :to="`/forms/${detail.part.obsoleteFormId}`">{{ detail.part.obsoleteFormNumber }}</router-link>
              </dd>
            </template>
            <dt>規格</dt>
            <dd class="prewrap">{{ revision.specification || '—' }}</dd>
            <dt>分類</dt>
            <dd>{{ detail.part.categoryCode }} {{ detail.part.categoryName }}</dd>
            <dt>單位</dt>
            <dd>{{ detail.part.uomCode }} {{ detail.part.uomName }}</dd>
            <dt>來源</dt>
            <dd>{{ SOURCES[revision.source] }}</dd>
            <dt>歸屬</dt>
            <dd>
              {{ SCOPES[detail.part.scope] }}
              <div v-for="p in detail.products" :key="p.id">
                <router-link :to="`/products/${p.id}`">{{ p.code }} {{ p.name }}</router-link>
                <q-badge v-if="p.id === detail.itemOf?.id" outline color="primary" class="q-ml-sm" label="成品料號" />
              </div>
            </dd>
            <attribute-values :fields="detail.attributes" :values="revision.attributes" :editing="!isReleased(revision)" />
          </dl>
        </q-tab-panel>
        <q-tab-panel name="bom">
          <template v-if="detail.bomId">
            <q-btn class="q-mb-md" outline color="primary" label="開啟 BOM" :to="`/boms/${detail.bomId}`" />
            <structure-panel :key="loaded" :part-id="id" />
          </template>
          <template v-else>
            <p>這個零件還沒有 BOM。建立後會產生在庫的 A.1，零件版次不變。</p>
            <q-btn v-if="detail.canCreateBom" color="primary" icon="add" label="建立 BOM" :loading="busy" @click="createBom" />
          </template>
        </q-tab-panel>
        <q-tab-panel name="used"><where-used-panel :key="loaded" :part-id="id" /></q-tab-panel>
        <q-tab-panel name="mpns"><mpn-panel :key="loaded" :part-id="id" @changed="mpnVersion++" /></q-tab-panel>
        <q-tab-panel name="documents"><part-documents-panel :key="loaded" :part-id="id" /></q-tab-panel>
        <q-tab-panel name="revisions">
          <q-markup-table flat bordered wrap-cells>
            <thead>
              <tr>
                <th class="text-left">版次</th>
                <th class="text-left">狀態</th>
                <th class="text-left">生效日</th>
                <th class="text-left">名稱與規格</th>
                <th class="text-left">發行單據</th>
                <th class="text-left">變更說明</th>
                <th class="text-left">最後修改</th>
                <th class="text-right">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="r in detail.revisions" :key="r.id">
                <td>{{ revisionLabel(r) }}</td>
                <td><state-badge :state="r.state" /></td>
                <td>{{ r.effectiveFrom ?? '—' }}</td>
                <td>
                  {{ r.name }}
                  <div class="text-caption text-grey-8">{{ r.specification }}</div>
                </td>
                <td>
                  <router-link v-if="r.releasedFormId" :to="`/forms/${r.releasedFormId}`">{{ r.releasedFormNumber }}</router-link>
                  <template v-else>—</template>
                </td>
                <td class="prewrap">{{ r.changeNote || '—' }}</td>
                <td>{{ r.updatedByName }}<br />{{ formatTime(r.updatedAt) }}</td>
                <td class="text-right">
                  <q-btn flat dense color="primary" label="查看" :aria-label="`查看 ${revisionLabel(r)} 版`" @click="show(r.id)" />
                </td>
              </tr>
            </tbody>
          </q-markup-table>
          <template v-if="detail.revisions.length > 1">
            <h3 class="text-subtitle1 text-weight-medium q-mt-lg q-mb-sm">比較版次</h3>
            <part-compare-panel :key="loaded" :part-id="id" :revisions="detail.revisions" />
          </template>
          <h3 class="text-subtitle1 text-weight-medium q-mt-lg q-mb-sm">小版本</h3>
          <iteration-panel
            :key="loaded"
            kind="PART"
            :subject-id="id"
            :revision-id="detail.revisions[0]!.id"
            :editing="detail.checkout.mine"
            @restored="restored"
          />
        </q-tab-panel>
        <q-tab-panel name="duplicates"><duplicate-panel :key="`${loaded}-${mpnVersion}`" :part-id="id" :can-edit="detail.canEdit" /></q-tab-panel>
        <q-tab-panel name="history"><audit-history :key="`${loaded}-${mpnVersion}`" subject-type="PART" :subject-id="id" /></q-tab-panel>
      </q-tab-panels>
    </q-card>
    <scope-dialog v-if="changingScope" :detail="detail" @close="changingScope = false" @saved="load" />
  </template>
</template>
