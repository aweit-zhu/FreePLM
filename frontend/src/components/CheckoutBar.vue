<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { api } from '@/api/client'
import type { Checkout, CheckoutOptions, VersionKind } from '@/api/types'
import { formatTime } from '@/utils/audit'
import { fieldErrors } from '@/utils/form'
import { notifyError, notifySuccess } from '@/utils/notify'
import ChangeCheckoutDialog from './ChangeCheckoutDialog.vue'

/**
 * 出庫、入庫操作，用於詳細頁與單據。beforeCheckin 先儲存畫面上的修改，回傳 false 時不入庫。
 * embedded 代表已在單據中，不需要再顯示所屬的單據。
 */
const props = defineProps<{
  kind: VersionKind
  subjectId: number
  label: string
  embedded?: boolean
  revisionId: number
  checkout: Checkout
  /** 出庫者看到的儲存狀態。 */
  saveLabel?: string
  beforeCheckin: () => Promise<boolean>
}>()
const emit = defineEmits<{ changed: [] }>()

type Action = 'checkin' | 'cancel' | 'force-cancel'
const DIALOGS: Record<Action, { title: string; text?: string; input?: string; ok: string; color: string }> = {
  checkin: { title: '入庫', text: '入庫後產生新的小版本，其他人就能看到修改。', input: '修改說明', ok: '入庫', color: 'primary' },
  cancel: { title: '取消出庫', text: '未入庫的修改會遺失，內容回到上一次入庫的版本。', ok: '放棄修改', color: 'negative' },
  'force-cancel': {
    title: '強制取消出庫',
    text: '出庫者未入庫的修改會遺失。',
    input: '原因',
    ok: '強制取消',
    color: 'negative',
  },
}
const action = ref<Action | null>(null)
const text = ref('')
const busy = ref(false)
const errors = ref<Record<string, string>>({})

/** 沒有人出庫時，查詢目前的出庫方式與所屬單據。 */
const options = ref<CheckoutOptions | null>(null)
const creating = ref(false)
watch(
  () => props.checkout,
  async (checkout) => {
    options.value = null
    if (props.embedded) return
    try {
      const found = await api.get<CheckoutOptions>(`/changes/checkout/${props.kind}/${props.subjectId}`)
      if (props.checkout === checkout) options.value = found
    } catch (e) {
      notifyError(e)
    }
  },
  { immediate: true },
)
const mode = computed(() => options.value?.mode ?? 'DRAFT')
const reason = computed(() =>
  mode.value === 'DRAFT'
    ? (props.checkout.denied ?? '要修改內容請先出庫，出庫後只有你能編輯。')
    : (options.value!.message ?? '這是已發行的內容。出庫時會建立變更單據與下一版草稿。'),
)

const path = (name: string) => `/versions/${props.kind}/${props.revisionId}/${name}`

async function takeOut() {
  busy.value = true
  try {
    await api.post(path('checkout'))
    notifySuccess('已出庫，只有你能修改')
  } catch (e) {
    notifyError(e)
  } finally {
    busy.value = false
    emit('changed')
  }
}

async function open(next: Action) {
  if (next === 'checkin' && !(await props.beforeCheckin())) {
    notifyError(new Error('還有內容未儲存，請先修正畫面上標示的欄位'))
    return
  }
  text.value = ''
  errors.value = {}
  action.value = next
}

async function run() {
  const current = action.value!
  busy.value = true
  errors.value = {}
  try {
    if (current === 'checkin') {
      const result = await api.post<{ version: string; changed: boolean }>(path(current), { note: text.value })
      notifySuccess(result.changed ? `已入庫為 ${result.version}` : '內容沒有修改，已解除出庫')
    } else {
      await api.post(path(current), current === 'cancel' ? undefined : { reason: text.value })
      notifySuccess('已取消出庫')
    }
    action.value = null
    emit('changed')
  } catch (e) {
    const found = fieldErrors(e)
    errors.value = found
    // 內容的錯誤與輸入框無關，直接顯示原因
    if (current === 'checkin' && Object.keys(found).length) notifyError(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <q-banner rounded bordered class="checkout-bar q-mb-md" :class="checkout.mine ? 'bg-blue-1' : 'bg-white'">
    <template #avatar><q-icon :name="checkout.userId ? 'lock_open' : 'lock'" color="primary" size="sm" /></template>
    <template v-if="checkout.mine">
      <span class="text-weight-medium">你已出庫。</span> <span role="status">{{ saveLabel }}</span>
    </template>
    <template v-else-if="checkout.userId">
      <span class="text-weight-medium">{{ checkout.userName }} 出庫中</span>（{{ formatTime(checkout.checkedOutAt!) }}）。
      現在顯示的是上一次入庫的內容。
    </template>
    <template v-else>
      <span class="text-weight-medium">在庫。</span> {{ reason }}
    </template>
    <span v-if="options?.formId"> 所屬單據：<router-link :to="{ path: `/forms/${options.formId}`, query: { tab: 'items' } }">{{ options.formNumber }}</router-link></span>
    <template #action>
      <template v-if="checkout.mine">
        <q-btn flat color="primary" label="取消出庫" @click="open('cancel')" />
        <q-btn color="primary" icon="lock" label="入庫" @click="open('checkin')" />
      </template>
      <q-btn
        v-else-if="checkout.canForceCancel"
        flat
        color="negative"
        label="強制取消出庫"
        @click="open('force-cancel')"
      />
      <q-btn
        v-else-if="mode === 'CHANGE' && !checkout.userId"
        color="primary"
        icon="lock_open"
        label="出庫"
        @click="creating = true"
      />
      <q-btn
        v-else-if="mode === 'ECR' && options?.ecrTypeId"
        color="primary"
        label="提出 ECR"
        :to="{ path: '/forms', query: { type: options.ecrTypeId, create: 1, item: `${kind}-${subjectId}` } }"
      />
      <q-btn v-else-if="!checkout.denied" color="primary" icon="lock_open" label="出庫" :loading="busy" @click="takeOut" />
    </template>
  </q-banner>

  <change-checkout-dialog
    v-if="creating && options"
    :kind="kind"
    :subject-id="subjectId"
    :label="label"
    :options="options"
    @close="creating = false"
  />
  <q-dialog :model-value="!!action" @update:model-value="action = null">
    <q-card v-if="action" style="width: 480px">
      <q-form @submit="run">
        <q-card-section>
          <h2 class="text-h6 q-mt-none q-mb-sm">{{ DIALOGS[action].title }}</h2>
          <p>{{ DIALOGS[action].text }}</p>
          <q-input
            v-if="DIALOGS[action].input"
            v-model="text"
            outlined
            autofocus
            type="textarea"
            rows="3"
            maxlength="500"
            :label="`${DIALOGS[action].input}${action === 'force-cancel' ? '（必填）' : ''}`"
            :error="!!(errors.note || errors.reason)"
            :error-message="errors.note || errors.reason"
          />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="返回" />
          <q-btn
            type="submit"
            :color="DIALOGS[action].color"
            :label="DIALOGS[action].ok"
            :loading="busy"
            :disable="action === 'force-cancel' && !text.trim()"
          />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>

<style scoped>
.checkout-bar {
  border: 1px solid rgba(0, 0, 0, 0.12);
}
</style>
