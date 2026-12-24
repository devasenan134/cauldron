import { useEffect, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { api, request } from '../api'
import { useMe } from '../auth'
import { addDays, today, weekStart } from '../dates'

type Stock = { id: number; name: string; quantity: number; reorder_at: number; stocked_on: string; expires_on: string | null }

/** In-browser reminders run while the website is open. */
export default function KitchenReminders() {
  const me = useMe().data
  const [enabled, setEnabled] = useState(() => localStorage.getItem('kitchen-reminders') === 'on')
  const [message, setMessage] = useState('')
  const day = today()
  const week = weekStart(day)
  const stock = useQuery({ queryKey: ['inventory'], queryFn: () => request<Stock[]>('GET', '/inventory'), enabled, refetchInterval: 60_000 })
  const plan = useQuery({ queryKey: ['plan', week], queryFn: () => api.plan(week), enabled, refetchInterval: 60_000 })

  useEffect(() => {
    if (!enabled || !me || !('Notification' in window) || Notification.permission !== 'granted') return
    const events: { key: string; text: string }[] = []
    for (const item of stock.data ?? []) {
      if (item.quantity <= item.reorder_at) events.push({ key: `low-${item.id}-${day}`, text: `${item.name} is running low. Consider adding it to groceries.` })
      if (item.expires_on && item.expires_on <= addDays(day, 3)) {
        events.push({ key: `expiry-${item.id}-${item.expires_on}`, text: `${item.name} has a recorded expiry of ${item.expires_on}.` })
      }
      if (item.stocked_on === day) events.push({ key: `stock-${item.id}-${day}`, text: `${item.name} was stocked today.` })
    }
    for (const entry of plan.data?.days[day] ?? []) {
      if (!entry.status && !entry.is_prep && entry.recipe_id != null) {
        events.push({ key: `cook-${entry.id}-${day}`, text: `${entry.title} is on today's cooking plan.` })
      }
    }
    const prefix = `kitchen-reminder:${me.email}:`
    for (const event of events) {
      if (localStorage.getItem(prefix + event.key)) continue
      try {
        new Notification('Cauldron kitchen reminder', { body: event.text })
        localStorage.setItem(prefix + event.key, 'sent')
      } catch { /* Some browsers require a service worker for notifications. */ }
    }
  }, [enabled, me, stock.data, plan.data, day])

  async function toggle() {
    if (enabled) { localStorage.setItem('kitchen-reminders', 'off'); setEnabled(false); return }
    if (!('Notification' in window)) { setMessage('Notifications are unavailable in this browser.'); return }
    const permission = await Notification.requestPermission()
    if (permission !== 'granted') { setMessage('Browser notification permission was not granted.'); return }
    localStorage.setItem('kitchen-reminders', 'on')
    setEnabled(true)
    setMessage('Reminders work while this website is open.')
  }
  return (
    <div>
      <button className="text-sm font-semibold text-ember hover:underline" onClick={() => void toggle()}>
        {enabled ? 'Turn off kitchen reminders' : 'Enable kitchen reminders'}
      </button>
      {message && <p role="status" className="text-xs text-stone-500">{message}</p>}
    </div>
  )
}
