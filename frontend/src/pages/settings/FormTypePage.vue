<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { api } from '@/api/client'
import type { FormConfig, FormTypeOptions, FormTypeSettings } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import { CATEGORIES } from '@/pages/forms/forms'
import { toOptions } from '@/pages/parts/parts'
import { formatTime } from '@/utils/audit'
import { notifyError, notifySuccess } from '@/utils/notify'
import { useDraftActions } from './drafts'
import FormTypeActions from './FormTypeActions.vue'
import FormTypeFields from './FormTypeFields.vue'
import { EVENTS, RESETS, newState, newTransition, problemsOf, removeState, sampleNumber, statesFor } from './formTypes'

const props = defineProps<{ id: number }>()

const type = ref<FormTypeSettings | null>(null)
const options = ref<FormTypeOptions | null>(null)
const config = ref<FormConfig | null>(null)
const tab = ref('basic')

const saved = computed(() => type.value?.draft ?? type.value?.published?.config ?? null)
const changed = computed(() => JSON.stringify(config.value) !== JSON.stringify(saved.value))
const problems = computed(() => (config.value ? problemsOf(config.value) : []))
const { busy, rejected, confirm, canLeave, run } = useDraftActions(() => changed.value)

function replace(found: FormTypeSettings) {
  type.value = found
  config.value = JSON.parse(JSON.stringify(saved.value)) as FormConfig
}

const path = computed(() => `/settings/form-types/${props.id}`)
const save = async () =>
  replace(await api.put<FormTypeSettings>(`${path.value}/draft`, { config: config.value, version: type.value!.version }))
const saveDraft = () =>
  run(async () => {
    await save()
    notifySuccess('已儲存草稿，發布後才會套用')
  })
const publish = () =>
  run(async () => {
    if (changed.value) await save()
    replace(await api.post<FormTypeSettings>(`${path.value}/publish`, { version: type.value!.version }))
    notifySuccess('已發布，新建立的單據會使用這份設定')
  })

async function restore() {
  if (!(await confirm('還原設定', '所有還沒發布的修改都會移除，回到使用中的設定。', '還原'))) return
  await run(async () => {
    // 尚未發布過的類型沒有使用中的設定，只還原到上次儲存的內容
    replace(
      type.value!.draft && type.value!.published
        ? await api.delete<FormTypeSettings>(`${path.value}/draft`, { version: type.value!.version })
        : type.value!,
    )
  })
}

const stateLabel = (code: string) => config.value!.states.find((s) => s.code === code)?.label ?? code
const categoryOptions = Object.entries(CATEGORIES).map(([value, c]) => ({ value, label: c.label }))

