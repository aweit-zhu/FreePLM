<script setup lang="ts">
import { type QTableColumn, useQuasar } from 'quasar'
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api } from '@/api/client'
import type { AdvancedRow, Page, SavedSearch, SavedSearchSummary, SearchKind, SearchOptions } from '@/api/types'
import ExportButton from '@/components/ExportButton.vue'
import PageHeader from '@/components/PageHeader.vue'
import StateBadge from '@/pages/parts/StateBadge.vue'
import { fieldErrors } from '@/utils/form'
import { notifyError, notifySuccess } from '@/utils/notify'
import RuleRow from './RuleRow.vue'
import SaveSearchDialog from './SaveSearchDialog.vue'
import { type SearchDraft, blankDraft, blankRule, fromSaved, fromUrl, keepUsable, toRequest, toUrl } from './advanced'
import { SEARCH_KINDS, linkTo } from './search'

const PATH = '/search/advanced'
const $q = useQuasar()
const route = useRoute()
const router = useRouter()

const draft = ref<SearchDraft>(blankDraft())
const options = ref<SearchOptions>({ fields: [], formTypes: [] })
const errors = ref<Record<string, string>>({})
const list = ref<SavedSearchSummary[]>([])
const saved = ref<SavedSearch | null>(null)
const saving = ref<'new' | 'update' | null>(null)

/** 已執行的條件與結果；修改條件後，表格仍顯示上次執行的內容。 */
const ran = ref<{ draft: SearchDraft; options: SearchOptions } | null>(null)
const rows = ref<AdvancedRow[]>([])
const loading = ref(false)
const pagination = ref({ page: 1, rowsPerPage: 20, rowsNumber: 0, sortBy: 'code' as string | null, descending: false })

const kindOptions = Object.entries(SEARCH_KINDS).map(([value, { label }]) => ({ value, label }))
const formTypeOptions = computed(() => options.value.formTypes.map((t) => ({ value: Number(t.value), label: t.label })))
const columnOptions = computed(() =>
  options.value.fields.filter((f) => f.key !== 'code' && f.key !== 'name').map((f) => ({ value: f.key, label: columnLabel(f.label) })),
)
/** 結果只顯示資料本身的分類，不需要條件的說明。 */
const columnLabel = (label: string) => label.replace('（含下層）', '')
const versioned = (type: SearchKind) => type === 'PART' || type === 'BOM' || type === 'DOCUMENT'
const attributes = computed(() => options.value.fields.filter((f) => f.key.startsWith('a:')))
const mine = computed(() => list.value.filter((s) => s.mine))
const others = computed(() => list.value.filter((s) => !s.mine))
const changed = computed(() => {
  if (!saved.value) return false
  return JSON.stringify(toRequest(draft.value)) !== JSON.stringify(toRequest(fromSaved(saved.value)))
})

const columns = computed<QTableColumn<AdvancedRow>[]>(() => {
  if (!ran.value) return []
  const { draft: d, options: o } = ran.value
  const label = (key: string) => o.fields.find((f) => f.key === key)?.label ?? ''
  const extra = d.columns.flatMap((key): QTableColumn<AdvancedRow>[] => {
    const f = o.fields.find((x) => x.key === key)
    if (!f) return []
    return [{
      name: key, label: columnLabel(f.label), field: (r: AdvancedRow) => r.values[key] ?? '—', sortable: true,
      align: f.type === 'NUMBER' ? 'right' : 'left', style: 'white-space: normal; min-width: 90px',
    }]
  })
  const base: QTableColumn<AdvancedRow>[] = [
    { name: 'code', label: label('code'), field: 'code', align: 'left', sortable: true },
    { name: 'name', label: label('name'), field: 'name', align: 'left', sortable: true, style: 'white-space: normal; min-width: 180px' },
  ]
  if (!versioned(d.type)) return [...base, ...extra]
  // 版次欄已包含狀態
  return [...base, { name: 'version', label: '版次', field: 'version', align: 'left' }, ...extra.filter((c) => c.name !== 'state')]
})

