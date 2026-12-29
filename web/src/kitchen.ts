import type { QueryClient } from '@tanstack/react-query'
import type { ShoppingAlerts } from './api'
import { addDays, dayLabel, today } from './dates'
import { plural } from './format'

export const EXPIRY_DAYS = 3

/** The fridge or the grocery list changed: both lists, and what's worked out from them. */
export function refreshKitchen(qc: QueryClient) {
  for (const key of ['inventory', 'cook-ideas', 'shopping-alerts', 'grocery']) void qc.invalidateQueries({ queryKey: [key] })
}

/** What a shopping alert says, on the page and in a notification; null when there's nothing to buy. */
export function shoppingMessage(a: ShoppingAlerts | undefined): { title: string; body: string } | null {
  if (!a || a.needs.length + a.low.length === 0) return null
  const names = [...a.needs.map((n) => n.name), ...a.low]
  const day = a.first_day === today() ? 'today' : a.first_day === addDays(today(), 1) ? 'tomorrow' : a.first_day && dayLabel(a.first_day).weekday
  const meals = [...new Set(a.needs.flatMap((n) => n.meals))]
  return {
    title: `${plural(names.length, 'thing')} to buy`,
    body: a.needs.length ? `For ${meals.length === 1 ? meals[0] : plural(meals.length, 'planned meal')}, from ${day}.` : 'Running low in the fridge.',
  }
}
