import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router-dom'
import { api, type CookIdea } from '../api'
import { plural, thumb } from '../format'
import { refreshKitchen } from '../kitchen'
import { Button, SectionTitle } from './ui'

const FEW = 6

/** Recipes to make with what's in the fridge: the ones with everything in first. */
export default function CookIdeas() {
  const ideas = useQuery({ queryKey: ['cook-ideas'], queryFn: api.cookIdeas })
  const [all, setAll] = useState(false)
  const list = ideas.data ?? []
  if (!list.length) return null
  const ready = list.filter((i) => !i.missing.length && !i.short.length).length
  return (
    <section className="mb-8">
      <SectionTitle action={list.length > FEW && (
        <button className="font-semibold text-ember hover:underline" onClick={() => setAll(!all)}>{all ? 'Show fewer' : `Show all ${list.length}`}</button>
      )}>What you can cook</SectionTitle>
      <p className="-mt-2 mb-4 text-sm text-stone-500">
        {ready ? `You have everything for ${plural(ready, 'recipe')}. ` : ''}For the servings each recipe is written for. Salt, pepper, oil, sugar and water aren't counted, and spices are listed to check.
      </p>
      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
        {(all ? list : list.slice(0, FEW)).map((i) => <Idea key={i.id} idea={i} />)}
      </div>
    </section>
  )
}

function Idea({ idea }: { idea: CookIdea }) {
  const qc = useQueryClient()
  const add = useMutation({
    mutationFn: async () => {
      for (const name of idea.missing) await api.addGrocery({ name })
      for (const s of idea.short) await api.addGrocery({ name: s.name, amount: s.buy })
    },
    onSettled: () => refreshKitchen(qc),
  })
  const total = idea.have.length + idea.missing.length
  const ready = !idea.missing.length && !idea.short.length
  return (
    <article className="flex flex-col rounded-3xl bg-paper p-3">
      <Link to={`/recipes/${idea.id}`} className="flex items-center gap-3">
        {idea.image_url ? <img src={thumb(idea.image_url, 140)} alt="" className="h-16 w-16 shrink-0 rounded-2xl bg-sand object-cover" />
          : <span aria-hidden className="grid h-16 w-16 shrink-0 place-items-center rounded-2xl bg-sand text-2xl">🍲</span>}
        <span className="min-w-0 flex-1">
          <span className="line-clamp-2 font-semibold leading-snug">{idea.title}</span>
          <span className={`block text-xs font-semibold ${ready ? 'text-ember' : 'text-stone-500'}`}>
            {ready ? 'You have everything' : idea.missing.length ? `${idea.have.length} of ${total} ingredients` : 'Not enough of everything'}{idea.total_minutes ? ` · ${idea.total_minutes} min` : ''}
          </span>
        </span>
      </Link>
      {idea.use_soon.length > 0 && <p className="mt-2 px-1 text-xs font-semibold text-pink-deep">Uses up {idea.use_soon.join(', ')}</p>}
      {idea.cupboard.length > 0 && <p className="mt-2 line-clamp-1 px-1 text-xs text-stone-500">Check the cupboard for {idea.cupboard.join(', ')}</p>}
      {!ready && (
        <div className="mt-auto flex items-end gap-3 px-1 pt-2">
          <p className="line-clamp-3 min-w-0 flex-1 text-xs text-stone-500">
            {idea.missing.length > 0 && `Missing ${idea.missing.join(', ')}. `}
            {idea.short.length > 0 && `Not enough ${idea.short.map((s) => `${s.name} (${s.have} of ${s.need})`).join(', ')}.`}
          </p>
          <Button variant="ghost" className="shrink-0 px-3! py-1.5! text-xs!" disabled={add.isPending || add.isSuccess} onClick={() => add.mutate()}>
            {add.isSuccess ? 'Added' : 'Add missing'}
          </Button>
        </div>
      )}
      {add.isError && <p role="alert" className="mt-1 px-1 text-xs text-danger">Couldn't add them all. Check your list.</p>}
    </article>
  )
}
