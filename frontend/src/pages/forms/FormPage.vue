<script setup lang="ts">
import { useQuasar } from 'quasar'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ApiError, api } from '@/api/client'
import type { Adoption, ChangeView, EcnView, EcrView, FormApproval, FormAttachment, FormDetail, FormState, FormType, PhaseReview, StoredFile } from '@/api/types'
import AuditHistory from '@/components/AuditHistory.vue'
import FileTable from '@/components/FileTable.vue'
import ImpactView from '@/components/ImpactView.vue'
import PageHeader from '@/components/PageHeader.vue'
import ApprovalTimeline from '@/pages/approvals/ApprovalTimeline.vue'
import DecisionPanel from '@/pages/approvals/DecisionPanel.vue'
import { isExecuting } from '@/pages/approvals/approvals'
import AdoptionHistory from '@/pages/changes/AdoptionHistory.vue'
import AdoptionPanel from '@/pages/changes/AdoptionPanel.vue'
import ChangePanel from '@/pages/changes/ChangePanel.vue'
import { CHANGE_TYPES } from '@/pages/changes/changes'
import SourcePanel from '@/pages/ecns/SourcePanel.vue'
import TaskPanel from '@/pages/ecns/TaskPanel.vue'
import EcrPanel from '@/pages/ecrs/EcrPanel.vue'
import MessagePage from '@/pages/MessagePage.vue'
import ReviewPanel from '@/pages/phases/ReviewPanel.vue'
import { useAuthStore } from '@/stores/auth'
import { formatTime } from '@/utils/audit'
import { notifyError, notifySuccess } from '@/utils/notify'
import CommentPanel from './CommentPanel.vue'
import FormDialog from './FormDialog.vue'
import FormStateBadge from './FormStateBadge.vue'
import TransferDialog from './TransferDialog.vue'
import { REFERENCES, attachmentFields, inputFields } from './forms'

const props = defineProps<{ id: number; openTab?: string }>()
const $q = useQuasar()
const auth = useAuthStore()
const router = useRouter()
const detail = ref<FormDetail | null>(null)
const approval = ref<FormApproval | null>(null)
/** 發行類單據的受影響項目與 BOM 採用確認。 */
const change = ref<ChangeView | null>(null)
const adoption = ref<Adoption | null>(null)
/** ECR 的受影響項目與影響範圍。 */
const ecr = ref<EcrView | null>(null)
/** ECN 的來源 ECR、影響範圍與執行項目。 */
const ecn = ref<EcnView | null>(null)
/** 由 ECR 建立 ECN 時的單據類型。 */
const ecnType = ref<FormType | null>(null)
/** 階段審查單的檢查項目。 */
const review = ref<PhaseReview | null>(null)
const missing = ref(false)
const tab = ref(props.openTab ?? 'info')
const editing = ref(false)
const transferring = ref(false)
/** 正在上傳或移除附件的區塊；一般附件為空白。 */
const uploading = ref<string | null>(null)
/** 無法送簽或結案的原因。 */
const problems = ref<string[]>([])
const failed = ref('送簽')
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

/** 最後一關的簽核人核准前，提醒核准的結果。 */
const notice = computed(() => {
  const round = approval.value?.rounds[0]
  if (!round || round.steps.some((s) => s.status === 'WAITING')) return undefined
  if (review.value) return `這是最後一關。核准後，${form.value.teamCode} 會${review.value.backward ? '退回' : '進入'}「${review.value.toLabel}」階段。`
  if (ecr.value) return '這是最後一關。核准後，這張 ECR 可以納入 ECN 執行變更。'
  if (!change.value?.effectiveDate) return undefined
  const adopting = change.value.items.some((i) => i.kind === 'PART' && i.action === 'REVISE') ? '與 BOM 採用確認' : ''
  return `這是最後一關。完成簽核${adopting}後會發行，將於 ${change.value.effectiveDate} 生效，發行後不能撤回。`
})

async function load() {
  try {
    const [found, progress] = await Promise.all([
      api.get<FormDetail>(`/forms/${props.id}`),
      api.get<FormApproval>(`/forms/${props.id}/approval`),
    ])
    if (CHANGE_TYPES.includes(found.form.typeCode)) {
      const [items, confirms] = await Promise.all([
        api.get<ChangeView>(`/changes/${props.id}`),
        api.get<Adoption>(`/forms/${props.id}/adoption`),
      ])
      change.value = items
      adoption.value = confirms
    }
    if (found.form.typeCode === 'ECN') ecn.value = await api.get<EcnView>(`/ecns/${props.id}`)
    if (found.form.typeCode === 'ECR') ecr.value = await api.get<EcrView>(`/ecrs/${props.id}`)
    if (found.form.typeCode === 'PR') review.value = await api.get<PhaseReview>(`/phase-reviews/${props.id}`)
    approval.value = progress
    show(found)
  } catch (e) {
    if (e instanceof ApiError && e.status === 404) missing.value = true
    else notifyError(e)
  }
}