onBeforeRouteLeave(canLeave)
onMounted(async () => {
  try {
    const [types, found] = await Promise.all([
      api.get<FormTypeSettings[]>('/settings/form-types'),
      api.get<FormTypeOptions>('/settings/form-types/options'),
    ])
    options.value = found
    const current = types.find((t) => t.id === props.id)
    if (current) replace(current)
    else notifyError(new Error('找不到這個單據類型'))
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <template v-if="type && config && options">
    <page-header :title="`${type.code} ${saved!.name}`" caption="修改先存為草稿；發布後，新建立的單據才會套用，既有單據維持原設定。">
      <div class="q-gutter-sm">
        <q-btn flat color="primary" label="回清單" to="/settings/form-types" />
        <q-btn
          outline
          color="primary"
          label="還原"
          :disable="busy || (!changed && !(type.draft && type.published))"
          @click="restore"
        />
        <q-btn outline color="primary" label="儲存草稿" :disable="busy || !changed" @click="saveDraft" />
        <q-btn
          color="primary"
          label="發布"
          :loading="busy"
          :disable="!!problems.length || (!changed && !type.draft)"
          @click="publish"
        />
      </div>
    </page-header>
    <p class="text-body2 text-grey-8">
      <template v-if="type.published">使用中的是第 {{ type.published.versionNo }} 版，{{ formatTime(type.published.publishedAt) }} 發布。</template>
      <template v-else>
        尚未發布。發布前需要先到<router-link to="/settings/flows">簽核流程</router-link>設定並發布這種單據的流程。
      </template>
      <strong v-if="changed || type.draft">{{ changed ? '有尚未儲存的修改。' : '有尚未發布的草稿。' }}</strong>
    </p>
    <q-banner v-if="problems.length || rejected.length" rounded class="bg-red-1 text-negative q-mb-md" role="alert">
      目前不能發布：
      <ul class="q-my-none q-pl-lg">
        <li v-for="p in rejected.length ? rejected : problems" :key="p">{{ p }}</li>
      </ul>
    </q-banner>
    <q-card flat bordered>
      <q-tabs v-model="tab" align="left" active-color="primary" no-caps>
        <q-tab name="basic" label="名稱與編號" />
        <q-tab name="fields" label="屬性" />
        <q-tab name="states" label="狀態" />
        <q-tab name="actions" label="動作" />
      </q-tabs>
      <q-separator />
      <q-tab-panels v-model="tab">
        <q-tab-panel name="basic" class="q-gutter-y-md">
          <q-input v-model="config.name" outlined label="名稱" maxlength="100" autocomplete="off" style="max-width: 480px" />
          <q-input
            v-model="config.numberPattern"
            outlined
            label="編號格式"
            maxlength="50"
            autocomplete="off"
            style="max-width: 480px"
            :hint="`{YYYY} 年、{MM} 月、{SEQ:4} 四位數流水號。範例：${sampleNumber(config.numberPattern) ?? '格式不正確'}`"
          />
          <q-select
            v-model="config.numberReset"
            outlined
            emit-value
            map-options
            label="流水號重新計算"
            style="max-width: 480px"
            :options="toOptions(RESETS)"
          />
        </q-tab-panel>
        <q-tab-panel name="fields">
          <form-type-fields v-model="config.fields" />
        </q-tab-panel>
        <q-tab-panel name="states">
          <h2 class="text-subtitle1 text-weight-medium q-mt-none q-mb-sm">狀態</h2>
          <div v-for="(s, i) in config.states" :key="s.code" class="row q-col-gutter-sm items-center q-mb-xs">
            <q-input
              v-model="s.label"
              class="col-5 col-md-4"
              dense
              outlined
              maxlength="50"
              autocomplete="off"
              :label="`第 ${i + 1} 個狀態的名稱`"
            />
            <q-select
              v-model="s.category"
              class="col-5 col-md-3"
              dense
              outlined
              emit-value
              map-options
              label="分類"
              :options="categoryOptions"
              :disable="s.locked"
            />
            <div class="col-auto">
              <q-icon v-if="s.locked" name="lock" size="sm" color="grey-7" role="img" aria-label="內建狀態不能移除" />
              <q-btn v-else flat dense round icon="delete" color="negative" :aria-label="`刪除狀態 ${s.label}`" @click="removeState(config, i)" />
            </div>
          </div>
          <q-btn
            flat
            no-caps
            color="primary"
            icon="add"
            label="新增狀態"
            :disable="config.states.length >= 30"
            @click="config.states.push(newState(config.states))"
          />

          <h2 class="text-subtitle1 text-weight-medium q-mt-lg q-mb-xs">狀態切換</h2>
          <p class="text-body2 text-grey-8">手動切換由指定的團隊角色操作，可用於核准後的執行階段。</p>
          <div v-for="(t, i) in config.transitions" :key="i" class="row q-col-gutter-sm items-center q-mb-xs">
            <div class="col-12 col-md-1">{{ EVENTS[t.event] }}</div>
            <template v-if="t.locked || t.event === 'SYSTEM'">
              <div class="col">{{ stateLabel(t.from) }} → {{ stateLabel(t.to) }}</div>
              <div class="col-auto"><q-icon name="lock" size="sm" color="grey-7" role="img" aria-label="內建切換不能移除" /></div>
            </template>
            <template v-else>
              <q-select
                v-model="t.from"
                class="col-6 col-md-3"
                dense
                outlined
                emit-value
                map-options
                label="原狀態"
                :options="statesFor(config.states, t.event, 'from', t.to).map((s) => ({ value: s.code, label: s.label }))"
              />
              <q-select
                v-model="t.to"
                class="col-6 col-md-3"
                dense
                outlined
                emit-value
                map-options
                label="新狀態"
                :options="statesFor(config.states, t.event, 'to', t.from).map((s) => ({ value: s.code, label: s.label }))"
              />
              <q-select
                v-if="t.event === 'MANUAL'"
                v-model="t.teamRoleId"
                class="col-10 col-md-3"
                dense
                outlined
                emit-value
                map-options
                label="可以操作的團隊角色"
                :options="options.teamRoles"
                option-value="id"
              />
              <div class="col-auto">
                <q-btn
                  flat
                  dense
                  round
                  icon="delete"
                  color="negative"
                  :aria-label="`刪除切換 ${stateLabel(t.from)} 到 ${stateLabel(t.to)}`"
                  @click="config.transitions.splice(i, 1)"
                />
              </div>
            </template>
          </div>
          <q-btn-dropdown flat no-caps color="primary" icon="add" label="新增切換">
            <q-list>
              <q-item
                v-for="event in (['MANUAL', 'SUBMIT', 'APPROVE', 'RETURN', 'REJECT', 'WITHDRAW', 'CANCEL'] as const)"
                :key="event"
                v-close-popup
                clickable
                @click="
                  config.transitions.push(
                    event === 'MANUAL'
                      ? newTransition(config.states, null)
                      : { event, from: '', to: '', teamRoleId: null, locked: false },
                  )
                "
              >
                <q-item-section>{{ EVENTS[event] }}</q-item-section>
              </q-item>
            </q-list>
          </q-btn-dropdown>
        </q-tab-panel>
        <q-tab-panel name="actions">
          <form-type-actions v-model="config.actions" :type-code="type.code" :options="options" />
        </q-tab-panel>
      </q-tab-panels>
    </q-card>
  </template>
</template>
