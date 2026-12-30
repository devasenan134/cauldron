import { useSyncExternalStore } from 'react'
import { startPush, stopPush } from './push'

// Whether this browser shows kitchen notifications. Kept on the device: permission is per browser.
const KEY = 'kitchen-reminders'
const listeners = new Set<() => void>()
const subscribe = (f: () => void) => { listeners.add(f); return () => { listeners.delete(f) } }

export const useRemindersOn = () => useSyncExternalStore(subscribe, () => localStorage.getItem(KEY) === 'on', () => false)

export function setReminders(on: boolean) {
  localStorage.setItem(KEY, on ? 'on' : 'off')
  listeners.forEach((f) => f())
  // Pushes reach this browser when the site is closed, too.
  return on ? startPush() : stopPush().then(() => false)
}
