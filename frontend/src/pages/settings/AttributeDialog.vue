<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { api } from '@/api/client'
import type { AttributeDefinition, AttributeTarget, AttributeType, Category } from '@/api/types'
import { categoryOptions, toOptions } from '@/pages/parts/parts'
import { TYPE_LABELS } from '@/utils/attributes'
import { fieldErrors } from '@/utils/form'
import { notifySuccess } from '@/utils/notify'

const props = defineProps<{ attribute: AttributeDefinition | null; target: AttributeTarget; categories: Category[] }>()
const emit = defineEmits<{ close: []; saved: [] }>()

const form = reactive({
  label: props.attribute?.label ?? '',
  dataType: (props.attribute?.dataType ?? 'TEXT') as AttributeType,
  required: props.attribute?.required ?? false,
  categoryIds: props.attribute?.categories.map((c) => c.id) ?? [],
  active: props.attribute?.active ?? true,
})
/** 一行一個選項。 */
const options = ref(props.attribute?.options.join('\n') ?? '')
const errors = ref<Record<string, string>>({})
const busy = ref(false)
const optionList = computed(() =>
  form.dataType === 'SELECT'
    ? options.value
        .split('\n')
        .map((o) => o.trim())
        .filter(Boolean)
    : [],
)
const complete = computed(() => !!form.label.trim() && (form.dataType !== 'SELECT' || optionList.value.length > 0))

async function submit() {
  busy.value = true
  errors.value = {}
  try {
    const { active, ...rest } = form
    const body = { ...rest, options: optionList.value }
    if (props.attribute) {
      await api.put(`/settings/attributes/${props.attribute.id}`, { ...body, active, version: props.attribute.version })
    } else {
      await api.post('/settings/attributes', { ...body, target: props.target })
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
    <q-card style="width: 480px">
      <q-form @submit="submit">
        <q-card-section><h2 class="text-h6 q-my-none">{{ attribute ? '編輯屬性' : '新增屬性' }}</h2></q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <q-input
            v-model="form.label"
            outlined
            label="屬性名稱"
            maxlength="100"
            autocomplete="off"
            :error="!!errors.label"
            :error-message="errors.label"
          />
          <q-select
            v-model="form.dataType"
            outlined
            emit-value
            map-options
            label="類型"
            :options="toOptions(TYPE_LABELS)"
            :disable="attribute?.inUse"
            :hint="attribute?.inUse ? '已有資料使用，不能修改類型' : undefined"
            :error="!!errors.dataType"
            :error-message="errors.dataType"
          />
          <q-input
            v-if="form.dataType === 'SELECT'"
            v-model="options"
            outlined
            type="textarea"
            rows="4"
            label="選項（一行一個）"
            :error="!!errors.options"
            :error-message="errors.options"
          />
          <q-select
            v-if="target === 'PART'"
            v-model="form.categoryIds"
            outlined
            multiple
            use-chips
            emit-value
            map-options
            label="適用分類"
            hint="包含下層分類；不選時適用所有零件"
            :options="categoryOptions(categories)"
            :error="!!errors.categoryIds"
            :error-message="errors.categoryIds"
          />
          <div><q-checkbox v-model="form.required" label="送簽時必填" /></div>
          <div v-if="attribute"><q-toggle v-model="form.active" label="啟用" /></div>
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="儲存" :loading="busy" :disable="!complete" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
