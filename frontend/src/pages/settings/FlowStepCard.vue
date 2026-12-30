<script setup lang="ts">
import { computed } from 'vue'
import type { FlowOptions, FlowStep, Option } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { searchPeople } from '@/pages/products/kinds'
import { type Subject, needsValue, operatorsOf, ruleFor, subjectOf } from './flows'

/** 一個關卡的內容。順序由外層控制。 */
const props = defineProps<{ index: number; options: FlowOptions; subjects: Subject[] }>()
const step = defineModel<FlowStep>({ required: true })

const MODES = [
  { value: 'ANY', label: '其中一人核准即可' },
  { value: 'ALL', label: '需要全部核准' },
]
const WAITS = [
  { value: 'IMMEDIATE', label: '立即取得結果' },
  { value: 'CALLBACK', label: '等待程式回呼' },
]
const MATCHES = [
  { value: 'ALL', label: '全部符合' },
  { value: 'ANY', label: '任一符合' },
]

const roles = computed({
  get: () => step.value.assignees.flatMap((a) => (a.teamRoleId === null ? [] : [a.teamRoleId])),
  set: (ids: number[] | null) =>
    (step.value.assignees = [
      ...(ids ?? []).map((teamRoleId) => ({ teamRoleId, userId: null, userName: null })),
      ...step.value.assignees.filter((a) => a.userId !== null),
    ]),
})
const people = computed({
  get: () => step.value.assignees.flatMap((a): Option[] => (a.userId === null ? [] : [{ value: a.userId, label: a.userName ?? '' }])),
  set: (list: Option | Option[] | null) =>
    (step.value.assignees = [
      ...step.value.assignees.filter((a) => a.teamRoleId !== null),
      ...((list ?? []) as Option[]).map((p) => ({ teamRoleId: null, userId: Number(p.value), userName: p.label })),
    ]),
})

const programs = computed(() => [
  ...props.options.builtins.map((b) => ({ value: `b:${b.code}`, label: `${b.label}（內建）` })),
  ...props.options.endpoints
    .filter((e) => e.active || e.id === step.value.endpointId)
    .map((e) => ({ value: `e:${e.id}`, label: `${e.name}（外部${e.active ? '' : '，已停用'}）` })),
])
const program = computed({
  get: () => (step.value.endpointId !== null ? `e:${step.value.endpointId}` : step.value.handler ? `b:${step.value.handler}` : null),
  set: (v: string | null) => {
    const external = v?.startsWith('e:')
    step.value.endpointId = external ? Number(v!.slice(2)) : null
    step.value.handler = v && !external ? v.slice(2) : null
    if (!external) step.value.waitMode = 'IMMEDIATE'
  },
})

const description = computed(() => props.options.builtins.find((b) => b.code === step.value.handler)?.description)

const conditional = computed({
  get: () => !!step.value.condition,
  set: (on: boolean) => (step.value.condition = on && props.subjects.length ? { match: 'ALL', rules: [ruleFor(props.subjects[0]!)] } : null),
})
const CONDITIONS = [
  { value: false, label: '一律需要' },
  { value: true, label: '符合條件時才需要' },
]
const subject = (i: number) => subjectOf(step.value.condition!.rules[i]!, props.subjects) ?? null

function choose(i: number, s: Subject) {
  step.value.condition!.rules[i] = ruleFor(s, step.value.condition!.rules[i])
}
function removeRule(i: number) {
  step.value.condition!.rules.splice(i, 1)
  if (!step.value.condition!.rules.length) step.value.condition = null
}
</script>

