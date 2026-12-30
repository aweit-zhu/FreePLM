import { Quasar } from 'quasar'
import { describe, expect, it } from 'vitest'
import { createApp, h } from 'vue'
import type { FormField, FormFieldType, FormValues } from '@/api/types'
import FormFields from '@/pages/forms/FormFields.vue'
import { REFERENCES, attachmentFields, inputFields, toAttributes } from '@/pages/forms/forms'

const field = (key: string, dataType: FormFieldType, extra: Partial<FormField> = {}): FormField => ({
  key,
  label: `欄位 ${key}`,
  dataType,
  requiredAt: 'OPTIONAL',
  options: { choices: [], maxLength: null, min: null, max: null },
  searchable: false,
  locked: false,
  ...extra,
})

describe('依設定產生的單據欄位', () => {
  it('略過核心資料，附件另外處理', () => {
    const fields = [field('items', 'CORE', { locked: true }), field('reason', 'LONG_TEXT', { locked: true }), field('f1', 'TEXT'), field('f2', 'ATTACHMENT')]
    expect(inputFields(fields).map((f) => f.key)).toEqual(['reason', 'f1'])
    expect(attachmentFields(fields).map((f) => f.key)).toEqual(['f2'])
  })

  it('送出所有欄位，沒有填寫的以空白清除', () => {
    const values: FormValues = { f1: { value: '3', text: '零件甲' }, old: { value: 'x', text: 'x' } }
    expect(toAttributes([field('f1', 'PART'), field('f2', 'TEXT')], values)).toEqual({ f1: '3', f2: '' })
  })

  it('每種類型都有輸入欄位，並標示必填時機與錯誤', () => {
    const types: FormFieldType[] = ['TEXT', 'LONG_TEXT', 'NUMBER', 'DATE', 'SELECT', 'PERSON', 'PART', 'BOM', 'DOCUMENT', 'PRODUCT', 'PROJECT', 'FORM']
    const fields = types.map((t) => field(t, t))
    fields[0]!.requiredAt = 'CREATE'
    fields[1]!.requiredAt = 'SUBMIT'
    fields[2]!.options = { choices: [], maxLength: null, min: 1, max: 10 }
    const root = document.createElement('div')
    const app = createApp(() =>
      h(FormFields, { fields, errors: { 'attributes.DATE': '須為日期' }, modelValue: { PART: { value: '1', text: null } } }),
    )
    app.use(Quasar, {}).mount(root)
    const text = root.textContent
    for (const t of types) expect(text).toContain(`欄位 ${t}`)
    expect(text).toContain('欄位 TEXT（必填）')
    expect(text).toContain('欄位 LONG_TEXT（送簽前必填）')
    expect(text).toContain('1 至 10')
    expect(text).toContain('須為日期')
    expect(root.querySelectorAll('textarea')).toHaveLength(1)
    expect(root.querySelectorAll('input[type=date]')).toHaveLength(1)
    expect(Object.keys(REFERENCES)).toHaveLength(7)
    app.unmount()
  })
})
