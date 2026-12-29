<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError } from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { notifyError } from '@/utils/notify'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const username = ref('')
const password = ref('')
const error = ref('')
const busy = ref(false)

async function submit() {
  busy.value = true
  error.value = ''
  try {
    await auth.login(username.value, password.value)
    const target = route.query.redirect
    await router.push(typeof target === 'string' && /^\/(?!\/)/.test(target) ? target : '/')
  } catch (e) {
    if (e instanceof ApiError && e.status === 401) error.value = e.message
    else notifyError(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <main class="fullscreen column flex-center q-pa-md" style="background: #f5f7fa">
    <q-card flat bordered class="q-pa-lg" style="width: 100%; max-width: 400px">
      <q-form class="q-gutter-y-md" @submit="submit">
        <h1 class="text-h5 text-weight-medium q-mb-none">登入 FreePLM</h1>
        <q-banner v-if="error" class="bg-red-1 text-negative" rounded role="alert">{{ error }}</q-banner>
        <q-input v-model="username" label="帳號" outlined autofocus autocomplete="username" maxlength="50" />
        <q-input v-model="password" type="password" label="密碼" outlined autocomplete="current-password" />
        <q-btn
          class="full-width"
          color="primary"
          size="md"
          type="submit"
          label="登入"
          :loading="busy"
          :disable="!username.trim() || !password"
        />
        <p class="text-caption text-grey-8 q-mb-none">連續輸入錯誤 5 次會鎖定 15 分鐘。忘記密碼請聯絡系統管理員。</p>
      </q-form>
    </q-card>
  </main>
</template>