<template>
  <div class="row q-col-gutter-sm">
    <q-input v-model="step.name" class="col-12 col-md-4" dense outlined label="關卡名稱" maxlength="100" autocomplete="off" />
    <template v-if="step.kind === 'MANUAL'">
      <q-select
        v-model="roles"
        class="col-12 col-md-4"
        dense
        outlined
        multiple
        emit-value
        map-options
        label="團隊角色"
        :options="options.teamRoles"
        option-value="id"
      />
      <remote-select v-model="people" class="col-12 col-md-4" dense hide-bottom-space multiple label="指定人員（選填）" :search="searchPeople" />
      <q-select v-model="step.mode" class="col-6 col-md-4" dense outlined emit-value map-options label="核准方式" :options="MODES" />
    </template>
    <template v-else>
      <q-select
        v-model="program"
        class="col-12 col-md-4"
        dense
        outlined
        emit-value
        map-options
        label="呼叫的程式"
        :options="programs"
      >
        <template #no-option>
          <q-item><q-item-section class="text-grey-8">目前沒有可以使用的程式</q-item-section></q-item>
        </template>
      </q-select>
      <q-select
        v-if="step.endpointId !== null"
        v-model="step.waitMode"
        class="col-6 col-md-4"
        dense
        outlined
        emit-value
        map-options
        label="等待方式"
        :options="WAITS"
      />
    </template>
    <q-input
      v-if="step.kind === 'MANUAL' || step.waitMode === 'CALLBACK'"
      v-model.number="step.dueDays"
      class="col-6 col-md-3"
      dense
      outlined
      type="number"
      min="1"
      max="365"
      suffix="天"
      :label="step.kind === 'MANUAL' ? '處理天數' : '最多等待'"
    />
    <q-select
      v-model="conditional"
      class="col-12 col-md-4"
      dense
      outlined
      emit-value
      map-options
      label="條件"
      :options="CONDITIONS"
      :disable="!subjects.length && !step.condition"
      :hint="subjects.length || step.condition ? undefined : '單據沒有可以判斷的屬性，前面也沒有程式關卡'"
    />
  </div>
  <p v-if="description" class="text-body2 text-grey-8 q-mt-sm q-mb-none">{{ description }}</p>
  <div v-if="step.condition" class="rules q-mt-sm">
    <q-option-group
      v-if="step.condition.rules.length > 1"
      v-model="step.condition.match"
      inline
      dense
      :options="MATCHES"
      class="q-mb-sm"
      :aria-label="`第 ${index + 1} 關的條件`"
    />
    <div v-for="(r, i) in step.condition.rules" :key="i" class="row q-col-gutter-sm items-center q-mb-xs">
      <q-select
        class="col-12 col-md-4"
        dense
        outlined
        label="項目"
        :model-value="subject(i)"
        :options="subjects"
        :error="!subject(i)"
        error-message="前面沒有對應的程式關卡，或屬性已不存在"
        hide-bottom-space
        @update:model-value="choose(i, $event)"
      />
      <template v-if="subject(i) && subject(i)!.kind !== 'none'">
        <q-select
          v-model="r.operator"
          class="col-5 col-md-3"
          dense
          outlined
          emit-value
          map-options
          label="比較"
          :options="operatorsOf(subject(i)!)"
        />
        <template v-if="needsValue(r.operator)">
          <q-select
            v-if="subject(i)!.kind === 'choice'"
            v-model="r.value"
            class="col"
            dense
            outlined
            emit-value
            map-options
            label="內容"
            :options="subject(i)!.choices"
          />
          <q-input
            v-else
            v-model="r.value"
            class="col"
            dense
            outlined
            stack-label
            label="內容"
            maxlength="500"
            autocomplete="off"
            :type="subject(i)!.kind === 'date' ? 'date' : 'text'"
            :inputmode="subject(i)!.kind === 'number' ? 'decimal' : undefined"
          />
        </template>
      </template>
      <div class="col-auto">
        <q-btn flat dense round icon="close" :aria-label="`移除第 ${index + 1} 關的第 ${i + 1} 個條件`" @click="removeRule(i)" />
      </div>
    </div>
    <q-btn
      v-if="subjects.length && step.condition.rules.length < 20"
      flat
      dense
      no-caps
      color="primary"
      icon="add"
      label="增加條件"
      @click="step.condition.rules.push(ruleFor(subjects[0]!))"
    />
  </div>
</template>

<style scoped>
.rules {
  border-left: 3px solid rgba(0, 0, 0, 0.12);
  padding-left: 12px;
}
</style>
