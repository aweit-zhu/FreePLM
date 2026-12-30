<script setup lang="ts">
import { reactive, ref } from 'vue'
import { api } from '@/api/client'
import type { Uom } from '@/api/types'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'

const props = defineProps<{ uom: Uom | null }>()
const emit = defineEmits<{ close: []; saved: [] }>()

const form = reactive({
  code: props.uom?.code ?? '',
  name: props.uom?.name ?? '',
  decimalPlaces: props.uom?.decimalPlaces ?? 0,
  active: props.uom?.active ?? true,
})
const errors = ref<Record<string, string>>({})
const busy = ref(false)

async function submit() {
  busy.value = true
  errors.value = {}
  try {
    if (props.uom) {
      await api.put(`/settings/uoms/${props.uom.id}`, { ...form, version: props.uom.version })
    } else {
      await api.post('/settings/uoms', { code: form.code, name: form.name, decimalPlaces: form.decimalPlaces })
    }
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
    <q-card style="width: 440px">
      <q-form @submit="submit">
        <q-card-section><h2 class="text-h6 q-my-none">{{ uom ? '編輯單位' : '新增單位' }}</h2></q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <q-input
            v-model="form.code"
            outlined
            label="代碼"
            hint="例如 PCS、KG"
            maxlength="10"
            autocomplete="off"
            :error="!!errors.code"
            :error-message="errors.code"
          />
          <q-input v-model="form.name" outlined label="名稱" maxlength="50" :error="!!errors.name" :error-message="errors.name" />
          <q-select
            v-model="form.decimalPlaces"
            outlined
            label="用量的小數位數"
            hint="0 代表只接受整數"
            :options="[0, 1, 2, 3, 4, 5, 6]"
            :error="!!errors.decimalPlaces"
            :error-message="errors.decimalPlaces"
          />
          <q-toggle v-if="uom" v-model="form.active" label="啟用" />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="儲存" :loading="busy" :disable="!form.code.trim() || !form.name.trim()" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