function show(found: FormDetail) {
  detail.value = found
  loaded.value++
}

/** 項目異動後更新；出庫狀態改變時重新查詢項目即可，避免重建編輯中的畫面。 */
async function changeItems(view?: ChangeView) {
  try {
    change.value = view ?? (await api.get<ChangeView>(`/changes/${props.id}`))
    // 增減項目後，待確認的項目與影響範圍也會改變
    if (view && ecn.value) ecn.value = await api.get<EcnView>(`/ecns/${props.id}`)
    loaded.value++
  } catch (e) {
    notifyError(e)
  }
}

function changeEcr(found: EcrView) {
  ecr.value = found
  loaded.value++
}

function changeEcn(found: EcnView) {
  ecn.value = found
  loaded.value++
}

function changeReview(found: PhaseReview) {
  review.value = found
  loaded.value++
}

/** 送簽與撤回。 */
function changeApproval(action: 'submit' | 'withdraw', title: string, message: string, done: string) {
  $q.dialog({
    title,
    message,
    cancel: { flat: true, label: '返回' },
    ok: { label: '確定', color: 'primary' },
  }).onOk(() => attempt(action === 'submit' ? '送簽' : '撤回', () => api.post(`/forms/${props.id}/${action}`), done))
}

/** 不符合條件時一次列出所有原因。 */
async function attempt(name: string, action: () => Promise<unknown>, done: string) {
  problems.value = []
  failed.value = name
  try {
    await action()
    notifySuccess(done)
  } catch (e) {
    if (e instanceof ApiError && e.errors.length) problems.value = e.errors.map((p) => p.message)
    else notifyError(e)
  }
  await load()
}

const submit = () => {
  problems.value = []
  changeApproval('submit', `送簽 ${form.value.formNumber}`, '送簽後，在完成、退回或撤回之前不能修改內容。', '已送簽')
}
const withdraw = () =>
  changeApproval('withdraw', `撤回 ${form.value.formNumber}`, '撤回後單據回到草稿，再次送簽時會從第一關重新開始。', '已撤回')

/** 由已核准的 ECR 建立 ECN。 */
async function startEcn() {
  try {
    const type = (await api.get<FormType[]>('/form-types')).find((t) => t.code === 'ECN')
    if (type?.canCreate) ecnType.value = type
    else notifyError(new Error('目前不能建立 ECN，請確認單據類型已啟用，且你有建立權限'))
  } catch (e) {
    notifyError(e)
  }
}

