import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { request } from '../api'
import { useMe } from '../auth'
import { PageHeader } from '../components/ui'
import { dayLabel } from '../dates'

type Kind = 'grocery' | 'fridge' | 'meal'
type Item = { id: number; kind: Kind; name: string; detail: string; due_on: string | null; checked: boolean; revision: number
  added_by: number | null; updated_by: number | null }
type SharedRecipe = { id: number; title: string; image_url: string | null; owner_id: number }
type Person = { id: number; email: string; name: string; owner: boolean }
type State = {
  household: { id: number; is_owner: boolean; members: Person[]; pending: { id: number; email: string }[]; items: Item[]; recipes: SharedRecipe[] } | null
  invitations: { id: number; owner_email: string }[]
}
const kinds: { id: Kind; label: string }[] = [
  { id: 'grocery', label: 'Groceries' }, { id: 'fridge', label: 'Fridge' }, { id: 'meal', label: 'Meals' },
]
const field = 'min-w-0 rounded-2xl bg-cream px-4 py-2.5 text-ink outline-none ring-1 ring-stone-200 placeholder:text-stone-400 focus:ring-2 focus:ring-ember-bright/50'
const button = 'press shrink-0 rounded-full bg-ink px-5 py-2.5 text-sm font-bold text-cream disabled:opacity-40'
const quiet = 'press shrink-0 rounded-full border border-stone-300 px-4 py-2 text-sm font-bold disabled:opacity-40'
const card = 'rounded-3xl bg-paper p-5 ring-1 ring-stone-200'
const row = 'flex items-center gap-3 rounded-3xl bg-paper px-5 py-3 ring-1 ring-stone-200'
const heading = 'font-display text-2xl font-bold'

