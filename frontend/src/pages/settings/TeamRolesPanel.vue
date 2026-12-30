<script setup lang="ts">
import { useQuasar } from 'quasar'
import { onMounted, reactive, ref } from 'vue'
import { ApiError, api } from '@/api/client'
import type { TeamRoleSetting } from '@/api/types'
import { fieldErrors } from '@/utils/form'
import { notifyError, notifySuccess } from '@/utils/notify'

/** 團隊角色的設定。 */
const $q = useQuasar()
const roles = ref<TeamRoleSetting[]>([])
/** undefined 為關閉，null 為新增。 */
const editing = ref<TeamRoleSetting | null>()
const form = reactive({ label: '', canEdit: false, canManage: false, active: true })
const errors = ref<Record<string, string>>({})
/** 停用時仍在使用這個角色的設定。 */
const uses = ref<string[]>([])
const busy = ref(false)

async function load() {
  try {
    roles.value = await api.get<TeamRoleSetting[]>('/settings/team-roles')
  } catch (e) {
    notifyError(e)
  }
}

function open(found: TeamRoleSetting | null) {
  const { label = '', canEdit = false, canManage = false, active = true } = found?.role ?? {}
  Object.assign(form, { label, canEdit, canManage, active })
  errors.value = {}
  uses.value = []
  editing.value = found
}

async function submit() {
  busy.value = true
  errors.value = {}
  uses.value = []
  try {
    const role = editing.value?.role
    if (role) await api.put(`/settings/team-roles/${role.id}`, { ...form, version: role.version })
    else await api.post('/settings/team-roles', { label: form.label, canEdit: form.canEdit, canManage: form.canManage })
    notifySuccess('已儲存')
    editing.value = undefined
    await load()
  } catch (e) {
    if (e instanceof ApiError && e.code === 'role_in_use') uses.value = e.errors.map((u) => u.message)
    else errors.value = fieldErrors(e)
  } finally {
    busy.value = false
  }
}

function remove({ role }: TeamRoleSetting) {
  $q.dialog({
    title: '刪除團隊角色',
    message: `「${role.label}」刪除後無法復原。`,
    cancel: { flat: true, label: '取消' },
    ok: { label: '刪除', color: 'negative' },
  }).onOk(async () => {
    try {
      await api.delete(`/settings/team-roles/${role.id}`, { version: role.version })
      notifySuccess('已刪除')
    } catch (e) {
      notifyError(e)
    }
    await load()
  })
}

onMounted(load)
</script>

<template>
  <div class="row items-center q-mb-sm">
    <p class="col text-body2 text-grey-8 q-mb-none">產品與專案團隊的成員角色，也用於簽核、手動切換與階段檢查。修改權限會立即套用到所有團隊。</p>
    <q-btn color="primary" icon="add" label="新增團隊角色" @click="open(null)" />
  </div>
  <q-card flat bordered>
    <q-markup-table flat wrap-cells>
      <thead>
        <tr>
          <th class="text-left">角色</th>
          <th class="text-left">可編輯資料</th>
          <th class="text-left">可管理團隊</th>
          <th class="text-right">目前成員</th>
          <th class="text-left">狀態</th>
          <th class="text-right">操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="r in roles" :key="r.role.id">
          <td class="text-weight-medium">
            {{ r.role.label }}
            <q-badge v-if="r.role.builtin" outline color="grey-8" class="q-ml-sm" label="內建" />
          </td>
          <td>{{ r.role.canEdit ? '可以' : '—' }}</td>
          <td>{{ r.role.canManage ? '可以' : '—' }}</td>
          <td class="text-right">{{ r.role.members }}</td>
          <td>{{ r.role.active ? '啟用' : '已停用' }}</td>
          <td class="text-right">
            <q-btn flat dense color="primary" label="編輯" :aria-label="`編輯 ${r.role.label}`" @click="open(r)" />
            <q-btn v-if="!r.role.builtin" flat dense color="negative" label="刪除" :aria-label="`刪除 ${r.role.label}`" @click="remove(r)" />
          </td>
        </tr>
      </tbody>
    </q-markup-table>
  </q-card>
  <q-dialog :model-value="editing !== undefined" persistent @update:model-value="editing = undefined">
    <q-card style="width: 440px">
      <q-form @submit="submit">
        <q-card-section><h2 class="text-h6 q-my-none">{{ editing ? '編輯團隊角色' : '新增團隊角色' }}</h2></q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <q-banner v-if="uses.length" rounded class="bg-red-1 text-negative" role="alert">
            這個角色還用於使用中的設定，請先改用其他角色並發布：
            <ul class="q-my-none q-pl-lg">
              <li v-for="u in uses" :key="u">{{ u }}</li>
            </ul>
          </q-banner>
          <q-input
            v-model="form.label"
            outlined
            label="名稱"
            maxlength="50"
            autocomplete="off"
            :disable="editing?.manager"
            :hint="editing?.manager ? '負責管理團隊，不能改名、停用或取消管理團隊' : undefined"
            :error="!!errors.label"
            :error-message="errors.label"
          />
          <div><q-checkbox v-model="form.canEdit" label="可以編輯所屬產品的資料" /></div>
          <div><q-checkbox v-model="form.canManage" label="可以管理團隊成員" :disable="editing?.manager" /></div>
          <div v-if="editing"><q-toggle v-model="form.active" label="啟用" :disable="editing.manager" /></div>
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="儲存" :loading="busy" :disable="!form.label.trim()" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
