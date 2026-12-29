<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { useQuasar } from 'quasar'
import { ApiError, api } from '@/api/client'
import type { Permission, Role } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import { useAuthStore } from '@/stores/auth'
import { notifyError, notifySuccess } from '@/utils/notify'

interface Draft {
  id: number | null
  name: string
  active: boolean
  permissions: string[]
}

const $q = useQuasar()
const auth = useAuthStore()
const roles = ref<Role[]>([])
const permissions = ref<Permission[]>([])
const draft = ref<Draft | null>(null)
const saved = ref('null')
const nameError = ref('')
const busy = ref(false)

const groups = computed(() => {
  const map = new Map<string, Permission[]>()
  for (const p of permissions.value) map.set(p.group, [...(map.get(p.group) ?? []), p])
  return [...map]
})
const role = computed(() => roles.value.find((r) => r.id === draft.value?.id))
const serialize = (d: Draft | null) => JSON.stringify(d && { ...d, permissions: [...d.permissions].sort() })
const dirty = computed(() => serialize(draft.value) !== saved.value)

function edit(value: Draft) {
  draft.value = value
  saved.value = serialize(value)
  nameError.value = ''
}

const toDraft = (r: Role): Draft => ({ id: r.id, name: r.name, active: r.active, permissions: [...r.permissions] })

function leaveDraft(): Promise<boolean> {
  if (!dirty.value) return Promise.resolve(true)
  return new Promise((resolve) => {
    $q.dialog({
      title: '尚未儲存',
      message: '離開後，剛才的修改會遺失。',
      cancel: { flat: true, label: '繼續編輯' },
      ok: { label: '放棄修改', color: 'negative' },
    })
      .onOk(() => resolve(true))
      .onDismiss(() => resolve(false))
  })
}

async function select(value: Draft) {
  if (await leaveDraft()) edit(value)
}

async function load(selectId?: number) {
  roles.value = await api.get<Role[]>('/settings/roles')
  const target = roles.value.find((r) => r.id === selectId) ?? roles.value[0]
  if (target) edit(toDraft(target))
}

async function save() {
  const d = draft.value!
  busy.value = true
  nameError.value = ''
  try {
    const body = { name: d.name, active: d.active, permissions: d.permissions }
    const result = role.value
      ? await api.put<Role>(`/settings/roles/${d.id}`, { ...body, version: role.value.version })
      : await api.post<Role>('/settings/roles', body)
    notifySuccess('已儲存，權限於相關人員的下一個動作生效')
    await load(result.id)
    await auth.load()
  } catch (e) {
    if (e instanceof ApiError && e.field('name')) nameError.value = e.field('name')!
    else notifyError(e)
  } finally {
    busy.value = false
  }
}

onBeforeRouteLeave(() => leaveDraft())
onMounted(async () => {
  try {
    permissions.value = await api.get<Permission[]>('/settings/permissions')
    await load()
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <page-header title="角色與權限" caption="系統角色決定能做哪些操作。簽核權由產品或專案的團隊角色決定。">
    <q-btn
      color="primary"
      icon="add"
      label="新增角色"
      :disable="!draft"
      @click="select({ id: null, name: '', active: true, permissions: [] })"
    />
  </page-header>
  <div class="row q-col-gutter-md">
    <div class="col-12 col-md-4">
      <q-list bordered separator class="bg-white">
        <q-item
          v-for="r in roles"
          :key="r.id"
          clickable
          :active="r.id === draft?.id"
          active-class="bg-blue-1 text-primary"
          @click="select(toDraft(r))"
        >
          <q-item-section>
            <q-item-label>{{ r.name }}</q-item-label>
            <q-item-label caption>{{ r.builtin ? '內建' : r.active ? '自訂' : '自訂，已停用' }}</q-item-label>
          </q-item-section>
          <q-item-section side>{{ r.userCount }} 人</q-item-section>
        </q-item>
      </q-list>
    </div>
    <div v-if="draft" class="col-12 col-md-8">
      <q-card flat bordered>
        <q-form @submit="save">
          <q-card-section class="row q-col-gutter-md items-start">
            <q-input
              v-model="draft.name"
              class="col-12 col-sm-6"
              label="角色名稱"
              outlined
              maxlength="50"
              :error="!!nameError"
              :error-message="nameError"
            />
            <q-toggle v-if="!role?.builtin && draft.id" v-model="draft.active" class="col-12 col-sm-6" label="啟用" />
          </q-card-section>
          <template v-for="[group, items] in groups" :key="group">
            <q-separator />
            <q-card-section>
              <h2 class="text-subtitle1 text-weight-medium q-mt-none q-mb-xs">{{ group }}</h2>
              <div class="row">
                <q-checkbox
                  v-for="p in items"
                  :key="p.code"
                  v-model="draft.permissions"
                  class="col-12 col-sm-6"
                  :val="p.code"
                  :label="p.label"
                />
              </div>
            </q-card-section>
          </template>
          <q-separator />
          <q-card-actions align="right">
            <q-btn flat label="還原" :disable="!dirty" @click="edit(role ? toDraft(role) : { ...JSON.parse(saved) })" />
            <q-btn color="primary" type="submit" label="儲存" :loading="busy" :disable="!dirty || !draft.name.trim()" />
          </q-card-actions>
        </q-form>
      </q-card>
    </div>
  </div>
</template>
