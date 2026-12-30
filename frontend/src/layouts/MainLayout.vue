<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import SearchBox from '@/components/SearchBox.vue'
import NotificationBell from '@/pages/notifications/NotificationBell.vue'
import { NAV, visibleNav } from '@/router/nav'
import { useAuthStore } from '@/stores/auth'
import { notifyError } from '@/utils/notify'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const drawer = ref(false)
const nav = computed(() => visibleNav(NAV, auth.can))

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
  <q-layout view="hHh Lpr lFf">
    <q-header elevated>
      <q-toolbar>
        <q-btn class="lt-md" flat dense round icon="menu" aria-label="開啟選單" @click="drawer = !drawer" />
        <q-toolbar-title shrink class="gt-xs">FreePLM</q-toolbar-title>
        <search-box class="q-mx-sm" />
        <q-space />
        <notification-bell />
        <q-btn
          flat
          no-caps
          icon="account_circle"
          :label="$q.screen.gt.xs ? auth.me?.displayName : undefined"
          :aria-label="`${auth.me?.displayName} 的帳號選單`"
        >
          <q-menu>
            <q-list style="min-width: 180px">
              <q-item v-close-popup clickable to="/password"><q-item-section>變更密碼</q-item-section></q-item>
              <q-item v-close-popup clickable @click="logout"><q-item-section>登出</q-item-section></q-item>
            </q-list>
          </q-menu>
        </q-btn>
      </q-toolbar>
    </q-header>

    <q-drawer v-model="drawer" show-if-above bordered :width="240">
      <q-list tag="nav" aria-label="主選單" padding>
        <template v-for="item in nav" :key="item.label">
          <q-expansion-item v-if="item.children" default-opened :icon="item.icon" :label="item.label">
            <q-item
              v-for="child in item.children"
              :key="child.label"
              clickable
              :to="child.to"
              :active="route.path === child.to || route.path.startsWith(`${child.to}/`)"
              :inset-level="0.5"
              active-class="bg-blue-1 text-primary text-weight-medium"
            >
              <q-item-section avatar style="min-width: 40px"><q-icon :name="child.icon" /></q-item-section>
              <q-item-section>{{ child.label }}</q-item-section>
            </q-item>
          </q-expansion-item>
          <q-item v-else clickable exact :to="item.to" active-class="bg-blue-1 text-primary text-weight-medium">
            <q-item-section avatar><q-icon :name="item.icon" /></q-item-section>
            <q-item-section>{{ item.label }}</q-item-section>
          </q-item>
        </template>
      </q-list>
    </q-drawer>

    <q-page-container>
      <q-page padding>
        <div class="page"><router-view :key="`${route.path}#${route.query.revision ?? ''}`" /></div>
      </q-page>
    </q-page-container>
  </q-layout>
</template>
