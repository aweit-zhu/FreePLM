<script setup lang="ts">
import { onMounted } from 'vue'
import CheckoutBar from '@/components/CheckoutBar.vue'
import FileTable from '@/components/FileTable.vue'
import DocumentEditor from '@/pages/documents/DocumentEditor.vue'
import { useDocument } from '@/pages/documents/work'

/** 單據內的文件編輯，與文件頁使用同一份工作副本。changed 於出庫狀態改變後觸發。 */
const props = defineProps<{ id: number }>()
const emit = defineEmits<{ changed: [] }>()
const { detail, uploading, loaded, autosave, load, settle, upload, remove } = useDocument(() => props.id)
const { errors, label: saveLabel } = autosave

async function changed() {
  await load()
  emit('changed')
}

defineExpose({ flush: settle })
onMounted(() => load())
</script>

<template>
  <template v-if="detail">
    <checkout-bar
      embedded
      kind="DOCUMENT"
      :subject-id="id"
      :label="detail.document.documentNumber"
      :revision-id="detail.revisions[0]!.id"
      :checkout="detail.checkout"
      :save-label="uploading ? '檔案上傳中…' : saveLabel"
      :before-checkin="settle"
      @changed="changed"
    />
    <document-editor v-if="detail.checkout.mine" :key="loaded" :detail="detail" :errors="errors" @change="autosave.change" />
    <file-table
      title="檔案"
      :source="`/document-revisions/${detail.revisionId}/files`"
      :files="detail.files"
      :editing="detail.checkout.mine"
      :uploading="uploading"
      note="草稿，不是現行版次"
      @upload="upload"
      @remove="remove"
    />
  </template>
</template>