const loadOptions = (d: SearchDraft) =>
  api.get<SearchOptions>('/search/fields', { type: d.type, formTypeId: d.formTypeId })

async function loadList() {
  try {
    list.value = await api.get<SavedSearchSummary[]>('/search/saved')
  } catch (e) {
    notifyError(e)
  }
}

const copy = (d: SearchDraft) => JSON.parse(JSON.stringify(d)) as SearchDraft

let latest = 0

/** 依網址載入條件並執行。 */
async function open() {
  if (route.path !== PATH) return
  const request = ++latest
  const id = Number(route.query.saved) || null
  errors.value = {}
  loading.value = true
  try {
    const found = !id ? null : saved.value?.id === id ? saved.value : await api.get<SavedSearch>(`/search/saved/${id}`)
    if (request !== latest) return
    saved.value = found
    const next = fromUrl(route.query) ?? (found ? fromSaved(found) : null)
    const target = next ?? blankDraft()
    const loaded = await loadOptions(target)
    if (request !== latest) return
    options.value = loaded
    draft.value = copy(target)
    if (!target.rules.length) draft.value.rules.push(blankRule())
    if (next) await run(next, loaded, request)
    else ran.value = null
  } catch (e) {
    if (request === latest) fail(e)
  } finally {
    if (request === latest) loading.value = false
  }
}

async function run(d: SearchDraft, o: SearchOptions, request: number) {
  const page = Math.max(1, Math.floor(Number(route.query.page)) || 1)
  const result = await api.post<Page<AdvancedRow>>(`/search/advanced?page=${page}&size=${pagination.value.rowsPerPage}`, toRequest(d))
  if (request !== latest) return
  ran.value = { draft: copy(d), options: o }
  rows.value = result.items
  pagination.value = {
    page: result.page, rowsPerPage: result.size, rowsNumber: result.total, sortBy: d.sort ?? 'code', descending: d.descending,
  }
}

function fail(e: unknown) {
  ran.value = null
  errors.value = fieldErrors(e)
}

/** 更新網址後由 open 執行；網址沒有改變時重新查詢。 */
async function go(d: SearchDraft, page = 1) {
  const target = { path: PATH, query: toUrl(d, saved.value?.id ?? null, page) }
  if (router.resolve(target).fullPath === route.fullPath) await open()
  else await router.push(target)
}

function request({ pagination: p }: { pagination: { page: number; rowsPerPage: number; sortBy?: string | null; descending: boolean } }) {
  const d = ran.value!.draft
  const sort = p.sortBy ?? null
  const resorted = sort !== (d.sort ?? 'code') || p.descending !== d.descending
  const resized = p.rowsPerPage !== pagination.value.rowsPerPage
  pagination.value.rowsPerPage = p.rowsPerPage
  void go({ ...d, sort, descending: p.descending }, resorted || resized ? 1 : p.page)
}

async function changeKind(type: SearchKind) {
  draft.value = blankDraft(type)
  await reloadOptions()
}

async function changeFormType(id: number | null) {
  const before = options.value.fields
  draft.value.formTypeId = id
  if (await reloadOptions()) keepUsable(draft.value, before, options.value.fields)
}

async function reloadOptions() {
  const mark = ++latest
  loading.value = false
  errors.value = {}
  try {
    const loaded = await loadOptions(draft.value)
    if (mark !== latest) return false
    options.value = loaded
    return true
  } catch (e) {
    notifyError(e)
    return false
  }
}

function removeRule(i: number) {
  draft.value.rules.splice(i, 1)
  if (!draft.value.rules.length) draft.value.rules.push(blankRule())
  errors.value = {}
}

/** 回到沒有條件的畫面；網址沒有改變時只重設輸入的內容。 */
const clear = () => (route.fullPath === PATH ? open() : router.push(PATH))

/** 錯誤的順序以送出的條件為準，不含空白的列。 */
const ruleError = (i: number) =>
  draft.value.rules[i]?.field ? errors.value[`rules[${draft.value.rules.slice(0, i).filter((r) => r.field).length}]`] : undefined

