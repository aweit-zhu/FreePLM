<script setup lang="ts">
import { type QTableColumn, useQuasar } from 'quasar'
import { onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { Deactivation, IssuedPassword, Page, Role, User } from '@/api/types'
import AuditHistory from '@/components/AuditHistory.vue'
import PageHeader from '@/components/PageHeader.vue'
import { useAuthStore } from '@/stores/auth'
import { notifyError, notifySuccess } from '@/utils/notify'
import UserDialog from './UserDialog.vue'

const $q = useQuasar()
const auth = useAuthStore()
const users = ref<User[]>([])
const roles = ref<Role[]>([])
const keyword = ref('')
const active = ref<boolean | null>(true)
const loading = ref(false)
const pagination = ref({ page: 1, rowsPerPage: 20, rowsNumber: 0 })
const editing = ref<{ user: User | null } | null>(null)
const issued = ref<IssuedPassword | null>(null)
const history = ref<User | null>(null)

const columns: QTableColumn<User>[] = [
  { name: 'username', label: '帳號', field: 'username', align: 'left' },
  { name: 'displayName', label: '姓名', field: 'displayName', align: 'left' },
  { name: 'roles', label: '角色', field: (u) => u.roles.map((r) => r.name).join('、'), align: 'left', style: 'white-space: normal' },
  { name: 'teams', label: '所屬團隊', field: 'teams', align: 'left', style: 'white-space: normal' },
  { name: 'status', label: '狀態', field: 'active', align: 'left' },
  { name: 'actions', label: '操作', field: 'id', align: 'right' },
]
const statusOptions = [
  { label: '啟用中', value: true },
  { label: '已停用', value: false },
  { label: '全部', value: null },
]

async function load(page = pagination.value.page, size = pagination.value.rowsPerPage) {
  loading.value = true
  try {
    const result = await api.get<Page<User>>('/settings/users', { keyword: keyword.value, active: active.value, page, size })
    users.value = result.items
    pagination.value = { page: result.page, rowsPerPage: result.size, rowsNumber: result.total }
  } catch (e) {
    notifyError(e)
  } finally {
    loading.value = false
  }
}

const isLocked = (u: User) => !!u.lockedUntil && new Date(u.lockedUntil) > new Date()

function confirm(title: string, message: string, label: string, action: () => Promise<void>) {
  $q.dialog({ title, message, cancel: { flat: true, label: '取消' }, ok: { label, color: 'primary' } }).onOk(async () => {
    try {
      await action()
      await load()
    } catch (e) {
      notifyError(e)
    }
  })
}

function deactivate(u: User) {
  confirm('停用帳號', `停用後，${u.displayName} 的下一個動作就會被拒絕。歷史紀錄仍會保留姓名。`, '停用', async () => {
    const { unfinishedWork } = await api.post<Deactivation>(`/settings/users/${u.id}/deactivate`, { version: u.version })
    if (!unfinishedWork.length) return void notifySuccess(`已停用 ${u.displayName}`)
    $q.dialog({
      title: `已停用 ${u.displayName}`,
      message: `還有工作需要改派或移交：\n${unfinishedWork.map((w) => `${w.kind}：${w.label}`).join('\n')}`,
      style: 'white-space: pre-line',
    })
  })
}

async function activate(u: User) {
  try {
    await api.post(`/settings/users/${u.id}/activate`, { version: u.version })
    notifySuccess(`已啟用 ${u.displayName}`)
    await load()
  } catch (e) {
    notifyError(e)
  }
}

function resetPassword(u: User) {
  confirm('重設密碼', `${u.displayName} 目前的登入會全部失效，並需要以臨時密碼重新登入。`, '重設', async () => {
    issued.value = await api.post<IssuedPassword>(`/settings/users/${u.id}/reset-password`)
  })
}

onMounted(async () => {
  await load()
  try {
    roles.value = await api.get<Role[]>('/settings/roles')
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <page-header title="人員" caption="帳號不能刪除，只能停用。">
    <q-btn color="primary" icon="person_add" label="新增人員" @click="editing = { user: null }" />
  </page-header>
  <q-card flat bordered>
    <div class="row q-col-gutter-sm q-pa-md">
      <q-input
        v-model="keyword"
        class="col-12 col-sm-5"
        dense
        outlined
        clearable
        debounce="300"
        label="搜尋帳號或姓名"
        @update:model-value="load(1)"
      />
      <q-select
        v-model="active"
        class="col-12 col-sm-3"
        dense
        outlined
        emit-value
        map-options
        label="狀態"
        :options="statusOptions"
        @update:model-value="load(1)"
      />
    </div>
    <q-table
      v-model:pagination="pagination"
      flat
      :rows="users"
      :columns="columns"
      row-key="id"
      :loading="loading"
      :rows-per-page-options="[20, 50, 100]"
      no-data-label="沒有符合條件的人員"
      @request="load($event.pagination.page, $event.pagination.rowsPerPage)"
    >
      <template #body-cell-teams="{ row }">
        <q-td>
          <div v-for="t in row.teams" :key="t">{{ t }}</div>
          <template v-if="!row.teams.length">—</template>
        </q-td>
      </template>
      <template #body-cell-status="{ row }">
        <q-td>
          <q-badge v-if="!row.active" color="grey-7" label="已停用" />
          <q-badge v-else-if="isLocked(row)" color="warning" label="鎖定中" />
          <q-badge v-else color="positive" label="啟用中" />
          <div v-if="row.active && row.mustChangePassword" class="text-caption text-grey-8">尚未更換臨時密碼</div>
        </q-td>
      </template>
      <template #body-cell-actions="{ row }">
        <q-td class="text-right">
          <q-btn flat dense color="primary" label="編輯" @click="editing = { user: row }" />
          <q-btn flat dense round icon="more_vert" :aria-label="`${row.displayName} 的更多操作`">
            <q-menu>
              <q-list style="min-width: 150px">
                <q-item v-if="auth.can('audit.view')" v-close-popup clickable @click="history = row">
                  <q-item-section>異動歷程</q-item-section>
                </q-item>
                <q-item v-if="row.active" v-close-popup clickable @click="resetPassword(row)">
                  <q-item-section>重設密碼</q-item-section>
                </q-item>
                <q-item v-if="row.active" v-close-popup clickable @click="deactivate(row)">
                  <q-item-section>停用</q-item-section>
                </q-item>
                <q-item v-else v-close-popup clickable @click="activate(row)"><q-item-section>啟用</q-item-section></q-item>
              </q-list>
            </q-menu>
          </q-btn>
        </q-td>
      </template>
    </q-table>
  </q-card>

  <user-dialog
    v-if="editing"
    :user="editing.user"
    :roles="roles"
    @close="editing = null"
    @saved="load()"
    @issued="issued = $event"
  />

  <q-dialog :model-value="!!issued" persistent @hide="issued = null">
    <q-card v-if="issued" style="width: 440px">
      <q-card-section>
        <h2 class="text-h6 q-mt-none q-mb-sm">{{ issued.user.displayName }} 的臨時密碼</h2>
        <p>請轉告本人。這組密碼關閉後就無法再次查看，登入後必須更換。</p>
        <q-input :model-value="issued.temporaryPassword" outlined readonly label="臨時密碼" input-class="text-h6" />
      </q-card-section>
      <q-card-actions align="right"><q-btn v-close-popup color="primary" label="我已記下" /></q-card-actions>
    </q-card>
  </q-dialog>

  <q-dialog :model-value="!!history" position="right" full-height @hide="history = null">
    <q-card v-if="history" style="width: 460px">
      <q-card-section class="row items-center">
        <h2 class="col text-h6 q-my-none">{{ history.displayName }} 的異動歷程</h2>
        <q-btn v-close-popup flat round icon="close" aria-label="關閉" />
      </q-card-section>
      <q-card-section><audit-history subject-type="USER" :subject-id="history.id" /></q-card-section>
    </q-card>
  </q-dialog>
</template>
