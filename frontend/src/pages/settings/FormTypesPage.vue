<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '@/api/client'
import type { FormTypeSettings } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import { fieldErrors } from '@/utils/form'
import { notifyError, notifySuccess } from '@/utils/notify'
import { sampleNumber } from './formTypes'

const router = useRouter()
const types = ref<FormTypeSettings[] | null>(null)
const busy = ref(false)
const creating = ref(false)
const form = reactive({ code: '', name: '' })
const errors = ref<Record<string, string>>({})

const configOf = (t: FormTypeSettings) => (t.published?.config ?? t.draft)!

async function load() {
  try {
    types.value = await api.get<FormTypeSettings[]>('/settings/form-types')
  } catch (e) {
    notifyError(e)
  }
}

function open() {
  Object.assign(form, { code: '', name: '' })
  errors.value = {}
  creating.value = true
}

async function create() {
  busy.value = true
  errors.value = {}
  try {
    const created = await api.post<FormTypeSettings>('/settings/form-types', form)
    creating.value = false
    await router.push(`/settings/form-types/${created.id}`)
  } catch (e) {
    errors.value = fieldErrors(e)
  } finally {
    busy.value = false
  }
}

async function setActive(t: FormTypeSettings, active: boolean) {
  busy.value = true
  try {
    await api.put(`/settings/form-types/${t.id}/active`, { active, version: t.version })
    notifySuccess(active ? '已啟用' : '已停用，既有單據仍可繼續處理')
  } catch (e) {
    notifyError(e)
  }
  await load()
  busy.value = false
}

onMounted(load)
</script>

<template>
  <page-header title="單據類型" caption="設定單據的編號、屬性、狀態與動作。發布後，新建立的單據才會套用。">
    <q-btn color="primary" icon="add" label="新增單據類型" @click="open" />
  </page-header>
  <q-card flat bordered>
    <q-markup-table v-if="types" flat wrap-cells>
      <thead>
        <tr>
          <th class="text-left">代碼</th>
          <th class="text-left">名稱</th>
          <th class="text-left">編號範例</th>
          <th class="text-left">狀態</th>
          <th class="text-left">啟用</th>
          <th class="text-right">操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="t in types" :key="t.id">
          <td class="text-weight-medium">{{ t.code }}</td>
          <td>
            {{ configOf(t).name }}
            <q-badge v-if="t.builtin" outline color="grey-8" class="q-ml-sm" label="內建" />
          </td>
          <td>
            {{ sampleNumber(configOf(t).numberPattern) ?? '—' }}
            <div class="text-caption text-grey-8">{{ configOf(t).numberPattern }}</div>
          </td>
          <td>
            {{ t.published ? `第 ${t.published.versionNo} 版` : '尚未發布' }}
            <div v-if="t.published && t.draft" class="text-caption text-grey-8">有尚未發布的草稿</div>
          </td>
          <td>
            <q-toggle
              :model-value="t.active"
              :disable="busy"
              :aria-label="`啟用 ${configOf(t).name}`"
              @update:model-value="setActive(t, $event)"
            />
          </td>
          <td class="text-right">
            <q-btn flat dense color="primary" label="編輯" :aria-label="`編輯 ${configOf(t).name}`" :to="`/settings/form-types/${t.id}`" />
          </td>
        </tr>
      </tbody>
    </q-markup-table>
  </q-card>
  <q-dialog v-model="creating" persistent>
    <q-card style="width: 440px">
      <q-form @submit="create">
        <q-card-section><h2 class="text-h6 q-my-none">新增單據類型</h2></q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <q-input
            v-model="form.code"
            outlined
            autofocus
            label="代碼"
            maxlength="20"
            autocomplete="off"
            hint="英文與數字，用於單據編號，建立後不能修改"
            :error="!!errors.code"
            :error-message="errors.code"
          />
          <q-input
            v-model="form.name"
            outlined
            label="名稱"
            maxlength="100"
            autocomplete="off"
            :error="!!errors.name"
            :error-message="errors.name"
          />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="建立" :loading="busy" :disable="!form.code.trim() || !form.name.trim()" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
