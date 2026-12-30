<script setup lang="ts">
import { useQuasar } from 'quasar'
import { computed, onMounted, ref } from 'vue'
import { ApiError, api } from '@/api/client'
import type { FormAttachment, FormDetail, FormState, StoredFile } from '@/api/types'
import AuditHistory from '@/components/AuditHistory.vue'
import FileTable from '@/components/FileTable.vue'
import PageHeader from '@/components/PageHeader.vue'
import MessagePage from '@/pages/MessagePage.vue'
import { useAuthStore } from '@/stores/auth'
import { formatTime } from '@/utils/audit'
import { notifyError, notifySuccess } from '@/utils/notify'
import CommentPanel from './CommentPanel.vue'
import FormDialog from './FormDialog.vue'
import FormStateBadge from './FormStateBadge.vue'
import TransferDialog from './TransferDialog.vue'
import { REFERENCES, attachmentFields, inputFields } from './forms'

const props = defineProps<{ id: number }>()
const $q = useQuasar()
const auth = useAuthStore()
const detail = ref<FormDetail | null>(null)
const missing = ref(false)
const tab = ref('info')
const editing = ref(false)
const transferring = ref(false)
/** 正在上傳或移除附件的區塊；一般附件為空白。 */
const uploading = ref<string | null>(null)
/** 每次異動後重新載入歷程。 */
const loaded = ref(0)

const form = computed(() => detail.value!.form)
const canTransfer = computed(
  () => auth.can('setting.workflow') && !['COMPLETED', 'TERMINATED'].includes(form.value.category),
)
/** 每個附件屬性一個區塊，最後是一般附件。 */
const attachmentGroups = computed(() => [
  ...attachmentFields(detail.value!.fields).map((f) => ({
    key: f.key,
    title: f.requiredAt === 'SUBMIT' && detail.value!.canEdit ? `${f.label}（送簽前必填）` : f.label,
  })),
  { key: '', title: '附件' },
])
const filesOf = (key: string) => detail.value!.attachments.filter((a) => (a.fieldKey ?? '') === key).map((a) => a.file)

async function load() {
  try {
    show(await api.get<FormDetail>(`/forms/${props.id}`))
  } catch (e) {
    if (e instanceof ApiError && e.status === 404) missing.value = true
    else notifyError(e)
  }
}

function show(found: FormDetail) {
  detail.value = found
  loaded.value++
}

function cancel() {
  $q.dialog({
    title: `取消 ${form.value.formNumber}`,
    message: '取消後不能恢復，請說明原因。',
    prompt: { model: '', type: 'textarea', label: '原因', outlined: true, maxlength: 500, isValid: (v: string) => !!v.trim() },
    cancel: { flat: true, label: '返回' },
    ok: { label: '取消單據', color: 'negative' },
    persistent: true,
  }).onOk((reason: string) => act('cancel', { reason }, '單據已取消'))
}

function changeState(state: FormState) {
  $q.dialog({
    title: '變更狀態',
    message: `確定要將 ${form.value.formNumber} 改為「${state.label}」嗎？`,
    cancel: { flat: true, label: '返回' },
    ok: { label: '確定', color: 'primary' },
  }).onOk(() => act('state', { state: state.code }, `已改為「${state.label}」`))
}

async function act(action: string, body: unknown, message: string) {
  try {
    show(await api.post<FormDetail>(`/forms/${props.id}/${action}`, body))
    notifySuccess(message)
  } catch (e) {
    notifyError(e)
  }
}

async function changeFiles(key: string, actions: (() => Promise<FormAttachment[]>)[]) {
  uploading.value = key
  for (const action of actions) {
    try {
      detail.value!.attachments = await action()
    } catch (e) {
      notifyError(e)
    }
  }
  uploading.value = null
  loaded.value++
}

const upload = (key: string, files: File[]) =>
  changeFiles(
    key,
    files.map((f) => () => api.upload<FormAttachment[]>(`/forms/${props.id}/attachments`, f, { fieldKey: key })),
  )
