<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ApiError } from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { notifyError } from '@/utils/notify'

const auth = useAuthStore()
const router = useRouter()
const password = ref('')
const error = ref('')
const busy = ref(false)

async function submit() {
  busy.value = true
  error.value = ''
  try {
    await auth.login(auth.me!.username, password.value)
    password.value = ''
    auth.finishRelogin(true)
    if (auth.me?.mustChangePassword) await router.push('/password')
  } catch (e) {
    if (e instanceof ApiError && e.status === 401) error.value = e.message
    else notifyError(e)
  } finally {
    busy.value = false
  }
}

async function leave() {
  password.value = ''
  error.value = ''
  auth.finishRelogin(false)
  await router.push('/login')
}
</script>

<template>
  <q-dialog :model-value="auth.expired" persistent>
    <q-card style="width: 400px">
      <q-form @submit="submit">
        <q-card-section>
          <h2 class="text-h6 q-my-none">請重新登入</h2>
          <p class="q-mt-sm q-mb-none">登入已到期。重新登入後會繼續剛才的操作，畫面上的內容不會遺失。</p>
        </q-card-section>
        <q-card-section class="q-gutter-md">
          <q-input :model-value="auth.me?.username" label="帳號" outlined readonly autocomplete="username" />
          <q-input
            v-model="password"
            type="password"
            label="密碼"
            outlined
            autofocus
            autocomplete="current-password"
            :error="!!error"
            :error-message="error"
          />
        </q-card-section>
        <q-card-actions align="right">
          <q-btn flat label="改用其他帳號" @click="leave" />
          <q-btn color="primary" type="submit" label="登入" :loading="busy" :disable="!password" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
