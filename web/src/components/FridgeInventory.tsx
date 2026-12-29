import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState, type FormEvent, type ReactNode } from 'react'
import { api, type InventoryItem } from '../api'
import { addDays, dayLabel, today } from '../dates'
import { num } from '../format'
import { parseQuickAdd } from '../grocery'
import { EXPIRY_DAYS, refreshKitchen } from '../kitchen'
import { useSpeechInput } from '../useSpeechInput'
import { Button, SectionTitle } from './ui'

const blank = (): Omit<InventoryItem, 'id'> => ({ name: '', quantity: 1, unit: '', stocked_on: today(), expires_on: null, reorder_at: 0 })
const field = 'mt-1 h-11 w-full min-w-0 rounded-xl bg-cream px-3 text-base text-ink outline-none ring-1 ring-stone-200 focus:ring-2 focus:ring-ember-bright/50'

export default function FridgeInventory() {
  const qc = useQueryClient()
  const inventory = useQuery({ queryKey: ['inventory'], queryFn: api.inventory })
  const [text, setText] = useState('')
  const [editing, setEditing] = useState<InventoryItem | 'new' | null>(null)
  const [added, setAdded] = useState<number[]>([])
  const speech = useSpeechInput(setText)
  const refresh = () => refreshKitchen(qc)
  const quick = useMutation({
    mutationFn: (line: string) => {
      const { name, amount } = parseQuickAdd(line)
      const m = amount.match(/^([\d.,]+)\s*(.*)$/)
      return api.saveInventory(null, { ...blank(), name, quantity: m ? Number(m[1].replace(',', '.')) || 1 : 1, unit: m?.[2] ?? '' })
    },
    onSuccess: () => setText(''),
    onSettled: refresh,
  })
  const remove = useMutation({ mutationFn: api.deleteInventory, onSettled: refresh })
  const grocery = useMutation({
    mutationFn: (item: InventoryItem) => api.addGrocery({ name: item.name }),
    onSuccess: (_, item) => setAdded((old) => [...old, item.id]),
    onSettled: refresh,
  })
  const items = [...(inventory.data ?? [])].sort((a, b) =>
    (a.expires_on ?? '9999').localeCompare(b.expires_on ?? '9999') || a.name.localeCompare(b.name))
  const submit = (e: FormEvent) => { e.preventDefault(); if (text.trim()) quick.mutate(text) }
  return (
    <section className="mb-8">
      <SectionTitle action={<Button variant="ghost" className="px-4! py-2!" onClick={() => setEditing('new')}>＋ With dates</Button>}>In the fridge</SectionTitle>
      <form onSubmit={submit} className="mb-3 flex items-center gap-2 rounded-full bg-paper py-1.5 pl-5 pr-1.5 ring-1 ring-stone-200 focus-within:ring-2 focus-within:ring-ember-bright/50">
        <input aria-label="Add to the fridge" className="min-w-0 flex-1 bg-transparent py-2 text-base outline-none placeholder:text-stone-400"
          placeholder="Add, e.g. “Milk 1 L”" value={text} onChange={(e) => setText(e.target.value)} />
        {speech.available && (
          <button type="button" onClick={speech.toggle} aria-pressed={speech.listening} title="Your browser may send speech to its recognition provider."
            aria-label={speech.listening ? 'Stop listening' : 'Say an item'}
            className={`press grid h-11 w-11 shrink-0 place-items-center rounded-full text-lg ${speech.listening ? 'bg-ember-soft' : 'hover:bg-sand'}`}>🎤</button>
        )}
        <button type="submit" disabled={!text.trim() || quick.isPending} aria-label="Add"
          className="press grid h-11 w-11 shrink-0 place-items-center rounded-full bg-ink text-2xl font-bold text-cream disabled:bg-stone-200 disabled:text-stone-400">+</button>
      </form>
      {speech.error && <p role="alert" className="mb-2 text-sm text-danger">{speech.error}</p>}
      {inventory.isError && <p role="alert" className="text-danger">Couldn't load the fridge.</p>}
      {(quick.isError || remove.isError || grocery.isError) && <p role="alert" className="mb-2 text-sm text-danger">Couldn't save that. Try again.</p>}
      {inventory.isSuccess && items.length === 0 && (
        <p className="rounded-3xl bg-paper p-5 text-stone-500">Nothing here yet. Add what's in your fridge to see what you can cook with it, and what to buy for your plan.</p>
      )}
      {items.length > 0 && (
        <ul className="divide-y divide-stone-200 rounded-3xl bg-paper px-5">
          {items.map((item) => (
            <li key={item.id} className="flex items-center gap-3 py-3">
              <button className="min-w-0 flex-1 text-left" onClick={() => setEditing(item)} aria-label={`Edit ${item.name}`}>
                <span className="block truncate font-semibold">{item.name}</span>
                <Status item={item} />
              </button>
              <span className="shrink-0 text-right tabular-nums text-stone-500">{num(item.quantity)} {item.unit}</span>
              <button disabled={grocery.isPending || added.includes(item.id)} onClick={() => grocery.mutate(item)}
                aria-label={added.includes(item.id) ? `${item.name} is on the grocery list` : `Add ${item.name} to grocery`} title="Add to grocery"
                className="press grid h-10 w-10 shrink-0 place-items-center rounded-full text-lg ring-1 ring-stone-200 hover:bg-sand disabled:opacity-60">{added.includes(item.id) ? '✓' : '🛒'}</button>
              <button aria-label={`Remove ${item.name}`} title="Remove" onClick={() => { if (confirm(`Remove ${item.name} from the fridge?`)) remove.mutate(item.id) }}
                className="press -mr-2 grid h-10 w-8 shrink-0 place-items-center rounded-full text-stone-400 hover:text-danger">✕</button>
            </li>
          ))}
        </ul>
      )}
      {editing && <ItemDialog item={editing === 'new' ? null : editing} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); refresh() }} />}
    </section>
  )
}

