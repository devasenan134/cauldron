import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { api, request } from '../api'
import { addDays, today } from '../dates'
import { Button, inputCls } from './ui'
import { useSpeechInput } from '../useSpeechInput'

type Item = {
  id: number
  name: string
  quantity: number
  unit: string
  stocked_on: string
  expires_on: string | null
  reorder_at: number
}
type Suggestion = { id: number; title: string; ingredients: string[] }
const blank = (): Omit<Item, 'id'> => ({
  name: '', quantity: 1, unit: '', stocked_on: today(), expires_on: null, reorder_at: 0,
})

export default function FridgeInventory() {
  const qc = useQueryClient()
  const inventory = useQuery({ queryKey: ['inventory'], queryFn: () => request<Item[]>('GET', '/inventory') })
  const recipes = useQuery({ queryKey: ['inventory-recipes'], queryFn: () => request<Suggestion[]>('GET', '/inventory/suggestions/recipes') })
  const [draft, setDraft] = useState(blank)
  const [editing, setEditing] = useState<number | null>(null)
  const speech = useSpeechInput((name) => setDraft((old) => ({ ...old, name })))
  const refresh = () => {
    void qc.invalidateQueries({ queryKey: ['inventory'] })
    void qc.invalidateQueries({ queryKey: ['inventory-recipes'] })
  }
  const save = useMutation({
    mutationFn: () => request<Item>(editing == null ? 'POST' : 'PUT',
      editing == null ? '/inventory' : `/inventory/${editing}`, draft),
    onSuccess: () => { setDraft(blank()); setEditing(null); refresh() },
  })
  const remove = useMutation({
    mutationFn: (id: number) => request('DELETE', `/inventory/${id}`),
    onSuccess: () => { setDraft(blank()); setEditing(null); refresh() },
  })
  const grocery = useMutation({
    mutationFn: (name: string) => api.addGrocery({ name }),
    onSuccess: () => { void qc.invalidateQueries({ queryKey: ['grocery'] }) },
  })
  const items = [...(inventory.data ?? [])].sort((a, b) =>
    (a.expires_on ?? '9999').localeCompare(b.expires_on ?? '9999'))
  const submit = (e: FormEvent) => { e.preventDefault(); save.mutate() }
  return (
    <section className="mb-8 rounded-3xl bg-paper p-5">
      <h2 className="font-display text-2xl font-bold">Fridge inventory</h2>
      <p className="mt-1 text-sm text-stone-500">Track fresh items, expiry dates and reorder levels.</p>
      {inventory.isError && <p role="alert">Could not load inventory.</p>}
      <ul className="my-4 divide-y divide-stone-200">
        {items.map((item) => {
          const low = item.quantity <= item.reorder_at
          const expiring = item.expires_on != null && item.expires_on <= addDays(today(), 3)
          return (
            <li key={item.id} className="flex flex-wrap items-center gap-2 py-3">
              <div className="flex-1">
                <p className="font-semibold">{item.name} · {item.quantity} {item.unit}</p>
                <p className="text-sm text-stone-500">
                  {[low && 'Running low', expiring && (item.expires_on! < today() ? 'Past recorded expiry' : 'Expires soon'),
                    item.expires_on && `Expiry: ${item.expires_on}`].filter(Boolean).join(' · ')}
                </p>
              </div>
              {low && <Button variant="ghost" disabled={grocery.isPending} onClick={() => grocery.mutate(item.name)}>Add to grocery</Button>}
              <Button variant="ghost" onClick={() => { const { id, ...rest } = item; setDraft(rest); setEditing(id) }}>Edit</Button>
              <Button variant="ghost" onClick={() => { if (confirm(`Remove ${item.name}?`)) remove.mutate(item.id) }}>Remove</Button>
            </li>
          )
        })}
      </ul>
      <form onSubmit={submit} className="grid gap-2 sm:grid-cols-2">
        <label>Name<input required className={inputCls} value={draft.name} onChange={(e) => setDraft({ ...draft, name: e.target.value })} /></label>
        {speech.available && <Button variant="ghost" onClick={speech.toggle}>{speech.listening ? 'Stop listening' : 'Speak ingredient name'}</Button>}
        {speech.available && <p className="text-xs text-stone-500">Your browser may send speech to its recognition provider.</p>}
        {speech.error && <p role="alert">{speech.error}</p>}
        <label>Quantity<input required type="number" min="0" step="any" className={inputCls} value={draft.quantity}
          onChange={(e) => setDraft({ ...draft, quantity: Number(e.target.value) })} /></label>
        <label>Unit<input className={inputCls} value={draft.unit} onChange={(e) => setDraft({ ...draft, unit: e.target.value })} placeholder="g, pieces, litres" /></label>
        <label>Reorder at<input required type="number" min="0" step="any" className={inputCls} value={draft.reorder_at}
          onChange={(e) => setDraft({ ...draft, reorder_at: Number(e.target.value) })} /></label>
        <label>Stocked on<input required type="date" className={inputCls} value={draft.stocked_on}
          onChange={(e) => setDraft({ ...draft, stocked_on: e.target.value })} /></label>
        <label>Expiry date<input type="date" min={draft.stocked_on} className={inputCls} value={draft.expires_on ?? ''}
          onChange={(e) => setDraft({ ...draft, expires_on: e.target.value || null })} /></label>
        <div className="flex gap-2">
          <Button type="submit" disabled={save.isPending}>{editing == null ? 'Add item' : 'Save item'}</Button>
          {editing != null && <Button variant="ghost" onClick={() => { setEditing(null); setDraft(blank()) }}>Cancel</Button>}
        </div>
      </form>
      {(save.isError || remove.isError || grocery.isError) && <p role="alert">Could not save the change. Check the dates and try again.</p>}
      {!!recipes.data?.length && (
        <div className="mt-5">
          <h3 className="font-display text-xl font-bold">Use soon in recipes</h3>
          <p className="text-sm text-stone-500">Ranked by matching ingredients with a recorded expiry in the next three days.</p>
          <ul>{recipes.data.slice(0, 8).map((r) => (
            <li key={r.id} className="py-2"><Link className="font-semibold hover:underline" to={`/recipes/${r.id}`}>{r.title}</Link>
              <span className="text-sm text-stone-500"> · {r.ingredients.join(', ')}</span></li>
          ))}</ul>
        </div>
      )}
    </section>
  )
}
