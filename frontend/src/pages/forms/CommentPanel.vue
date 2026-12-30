<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { FormComment } from '@/api/types'
import { formatTime } from '@/utils/audit'
import { notifyError } from '@/utils/notify'

/** 單據的留言，任何人都可以留言，送出後不能修改。 */
const props = defineProps<{ formId: number }>()
const comments = ref<FormComment[] | null>(null)
const body = ref('')
const busy = ref(false)

async function run(action: () => Promise<FormComment[]>) {
  busy.value = true
  try {
    comments.value = await action()
    return true
  } catch (e) {
    notifyError(e)
    return false
  } finally {
    busy.value = false
  }
}

async function submit() {
  if (await run(() => api.post(`/forms/${props.formId}/comments`, { body: body.value }))) body.value = ''
}

onMounted(() => run(() => api.get(`/forms/${props.formId}/comments`)))
</script>

<template>
  <q-list v-if="comments?.length" separator class="q-mb-md">
    <q-item v-for="c in comments" :key="c.id" class="q-px-none">
      <q-item-section>
        <q-item-label caption>{{ c.authorName }} · {{ formatTime(c.createdAt) }}</q-item-label>
        <q-item-label class="prewrap">{{ c.body }}</q-item-label>
      </q-item-section>
    </q-item>
  </q-list>
  <p v-else-if="comments" class="text-grey-8">還沒有留言。</p>
  <q-form @submit="submit">
    <q-input
      v-model="body"
      outlined
      type="textarea"
      autogrow
      label="新增留言"
      hint="送出後不能修改或刪除"
      maxlength="2000"
    />
    <div class="text-right q-mt-sm">
      <q-btn color="primary" type="submit" label="送出留言" :loading="busy" :disable="!body.trim()" />
    </div>
  </q-form>
</template>
