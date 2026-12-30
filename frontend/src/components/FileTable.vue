<script setup lang="ts">
import { useQuasar } from 'quasar'
import { onBeforeUnmount, ref } from 'vue'
import type { StoredFile } from '@/api/types'
import { formatTime } from '@/utils/audit'
import { notifyError } from '@/utils/notify'
import { ACCEPTED, downloadFile, fileProblem, formatBytes, previewFile } from '@/utils/files'

/** 文件與單據的檔案清單。source 為檔案所在的 API 路徑，note 顯示於預覽畫面。editing 時可以上傳與移除，由上層儲存。 */
const props = defineProps<{
  source: string
  title: string
  note: string
  files: StoredFile[]
  editing: boolean
  uploading: boolean
}>()
const emit = defineEmits<{ upload: [files: File[]]; remove: [file: StoredFile] }>()
const $q = useQuasar()
const input = ref<HTMLInputElement>()
const busyId = ref<number | null>(null)
const preview = ref<{ file: StoredFile; url: string; image: boolean } | null>(null)

function pick() {
  const picked = [...(input.value?.files ?? [])]
  input.value!.value = ''
  const valid = picked.filter((f) => {
    const problem = fileProblem(f)
    if (problem) notifyError(new Error(problem))
    return !problem
  })
  if (valid.length) emit('upload', valid)
}

async function run(file: StoredFile, action: () => Promise<void>) {
  busyId.value = file.id
  try {
    await action()
  } catch (e) {
    notifyError(e)
  } finally {
    busyId.value = null
  }
}

const confirm = (reason: string) =>
  new Promise<boolean>((resolve) => {
    $q.dialog({
      title: '這不是現行版次',
      message: `${reason}。確定要下載嗎？`,
      cancel: { flat: true, label: '取消' },
      ok: { label: '仍要下載', color: 'primary' },
    })
      .onOk(() => resolve(true))
      .onCancel(() => resolve(false))
  })

const download = (file: StoredFile) => run(file, () => downloadFile(props.source, file, confirm))
const open = (file: StoredFile) =>
  run(file, async () => {
    const blob = await previewFile(props.source, file)
    preview.value = { file, url: URL.createObjectURL(blob), image: blob.type.startsWith('image/') }
  })

function close() {
  if (preview.value) URL.revokeObjectURL(preview.value.url)
  preview.value = null
}
onBeforeUnmount(close)
</script>

<template>
  <div class="row items-center q-mt-lg q-mb-sm">
    <h3 class="col text-subtitle1 text-weight-medium q-my-none">{{ title }}</h3>
    <template v-if="editing">
      <input ref="input" type="file" multiple hidden :aria-label="`選擇${title}`" :accept="ACCEPTED.map((e) => `.${e}`).join(',')" @change="pick" />
      <q-btn outline color="primary" icon="upload_file" label="上傳檔案" :loading="uploading" @click="input!.click()" />
    </template>
  </div>
  <p v-if="editing" class="text-body2 text-grey-8">
    單檔上限 50 MB。可上傳 PDF、PNG、JPG、DWG、DXF、STEP、STP、DOCX、XLSX、ZIP。
  </p>
  <q-markup-table v-if="files.length" flat bordered wrap-cells>
    <thead>
      <tr>
        <th class="text-left">檔名</th>
        <th class="text-right">大小</th>
        <th class="text-left">上傳者與時間</th>
        <th class="text-right">操作</th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="f in files" :key="f.id">
        <td class="prewrap">
          {{ f.name }}
          <div v-if="!f.available" class="text-caption text-negative">儲存位置目前無法使用，暫時不能下載</div>
        </td>
        <td class="text-right no-wrap">{{ formatBytes(f.size) }}</td>
        <td>{{ f.createdByName ?? '系統' }}<br />{{ formatTime(f.createdAt) }}</td>
        <td class="text-right">
          <q-btn
            v-if="f.previewable"
            flat
            dense
            color="primary"
            label="預覽"
            :aria-label="`預覽 ${f.name}`"
            :disable="!f.available || busyId === f.id"
            @click="open(f)"
          />
          <q-btn
            flat
            dense
            color="primary"
            label="下載"
            :aria-label="`下載 ${f.name}`"
            :disable="!f.available"
            :loading="busyId === f.id"
            @click="download(f)"
          />
          <q-btn
            v-if="editing"
            flat
            dense
            color="negative"
            label="移除"
            :aria-label="`移除 ${f.name}`"
            :disable="uploading"
            @click="emit('remove', f)"
          />
        </td>
      </tr>
    </tbody>
  </q-markup-table>
  <p v-else class="text-grey-8">{{ editing ? `還沒有${title}，請上傳。` : `還沒有${title}。` }}</p>

  <q-dialog :model-value="!!preview" @update:model-value="close">
    <q-card v-if="preview" class="column no-wrap" style="width: 1100px; max-width: 95vw; height: 90vh">
      <q-card-section class="row items-center no-wrap">
        <div class="col">
          <h2 class="text-h6 q-my-none prewrap">{{ preview.file.name }}</h2>
          <div class="text-body2 text-grey-8">{{ note }}</div>
        </div>
        <q-btn flat color="primary" label="下載" @click="download(preview.file)" />
        <q-btn v-close-popup flat round icon="close" aria-label="關閉" />
      </q-card-section>
      <div class="col preview">
        <img v-if="preview.image" :src="preview.url" :alt="preview.file.name" />
        <iframe v-else :src="preview.url" :title="preview.file.name" />
      </div>
    </q-card>
  </q-dialog>
</template>

<style scoped>
.preview {
  min-height: 0;
  background: #eceff1;
  text-align: center;
}
.preview img {
  max-width: 100%;
  max-height: 100%;
  object-fit: contain;
}
.preview iframe {
  width: 100%;
  height: 100%;
  border: 0;
}
</style>