async function onSaved(s: SavedSearch) {
  saving.value = null
  saved.value = s
  void loadList()
  await router.push({ path: PATH, query: { saved: String(s.id) } })
}

function remove() {
  const s = saved.value!
  $q.dialog({
    title: '刪除搜尋',
    message: s.shared ? `「${s.name}」已分享給其他人，刪除後所有人都不能再使用。` : `刪除「${s.name}」？`,
    cancel: '取消',
    ok: { label: '刪除', color: 'negative' },
  }).onOk(async () => {
    try {
      await api.delete(`/search/saved/${s.id}`)
      notifySuccess('已刪除')
      void loadList()
      await router.push(PATH)
    } catch (e) {
      notifyError(e)
    }
  })
}

watch(() => route.fullPath, open, { immediate: true })
onMounted(loadList)
</script>

<template>
  <page-header title="進階搜尋" caption="選擇資料種類，再以多個條件篩選。可以儲存常用的條件，並分享給其他人。">
    <q-btn-dropdown outline color="primary" icon="bookmarks" label="儲存的搜尋" no-caps>
      <q-list style="min-width: 280px; max-width: 90vw">
        <q-item v-if="!list.length">
          <q-item-section class="text-grey-8">還沒有儲存的搜尋。設定條件後按「儲存」，之後就能從這裡開啟。</q-item-section>
        </q-item>
        <template v-for="group in [{ label: '我的搜尋', items: mine }, { label: '其他人分享的搜尋', items: others }]" :key="group.label">
          <q-item-label v-if="group.items.length" header>{{ group.label }}</q-item-label>
          <q-item
            v-for="s in group.items"
            :key="s.id"
            v-close-popup
            clickable
            :active="s.id === saved?.id"
            :to="{ path: PATH, query: { saved: String(s.id) } }"
          >
            <q-item-section>
              <q-item-label>{{ s.name }}</q-item-label>
              <q-item-label caption>
                {{ SEARCH_KINDS[s.type].label }}{{ s.mine ? (s.shared ? '・已分享' : '') : `・${s.ownerName}` }}
              </q-item-label>
            </q-item-section>
          </q-item>
        </template>
      </q-list>
    </q-btn-dropdown>
  </page-header>

  <q-card flat bordered class="q-mb-md">
    <q-card-section v-if="saved" class="row items-center q-gutter-x-sm q-pb-none">
      <h2 class="text-subtitle1 text-weight-medium q-my-none">{{ saved.name }}</h2>
      <q-badge v-if="saved.shared" outline color="primary" :label="saved.mine ? '已分享' : `${saved.ownerName} 分享`" />
      <span v-if="changed" class="text-caption text-orange-10">條件已修改，尚未儲存</span>
    </q-card-section>
    <q-form @submit="go(draft)">
      <q-card-section class="row q-col-gutter-sm items-center">
        <q-select
          class="col-12 col-sm-4 col-md-3"
          dense
          outlined
          emit-value
          map-options
          label="資料種類"
          :model-value="draft.type"
          :options="kindOptions"
          @update:model-value="changeKind"
        />
        <q-select
          v-if="draft.type === 'FORM'"
          class="col-12 col-sm-5 col-md-4"
          dense
          outlined
          clearable
          emit-value
          map-options
          label="單據類型"
          :model-value="draft.formTypeId"
          :options="formTypeOptions"
          @update:model-value="changeFormType"
        />
        <q-toggle v-if="versioned(draft.type)" v-model="draft.includeOld" class="col-auto" label="包含舊版次" />
        <div v-if="draft.type === 'FORM' && !attributes.length" class="col-12 text-caption text-grey-8">
          <template v-if="!draft.formTypeId">選擇單據類型後，該類型設為「可搜尋」的屬性也能作為條件。</template>
          <template v-else>
            這個類型沒有設為「可搜尋」的屬性，因此只能使用下列共用欄位。需要時，請管理員到「系統設定 → 單據類型」勾選屬性的「可搜尋」並發布。
          </template>
        </div>
      </q-card-section>
      <q-separator />
      <q-card-section class="q-gutter-y-sm">
        <div class="row items-center q-gutter-x-md">
          <span class="text-weight-medium">條件</span>
          <q-option-group
            v-model="draft.match"
            inline
            dense
            :options="[
              { value: 'ALL', label: '全部符合' },
              { value: 'ANY', label: '符合任一個' },
            ]"
          />
        </div>
        <div v-for="(_, i) in draft.rules" :key="i">
          <rule-row v-model="draft.rules[i]!" :fields="options.fields" :index="i" :error="ruleError(i)" @remove="removeRule(i)" />
        </div>
        <q-btn
          v-if="draft.rules.length < 20"
          flat
          dense
          no-caps
          color="primary"
          icon="add"
          label="增加條件"
          @click="draft.rules.push(blankRule())"
        />
      </q-card-section>
      <q-card-section class="q-pt-none">
        <q-select
          v-model="draft.columns"
          dense
          outlined
          multiple
          use-chips
          emit-value
          map-options
          max-values="10"
          label="結果另外顯示的欄位（最多 10 個）"
          :options="columnOptions"
        />
      </q-card-section>
      <q-card-actions class="q-px-md q-pb-md q-gutter-sm">
        <q-btn color="primary" icon="search" type="submit" label="搜尋" :loading="loading" />
        <q-btn v-if="saved?.mine" outline color="primary" label="更新搜尋" @click="saving = 'update'" />
        <q-btn outline color="primary" :label="saved ? '另存新搜尋' : '儲存'" @click="saving = 'new'" />
        <q-btn v-if="saved?.mine" flat color="negative" label="刪除" @click="remove" />
        <q-space />
        <q-btn flat label="全部清除" @click="clear" />
      </q-card-actions>
    </q-form>
  </q-card>

  <q-card v-if="ran" flat bordered>
    <div class="row items-center q-px-md q-pt-md">
      <div class="col text-grey-8" role="status">找到 {{ pagination.rowsNumber }} 筆{{ SEARCH_KINDS[ran.draft.type].label }}</div>
      <export-button
        path="/search/advanced/export"
        :body="toRequest(ran.draft)"
        :name="`${SEARCH_KINDS[ran.draft.type].label}搜尋結果`"
        :disable="!rows.length"
      />
    </div>
    <q-table
      v-model:pagination="pagination"
      flat
      binary-state-sort
      :rows="rows"
      :columns="columns"
      :row-key="(r: AdvancedRow) => `${r.id}-${r.revisionId}`"
      :loading="loading"
      :rows-per-page-options="[20, 50, 100]"
      @request="request"
    >
      <template #no-data>
        <div class="q-pa-sm">
          <p class="text-weight-medium q-mb-sm">沒有符合條件的資料。</p>
          <ul class="q-my-none text-grey-8">
            <li v-if="ran.draft.match === 'ALL' && ran.draft.rules.length > 1">條件必須全部符合，可以減少條件或改為「符合任一個」</li>
            <li v-if="versioned(ran.draft.type) && !ran.draft.includeOld">勾選「包含舊版次」，尋找改版前的內容</li>
            <li v-if="versioned(ran.draft.type)">出庫中尚未入庫的修改不會出現在結果中</li>
            <li v-if="!ran.draft.rules.length">目前沒有這類資料</li>
          </ul>
        </div>
      </template>
      <template #body-cell-code="{ row }">
        <q-td><router-link :to="linkTo({ ...row, type: ran.draft.type, objectId: row.id })">{{ row.code }}</router-link></q-td>
      </template>
      <template #body-cell-version="{ row }">
        <q-td>{{ row.version }} <state-badge v-if="row.state" class="q-ml-xs" :state="row.state" /></q-td>
      </template>
    </q-table>
  </q-card>

  <save-search-dialog
    v-if="saving"
    :query="toRequest(draft)"
    :saved="saving === 'update' ? saved : null"
    @close="saving = null"
    @saved="onSaved"
    @invalid="((errors = $event), (saving = null))"
  />
</template>
