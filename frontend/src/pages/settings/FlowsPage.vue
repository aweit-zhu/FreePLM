<script setup lang="ts">
import { useQuasar } from 'quasar'
import { computed, onMounted, ref } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { ApiError, api } from '@/api/client'
import type { ApprovalFlow, FlowOptions, FlowStep, StepKind } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import { formatTime } from '@/utils/audit'
import { notifyError, notifySuccess } from '@/utils/notify'
import FlowStepCard from './FlowStepCard.vue'
import { moved, newStep, problemsOf, subjectsOf } from './flows'

const $q = useQuasar()
const flows = ref<ApprovalFlow[]>([])
const options = ref<FlowOptions | null>(null)
const typeId = ref<number | null>(null)
const steps = ref<FlowStep[]>([])
/** 發布時由伺服器回報的問題。 */
const rejected = ref<string[]>([])
const busy = ref(false)
const dragging = ref(-1)
const over = ref(-1)

const flow = computed(() => flows.value.find((f) => f.typeId === typeId.value))
const saved = computed(() => flow.value?.draft ?? flow.value?.published?.steps ?? [])
const changed = computed(() => JSON.stringify(steps.value) !== JSON.stringify(saved.value))
const problems = computed(() => (flow.value && options.value ? problemsOf(flow.value, steps.value, options.value) : []))
const typeOptions = computed(() =>
  flows.value.map((f) => ({ value: f.typeId, label: `${f.typeCode} ${f.typeName}${f.published ? '' : '（尚未設定）'}` })),
)

function reset() {
  steps.value = JSON.parse(JSON.stringify(saved.value)) as FlowStep[]
  rejected.value = []
}

function replace(found: ApprovalFlow) {
  flows.value = flows.value.map((f) => (f.typeId === found.typeId ? found : f))
  reset()
}

const confirm = (title: string, message: string, ok: string) =>
  new Promise<boolean>((resolve) =>
    $q
      .dialog({ title, message, cancel: { flat: true, label: '返回' }, ok: { label: ok, color: 'primary' } })
      .onOk(() => resolve(true))
      .onDismiss(() => resolve(false)),
  )
const canLeave = async () => !changed.value || (await confirm('尚未儲存', '離開後，還沒儲存的修改會消失。', '不儲存'))

async function choose(id: number) {
  if (!(await canLeave())) return
  typeId.value = id
  reset()
}

async function run(action: () => Promise<void>) {
  busy.value = true
  rejected.value = []
  try {
    await action()
  } catch (e) {
    if (e instanceof ApiError && e.errors.length) rejected.value = e.errors.map((p) => p.message)
    else notifyError(e)
  } finally {
    busy.value = false
  }
}

const path = () => `/settings/approval-flows/${typeId.value}`
const save = async () =>
  replace(await api.put<ApprovalFlow>(`${path()}/draft`, { steps: steps.value, version: flow.value!.draftVersion }))

const saveDraft = () =>
  run(async () => {
    await save()
    notifySuccess('已儲存草稿，發布後才會套用')
  })
const publish = () =>
  run(async () => {
    if (changed.value) await save()
    replace(await api.post<ApprovalFlow>(`${path()}/publish`, { version: flow.value!.draftVersion }))
    notifySuccess('已發布，新送簽的單據會使用這個流程')
  })

async function restore() {
  if (!(await confirm('還原流程', '所有還沒發布的修改都會移除，回到使用中的流程。', '還原'))) return
  await run(async () => {
    if (flow.value!.draft) {
      replace(await api.delete<ApprovalFlow>(`${path()}/draft`, { version: flow.value!.draftVersion }))
    } else {
      reset()
    }
  })
}

const add = (kind: StepKind) => steps.value.push(newStep(kind, steps.value))
const move = (from: number, to: number) => (steps.value = moved(steps.value, from, to))

function startDrag(event: DragEvent, index: number) {
  dragging.value = index
  // Firefox 需要有內容才會開始拖曳
  event.dataTransfer!.setData('text/plain', String(index))
  event.dataTransfer!.effectAllowed = 'move'
  event.dataTransfer!.setDragImage((event.currentTarget as HTMLElement).closest('.step')!, 20, 20)
}
function drop(index: number) {
  if (dragging.value >= 0) move(dragging.value, index)
  endDrag()
}
function endDrag() {
  dragging.value = -1
  over.value = -1
}

