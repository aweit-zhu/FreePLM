<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { AdoptionTask, ApprovalInbox } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import { useAuthStore } from '@/stores/auth'
import { formatTime } from '@/utils/audit'
import { notifyError } from '@/utils/notify'
import DelegationPanel from './DelegationPanel.vue'

const auth = useAuthStore()
const tab = ref('tasks')
const data = ref<ApprovalInbox | null>(null)
const adoptions = ref<AdoptionTask[]>([])

onMounted(async () => {
  try {
    const [found, confirms] = await Promise.all([api.get<ApprovalInbox>('/approvals'), api.get<AdoptionTask[]>('/adoptions')])
    adoptions.value = confirms
    data.value = found
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <page-header title="我的簽核" caption="輪到你簽核，或由你代理的單據。點選單據後可查看內容並簽核。" />
  <q-card flat bordered>
    <q-tabs v-model="tab" align="left" active-color="primary" no-caps>
      <q-tab name="tasks" :label="`待簽${data ? `（${data.tasks.length + adoptions.length}）` : ''}`" />
      <q-tab
        v-if="auth.can('setting.workflow')"
        name="errors"
        :label="`程式關卡異常${data ? `（${data.programErrors.length}）` : ''}`"
      />
      <q-tab name="delegation" label="代理人" />
    </q-tabs>
    <q-separator />
    <q-tab-panels v-model="tab" animated>
      <q-tab-panel name="tasks">
        <template v-if="data">
          <p v-if="!data.tasks.length && !adoptions.length" class="text-grey-8 q-mb-none">目前沒有需要你簽核的單據。</p>
          <q-markup-table v-else flat wrap-cells>
            <thead>
              <tr>
                <th class="text-left">單據</th>
                <th class="text-left">關卡</th>
                <th class="text-left">申請人</th>
                <th class="text-left">收到時間</th>
                <th class="text-left">處理期限</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="t in data.tasks" :key="t.taskId">
                <td>
                  <router-link :to="`/forms/${t.formId}`">{{ t.formNumber }} {{ t.title }}</router-link>
                  <div class="text-caption text-grey-8">{{ t.typeName }}</div>
                </td>
                <td>{{ t.stepName }}<template v-if="t.delegator">（代 {{ t.delegator }}）</template></td>
                <td>{{ t.ownerName }}</td>
                <td>{{ formatTime(t.startedAt) }}</td>
                <td>{{ t.dueDate }} <q-badge v-if="t.overdue" color="negative" label="逾期" /></td>
              </tr>
              <tr v-for="a in adoptions" :key="`${a.formId}-${a.assigneeId}`">
                <td>
                  <router-link :to="`/forms/${a.formId}`">{{ a.formNumber }} {{ a.title }}</router-link>
                  <div class="text-caption text-grey-8">{{ a.typeName }}</div>
                </td>
                <td>BOM 採用確認（{{ a.boms }} 份）<template v-if="a.assigneeId !== auth.me?.id">（代 {{ a.assigneeName }}）</template></td>
                <td>{{ a.ownerName }}</td>
                <td>{{ formatTime(a.createdAt) }}</td>
                <td>{{ a.dueDate }} <q-badge v-if="a.overdue" color="negative" label="逾期" /></td>
              </tr>
            </tbody>
          </q-markup-table>
        </template>
      </q-tab-panel>
      <q-tab-panel name="errors">
        <template v-if="data">
          <p v-if="!data.programErrors.length" class="text-grey-8 q-mb-none">目前沒有異常的程式關卡。</p>
          <q-markup-table v-else flat wrap-cells>
            <thead>
              <tr>
                <th class="text-left">單據</th>
                <th class="text-left">關卡</th>
                <th class="text-left">申請人</th>
                <th class="text-left">異常原因</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="e in data.programErrors" :key="e.stepId">
                <td>
                  <router-link :to="{ path: `/forms/${e.formId}`, query: { tab: 'approval' } }">{{ e.formNumber }} {{ e.title }}</router-link>
                  <div class="text-caption text-grey-8">{{ e.typeName }}</div>
                </td>
                <td>{{ e.stepName }}</td>
                <td>{{ e.ownerName }}</td>
                <td>{{ e.note }}</td>
              </tr>
            </tbody>
          </q-markup-table>
        </template>
      </q-tab-panel>
      <q-tab-panel name="delegation"><delegation-panel /></q-tab-panel>
    </q-tab-panels>
  </q-card>
</template>
