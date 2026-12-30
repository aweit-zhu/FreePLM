<script setup lang="ts">
import { useQuasar } from 'quasar'
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ApiError, api } from '@/api/client'
import type { PartDetail } from '@/api/types'
import AttributeValues from '@/components/AttributeValues.vue'
import AuditHistory from '@/components/AuditHistory.vue'
import PageHeader from '@/components/PageHeader.vue'
import MessagePage from '@/pages/MessagePage.vue'
import { formatTime } from '@/utils/audit'
import { notifyError, notifySuccess } from '@/utils/notify'
import DuplicatePanel from './DuplicatePanel.vue'
import PartDialog from './PartDialog.vue'
import ScopeDialog from './ScopeDialog.vue'
import StateBadge from './StateBadge.vue'
import { SCOPES, SOURCES, isReleased, revisionLabel } from './parts'

const props = defineProps<{ id: number }>()
const $q = useQuasar()
const router = useRouter()
const detail = ref<PartDetail | null>(null)
const missing = ref(false)
const tab = ref('info')
const dialog = ref<'edit' | 'scope' | null>(null)
const revisionId = ref<number | null>(null)
/** 預設顯示最新版次，可由版次歷程切換。 */
const revision = computed(() => detail.value?.revisions.find((r) => r.id === revisionId.value) ?? detail.value?.revisions[0])

async function load() {
  try {
    detail.value = await api.get<PartDetail>(`/parts/${props.id}`)
  } catch (e) {
    if (e instanceof ApiError && e.status === 404) missing.value = true
    else notifyError(e)
  }
}

function show(id: number) {
  revisionId.value = id
  tab.value = 'info'
}

function remove() {
  const part = detail.value!.part
  $q.dialog({
    title: '刪除零件',
    message: `${part.partNumber} 刪除後無法復原。已被引用的零件不能刪除。`,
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
        <q-btn v-if="detail.canEdit" color="primary" icon="edit" label="編輯" @click="dialog = 'edit'" />
        <q-btn v-if="detail.canChangeScope" outline color="primary" label="變更歸屬" @click="dialog = 'scope'" />
        <q-btn v-if="detail.canDelete" flat color="negative" label="刪除" @click="remove" />
      </div>
    </page-header>
    <q-card flat bordered>
      <q-tabs v-model="tab" align="left" active-color="primary" no-caps>
        <q-tab name="info" label="基本資料" />
        <q-tab name="revisions" label="版次歷程" />
        <q-tab name="duplicates" label="相似零件" />
        <q-tab name="history" label="異動歷程" />
      </q-tabs>
      <q-separator />
      <q-tab-panels v-model="tab" animated>
        <q-tab-panel name="info">
          <q-banner v-if="revision.id !== detail.revisions[0]!.id" rounded class="bg-blue-1 q-mb-md">
            目前顯示 {{ revisionLabel(revision) }} 版。
            <template #action><q-btn flat color="primary" label="回到最新版次" @click="revisionId = null" /></template>
          </q-banner>
          <dl class="fields">
            <dt>版次</dt>
            <dd>
              <span class="text-weight-medium">{{ revisionLabel(revision) }}</span>
              <state-badge :state="revision.state" class="q-ml-sm" />
              <state-badge v-if="detail.part.obsolete" state="OBSOLETE" class="q-ml-sm" />
              <span v-if="revision.effectiveFrom" class="q-ml-sm">{{ revision.effectiveFrom }} 生效</span>
            </dd>
            <template v-if="detail.part.obsoleteFrom">
              <dt>停用日</dt>
              <dd>{{ detail.part.obsoleteFrom }}</dd>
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
        <q-tab-panel name="revisions">
          <q-markup-table flat bordered wrap-cells>
            <thead>
              <tr>
                <th class="text-left">版次</th>
                <th class="text-left">狀態</th>
                <th class="text-left">生效日</th>
                <th class="text-left">名稱與規格</th>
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
                <td>{{ r.changeNote || '—' }}</td>
                <td>{{ r.updatedByName }}<br />{{ formatTime(r.updatedAt) }}</td>
                <td class="text-right">
                  <q-btn flat dense color="primary" label="查看" :aria-label="`查看 ${revisionLabel(r)} 版`" @click="show(r.id)" />
                </td>
              </tr>
            </tbody>
          </q-markup-table>
        </q-tab-panel>
        <q-tab-panel name="duplicates"><duplicate-panel :part-id="id" :can-edit="detail.canEdit" /></q-tab-panel>
        <q-tab-panel name="history"><audit-history subject-type="PART" :subject-id="id" /></q-tab-panel>
      </q-tab-panels>
    </q-card>
    <part-dialog v-if="dialog === 'edit'" :detail="detail" @close="dialog = null" @saved="load" />
    <scope-dialog v-if="dialog === 'scope'" :detail="detail" @close="dialog = null" @saved="load" />
  </template>
</template>
