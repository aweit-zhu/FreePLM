<script setup lang="ts">
import { useQuasar } from 'quasar'
import { onMounted, ref } from 'vue'
import { api } from '@/api/client'
import type { Option, Ref } from '@/api/types'
import RemoteSelect from '@/components/RemoteSelect.vue'
import { searchDedicated } from '@/pages/parts/parts'
import { fieldErrors } from '@/utils/form'
import { notifyError, notifySuccess } from '@/utils/notify'

/** 產品的成品料號，由研發主管指定。 */
const props = defineProps<{ productId: number }>()
const $q = useQuasar()
const path = `/products/${props.productId}/items`
const data = ref<{ items: Ref[]; canManage: boolean } | null>(null)
const part = ref<Option | null>(null)
const errors = ref<Record<string, string>>({})
const busy = ref(false)
const search = searchDedicated(props.productId)

async function load() {
  try {
    data.value = await api.get(path)
  } catch (e) {
    notifyError(e)
  }
}

async function add() {
  busy.value = true
  errors.value = {}
  try {
    await api.post(path, { partId: part.value?.value })
    notifySuccess('已指定成品料號')
    part.value = null
    await load()
  } catch (e) {
    errors.value = fieldErrors(e)
  } finally {
    busy.value = false
  }
}

function remove(item: Ref) {
  $q.dialog({
    title: '移除成品料號',
    message: `${item.code} 不再是這個產品的成品，零件本身不受影響。`,
    cancel: { flat: true, label: '取消' },
    ok: { label: '移除', color: 'primary' },
  }).onOk(async () => {
    try {
      await api.delete(`${path}/${item.id}`)
      notifySuccess('已移除')
      await load()
    } catch (e) {
      notifyError(e)
    }
  })
}

onMounted(load)
</script>

<template>
  <template v-if="data">
    <p class="text-body2 text-grey-8">成品料號須為這個產品的專用零件，一個料號只能是一個產品的成品。</p>
    <q-form v-if="data.canManage" class="row q-col-gutter-sm items-start" @submit="add">
      <remote-select v-model="part" class="col-12 col-sm-6" label="專用零件" :search="search" :error="errors.partId" />
      <div class="col-auto">
        <q-btn color="primary" type="submit" label="指定為成品" :loading="busy" :disable="!part" class="q-mt-sm" />
      </div>
    </q-form>
    <q-list v-if="data.items.length" bordered separator>
      <q-item v-for="i in data.items" :key="i.id">
        <q-item-section>
          <router-link :to="`/parts/${i.id}`">{{ i.code }} {{ i.name }}</router-link>
        </q-item-section>
        <q-item-section v-if="data.canManage" side>
          <q-btn flat dense color="primary" label="移除" :aria-label="`移除 ${i.code}`" @click="remove(i)" />
        </q-item-section>
      </q-item>
    </q-list>
    <p v-else>還沒有指定成品料號。</p>
  </template>
</template>
