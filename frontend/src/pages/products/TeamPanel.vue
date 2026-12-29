<script setup lang="ts">
import { useQuasar } from 'quasar'
import { computed, onMounted, ref } from 'vue'
import { ApiError, api } from '@/api/client'
import type { Option, Team, TeamMember, TeamRole } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { notifyError, notifySuccess } from '@/utils/notify'
import { type Kind, KINDS, searchPeople } from './kinds'

const props = defineProps<{ kind: Kind; id: number }>()
const emit = defineEmits<{ changed: [] }>()
const $q = useQuasar()
const path = `/teams/${props.kind}/${props.id}/members`
const team = ref<Team | null>(null)
const roles = ref<TeamRole[]>([])
const showFormer = ref(false)
const adding = ref(false)
const person = ref<Option | null>(null)
const roleId = ref<number | null>(null)
const errors = ref<Record<string, string>>({})
const busy = ref(false)

const members = computed(() => team.value?.members.filter((m) => showFormer.value || !m.leftOn) ?? [])
const formerCount = computed(() => team.value?.members.filter((m) => m.leftOn).length ?? 0)
/** 研發主管只能指派經理，團隊經理可以指派所有角色。 */
const allowed = (roleCode: string) =>
  !!team.value && (team.value.canManage || (team.value.canAssignManager && roleCode === team.value.managerRole))
const roleOptions = computed(() => roles.value.filter((r) => allowed(r.code)))

async function load() {
  try {
    team.value = await api.get<Team>(path)
  } catch (e) {
    notifyError(e)
  }
}

async function openAdd() {
  try {
    roles.value = await api.get<TeamRole[]>(`/teams/${props.kind}/roles`)
    person.value = null
    roleId.value = roleOptions.value.length === 1 ? roleOptions.value[0]!.id : null
    errors.value = {}
    adding.value = true
  } catch (e) {
    notifyError(e)
  }
}

async function add() {
  busy.value = true
  errors.value = {}
  try {
    await api.post(path, { userId: person.value?.value, teamRoleId: roleId.value })
    adding.value = false
    notifySuccess('已加入團隊')
    emit('changed')
    await load()
  } catch (e) {
    if (e instanceof ApiError && e.errors.length) {
      errors.value = Object.fromEntries(e.errors.map((x) => [x.field, x.message]))
    } else notifyError(e)
  } finally {
    busy.value = false
  }
}

function remove(m: TeamMember) {
  $q.dialog({
    title: '移出團隊',
    message: `${m.displayName} 將不再擔任${m.roleLabel}。加入與離開日期會保留。`,
    cancel: { flat: true, label: '取消' },
    ok: { label: '移出', color: 'primary' },
  }).onOk(async () => {
    try {
      await api.post(`${path}/${m.id}/leave`)
      notifySuccess(`已將 ${m.displayName} 移出團隊`)
      emit('changed')
      await load()
    } catch (e) {
      if (e instanceof ApiError && e.code === 'unfinished_work') {
        $q.dialog({ title: '還不能移出', message: [e.message, ...e.errors.map((x) => x.message)].join('\n'), style: 'white-space: pre-line' })
      } else notifyError(e)
    }
  })
}

onMounted(load)
</script>

<template>
  <div class="row items-center q-mb-sm q-gutter-sm">
    <q-btn
      v-if="team?.canManage || team?.canAssignManager"
      color="primary"
      icon="person_add"
      :label="team.canManage ? '加入成員' : `指派${KINDS[kind].manager}`"
      @click="openAdd"
    />
    <q-toggle v-if="formerCount" v-model="showFormer" :label="`顯示已離開的成員（${formerCount}）`" />
  </div>
  <q-markup-table v-if="team" flat bordered>
    <thead>
      <tr>
        <th class="text-left">姓名</th>
        <th class="text-left">團隊角色</th>
        <th class="text-left">加入日期</th>
        <th v-if="showFormer" class="text-left">離開日期</th>
        <th class="text-right">操作</th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="m in members" :key="m.id" :class="{ 'text-grey-7': m.leftOn }">
        <td>
          {{ m.displayName }}
          <q-badge v-if="!m.userActive" color="grey-7" label="帳號已停用" />
        </td>
        <td>{{ m.roleLabel }}</td>
        <td>{{ m.joinedOn }}</td>
        <td v-if="showFormer">{{ m.leftOn ?? '—' }}</td>
        <td class="text-right">
          <q-btn
            v-if="!m.leftOn && allowed(m.roleCode)"
            flat
            dense
            color="primary"
            label="移出"
            :aria-label="`移出 ${m.displayName}（${m.roleLabel}）`"
            @click="remove(m)"
          />
        </td>
      </tr>
    </tbody>
  </q-markup-table>

  <q-dialog v-model="adding" persistent>
    <q-card style="width: 460px">
      <q-form @submit="add">
        <q-card-section>
          <h2 class="text-h6 q-my-none">{{ team?.canManage ? '加入成員' : `指派${KINDS[kind].manager}` }}</h2>
        </q-card-section>
        <q-card-section class="q-gutter-y-sm q-pt-none">
          <remote-select v-model="person" label="人員" :search="searchPeople" :error="errors.userId" />
          <q-select
            v-model="roleId"
            outlined
            emit-value
            map-options
            label="團隊角色"
            :options="roleOptions"
            option-value="id"
            :error="!!errors.teamRoleId"
            :error-message="errors.teamRoleId"
          >
            <template #option="{ itemProps, opt }">
              <q-item v-bind="itemProps">
                <q-item-section>
                  <q-item-label>{{ opt.label }}</q-item-label>
                  <q-item-label v-if="opt.canEdit" caption>可以編輯專用零件、BOM 與文件</q-item-label>
                  <q-item-label v-else-if="opt.canManage" caption>可以維護團隊成員</q-item-label>
                </q-item-section>
              </q-item>
            </template>
          </q-select>
        </q-card-section>
        <q-card-actions align="right">
          <q-btn v-close-popup flat label="取消" />
          <q-btn color="primary" type="submit" label="加入" :loading="busy" :disable="!person || !roleId" />
        </q-card-actions>
      </q-form>
    </q-card>
  </q-dialog>
</template>
