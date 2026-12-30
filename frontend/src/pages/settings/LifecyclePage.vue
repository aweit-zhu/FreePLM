<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { api } from '@/api/client'
import type { GateConfig, LifecycleSetting, PhaseConfig, SubjectKind } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import { formatTime } from '@/utils/audit'
import { notifyError, notifySuccess } from '@/utils/notify'
import { useDraftActions } from './drafts'
import { moved } from './flows'
import { categoriesOf, ecStart, keepEcOrder, newGate, newPhase, problemsOf, setEcStart } from './lifecycles'
import TeamRolesPanel from './TeamRolesPanel.vue'

type Tab = SubjectKind | 'ROLES'
const NAMES: Record<SubjectKind, string> = { PRODUCT: '產品', PROJECT: '專案' }

const tab = ref<Tab>('PRODUCT')
const settings = ref<LifecycleSetting[]>([])
const phases = ref<PhaseConfig[]>([])

const setting = computed(() => settings.value.find((s) => s.kind === tab.value))
const saved = computed(() => (setting.value?.draft ?? setting.value?.published.config)?.phases ?? [])
const changed = computed(() => !!setting.value && JSON.stringify(phases.value) !== JSON.stringify(saved.value))
const problems = computed(() => (setting.value ? problemsOf(setting.value.kind, phases.value) : []))
const { busy, rejected, confirm, canLeave, run } = useDraftActions(() => changed.value)

const start = computed({ get: () => ecStart(phases.value), set: (i: number) => setEcStart(phases.value, i) })
const startOptions = computed(() => [
  { value: -1, label: '都不需要' },
  ...phases.value.map((p, i) => ({ value: i, label: p.label })),
])

function reset() {
  phases.value = JSON.parse(JSON.stringify(saved.value)) as PhaseConfig[]
  rejected.value = []
}
function replace(found: LifecycleSetting) {
  settings.value = settings.value.map((s) => (s.kind === found.kind ? found : s))
  reset()
}

async function load() {
  try {
    settings.value = await api.get<LifecycleSetting[]>('/settings/lifecycles')
    reset()
  } catch (e) {
    notifyError(e)
  }
}

async function choose(next: Tab) {
  if (!(await canLeave())) return
  // 團隊角色可能剛修改過，重新取得可以選用的角色
  const refresh = tab.value === 'ROLES'
  tab.value = next
  if (refresh) await load()
  else reset()
}

const path = () => `/settings/lifecycles/${tab.value}`
const save = async () =>
  replace(await api.put<LifecycleSetting>(`${path()}/draft`, { config: { phases: phases.value }, version: setting.value!.draftVersion }))
const saveDraft = () =>
  run(async () => {
    await save()
    notifySuccess('已儲存草稿，發布後才會套用')
  })
const publish = () =>
  run(async () => {
    if (changed.value) await save()
    replace(await api.post<LifecycleSetting>(`${path()}/publish`, { version: setting.value!.draftVersion }))
    notifySuccess(`已發布，新建立的${NAMES[setting.value!.kind]}會使用這些階段`)
  })

async function restore() {
  if (!(await confirm('還原階段', '所有還沒發布的修改都會移除，回到使用中的設定。', '還原'))) return
  await run(async () => {
    if (setting.value!.draft) replace(await api.delete<LifecycleSetting>(`${path()}/draft`, { version: setting.value!.draftVersion }))
    else reset()
  })
}

function change(list: PhaseConfig[]) {
  phases.value = list
  keepEcOrder(phases.value)
}
const remove = (i: number) => change(phases.value.filter((_, n) => n !== i))
/** 專案最後一個階段是結案，新階段加在它之前。 */
function add() {
  const list = [...phases.value]
  const last = list.length - (tab.value === 'PROJECT' && list.at(-1)?.category === 'CLOSED' ? 1 : 0)
  list.splice(last, 0, newPhase(list))
  change(list)
}
/** 選擇自動檢查時帶入說明，仍可修改。 */
function chooseCheck(g: GateConfig, code: string) {
  const labelOf = (c: string | null) => setting.value!.checks.find((x) => x.code === c)?.label ?? ''
  if (!g.description.trim() || g.description === labelOf(g.checkCode)) g.description = labelOf(code)
  g.checkCode = code
}

onBeforeRouteLeave(canLeave)
onMounted(load)
</script>

