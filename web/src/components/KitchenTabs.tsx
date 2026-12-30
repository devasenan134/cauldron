import { useQuery } from '@tanstack/react-query'
import { NavLink } from 'react-router-dom'
import { api } from '../api'

/** Fridge | Grocery: two lists that feed each other, one tap apart. */
export default function KitchenTabs() {
  const grocery = useQuery({ queryKey: ['grocery'], queryFn: api.grocery })
  const toBuy = grocery.data?.filter((i) => !i.checked).length ?? 0
  const tab = ({ isActive }: { isActive: boolean }) =>
    `press flex h-11 flex-1 items-center justify-center gap-2 rounded-full text-sm font-semibold transition-colors ${isActive ? 'bg-ink text-cream' : 'text-stone-500 hover:text-ink'}`
  return (
    <nav aria-label="Fridge and grocery" className="mb-6 flex w-full max-w-md gap-1 rounded-full bg-paper p-1 ring-1 ring-stone-200">
      <NavLink to="/fridge" replace className={tab}>Fridge</NavLink>
      <NavLink to="/grocery" replace className={tab}>Grocery{toBuy > 0 && <span className="tabular-nums opacity-70">{toBuy}</span>}</NavLink>
    </nav>
  )
}
