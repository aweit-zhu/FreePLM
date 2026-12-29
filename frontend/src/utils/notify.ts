import { Notify } from 'quasar'

export const notifySuccess = (message: string) => Notify.create({ type: 'positive', message, position: 'top' })

export const notifyError = (error: unknown) =>
  Notify.create({
    type: 'negative',
    message: error instanceof Error ? error.message : '系統發生錯誤，請稍後再試',
    position: 'top',
  })
