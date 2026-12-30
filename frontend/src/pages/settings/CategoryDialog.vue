<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { api } from '@/api/client'
import type { Category } from '@/api/types'
import { categoryOptions, descendantIds } from '@/pages/parts/parts'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'

const props = defineProps<{ category: Category | null; categories: Category[] }>()
const emit = defineEmits<{ close: []; saved: [] }>()

const form = reactive({
  parentId: props.category?.parentId ?? null,
  code: props.category?.code ?? '',
  name: props.category?.name ?? '',
  active: props.category?.active ?? true,
})
const errors = ref<Record<string, string>>({})
const busy = ref(false)
/** 自己與下層分類不能作為上層。 */
const parents = computed(() => {
  const excluded = props.category ? descendantIds(props.categories, props.category.id) : new Set<number>()
  return categoryOptions(props.categories).filter((c) => !excluded.has(c.value))
})

async function submit() {
  busy.value = true
  errors.value = {}
  try {
    if (props.category) {
      await api.put(`/settings/part-categories/${props.category.id}`, { ...form, version: props.category.version })
    } else {
      await api.post('/settings/part-categories', { parentId: form.parentId, code: form.code, name: form.name })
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
        <q-card-section><h2 class="text-h6 q-my-none">{{ category ? '編輯分類' : '新增分類' }}</h2></q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <q-select
            v-model="form.parentId"
            outlined
            clearable
            emit-value
            map-options
            label="上層分類"
            hint="不選時為最上層"
            :options="parents"
            :error="!!errors.parentId"
            :error-message="errors.parentId"
          />
          <q-input
            v-model="form.code"
            outlined
            label="代碼"
            maxlength="10"
            autocomplete="off"
            :disable="category?.inUse"
            :hint="category?.inUse ? '使用中的分類不能修改代碼' : '1～10 個英數字，用於自動編號的料號開頭'"
            :error="!!errors.code"
            :error-message="errors.code"
          />
          <q-input v-model="form.name" outlined label="名稱" maxlength="100" :error="!!errors.name" :error-message="errors.name" />
          <q-toggle v-if="category" v-model="form.active" label="啟用" />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="儲存" :loading="busy" :disable="!form.code.trim() || !form.name.trim()" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
