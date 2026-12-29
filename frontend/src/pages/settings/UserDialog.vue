<script setup lang="ts">
import { computed, ref } from 'vue'
import { ApiError, api } from '@/api/client'
import type { IssuedPassword, Role, User } from '@/api/types'
import { notifyError, notifySuccess } from '@/utils/notify'

const props = defineProps<{ user: User | null; roles: Role[] }>()
const emit = defineEmits<{ close: []; saved: []; issued: [value: IssuedPassword] }>()

const username = ref(props.user?.username ?? '')
const displayName = ref(props.user?.displayName ?? '')
const roleIds = ref(props.user?.roles.map((r) => r.id) ?? [])
const errors = ref<Record<string, string>>({})
const busy = ref(false)
/** 已停用的角色只在原本就有時顯示。 */
const options = computed(() =>
  props.roles
    .filter((r) => r.active || props.user?.roles.some((x) => x.id === r.id))
    .map((r) => ({ value: r.id, label: r.active ? r.name : `${r.name}（已停用）` })),
)

async function submit() {
  busy.value = true
  errors.value = {}
  try {
    const body = { displayName: displayName.value, roleIds: roleIds.value }
    if (props.user) {
      await api.put(`/settings/users/${props.user.id}`, { ...body, version: props.user.version })
      notifySuccess('已儲存，權限於對方的下一個動作生效')
    } else {
      emit('issued', await api.post<IssuedPassword>('/settings/users', { ...body, username: username.value }))
    }
    emit('saved')
    emit('close')
  } catch (e) {
    if (e instanceof ApiError && e.errors.length) {
      errors.value = Object.fromEntries(e.errors.map((x) => [x.field, x.message]))
    } else notifyError(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <q-dialog model-value persistent @hide="emit('close')">
    <q-card style="width: 480px">
      <q-form @submit="submit">
        <q-card-section><h2 class="text-h6 q-my-none">{{ user ? '編輯人員' : '新增人員' }}</h2></q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <q-input
            v-model="username"
            label="帳號"
            outlined
            :readonly="!!user"
            :autofocus="!user"
            autocomplete="off"
            maxlength="50"
            hint="建立後不能修改"
            :error="!!errors.username"
            :error-message="errors.username"
          />
          <q-input
            v-model="displayName"
            label="姓名"
            outlined
            maxlength="100"
            :error="!!errors.displayName"
            :error-message="errors.displayName"
          />
          <q-select
            v-model="roleIds"
            label="角色"
            outlined
            multiple
            use-chips
            emit-value
            map-options
            :options="options"
            hint="可以選擇多個，權限會合併計算"
            :error="!!errors.roleIds"
            :error-message="errors.roleIds"
          />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn
            color="primary"
            type="submit"
            :label="user ? '儲存' : '新增'"
            :loading="busy"
            :disable="!username.trim() || !displayName.trim() || !roleIds.length"
          />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
