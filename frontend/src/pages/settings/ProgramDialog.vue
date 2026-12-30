<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { api } from '@/api/client'
import type { Program, ProgramOutput } from '@/api/types'
import { toOptions } from '@/pages/parts/parts'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'
import { OUTPUT_TYPES } from './programs'

const props = defineProps<{ program: Program | null; hosts: string[] }>()
const emit = defineEmits<{ close: []; saved: [] }>()

const form = reactive({
  name: props.program?.name ?? '',
  url: props.program?.url ?? '',
  timeoutSeconds: props.program?.timeoutSeconds ?? 10,
  maxAttempts: props.program?.maxAttempts ?? 3,
  outputs: (props.program?.outputs ?? []).map((o): ProgramOutput => ({ ...o })),
  active: props.program?.active ?? true,
})
/** 只能寫入；修改時留空代表沿用原本的金鑰。 */
const secret = ref('')
const errors = ref<Record<string, string>>({})
const busy = ref(false)
const complete = computed(
  () =>
    !!form.name.trim() &&
    !!form.url.trim() &&
    (secret.value.length >= 16 || (!!props.program && !secret.value)) &&
    form.outputs.every((o) => o.key.trim() && o.label.trim()),
)

async function submit() {
  busy.value = true
  errors.value = {}
  try {
    const body = { ...form, ...(secret.value ? { secret: secret.value } : {}) }
    if (props.program) await api.put(`/settings/programs/${props.program.id}`, { ...body, version: props.program.version })
    else await api.post('/settings/programs', body)
    notifySuccess('已儲存')
    emit('saved')
    emit('close')
  } catch (e) {
    errors.value = fieldErrors(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <q-dialog model-value persistent @hide="emit('close')">
    <q-card style="width: 600px; max-width: 95vw">
      <q-form @submit="submit">
        <q-card-section><h2 class="text-h6 q-my-none">{{ program ? '編輯外部程式' : '新增外部程式' }}</h2></q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none scroll" style="max-height: 70vh">
          <q-input
            v-model="form.name"
            outlined
            label="名稱"
            maxlength="100"
            autocomplete="off"
            :error="!!errors.name"
            :error-message="errors.name"
          />
          <q-input
            v-model="form.url"
            outlined
            label="網址"
            maxlength="500"
            autocomplete="off"
            :hint="`允許的主機：${hosts.join('、')}`"
            :error="!!errors.url"
            :error-message="errors.url"
          />
          <q-input
            v-model="secret"
            outlined
            type="password"
            autocomplete="new-password"
            maxlength="200"
            :label="program ? '更換簽章金鑰（留空代表沿用）' : '簽章金鑰'"
            hint="至少 16 個字，與對方使用相同的金鑰。儲存後不會再顯示"
            :error="!!errors.secret"
            :error-message="errors.secret"
          />
          <div class="row q-col-gutter-sm">
            <q-input
              v-model.number="form.timeoutSeconds"
              class="col-6"
              outlined
              type="number"
              min="1"
              max="60"
              label="等候秒數"
              :error="!!errors.timeoutSeconds"
              :error-message="errors.timeoutSeconds"
            />
            <q-input
              v-model.number="form.maxAttempts"
              class="col-6"
              outlined
              type="number"
              min="1"
              max="10"
              label="最多嘗試次數"
              :error="!!errors.maxAttempts"
              :error-message="errors.maxAttempts"
            />
          </div>
          <div class="text-subtitle2">回傳值</div>
          <div class="text-caption text-grey-8">用於簽核流程的程式關卡，讓後面的關卡依結果判斷。只用於單據動作時不需要設定。</div>
          <div v-for="(o, i) in form.outputs" :key="i" class="row q-col-gutter-sm items-start">
            <q-input
              v-model="o.key"
              class="col-4"
              dense
              outlined
              maxlength="50"
              autocomplete="off"
              label="代碼"
              :error="!!errors[`outputs[${i}].key`]"
              :error-message="errors[`outputs[${i}].key`]"
            />
            <q-input v-model="o.label" class="col-4" dense outlined maxlength="100" autocomplete="off" label="名稱" />
            <q-select v-model="o.type" class="col-3" dense outlined emit-value map-options label="類型" :options="toOptions(OUTPUT_TYPES)" />
            <div class="col-1">
              <q-btn flat dense round icon="close" :aria-label="`移除第 ${i + 1} 個回傳值`" @click="form.outputs.splice(i, 1)" />
            </div>
          </div>
          <q-btn
            flat
            dense
            no-caps
            color="primary"
            icon="add"
            label="增加回傳值"
            :disable="form.outputs.length >= 20"
            @click="form.outputs.push({ key: '', label: '', type: 'TEXT' })"
          />
          <div v-if="program"><q-toggle v-model="form.active" label="啟用" /></div>
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="儲存" :loading="busy" :disable="!complete" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
