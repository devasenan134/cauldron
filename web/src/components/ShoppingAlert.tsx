import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../api'
import { refreshKitchen, shoppingMessage } from '../kitchen'
import ReminderToggle from './ReminderToggle'
import { Button } from './ui'

const FEW = 4

/** What to buy for the meals planned in the next three days, after what's in the fridge and the cart. */
export default function ShoppingAlert({ compact }: { compact?: boolean }) {
  const qc = useQueryClient()
  const alerts = useQuery({ queryKey: ['shopping-alerts'], queryFn: api.shoppingAlerts })
  const [all, setAll] = useState(false)
  const add = useMutation({ mutationFn: api.addNeeded, onSettled: () => refreshKitchen(qc) })
  const data = alerts.data
  const message = shoppingMessage(data)
  if (!data || !message) return null
  const waiting = data.needs.filter((n) => !n.on_list).length + data.low.length
  const total = data.needs.length + data.low.length
  const fold = total > FEW + 1 && !all
  const needs = fold ? data.needs.slice(0, FEW) : data.needs
  const low = fold ? data.low.slice(0, Math.max(0, FEW - needs.length)) : data.low
  const status = waiting ? `${waiting === total ? 'Not' : `${waiting} not`} on your grocery list yet` : 'All on your grocery list'
  if (compact) {
    return (
      <Link to="/grocery" className="press flex items-center gap-4 rounded-3xl bg-pink-soft px-6 py-4">
        <span aria-hidden className="w-7 text-center text-2xl">🛎️</span>
        <span className="min-w-0 flex-1">
          <span className="block font-display text-lg font-bold">{message.title}</span>
          <span className="block text-sm text-stone-500">{message.body} {status}.</span>
        </span>
        <span aria-hidden className="text-xl">→</span>
      </Link>
    )
  }
  return (
    <section aria-label="Shopping alert" className="mb-6 rounded-3xl bg-pink-soft p-5">
      <div className="flex flex-wrap items-center gap-3">
        <div className="min-w-0 flex-1 basis-52">
          <h2 className="font-display text-xl font-bold">🛎️ {message.title}</h2>
          <p className="text-sm text-stone-500">{message.body} {status}.</p>
        </div>
        {waiting > 0 && <Button variant="primary" disabled={add.isPending} onClick={() => add.mutate()}>Add {waiting === 1 ? 'it' : `all ${waiting}`} to grocery</Button>}
      </div>
      <ul className="mt-4 divide-y divide-stone-200">
        {needs.map((n) => (
          <li key={n.name} className="flex items-baseline gap-3 py-2">
            <div className="min-w-0 flex-1">
              <p className="font-semibold">{n.name}</p>
              <p className="truncate text-xs text-stone-500">{n.meals.join(' · ')}</p>
            </div>
            <div className="shrink-0 text-right">
              <p className="tabular-nums">{n.amount}</p>
              {(n.in_fridge || n.on_list) && <p className="text-xs text-stone-500">{[n.in_fridge && `${n.in_fridge} in the fridge`, n.on_list && 'on the list'].filter(Boolean).join(' · ')}</p>}
            </div>
          </li>
        ))}
        {low.map((name) => (
          <li key={`low:${name}`} className="flex items-baseline gap-3 py-2">
            <p className="min-w-0 flex-1 font-semibold">{name}</p>
            <p className="shrink-0 text-sm text-stone-500">running low</p>
          </li>
        ))}
      </ul>
      {!fold && data.cupboard.length > 0 && <p className="mt-2 text-sm text-stone-500">Check the cupboard for {data.cupboard.join(', ')}.</p>}
      {add.isError && <p role="alert" className="mt-2 text-sm text-danger">Couldn't add them. Try again.</p>}
      <div className="mt-3 flex flex-wrap items-center gap-x-5 gap-y-2">
        {total > FEW + 1 && <button className="text-sm font-semibold text-ember hover:underline" aria-expanded={!fold} onClick={() => setAll(!all)}>{fold ? `Show all ${total}` : 'Show fewer'}</button>}
        <ReminderToggle />
      </div>
    </section>
  )
}