<template>
  <page-header title="生命週期與團隊角色" caption="階段與檢查項目發布後，只有新建立的產品與專案套用；既有的沿用原本的設定。">
    <div v-if="setting" class="q-gutter-sm">
      <q-btn outline color="primary" label="還原" :disable="busy || (!changed && !setting.draft)" @click="restore" />
      <q-btn outline color="primary" label="儲存草稿" :disable="busy || !changed || !!problems.length" @click="saveDraft" />
      <q-btn color="primary" label="發布" :loading="busy" :disable="!!problems.length || (!changed && !setting.draft)" @click="publish" />
    </div>
  </page-header>
  <q-card flat bordered class="q-mb-md">
    <q-tabs :model-value="tab" align="left" active-color="primary" no-caps @update:model-value="choose">
      <q-tab name="PRODUCT" label="產品階段" />
      <q-tab name="PROJECT" label="專案階段" />
      <q-tab name="ROLES" label="團隊角色" />
    </q-tabs>
  </q-card>
  <team-roles-panel v-if="tab === 'ROLES'" />
  <template v-else-if="setting">
    <p class="text-body2 text-grey-8">
      使用中的是第 {{ setting.published.versionNo }} 版，{{ formatTime(setting.published.publishedAt) }} 發布。
      <strong v-if="changed || setting.draft">{{ changed ? '有尚未儲存的修改。' : '有尚未發布的草稿。' }}</strong>
    </p>
    <q-banner v-if="problems.length || rejected.length" rounded class="bg-red-1 text-negative q-mb-md" role="alert">
      目前不能儲存或發布：
      <ul class="q-my-none q-pl-lg">
        <li v-for="p in rejected.length ? rejected : problems" :key="p">{{ p }}</li>
      </ul>
    </q-banner>
    <q-select
      v-if="tab === 'PRODUCT'"
      v-model="start"
      outlined
      emit-value
      map-options
      class="q-mb-md"
      style="max-width: 420px"
      label="從哪個階段開始必須走 EC"
      hint="這個階段與之後的階段，已發行的資料只能經由 EC 修改"
      :options="startOptions"
    />
    <ol class="phases">
      <li v-for="(p, i) in phases" :key="p.code ?? `new-${i}`">
        <q-card flat bordered class="q-mb-sm q-pa-sm">
          <div class="row q-col-gutter-sm items-center">
            <q-input
              v-model="p.label"
              class="col-6 col-md-4"
              dense
              outlined
              maxlength="50"
              autocomplete="off"
              :label="`第 ${i + 1} 個階段的名稱`"
            />
            <q-select
              v-model="p.category"
              class="col-6 col-md-3"
              dense
              outlined
              emit-value
              map-options
              label="分類"
              :options="categoriesOf(setting.kind)"
            />
            <div class="col"><q-badge v-if="p.requiresEc" color="deep-orange-9" label="必須走 EC" /></div>
            <div class="col-auto no-wrap">
              <q-btn flat dense round icon="arrow_upward" :aria-label="`上移 ${p.label}`" :disable="i === 0" @click="change(moved(phases, i, i - 1))" />
              <q-btn
                flat
                dense
                round
                icon="arrow_downward"
                :aria-label="`下移 ${p.label}`"
                :disable="i === phases.length - 1"
                @click="change(moved(phases, i, i + 1))"
              />
              <q-btn flat dense round icon="delete" color="negative" :aria-label="`刪除 ${p.label}`" @click="remove(i)" />
            </div>
          </div>
          <div class="text-body2 q-mt-sm q-mb-xs">進入這個階段前的檢查</div>
          <div v-for="(g, n) in p.gates" :key="n" class="row q-col-gutter-sm items-center q-mb-xs">
            <q-select
              v-if="g.kind === 'AUTO'"
              class="col-12 col-md-4"
              dense
              outlined
              emit-value
              map-options
              label="自動檢查"
              :model-value="g.checkCode"
              :options="setting.checks"
              option-value="code"
              @update:model-value="chooseCheck(g, $event)"
            />
            <q-select
              v-else
              v-model="g.teamRoleId"
              class="col-12 col-md-4"
              dense
              outlined
              emit-value
              map-options
              label="由哪個團隊角色確認"
              :options="setting.teamRoles"
              option-value="id"
              :display-value="setting.teamRoles.find((r) => r.id === g.teamRoleId)?.label ?? (g.teamRoleId ? '已停用的角色' : '')"
            />
            <q-input v-model="g.description" class="col" dense outlined maxlength="200" autocomplete="off" label="說明" />
            <div class="col-auto"><q-checkbox v-model="g.required" dense label="必要" /></div>
            <div class="col-auto">
              <q-btn flat dense round icon="close" :aria-label="`移除 ${p.label} 的第 ${n + 1} 個檢查項目`" @click="p.gates.splice(n, 1)" />
            </div>
          </div>
          <q-btn flat dense no-caps color="primary" icon="add" label="自動檢查" :aria-label="`${p.label} 增加自動檢查`" @click="p.gates.push(newGate('AUTO'))" />
          <q-btn
            flat
            dense
            no-caps
            color="primary"
            icon="add"
            label="人工確認"
            class="q-ml-sm"
            :aria-label="`${p.label} 增加人工確認`"
            @click="p.gates.push(newGate('MANUAL'))"
          />
        </q-card>
      </li>
    </ol>
    <q-btn outline color="primary" icon="add" label="新增階段" :disable="phases.length >= 20" @click="add" />
  </template>
</template>

<style scoped>
.phases {
  list-style: none;
  margin: 0;
  padding: 0;
}
</style>