export default function Household() {
  const cache = useQueryClient()
  const query = useQuery({ queryKey: ['household'], queryFn: () => request<State>('GET', '/household'), refetchInterval: 15000 }) // cloud sync usually gets there first
  const myEmail = useMe().data?.email
  const [email, setEmail] = useState('')
  const [kind, setKind] = useState<Kind>('grocery')
  const [name, setName] = useState('')
  const [detail, setDetail] = useState('')
  const [due, setDue] = useState('')
  const [editing, setEditing] = useState<Item | null>(null)
  const [message, setMessage] = useState('')
  const mutation = useMutation({
    mutationFn: ({ method, path, body }: { method: string; path: string; body?: unknown }) => request<unknown>(method, '/household' + path, body),
    onSuccess: () => { setMessage(''); void cache.invalidateQueries({ queryKey: ['household'] }) },
    onError: (e) => {
      setMessage(e.message.includes('409') ? 'This changed elsewhere. Refresh and try again.' : e.message)
      void cache.invalidateQueries({ queryKey: ['household'] })
    },
  })
  const run = (method: string, path: string, body?: unknown) => mutation.mutateAsync({ method, path, body })
  const home = query.data?.household
  const me = home?.members.find(m => m.email === myEmail)
  const nameOf = (id: number | null) => {
    if (id == null) return null
    if (id === me?.id) return 'you'
    const m = home?.members.find(p => p.id === id)
    return m ? m.name || m.email : 'a former member'
  }
  const byline = (i: Item) => [i.added_by && `Added by ${nameOf(i.added_by)}`, i.updated_by && `changed by ${nameOf(i.updated_by)}`].filter(Boolean).join(', ')
  function reset() { setName(''); setDetail(''); setDue(''); setEditing(null) }
  function edit(item: Item) {
    setEditing(item); setKind(item.kind); setName(item.name); setDetail(item.detail); setDue(item.due_on ?? '')
  }
  async function save(e: FormEvent) {
    e.preventDefault()
    const item = { kind, name: name.trim(), detail: detail.trim(), due_on: due || null, checked: editing?.checked ?? false }
    if (!item.name) return
    try {
      await run(editing ? 'PUT' : 'POST', editing ? '/items/' + editing.id : '/items',
        editing ? { ...item, revision: editing.revision } : item)
      reset()
    } catch { /* mutation displays the error */ }
  }
  return <div className="rise">
    <Link to="/settings" className="press mb-4 inline-flex items-center gap-1 rounded-full bg-paper px-4 py-2 text-sm font-semibold ring-1 ring-stone-200">← Settings</Link>
    <PageHeader title="Shared household" />
    <div className="space-y-5">
    <p className="max-w-2xl text-sm text-stone-500">Members can see and edit everything added here. Your own recipes stay private unless you share them, and so does your account data.</p>
    {query.isPending && <p>Loading household…</p>}
    {query.isError && <p role="alert">Could not load your household. <button onClick={() => void query.refetch()}>Retry</button></p>}
    {message && <p role="alert" className="text-danger">{message}</p>}
    {!query.isPending && !home && <>
      {query.data?.invitations.map(i => <div key={i.id} className={card}>
        <p>Invitation from {i.owner_email}</p>
        <button className={button} onClick={() => mutation.mutate({ method: 'POST', path: `/invitations/${i.id}/accept` })}>Accept</button>{' '}
        <button className={quiet} onClick={() => mutation.mutate({ method: 'DELETE', path: `/invitations/${i.id}` })}>Decline</button>
      </div>)}
      <button className={button} disabled={mutation.isPending} onClick={() => mutation.mutate({ method: 'POST', path: '' })}>Create household</button>
    </>}
    {home && <div className="grid grid-cols-1 items-start gap-8 lg:grid-cols-2">
      <div className="space-y-5">
      <section className={`space-y-3 ${card}`}>
        <h2 className="font-display text-xl font-bold">Members</h2>
        {home.members.map(m => <div key={m.id} className="flex items-center gap-3">
          <div className="min-w-0 flex-1"><p className="truncate font-semibold">{m.name || m.email}{m.owner && <span className="font-normal text-stone-500"> · owner</span>}</p>
            <p className="truncate text-sm text-stone-500">{m.email}</p></div>
          {home.is_owner && !m.owner && <button className={quiet} onClick={() => {
            if (confirm(`Remove ${m.email} from this household?`)) mutation.mutate({ method: 'DELETE', path: `/members/${m.id}` })
          }}>Remove</button>}
        </div>)}
        {home.is_owner && <>
          <form className="flex gap-2" onSubmit={async e => {
            e.preventDefault()
            try { await run('POST', '/invitations', { email }); setEmail('') } catch { /* shown above */ }
          }}>
            <input className={field + ' flex-1'} type="email" required placeholder="Partner's Google email" value={email} onChange={e => setEmail(e.target.value)} />
            <button className={button} disabled={mutation.isPending}>Invite</button>
          </form>
          <p className="text-sm text-stone-500">Your partner signs in with this email to accept the invitation.</p>
          {home.pending.map(i => <div key={i.id} className="flex items-center gap-2">
            <span className="min-w-0 flex-1 truncate">{i.email} · pending</span>
            <button className={quiet} onClick={() => mutation.mutate({ method: 'DELETE', path: `/invitations/${i.id}` })}>Revoke</button>
          </div>)}
        </>}
      </section>
      <form className={`space-y-3 ${card}`} onSubmit={save}>
        <h2 className="font-display text-xl font-bold">{editing ? 'Edit shared item' : 'Add shared item'}</h2>
        <div className="grid grid-cols-[2fr_3fr] gap-3">
        <select aria-label="List" className={field} value={kind} onChange={e => setKind(e.target.value as Kind)}>
          {kinds.map(k => <option key={k.id} value={k.id}>{k.label}</option>)}
        </select>
        <input aria-label="Date" className={field} type="date" value={due} onChange={e => setDue(e.target.value)} />
        </div>
        <input className={field + ' w-full'} required maxLength={160} placeholder="Name" value={name} onChange={e => setName(e.target.value)} />
        <input className={field + ' w-full'} maxLength={500} placeholder="Amount or notes" value={detail} onChange={e => setDetail(e.target.value)} />
        <div className="flex flex-wrap gap-2">
        <button className={button} disabled={mutation.isPending}>{editing ? 'Save changes' : 'Add item'}</button>
        {editing && <button type="button" className={quiet} onClick={reset}>Cancel</button>}
        </div>
      </form>
      <section className={`space-y-3 ${card}`}>
        <h2 className="font-display text-xl font-bold">Start from your own lists</h2>
      <button className={quiet} disabled={mutation.isPending} onClick={() => {
        if (confirm('Copy your groceries, fridge items and upcoming meals into this household? All members will be able to see and edit the copies.'))
          mutation.mutate({ method: 'POST', path: '/import-personal' })
      }}>Copy my personal lists</button>
      <p className="text-sm text-stone-500">Copies your groceries, fridge and upcoming meals. The copies are shared and stay independent of your personal lists.</p>
      </section>
      </div>
      <div className="space-y-8">
      <section className="space-y-3">
        <h2 className={heading}>Recipes</h2>
        <p className="text-sm text-stone-500">Members can cook, plan and copy shared recipes. Only the owner can change them. To share one of yours, open it and choose Share with household.</p>
        {home.recipes.map(r => <div key={r.id} className={row}>
          <div className="min-w-0 flex-1"><Link className="font-semibold text-ember" to={`/recipes/${r.id}`}>{r.title}</Link>
            <p className="text-xs text-stone-400">Shared by {nameOf(r.owner_id)}</p></div>
          {r.owner_id === me?.id && <button className={quiet} disabled={mutation.isPending} onClick={() => mutation.mutate({ method: 'DELETE', path: `/recipes/${r.id}` })}>Stop sharing</button>}
        </div>)}
      </section>
      {kinds.map(k => <section key={k.id} className="space-y-3">
        <h2 className={heading}>{k.label}</h2>
        {!home.items.some(i => i.kind === k.id) && <p className="text-sm text-stone-500">Nothing shared yet.</p>}
        {home.items.filter(i => i.kind === k.id).map(i => <div key={i.id} className={row}>
          <input type="checkbox" className="h-5 w-5 shrink-0 accent-ember-bright" aria-label={`Mark ${i.name} complete`} checked={i.checked} onChange={e =>
            mutation.mutate({ method: 'PUT', path: `/items/${i.id}`, body: { ...i, checked: e.target.checked } })} />
          <div className="min-w-0 flex-1"><p className="font-semibold">{i.name}</p>
            {(i.detail || i.due_on) && <p className="text-sm text-stone-500">{[i.detail, i.due_on && `${dayLabel(i.due_on).weekday} ${dayLabel(i.due_on).date}`].filter(Boolean).join(' · ')}</p>}
            {byline(i) && <p className="text-xs text-stone-400">{byline(i)}</p>}</div>
          <button className={quiet} onClick={() => edit(i)}>Edit</button>
          <button className={quiet} onClick={() => {
            if (confirm(`Delete ${i.name}?`)) mutation.mutate({ method: 'DELETE', path: `/items/${i.id}?revision=${i.revision}` })
          }}>Delete</button>
        </div>)}
      </section>)}
      <button className={quiet} onClick={() => {
        if (confirm(home.is_owner ? 'Delete this household and all shared items for everyone?' : 'Leave this household?'))
          mutation.mutate({ method: home.is_owner ? 'DELETE' : 'POST', path: home.is_owner ? '' : '/leave' })
      }}>{home.is_owner ? 'Delete household' : 'Leave household'}</button>
      </div>
    </div>}
    </div>
  </div>
}
