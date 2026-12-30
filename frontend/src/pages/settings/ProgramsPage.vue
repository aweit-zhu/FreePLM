<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { Program, ProgramSettings } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import { notifyError } from '@/utils/notify'
import DeliveryTable from './DeliveryTable.vue'
import ProgramDialog from './ProgramDialog.vue'

const settings = ref<ProgramSettings | null>(null)
const tab = ref('programs')
/** undefined 為關閉，null 為新增。 */
const editing = ref<Program | null>()

async function load() {
  try {
    settings.value = await api.get<ProgramSettings>('/settings/programs')
  } catch (e) {
    notifyError(e)
  }
}

onMounted(load)
</script>

<template>
  <page-header title="外部程式" caption="簽核流程的程式關卡與單據動作可以呼叫的程式。每次呼叫都附上簽章，讓對方確認來源。">
    <q-btn v-if="tab === 'programs'" color="primary" icon="add" label="新增外部程式" :disable="!settings?.available" @click="editing = null" />
  </page-header>
  <q-banner v-if="settings && !settings.available" rounded class="bg-blue-1 q-mb-md">
    部署環境尚未設定允許呼叫的主機與加密金鑰。請在部署設定加入 FREEPLM_PROGRAM_HOSTS 與 FREEPLM_SECRET_KEY 並重新啟動系統。
  </q-banner>
  <q-card v-if="settings" flat bordered>
    <q-tabs v-model="tab" align="left" active-color="primary" no-caps>
      <q-tab name="programs" label="外部程式" />
      <q-tab name="deliveries" label="單據動作的呼叫紀錄" />
    </q-tabs>
    <q-separator />
    <q-markup-table v-if="tab === 'programs'" flat wrap-cells>
      <thead>
        <tr>
          <th class="text-left">名稱</th>
          <th class="text-left">網址</th>
          <th class="text-right">等候秒數</th>
          <th class="text-right">最多嘗試</th>
          <th class="text-left">簽章金鑰</th>
          <th class="text-left">狀態</th>
          <th class="text-right">操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="p in settings.programs" :key="p.id">
          <td class="text-weight-medium">{{ p.name }}</td>
          <td style="overflow-wrap: anywhere">{{ p.url }}</td>
          <td class="text-right">{{ p.timeoutSeconds }}</td>
          <td class="text-right">{{ p.maxAttempts }} 次</td>
          <td>{{ p.secretConfigured ? '已設定' : '未設定' }}</td>
          <td>{{ p.active ? '啟用' : '已停用' }}</td>
          <td class="text-right">
            <q-btn flat dense color="primary" label="編輯" :aria-label="`編輯 ${p.name}`" :disable="!settings.available" @click="editing = p" />
          </td>
        </tr>
        <tr v-if="!settings.programs.length">
          <td colspan="7">還沒有外部程式。</td>
        </tr>
      </tbody>
    </q-markup-table>
    <delivery-table v-else :programs="settings.programs" />
  </q-card>
  <program-dialog
    v-if="settings && editing !== undefined"
    :program="editing"
    :hosts="settings.allowedHosts"
    @close="editing = undefined"
    @saved="load"
  />
</template>
