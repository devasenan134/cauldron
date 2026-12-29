import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef } from 'react'
import { request } from './api'
import { ME } from './auth'

/** The version of each area of your data; one moves when that area changes, on any device. */
type Areas = Record<string, string>

const EVERY = 10_000 // ms, while the tab is visible

const KITCHEN = ['cook-ideas', 'shopping-alerts']
const PLAN = [...KITCHEN, 'plan', 'batches', 'prep-stock', 'profile', 'cooked']
const RECIPES = ['recipes', 'recipe', 'preps', 'catalog', 'folder', 'library', 'food-library', 'food', 'unlinked']
/** The queries to reload when an area changes. Plans show recipes, and recipes count foods. */
const QUERIES: Record<string, string[]> = {
  account: ME,
  plan: PLAN,
  recipes: [...RECIPES, ...PLAN],
  foods: [...RECIPES, ...PLAN, 'foods'],
  catalog: ['catalog', 'folder', 'recipe', 'profile'],
  grocery: ['grocery', 'templates', 'shopping-alerts'],
  inventory: ['inventory', ...KITCHEN],
  household: ['household', ...KITCHEN],
}

export function useSyncStatus() {
  return useQuery({
    queryKey: ['sync'],
    queryFn: () => request<{ areas: Areas }>('GET', '/sync'),
    staleTime: 0,
    refetchInterval: EVERY, // pauses in a hidden tab...
    refetchOnWindowFocus: 'always', // ...and catches up as soon as you're back
    retry: false,
  })
}

/** Keeps this tab up to date with changes made on your other devices, and by your household. */
export function useCloudSync() {
  const qc = useQueryClient()
  const status = useSyncStatus()
  const seen = useRef<Areas | null>(null)
  const { data, dataUpdatedAt } = status
  useEffect(() => {
    if (!data) return
    // A change of ours is on its way: reloading now would show the old data for a moment. Next time.
    if (seen.current && qc.isMutating() > 0) return
    const before = seen.current
    seen.current = data.areas
    if (!before) return
    const stale = new Set(Object.keys(data.areas).filter((a) => data.areas[a] !== before[a]).flatMap((a) => QUERIES[a] ?? []))
    if (stale.size) void qc.invalidateQueries({ predicate: (q) => stale.has(String(q.queryKey[0])) })
  }, [data, dataUpdatedAt, qc])
}
