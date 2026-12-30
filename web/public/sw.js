// Shows kitchen notifications while the website is closed. It does nothing else: no caching, no offline copy.
// The push that wakes it is empty; what to say comes from Cauldron's own server.
const pad = (n) => String(n).padStart(2, '0')
const today = () => { const d = new Date(); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}` }

async function show() {
  // Browsers insist that a push shows something, so there's always an answer.
  let say = { title: 'Cauldron', body: 'Open Cauldron to see your kitchen.', url: '/' }
  try {
    const res = await fetch(`/api/push/message?day=${today()}`, { credentials: 'same-origin', cache: 'no-store' })
    if (res.ok) say = (await res.json()) ?? { title: 'Cauldron', body: 'Nothing to buy or use up any more.', url: '/' }
  } catch { /* offline again: the plain one */ }
  await self.registration.showNotification(say.title, {
    body: say.body, icon: '/icon-192.png', tag: 'kitchen', data: { url: say.url },
  })
}

async function open(url) {
  for (const tab of await self.clients.matchAll({ type: 'window' })) {
    try {
      await tab.navigate(url)
      return await tab.focus()
    } catch { /* not a tab this worker may move: open a new one */ }
  }
  return self.clients.openWindow(url)
}

self.addEventListener('install', () => self.skipWaiting())
self.addEventListener('activate', (e) => e.waitUntil(self.clients.claim()))
self.addEventListener('push', (e) => e.waitUntil(show()))
self.addEventListener('notificationclick', (e) => {
  e.notification.close()
  e.waitUntil(open(new URL(e.notification.data?.url ?? '/', self.location.origin).href))
})
