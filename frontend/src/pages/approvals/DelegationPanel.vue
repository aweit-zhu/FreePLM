<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { api } from '@/api/client'
import type { Delegations, Option } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { searchPeople } from '@/pages/products/kinds'
import { fieldErrors } from '@/utils/form'
import { notifyError, notifySuccess } from '@/utils/notify'

const data = ref<Delegations | null>(null)
const form = reactive({ person: null as Option | null, startDate: '', endDate: '' })
const errors = ref<Record<string, string>>({})
const busy = ref(false)
const complete = computed(() => form.person && form.startDate && form.endDate)

async function add() {
  busy.value = true
  errors.value = {}
  try {
    data.value = await api.post<Delegations>('/approval-delegations', {
      delegateId: form.person!.value,
      startDate: form.startDate,
      endDate: form.endDate,
    })
    Object.assign(form, { person: null, startDate: '', endDate: '' })
    notifySuccess('已設定代理人')
  } catch (e) {
    errors.value = fieldErrors(e)
  } finally {
    busy.value = false
  }
}

async function remove(id: number) {
  try {
    data.value = await api.delete<Delegations>(`/approval-delegations/${id}`)
    notifySuccess('已移除代理人')
  } catch (e) {
    notifyError(e)
  }
}

onMounted(async () => {
  try {
    data.value = await api.get<Delegations>('/approval-delegations')
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <h2 class="text-subtitle1 text-weight-medium q-mt-none q-mb-xs">我的代理人</h2>
  <p class="text-body2 text-grey-8">期間內，代理人可以替你簽核，你自己也仍然可以處理。代理人不能再轉給其他人，也不能簽核自己申請的單據。</p>
  <template v-if="data">
    <q-list v-if="data.mine.length" bordered separator class="q-mb-md">
      <q-item v-for="d in data.mine" :key="d.id">
        <q-item-section>
          <q-item-label>{{ d.delegateName }}</q-item-label>
          <q-item-label caption>{{ d.startDate }} 至 {{ d.endDate }}</q-item-label>
        </q-item-section>
        <q-item-section side>
          <q-btn flat dense color="negative" label="移除" :aria-label="`移除代理人 ${d.delegateName}`" @click="remove(d.id)" />
        </q-item-section>
      </q-item>
    </q-list>
    <q-form class="row q-col-gutter-sm items-start" @submit="add">
      <remote-select v-model="form.person" class="col-12 col-sm-4" label="代理人" :search="searchPeople" :error="errors.delegateId" />
      <q-input
        v-model="form.startDate"
        class="col-6 col-sm-3"
        outlined
        stack-label
        type="date"
        label="開始日期"
        :error="!!errors.startDate"
        :error-message="errors.startDate"
      />
      <q-input
        v-model="form.endDate"
        class="col-6 col-sm-3"
        outlined
        stack-label
        type="date"
        label="結束日期"
        :error="!!errors.endDate"
        :error-message="errors.endDate"
      />
      <div class="col-12 col-sm-2">
        <q-btn color="primary" type="submit" label="新增" class="q-mt-sm" :loading="busy" :disable="!complete" />
      </div>
    </q-form>
    <template v-if="data.forMe.length">
      <h2 class="text-subtitle1 text-weight-medium q-mt-md q-mb-xs">由我代理</h2>
      <q-list bordered separator>
        <q-item v-for="d in data.forMe" :key="d.id">
          <q-item-section>
            <q-item-label>{{ d.delegatorName }}</q-item-label>
            <q-item-label caption>{{ d.startDate }} 至 {{ d.endDate }}</q-item-label>
          </q-item-section>
        </q-item>
      </q-list>
    </template>
  </template>
</template>
