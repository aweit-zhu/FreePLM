<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ApiError } from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { notifyError, notifySuccess } from '@/utils/notify'

const auth = useAuthStore()
const router = useRouter()
const current = ref('')
const next = ref('')
const again = ref('')
const errors = ref<{ current?: string; next?: string }>({})
const busy = ref(false)

async function submit() {
  busy.value = true
  errors.value = {}
  try {
    await auth.changePassword(current.value, next.value)
    notifySuccess('密碼已變更，其他裝置的登入已失效')
    await router.push('/')
  } catch (e) {
    if (e instanceof ApiError && e.errors.length) {
      errors.value = { current: e.field('currentPassword'), next: e.field('newPassword') }
    } else notifyError(e)
  } finally {
    busy.value = false
  }
}

async function logout() {
  try {
    await auth.logout()
    await router.push('/login')
  } catch (e) {
    notifyError(e)
  }
}
</script>

<template>
  <main class="fullscreen column flex-center q-pa-md" style="background: #f5f7fa">
    <q-card flat bordered class="q-pa-lg" style="width: 100%; max-width: 420px">
      <q-form class="q-gutter-y-md" @submit="submit">
        <h1 class="text-h5 text-weight-medium q-mb-none">變更密碼</h1>
        <p v-if="auth.me?.mustChangePassword" class="q-mb-none">這是臨時密碼，請先設定自己的密碼才能繼續使用。</p>
        <input type="text" :value="auth.me?.username" autocomplete="username" hidden />
        <q-input
          v-model="current"
          type="password"
          label="目前密碼"
          outlined
          autofocus
          autocomplete="current-password"
          :error="!!errors.current"
          :error-message="errors.current"
        />
        <q-input
          v-model="next"
          type="password"
          label="新密碼（至少 8 個字元）"
          outlined
          autocomplete="new-password"
          :error="!!errors.next"
          :error-message="errors.next"
        />
        <q-input
          v-model="again"
          type="password"
          label="再次輸入新密碼"
          outlined
          autocomplete="new-password"
          :error="!!again && again !== next"
          error-message="兩次輸入的新密碼不同"
        />
        <div class="row justify-end q-gutter-sm">
          <q-btn v-if="auth.me?.mustChangePassword" flat label="登出" @click="logout" />
          <q-btn v-else flat label="取消" @click="router.push('/')" />
          <q-btn
            color="primary"
            type="submit"
            label="變更密碼"
            :loading="busy"
            :disable="!current || !next || next !== again"
          />
        </div>
      </q-form>
    </q-card>
  </main>
</template>