const remove = (key: string, file: StoredFile) =>
  changeFiles(key, [() => api.delete<FormAttachment[]>(`/forms/${props.id}/attachments/${file.id}`)])

onMounted(load)
</script>

<template>
  <message-page v-if="missing" icon="search_off" title="找不到單據" text="請回到清單重新選擇。" />
  <template v-else-if="detail">
    <router-link to="/forms" class="text-body2">← 單據清單</router-link>
    <page-header class="q-mt-xs" :title="`${form.formNumber} ${form.title}`" :caption="form.typeName">
      <div class="q-gutter-sm">
        <q-btn v-if="canTransfer" outline color="primary" label="移交" @click="transferring = true" />
        <q-btn v-if="detail.canCancel" outline color="negative" label="取消單據" @click="cancel" />
        <q-btn v-if="detail.canEdit" color="primary" icon="edit" label="編輯" @click="editing = true" />
        <q-btn
          v-for="s in detail.manualStates"
          :key="s.code"
          color="primary"
          :label="`改為${s.label}`"
          @click="changeState(s)"
        />
      </div>
    </page-header>
    <q-card flat bordered>
      <q-tabs v-model="tab" align="left" active-color="primary" no-caps>
        <q-tab name="info" label="內容與附件" />
        <q-tab name="comments" label="留言" />
        <q-tab name="history" label="異動歷程" />
      </q-tabs>
      <q-separator />
      <q-tab-panels v-model="tab" animated keep-alive>
        <q-tab-panel name="info">
          <dl class="fields">
            <dt>狀態</dt>
            <dd><form-state-badge :category="form.category" :label="form.stateLabel" /></dd>
            <template v-if="form.cancelReason">
              <dt>取消原因</dt>
              <dd class="prewrap">{{ form.cancelReason }}</dd>
            </template>
            <dt>申請人</dt>
            <dd>{{ form.ownerName }}{{ form.ownerActive ? '' : '（已停用）' }}</dd>
            <dt>{{ form.productId ? '負責的產品' : '負責的專案' }}</dt>
            <dd>
              <router-link :to="form.productId ? `/products/${form.productId}` : `/projects/${form.projectId}`">
                {{ form.teamCode }} {{ form.teamName }}
              </router-link>
            </dd>
            <template v-for="f in inputFields(detail.fields)" :key="f.key">
              <dt>{{ f.label }}</dt>
              <dd class="prewrap"><template v-if="!detail.values[f.key]"><span class="text-grey-8">{{ f.requiredAt === 'SUBMIT' && detail.canEdit ? '（送簽前必填）' : '—' }}</span></template><router-link v-else-if="REFERENCES[f.dataType]?.path && detail.values[f.key]!.text" :to="`${REFERENCES[f.dataType]!.path}/${detail.values[f.key]!.value}`">{{ detail.values[f.key]!.text }}</router-link><template v-else>{{ detail.values[f.key]!.text ?? '（資料已刪除）' }}</template></dd>
            </template>
            <dt>建立時間</dt>
            <dd>{{ formatTime(form.createdAt) }}</dd>
            <template v-if="form.closedAt">
              <dt>結束時間</dt>
              <dd>{{ formatTime(form.closedAt) }}</dd>
            </template>
          </dl>
          <file-table
            v-for="g in attachmentGroups"
            :key="g.key"
            :title="g.title"
            :source="`/forms/${id}/attachments`"
            :note="`${form.formNumber} ${form.title}`"
            :files="filesOf(g.key)"
            :editing="detail.canEdit"
            :uploading="uploading === g.key"
            @upload="upload(g.key, $event)"
            @remove="remove(g.key, $event)"
          />
        </q-tab-panel>
        <q-tab-panel name="comments"><comment-panel :form-id="id" /></q-tab-panel>
        <q-tab-panel name="history"><audit-history :key="loaded" subject-type="FORM" :subject-id="id" /></q-tab-panel>
      </q-tab-panels>
    </q-card>
    <form-dialog v-if="editing" :detail="detail" @close="editing = false" @saved="load" />
    <transfer-dialog v-if="transferring" :form="form" @close="transferring = false" @saved="load" />
  </template>
</template>