onBeforeRouteLeave(canLeave)
onMounted(async () => {
  try {
    ;[flows.value, options.value] = await Promise.all([
      api.get<ApprovalFlow[]>('/settings/approval-flows'),
      api.get<FlowOptions>('/settings/approval-flows/options'),
    ])
    typeId.value = flows.value[0]?.typeId ?? null
    reset()
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <page-header title="簽核流程" caption="拖曳左側把手，或使用上移、下移調整順序。發布後，新送簽的單據才會套用。">
    <div class="q-gutter-sm">
      <q-btn outline color="primary" label="還原" :disable="busy || (!changed && !flow?.draft)" @click="restore" />
      <q-btn outline color="primary" label="儲存草稿" :disable="busy || !changed" @click="saveDraft" />
      <q-btn
        color="primary"
        label="發布"
        :loading="busy"
        :disable="!!problems.length || (!changed && !flow?.draft)"
        @click="publish"
      />
    </div>
  </page-header>
  <template v-if="flow && options">
    <q-select
      outlined
      emit-value
      map-options
      label="單據類型"
      class="q-mb-sm"
      style="max-width: 420px"
      :model-value="typeId"
      :options="typeOptions"
      @update:model-value="choose"
    />
    <p class="text-body2 text-grey-8">
      <template v-if="flow.published">使用中的是第 {{ flow.published.versionNo }} 版，{{ formatTime(flow.published.publishedAt) }} 發布。</template>
      <template v-else>尚未設定流程，發布後這種單據才能使用。</template>
      <strong v-if="changed || flow.draft">{{ changed ? '有尚未儲存的修改。' : '有尚未發布的草稿。' }}</strong>
    </p>
    <p v-if="flow.typeCode === 'IC'" class="text-body2 text-grey-8">
      單據含零件改版時，系統會在最後一關之後自動加上「BOM 採用確認」，不需要在這裡設定，也不能移除。
    </p>
    <q-banner v-if="problems.length || rejected.length" rounded class="bg-red-1 text-negative q-mb-md" role="alert">
      目前不能發布：
      <ul class="q-my-none q-pl-lg">
        <li v-for="p in rejected.length ? rejected : problems" :key="p">{{ p }}</li>
      </ul>
    </q-banner>
    <ol class="steps">
      <li v-for="(s, i) in steps" :key="s.key">
        <q-card
          flat
          bordered
          class="step q-mb-sm"
          :class="{ over: over === i && dragging !== i, dragging: dragging === i }"
          @dragover.prevent="over = i"
          @drop.prevent="drop(i)"
        >
          <q-card-section class="row no-wrap items-start q-pa-sm">
            <div
              class="handle q-pa-xs"
              draggable="true"
              :title="`拖曳調整「${s.name}」的順序`"
              @dragstart="startDrag($event, i)"
              @dragend="endDrag"
            >
              <q-icon name="drag_indicator" size="sm" />
            </div>
            <div class="col q-px-sm">
              <div class="row items-center q-mb-sm">
                <q-badge :color="s.kind === 'PROGRAM' ? 'secondary' : 'primary'" :label="s.kind === 'PROGRAM' ? '程式' : '人工'" />
                <span class="q-ml-sm text-grey-8">第 {{ i + 1 }} 關</span>
                <q-space />
                <q-btn flat dense round icon="arrow_upward" :aria-label="`上移 ${s.name}`" :disable="i === 0" @click="move(i, i - 1)" />
                <q-btn
                  flat
                  dense
                  round
                  icon="arrow_downward"
                  :aria-label="`下移 ${s.name}`"
                  :disable="i === steps.length - 1"
                  @click="move(i, i + 1)"
                />
                <q-btn flat dense round icon="delete" color="negative" :aria-label="`刪除 ${s.name}`" @click="steps.splice(i, 1)" />
              </div>
              <flow-step-card v-model="steps[i]!" :index="i" :options="options" :subjects="subjectsOf(flow, steps, i, options)" />
            </div>
          </q-card-section>
        </q-card>
      </li>
    </ol>
    <div class="q-gutter-sm">
      <q-btn outline color="primary" icon="person_add" label="新增人工關卡" :disable="steps.length >= 30" @click="add('MANUAL')" />
      <q-btn outline color="primary" icon="terminal" label="新增程式關卡" :disable="steps.length >= 30" @click="add('PROGRAM')" />
    </div>
  </template>
</template>

<style scoped>
.steps {
  list-style: none;
  margin: 0;
  padding: 0;
}
.handle {
  color: #616161;
  cursor: grab;
}
.over {
  border-color: var(--q-primary);
  box-shadow: 0 0 0 1px var(--q-primary);
}
.dragging {
  opacity: 0.5;
}
</style>
