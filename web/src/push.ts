import { request } from './api'

// Notifications while the website is closed: the browser's push service wakes public/sw.js.
const KEY = 'kitchen-push'

const supported = () => 'serviceWorker' in navigator && 'PushManager' in window && 'Notification' in window

/** This browser gets pushes from the server, so an open page needn't notify too. */
export const pushOn = () => localStorage.getItem(KEY) === 'on'

/** iPhones and iPads only have notifications for sites on the Home Screen. */
export const needsHomeScreen = () => !('Notification' in window) &&
  (/iPhone|iPad/.test(navigator.userAgent) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1))

function bytes(key: string): Uint8Array<ArrayBuffer> {
  const raw = atob(key.replace(/-/g, '+').replace(/_/g, '/'))
  return Uint8Array.from(raw, (c) => c.charCodeAt(0))
}

const same = (a: ArrayBuffer | null | undefined, b: Uint8Array) =>
  !!a && a.byteLength === b.length && new Uint8Array(a).every((x, i) => x === b[i])

let starting: Promise<boolean> | null = null

/** Subscribe this browser, or refresh the subscription it has. False when it can't: the page notifies while it's open, then. */
export function startPush(): Promise<boolean> {
  return starting ??= start().finally(() => { starting = null })
}

async function start(): Promise<boolean> {
  try {
    if (!supported() || Notification.permission !== 'granted') throw new Error('no push here')
    const { key } = await request<{ key: string }>('GET', '/push/key')
    await navigator.serviceWorker.register('/sw.js', { updateViaCache: 'none' })
    const { pushManager } = await navigator.serviceWorker.ready
    let sub = await pushManager.getSubscription()
    // Subscribed to a server that has since got another key (restored without it, say).
    if (sub && !same(sub.options.applicationServerKey, bytes(key))) { await sub.unsubscribe(); sub = null }
    sub ??= await pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: bytes(key) })
    await request('POST', '/push/subscribe', {
      endpoint: sub.endpoint, tz: Intl.DateTimeFormat().resolvedOptions().timeZone, utc_offset: -new Date().getTimezoneOffset(),
    })
    localStorage.setItem(KEY, 'on')
    return true
  } catch {

    localStorage.removeItem(KEY)
    return false
  }
}

export async function stopPush() {
  localStorage.removeItem(KEY)
  if (!supported()) return
  try {
    const sub = await (await navigator.serviceWorker.getRegistration('/'))?.pushManager.getSubscription()
    if (!sub) return
    // The browser first: that alone ends it, even if the server can't be told.
    await sub.unsubscribe()
    await request('POST', '/push/unsubscribe', { endpoint: sub.endpoint })
  } catch { /* the server drops it when the next push bounces */ }
}
