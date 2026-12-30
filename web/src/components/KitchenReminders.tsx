import { useEffect, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { api } from '../api'
import { useMe } from '../auth'
import { addDays, today, weekStart } from '../dates'
import { EXPIRY_DAYS, shoppingMessage } from '../kitchen'
import { pushOn, startPush } from '../push'
import { useRemindersOn } from '../reminders'

/** Keeps this browser's pushes going; where it can't have them, notifies while the website is open. */
export default function KitchenReminders() {
  const me = useMe().data
  const on = useRemindersOn()
  const [pushed, setPushed] = useState(pushOn)
  // Once per visit: browsers replace subscriptions now and then, and signing in again starts a new one.
  const email = me?.email
  useEffect(() => { if (on && email) void startPush().then(setPushed) }, [on, email])
  const enabled = on && !pushed
  const day = today()
  const week = weekStart(day)
  const stock = useQuery({ queryKey: ['inventory'], queryFn: api.inventory, enabled, refetchInterval: 60_000 })
  const plan = useQuery({ queryKey: ['plan', week], queryFn: () => api.plan(week), enabled, refetchInterval: 60_000 })
  const shopping = useQuery({ queryKey: ['shopping-alerts'], queryFn: api.shoppingAlerts, enabled, refetchInterval: 60_000 })

  useEffect(() => {
    if (!enabled || !me || !('Notification' in window) || Notification.permission !== 'granted') return
    const events: { key: string; text: string }[] = []
    const buy = shoppingMessage(shopping.data)
    if (buy) events.push({ key: `shopping-${day}`, text: `${buy.title}. ${buy.body}` })
    // One notification a day for all of it, not one per item.
    const soon = (stock.data ?? []).filter((i) => i.quantity > 0 && i.expires_on && i.expires_on <= addDays(day, EXPIRY_DAYS))
      .sort((a, b) => a.expires_on!.localeCompare(b.expires_on!))
    if (soon.length) events.push({ key: `expiry-${day}`, text: `Use soon: ${soon.map((i) => i.name + (i.expires_on! < day ? ' (expired)' : i.expires_on === day ? ' (today)' : '')).join(', ')}.` })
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
  }, [enabled, me, stock.data, plan.data, shopping.data, day])

  return null
}
