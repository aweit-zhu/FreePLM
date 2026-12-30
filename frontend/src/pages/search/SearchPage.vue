<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api } from '@/api/client'
import type { SearchHit, SearchResult } from '@/api/types'
import PageHeader from '@/components/PageHeader.vue'
import StateBadge from '@/pages/parts/StateBadge.vue'
import { MPN_STATUSES } from '@/pages/suppliers/suppliers'
import { notifyError } from '@/utils/notify'
import { SEARCH_KINDS, type SearchState, fromQuery, linkTo, toQuery } from './search'

const SIZE = 20
const route = useRoute()
const router = useRouter()
const state = computed(() => fromQuery(route.query))
const result = ref<SearchResult | null>(null)
const loading = ref(false)
const pages = computed(() => Math.ceil((result.value?.total ?? 0) / SIZE))
const kindOptions = Object.entries(SEARCH_KINDS).map(([value, { label }]) => ({ value, label }))

/** 變更條件時回到第一頁。 */
const change = (part: Partial<SearchState>) => router.push({ path: '/search', query: toQuery({ ...state.value, page: 1, ...part }) })

const mpnsOf = (h: SearchHit) => (h.type === 'PART' ? result.value!.mpns.filter((m) => m.partId === h.objectId) : [])
/** 內容就是製造商料號時，由下方含狀態的那一行顯示。 */
const showContent = (h: SearchHit) => !!h.content && !mpnsOf(h).some((m) => h.content.includes(m.mpn))

let latest = 0
watch(
  () => JSON.stringify(state.value),
  async () => {
    // 離開結果頁時網址會先改變，不需要再查詢
    if (route.path !== '/search') return
    const request = ++latest
    const { q, ...filter } = state.value
    if (!q) {
      result.value = null
      return
    }
    loading.value = true
    try {
      const found = await api.get<SearchResult>('/search', { q, ...filter, size: SIZE })
      if (request === latest) result.value = found
    } catch (e) {
      if (request === latest) result.value = null
      notifyError(e)
    } finally {
      if (request === latest) loading.value = false
    }
  },
  { immediate: true },
)
</script>

<template>
  <page-header title="搜尋" caption="多個關鍵字以空白分開，必須全部符合。大小寫、全形半形與連字號不影響結果。">
    <q-btn flat color="primary" icon="manage_search" label="進階搜尋" to="/search/advanced" />
  </page-header>
  <q-card flat bordered>
    <div class="row q-col-gutter-sm q-pa-md items-center">
      <q-select
        class="col-12 col-sm-4 col-md-3"
        dense
        outlined
        clearable
        emit-value
        map-options
        label="資料種類"
        :model-value="state.type"
        :options="kindOptions"
        @update:model-value="change({ type: $event })"
      />
      <q-toggle
        class="col-auto"
        label="包含舊版次"
        :model-value="state.includeOld"
        @update:model-value="change({ includeOld: $event })"
      />
      <div class="col text-right text-grey-8" role="status">
        <template v-if="result?.limited">符合的資料過多，只列出前 {{ result.total }} 筆，請加長關鍵字</template>
        <template v-else-if="result?.total">找到 {{ result.total }} 筆</template>
      </div>
    </div>
    <q-linear-progress v-if="loading" indeterminate />
    <q-separator />
    <p v-if="!state.q" class="q-pa-lg q-mb-none text-grey-8">在上方的搜尋框輸入編號、名稱、規格或製造商料號。</p>
    <div v-else-if="result && !result.total" class="q-pa-lg">
      <p class="text-weight-medium q-mb-sm">找不到符合「{{ state.q }}」的資料。</p>
      <ul class="q-my-none text-grey-8">
        <li>減少關鍵字，或只輸入編號的一部分</li>
        <li v-if="state.type">改為搜尋全部資料種類</li>
        <li v-if="!state.includeOld">勾選「包含舊版次」，尋找改版前的名稱或規格</li>
        <li>出庫中尚未入庫的修改不會出現在結果中</li>
      </ul>
    </div>
    <q-list v-else-if="result" separator>
      <q-item v-for="h in result.items" :key="`${h.type}-${h.objectId}-${h.revisionId}`" clickable :to="linkTo(h)">
        <q-item-section>
          <q-item-label class="row items-center q-gutter-x-sm">
            <q-badge outline :color="SEARCH_KINDS[h.type].color" :label="SEARCH_KINDS[h.type].label" />
            <span class="text-weight-medium text-primary">{{ h.code }}</span>
            <span>{{ h.title }}</span>
          </q-item-label>
          <q-item-label v-if="showContent(h)" caption lines="2">{{ h.content }}</q-item-label>
          <q-item-label v-for="m in mpnsOf(h)" :key="`${m.manufacturer} ${m.mpn}`" caption>
            製造商料號 {{ m.manufacturer }} {{ m.mpn }}
            <q-badge class="q-ml-xs" :color="MPN_STATUSES[m.status].color" :label="MPN_STATUSES[m.status].label" />
          </q-item-label>
        </q-item-section>
        <q-item-section v-if="h.version || h.state" side>
          <div>{{ h.version }} <state-badge v-if="h.state" class="q-ml-xs" :state="h.state" /></div>
        </q-item-section>
      </q-item>
    </q-list>
    <div v-if="pages > 1" class="row justify-center q-pa-md">
      <q-pagination
        :model-value="state.page"
        :max="pages"
        :max-pages="7"
        direction-links
        boundary-numbers
        @update:model-value="change({ page: $event })"
      />
    </div>
  </q-card>
</template>
