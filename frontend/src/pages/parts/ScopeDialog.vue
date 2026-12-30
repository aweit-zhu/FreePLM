<script setup lang="ts">
import { ref } from 'vue'
import { api } from '@/api/client'
import type { Option, PartDetail } from '@/api/types'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'
import ScopeFields from './ScopeFields.vue'

/** 變更已發行零件的歸屬，不需要出庫與單據。 */
const props = defineProps<{ detail: PartDetail }>()
const emit = defineEmits<{ close: []; saved: [] }>()

const scope = ref(props.detail.part.scope)
const products = ref<Option[]>(props.detail.products.map((p) => ({ value: p.id, label: `${p.code} ${p.name}` })))
const errors = ref<Record<string, string>>({})
const busy = ref(false)

async function submit() {
  busy.value = true
  errors.value = {}
  try {
    await api.put(`/parts/${props.detail.part.id}/scope`, {
      scope: scope.value,
      productIds: scope.value === 'DEDICATED' ? products.value.map((p) => p.value) : [],
      version: props.detail.part.version,
    })
    notifySuccess('已變更歸屬')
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
    <q-card style="width: 480px">
      <q-form @submit="submit">
        <q-card-section>
          <h2 class="text-h6 q-my-none">變更 {{ detail.part.partNumber }} 的歸屬</h2>
          <p class="q-mt-sm q-mb-none">料號與版次不變，立即生效。</p>
        </q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <scope-fields v-model:scope="scope" v-model:products="products" :errors="errors" />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn
            color="primary"
            type="submit"
            label="變更"
            :loading="busy"
            :disable="scope === 'DEDICATED' && !products.length"
          />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
