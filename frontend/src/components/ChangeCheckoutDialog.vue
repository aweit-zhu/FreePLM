<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '@/api/client'
import type { CheckoutOptions, Option, VersionKind } from '@/api/types'
import { type Kind, searchProducts, searchProjects } from '@/pages/products/kinds'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'
import RemoteSelect from './RemoteSelect.vue'

/** 已發行的資料出庫：建立變更單據與下一版草稿。不能這樣處理時說明原因。 */
const props = defineProps<{ kind: VersionKind; subjectId: number; label: string; options: CheckoutOptions }>()
const emit = defineEmits<{ close: [] }>()
const router = useRouter()

const FORM_NAMES: Record<string, string> = { IC: 'Item Change', BA: 'BOM Apply', DC: 'Document Change' }
const title = ref(`${props.label} 改版`)
const teamKind = ref<Kind>('PRODUCT')
const team = ref<Option | null>(null)
const errors = ref<Record<string, string>>({})
const busy = ref(false)
const allowed = computed(() => props.options.mode === 'CHANGE')

async function submit() {
  busy.value = true
  errors.value = {}
  try {
    const { formId } = await api.post<{ formId: number }>(`/changes/checkout/${props.kind}/${props.subjectId}`, {
      title: title.value,
      productId: teamKind.value === 'PRODUCT' ? team.value?.value : null,
      projectId: teamKind.value === 'PROJECT' ? team.value?.value : null,
    })
    notifySuccess('已建立單據並出庫')
    emit('close')
    await router.push({ path: `/forms/${formId}`, query: { tab: 'items' } })
  } catch (e) {
    errors.value = fieldErrors(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <q-dialog model-value @hide="emit('close')">
    <q-card style="width: 520px">
      <q-form v-if="allowed" @submit="submit">
        <q-card-section>
          <h2 class="text-h6 q-my-none">出庫 {{ label }}</h2>
          <p class="text-body2 text-grey-8 q-mt-xs q-mb-none">
            這是已發行的內容。系統會建立 {{ FORM_NAMES[options.typeCode] }} 與下一版草稿，核准後新版才會生效。
          </p>
        </q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <q-input v-model="title" outlined label="單據標題" maxlength="200" autocomplete="off" :error="!!errors.title" :error-message="errors.title" />
          <q-option-group
            v-model="teamKind"
            inline
            :options="[
              { value: 'PRODUCT', label: '產品' },
              { value: 'PROJECT', label: '專案' },
            ]"
            @update:model-value="team = null"
          />
          <remote-select
            :key="teamKind"
            v-model="team"
            :label="teamKind === 'PRODUCT' ? '負責的產品' : '負責的專案'"
            :search="teamKind === 'PRODUCT' ? searchProducts : searchProjects"
            :error="errors.team"
          />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="建立單據並出庫" :loading="busy" :disable="!title.trim() || !team" />
        </q-card-actions>
      </q-form>
      <template v-else>
        <q-card-section>
          <h2 class="text-h6 q-my-none">目前不能出庫 {{ label }}</h2>
          <p class="q-mt-sm q-mb-none">
            {{ options.message ?? '這筆資料正在單據中處理。' }}
            <router-link v-if="options.formId" :to="`/forms/${options.formId}`">開啟 {{ options.formNumber }}</router-link>
          </p>
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="關閉" />
          <q-btn
            v-if="options.ecrTypeId"
            v-close-popup
            color="primary"
            label="提出 ECR"
            :to="{ path: '/forms', query: { type: options.ecrTypeId, create: 1, item: `${kind}-${subjectId}` } }"
          />
        </q-card-actions>
      </template>
    </q-card>
  </q-dialog>
</template>