function Status({ item }: { item: InventoryItem }) {
  const past = item.expires_on != null && item.expires_on < today()
  const soon = item.expires_on != null && item.expires_on <= addDays(today(), EXPIRY_DAYS)
  const low = item.quantity <= item.reorder_at
  const date = item.expires_on && `${dayLabel(item.expires_on).weekday} ${dayLabel(item.expires_on).date}`
  const text = [low && 'Running low', date && (past ? `Expired ${date}` : item.expires_on === today() ? 'Use today' : `Use by ${date}`)].filter(Boolean).join(' · ')
  return text ? <span className={`block truncate text-xs ${low || soon ? 'font-semibold text-pink-deep' : 'text-stone-500'}`}>{text}</span> : null
}

function ItemDialog({ item, onClose, onSaved }: { item: InventoryItem | null; onClose: () => void; onSaved: () => void }) {
  const [draft, setDraft] = useState<Omit<InventoryItem, 'id'>>(() => {
    if (!item) return blank()
    const { id: _, ...rest } = item
    return rest
  })
  const save = useMutation({ mutationFn: () => api.saveInventory(item?.id ?? null, draft), onSuccess: onSaved })
  const set = (change: Partial<typeof draft>) => setDraft({ ...draft, ...change })
  return (
    <div className="fixed inset-0 z-50 grid place-items-center overflow-y-auto bg-black/40 p-4" onClick={onClose}>
      <form role="dialog" aria-modal="true" aria-label={item ? `Edit ${item.name}` : 'Add to the fridge'} onClick={(e) => e.stopPropagation()}
        onSubmit={(e) => { e.preventDefault(); save.mutate() }} className="rise w-full max-w-md rounded-3xl bg-paper p-6 shadow-2xl">
        <h3 className="font-display text-2xl font-bold">{item ? 'Edit item' : 'Add to the fridge'}</h3>
        <div className="mt-4 grid grid-cols-2 gap-x-3 gap-y-4">
          <Field label="Name" wide><input autoFocus required className={field} value={draft.name} onChange={(e) => set({ name: e.target.value })} /></Field>
          <Field label="How much"><input required type="number" min="0" step="any" className={field} value={draft.quantity} onChange={(e) => set({ quantity: Number(e.target.value) })} /></Field>
          <Field label="Unit"><input className={field} value={draft.unit} placeholder="g, L, pieces" onChange={(e) => set({ unit: e.target.value })} /></Field>
          <Field label="Bought on"><input required type="date" className={field} value={draft.stocked_on} onChange={(e) => set({ stocked_on: e.target.value })} /></Field>
          <Field label="Use by (optional)"><input type="date" min={draft.stocked_on} className={field} value={draft.expires_on ?? ''} onChange={(e) => set({ expires_on: e.target.value || null })} /></Field>
          <Field label="Remind me to buy more at" wide><input required type="number" min="0" step="any" className={field} value={draft.reorder_at} onChange={(e) => set({ reorder_at: Number(e.target.value) })} /></Field>
        </div>
        {save.isError && <p role="alert" className="mt-3 text-sm text-danger">Couldn't save. Check the dates and try again.</p>}
        <div className="mt-6 flex justify-end gap-2">
          <Button variant="ghost" onClick={onClose}>Cancel</Button>
          <Button variant="accent" type="submit" disabled={save.isPending}>Save</Button>
        </div>
      </form>
    </div>
  )
}

const Field = ({ label, wide, children }: { label: string; wide?: boolean; children: ReactNode }) => (
  <label className={`min-w-0 text-sm font-semibold text-stone-500 ${wide ? 'col-span-2' : ''}`}>{label}{children}</label>
)
