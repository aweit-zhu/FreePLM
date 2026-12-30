<script setup lang="ts">
import type { QTableColumn } from 'quasar'
import { computed, ref } from 'vue'
import { ApiError, api } from '@/api/client'
import type { BomImportPreview, ImportIssue, ImportPreview } from '@/api/types'
import { saveBlob } from '@/utils/files'
import { notifyError, notifySuccess } from '@/utils/notify'
import ComparisonView from './ComparisonView.vue'

/** 匯入精靈：下載範本、預檢、確認。預檢不會變更資料，有任何錯誤時不能匯入。 */
const props = defineProps<{ kind: 'PART' | 'BOM'; path: string }>()
const emit = defineEmits<{ close: []; done: [] }>()
const TEXTS = {
  PART: {
    title: '匯入零件',
    template: '/parts/import/template',
    file: '零件匯入範本.xlsx',
    rule: '一次最多 5,000 列。匯入後為在庫的草稿 A.1，不會覆寫既有零件。',
  },
  BOM: {
    title: '匯入 BOM 明細',
    template: '/boms/import/template',
    file: 'BOM匯入範本.xlsx',
    rule: '檔案內容會取代目前全部的明細與替代料；說明與基準數量不變。入庫前其他人看不到。',
  },
} as const
const text = TEXTS[props.kind]

const file = ref<File | null>(null)
const preview = ref<ImportPreview | null>(null)
const bom = ref<BomImportPreview | null>(null)
const failure = ref('')
const checking = ref(false)
const saving = ref(false)
const ready = computed(() => !!preview.value && !preview.value.errors.length)
const issues = computed(() => [...(preview.value?.errors ?? []), ...(preview.value?.warnings ?? [])])

const columns: QTableColumn<ImportIssue>[] = [
  { name: 'kind', label: '結果', field: 'blocking', align: 'left' },
  { name: 'row', label: '列號', field: 'row', align: 'right', sortable: true },
  { name: 'field', label: '欄位', field: 'field', align: 'left', sortable: true },
  { name: 'message', label: '原因', field: 'message', align: 'left', style: 'white-space: normal; min-width: 220px' },
]

async function template() {
  try {
    saveBlob(await api.blob(text.template), text.file)
  } catch (e) {
    notifyError(e)
  }
}

/** 選擇檔案後立即預檢。完成後清空選擇，修正同一個檔案後可以再次選取。 */
async function check(selected: File | null) {
  if (!selected) return
  preview.value = null
  bom.value = null
  failure.value = ''
  checking.value = true
  try {
    if (props.kind === 'BOM') {
      bom.value = await api.upload<BomImportPreview>(props.path, selected)
      preview.value = bom.value.file
    } else {
      preview.value = await api.upload<ImportPreview>(props.path, selected)
    }
  } catch (e) {
    failure.value = e instanceof Error ? e.message : '系統發生錯誤，請稍後再試'
  } finally {
    checking.value = false
    file.value = null
  }
}

async function confirm() {
  const p = preview.value!
  saving.value = true
  try {
    await api.post(`${props.path}/${p.batchId}/confirm${bom.value ? `?version=${bom.value.version}` : ''}`)
    notifySuccess(props.kind === 'PART' ? `已建立 ${p.total} 個草稿零件` : '已匯入明細，入庫後其他人才看得到')
    emit('done')
    emit('close')
  } catch (e) {
    // 資料已變動，須重新預檢
    preview.value = null
    bom.value = null
    failure.value = e instanceof ApiError && e.code === 'stale_version' ? '預檢後 BOM 的內容又有修改，請重新選擇檔案預檢' : (e as Error).message
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <q-dialog :model-value="true" persistent @hide="emit('close')">
    <q-card style="width: 860px; max-width: 95vw">
      <q-card-section>
        <h2 class="text-h6 q-my-none">{{ text.title }}</h2>
        <p class="text-body2 text-grey-8 q-mt-xs q-mb-none">{{ text.rule }}</p>
      </q-card-section>
      <q-separator />
      <q-card-section class="scroll" style="max-height: 65vh">
        <h3 class="text-subtitle1 text-weight-medium q-mt-none q-mb-xs">1. 下載範本並填寫</h3>
        <p class="text-body2 text-grey-8 q-mb-sm">標示 * 的欄位必填，請保留第一列的標題。範本的其他工作表有欄位說明{{ kind === 'PART' ? '與可用的代碼' : '' }}。</p>
        <q-btn outline color="primary" icon="download" label="下載範本" @click="template" />

        <h3 class="text-subtitle1 text-weight-medium q-mt-lg q-mb-xs">2. 選擇檔案</h3>
        <p class="text-body2 text-grey-8 q-mb-sm">選擇後會先檢查整個檔案，不會變更任何資料。</p>
        <q-file
          v-model="file"
          outlined
          dense
          accept=".xlsx"
          label="選擇 .xlsx 檔"
          :loading="checking"
          :disable="checking || saving"
          @update:model-value="check"
          @rejected="failure = '請選擇 .xlsx 檔。舊的 .xls 或 .csv 檔可以用 Excel 另存為 .xlsx'"
        >
          <template #prepend><q-icon name="attach_file" /></template>
        </q-file>
        <q-banner v-if="failure" rounded class="bg-red-1 q-mt-md" role="alert">{{ failure }}</q-banner>

        <template v-if="preview">
          <h3 class="text-subtitle1 text-weight-medium q-mt-lg q-mb-xs">3. 檢查結果</h3>
          <q-banner rounded :class="ready ? 'bg-green-1' : 'bg-red-1'" role="status">
            {{ preview.fileName }}：共 {{ preview.total }} 列，{{ preview.valid }} 列可以匯入<template v-if="preview.errors.length">，有 {{ preview.errors.length }} 個錯誤。全部修正後才能匯入，請修改檔案後重新選擇。</template><template v-else>。</template>
            <template v-if="ready && preview.warnings.length">另有 {{ preview.warnings.length }} 個提醒，不影響匯入。</template>
          </q-banner>
          <q-table
            v-if="issues.length"
            class="q-mt-sm"
            flat
            bordered
            dense
            :rows="issues"
            :columns="columns"
            :row-key="(r: ImportIssue) => `${r.blocking}-${r.row}-${r.field}-${r.message}`"
            :rows-per-page-options="[10, 50, 100]"
          >
            <template #body-cell-kind="{ row }">
              <q-td><q-badge :color="row.blocking ? 'negative' : 'orange-9'" :label="row.blocking ? '錯誤' : '提醒'" /></q-td>
            </template>
          </q-table>
          <template v-if="bom?.comparison">
            <h3 class="text-subtitle1 text-weight-medium q-mt-lg q-mb-xs">與目前明細的差異</h3>
            <comparison-view :comparison="bom.comparison" left="目前" right="匯入後" :all="false" />
          </template>
        </template>
      </q-card-section>
      <q-separator />
      <q-card-actions align="right">
        <q-btn flat label="取消" :disable="saving" @click="emit('close')" />
        <q-btn
          color="primary"
          :label="preview && ready ? (kind === 'PART' ? `匯入 ${preview.total} 個零件` : '取代明細') : '匯入'"
          :disable="!ready"
          :loading="saving"
          @click="confirm"
        />
      </q-card-actions>
    </q-card>
  </q-dialog>
</template>