function closeEcn() {
  $q.dialog({
    title: `結案 ${form.value.formNumber}`,
    message: '結案後不能再新增執行項目，納入的 ECR 也會一併結案。',
    cancel: { flat: true, label: '返回' },
    ok: { label: '結案', color: 'primary' },
  }).onOk(() => attempt('結案', () => api.post(`/ecns/${props.id}/close`), '已結案'))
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
    await api.post(`/forms/${props.id}/${action}`, body)
    notifySuccess(message)
    await load()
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

/** 程式關卡在背景執行，完成後自動更新畫面；最多等候約一分鐘。 */
const REFRESH_DELAY = 1500
const MAX_REFRESHES = 40
let refreshes = 0
let timer: ReturnType<typeof setTimeout> | undefined

async function refresh() {
  try {
    const progress = await api.get<FormApproval>(`/forms/${props.id}/approval`)
    if (isExecuting(progress)) approval.value = progress
    else await load()
  } catch {
    // 背景更新失敗時保留目前的畫面，使用者可以自行重新整理
  }
}

watch(approval, (current) => {
  clearTimeout(timer)
  if (!isExecuting(current)) refreshes = 0
  else if (refreshes++ < MAX_REFRESHES) timer = setTimeout(refresh, REFRESH_DELAY)
})

onMounted(load)
onBeforeUnmount(() => clearTimeout(timer))
</script>

<template>
  <message-page v-if="missing" icon="search_off" title="找不到單據" text="請回到清單重新選擇。" />
  <template v-else-if="detail">
    <router-link to="/forms" class="text-body2">← 單據清單</router-link>
    <page-header class="q-mt-xs" :title="`${form.formNumber} ${form.title}`" :caption="form.typeName">
      <div class="q-gutter-sm">
        <q-btn v-if="canTransfer" outline color="primary" label="移交" @click="transferring = true" />
        <q-btn v-if="detail.canCancel" outline color="negative" label="取消單據" @click="cancel" />
        <q-btn v-if="approval?.canWithdraw" outline color="primary" label="撤回" @click="withdraw" />
        <q-btn v-if="detail.canEdit" outline color="primary" icon="edit" label="編輯" @click="editing = true" />
        <q-btn
          v-if="ecr && form.category === 'APPROVED' && auth.can('change.document.create')"
          color="primary"
          label="建立 ECN"
          @click="startEcn"
        />
        <q-btn v-if="ecn?.canClose" color="primary" label="結案" @click="closeEcn" />
        <q-btn v-if="approval?.canSubmit" color="primary" icon="send" label="送簽" @click="submit" />
        <q-btn
          v-for="s in detail.manualStates"
          :key="s.code"
          color="primary"
          :label="`改為${s.label}`"
          @click="changeState(s)"
        />
      </div>
    </page-header>
    <q-banner v-if="problems.length" class="bg-red-1 text-negative q-mb-md" rounded role="alert">
      無法{{ failed }}：
      <ul class="q-my-none q-pl-lg">
        <li v-for="p in problems" :key="p">{{ p }}</li>
      </ul>
    </q-banner>
    <decision-panel v-if="approval?.tasks.length" :tasks="approval.tasks" :notice="notice" @decided="load" />
    <adoption-panel v-if="adoption?.tasks.length && change" :form-id="id" :adoption="adoption" :change="change" @decided="load" />
    <q-card flat bordered>
      <q-tabs v-model="tab" align="left" active-color="primary" no-caps>
        <q-tab name="info" label="內容與附件" />
        <q-tab v-if="ecn" name="sources" :label="`來源 ECR（${ecn.ecrs.length}）`" />
        <q-tab v-if="change" name="items" :label="`變更項目（${change.items.length}）`" />
        <q-tab v-if="ecn" name="tasks" :label="`執行項目（${ecn.tasks.length}）`" />
        <q-tab v-if="ecr" name="items" :label="`受影響項目（${ecr.items.length}）`" />
        <q-tab v-if="review" name="review" label="階段檢查" />
        <q-tab name="approval" label="簽核" />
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
            <template v-if="form.effectiveDate">
              <dt>生效日</dt>
              <dd>{{ form.effectiveDate }}</dd>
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
        <q-tab-panel name="items">
          <change-panel v-if="change" :form-id="id" :change="change" :suggestions="ecn?.suggestions" @changed="changeItems" />
          <impact-view v-if="ecn && change?.items.length" :impact="ecn.impact" />
          <ecr-panel v-if="ecr" :form-id="id" :ecr="ecr" @changed="changeEcr" />
        </q-tab-panel>
        <q-tab-panel name="sources"><source-panel v-if="ecn" :form-id="id" :ecn="ecn" @changed="changeEcn" /></q-tab-panel>
        <q-tab-panel name="tasks"><task-panel v-if="ecn" :form-id="id" :ecn="ecn" @changed="changeEcn" /></q-tab-panel>
        <q-tab-panel name="review"><review-panel v-if="review" :form-id="id" :review="review" :editable="detail.canEdit" @changed="changeReview" /></q-tab-panel>
        <q-tab-panel name="approval">
          <adoption-history v-if="adoption" :form-id="id" :adoption="adoption" @changed="load" />
          <approval-timeline v-if="approval" :approval="approval" @changed="load" />
        </q-tab-panel>
        <q-tab-panel name="comments"><comment-panel :form-id="id" /></q-tab-panel>
        <q-tab-panel name="history"><audit-history :key="loaded" subject-type="FORM" :subject-id="id" /></q-tab-panel>
      </q-tab-panels>
    </q-card>
    <form-dialog v-if="editing" :detail="detail" @close="editing = false" @saved="load" />
    <form-dialog
      v-if="ecnType"
      :types="[ecnType]"
      :ecr="form"
      @close="ecnType = null"
      @saved="router.push(`/forms/${$event}`)"
    />
    <transfer-dialog v-if="transferring" :form="form" @close="transferring = false" @saved="load" />
  </template>
</template>
