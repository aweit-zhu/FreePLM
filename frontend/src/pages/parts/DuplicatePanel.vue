<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { Option, PartDuplicates } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { searchPeople } from '@/pages/products/kinds'
import { useAuthStore } from '@/stores/auth'
import { formatTime } from '@/utils/audit'
import { fieldErrors } from '@/utils/form'
import { notifyError, notifySuccess } from '@/utils/notify'

const props = defineProps<{ partId: number; canEdit: boolean }>()
const auth = useAuthStore()
const path = `/parts/${props.partId}/duplicates`
const data = ref<PartDuplicates | null>(null)
const reason = ref('')
const waiving = ref(false)
const person = ref<Option | null>(null)
const waiverReason = ref('')
const errors = ref<Record<string, string>>({})
const busy = ref(false)

const unexplained = computed(() => data.value?.matches.filter((m) => m.part.kind === 'SIMILAR' && !m.waivers.length) ?? [])

async function run(action: () => Promise<PartDuplicates>, message: string): Promise<boolean> {
  busy.value = true
  errors.value = {}
  try {
    data.value = await action()
    notifySuccess(message)
    return true
  } catch (e) {
    errors.value = fieldErrors(e)
    return false
  } finally {
    busy.value = false
  }
}

async function explain() {
  const body = { partIds: unexplained.value.map((m) => m.part.id), reason: reason.value }
  if (await run(() => api.put<PartDuplicates>(`${path}/reason`, body), '已儲存理由')) reason.value = ''
}

function openWaive() {
  person.value = null
  waiverReason.value = ''
  errors.value = {}
  waiving.value = true
}

async function waive() {
  const body = { userId: person.value?.value, reason: waiverReason.value }
  if (await run(() => api.post<PartDuplicates>(`${path}/waivers`, body), `已放行給${person.value?.label}`)) waiving.value = false
}

onMounted(async () => {
  try {
    data.value = await api.get<PartDuplicates>(path)
  } catch (e) {
    notifyError(e)
  }
})
</script>

<template>
  <template v-if="data">
    <p class="text-body2 text-grey-8">比對未停用零件的名稱、規格與製造商料號，忽略大小寫、全形半形、空白與連字號。</p>
    <p v-if="!data.matches.length">沒有相同或相似的零件。</p>
    <q-markup-table v-else flat bordered wrap-cells>
      <thead>
        <tr>
          <th class="text-left">料號</th>
          <th class="text-left">名稱與規格</th>
          <th class="text-left">分類</th>
          <th class="text-left">比對結果</th>
          <th class="text-left">理由</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="m in data.matches" :key="m.part.id">
          <td><router-link :to="`/parts/${m.part.id}`">{{ m.part.partNumber }}</router-link></td>
          <td>
            {{ m.part.name }}
            <div class="text-caption text-grey-8">{{ m.part.specification }}</div>
          </td>
          <td>{{ m.part.categoryName }}</td>
          <td>
            <q-badge
              :color="m.part.kind === 'EXACT' ? 'negative' : 'orange-9'"
              :label="m.part.sharedMpn ? '製造商料號相同' : m.part.kind === 'EXACT' ? '完全相同' : '相似'"
            />
            <div v-if="m.part.sharedMpn" class="text-caption">{{ m.part.sharedMpn }}</div>
          </td>
          <td>
            <div v-for="w in m.waivers" :key="w.createdAt">
              {{ w.reason }}
              <div class="text-caption text-grey-8">
                {{ w.kind === 'EXACT' ? '放行者' : '填寫者' }} {{ w.createdByName }}，{{ formatTime(w.createdAt) }}
              </div>
            </div>
            <span v-if="!m.waivers.length" class="text-grey-8">尚未填寫</span>
          </td>
        </tr>
      </tbody>
    </q-markup-table>

    <q-form v-if="canEdit && unexplained.length" class="q-mt-md" @submit="explain">
      <q-input
        v-model="reason"
        outlined
        type="textarea"
        rows="2"
        maxlength="500"
        :label="`為什麼不能沿用相似零件（套用到尚未填寫的 ${unexplained.length} 筆）`"
        hint="送簽前必填，簽核人會看到"
        :error="!!errors.reason"
        :error-message="errors.reason"
      />
      <q-btn class="q-mt-sm" color="primary" type="submit" label="儲存理由" :loading="busy" :disable="!reason.trim()" />
    </q-form>

    <template v-if="data.pending.length || auth.can('part.waive_duplicate')">
      <h2 class="text-subtitle1 text-weight-medium q-mt-lg q-mb-sm">重複料號放行</h2>
      <p class="text-body2 text-grey-8">允許指定的人另外建立一個與本零件完全相同的零件，或在另一個零件使用相同的製造商料號，只能使用一次。</p>
      <ul v-if="data.pending.length">
        <li v-for="p in data.pending" :key="p.id">
          {{ p.grantedToName }}可以建立，尚未使用。原因：{{ p.reason }}（{{ p.approvedByName }}，{{ formatTime(p.createdAt) }}）
        </li>
      </ul>
      <q-btn v-if="auth.can('part.waive_duplicate')" outline color="primary" label="放行重複料號" @click="openWaive" />
    </template>

    <q-dialog v-model="waiving" persistent>
      <q-card style="width: 460px">
        <q-form @submit="waive">
          <q-card-section><h2 class="text-h6 q-my-none">放行重複料號</h2></q-card-section>
          <q-card-section class="q-gutter-y-sm q-pt-none">
            <remote-select v-model="person" label="可以建立的人" :search="searchPeople" :error="errors.userId" />
            <q-input v-model="waiverReason" outlined type="textarea" rows="3" maxlength="500" label="原因" />
          </q-card-section>
          <q-card-actions align="right">
            <q-btn v-close-popup flat label="取消" />
            <q-btn color="primary" type="submit" label="放行" :loading="busy" :disable="!person || !waiverReason.trim()" />
          </q-card-actions>
        </q-form>
      </q-card>
    </q-dialog>
  </template>
</template>
