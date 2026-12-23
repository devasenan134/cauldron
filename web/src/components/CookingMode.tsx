import { useEffect, useRef, useState } from 'react'
import type { Step } from '../api'
import { Button } from './ui'
import { useSpeechInput } from '../useSpeechInput'

export default function CookingMode({ title, steps, onClose }: { title: string; steps: Step[]; onClose: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null)
  const [index, setIndex] = useState(0)
  const [reading, setReading] = useState(false)
  const step = steps[index]
  const speech = useSpeechInput((text) => {
    const command = text.toLowerCase().replace(/[.!?]+$/, '')
    if (command === 'next' || command === 'next step') setIndex((i) => Math.min(steps.length - 1, i + 1))
    if (command === 'previous' || command === 'previous step') setIndex((i) => Math.max(0, i - 1))
    if (command === 'repeat' || command === 'read step') {
      if (reading && 'speechSynthesis' in window && step) {
        window.speechSynthesis.cancel()
        window.speechSynthesis.speak(new SpeechSynthesisUtterance(step.text))
      } else setReading(true)
    }
  }, true)

  useEffect(() => {
    const el = dialog.current
    el?.showModal()
    return () => { el?.close(); window.speechSynthesis?.cancel() }
  }, [])

  useEffect(() => {
    if (!reading || !step || !('speechSynthesis' in window)) return
    window.speechSynthesis.cancel()
    window.speechSynthesis.speak(new SpeechSynthesisUtterance(step.text))
    return () => window.speechSynthesis.cancel()
  }, [reading, step])

  return (
    <dialog ref={dialog} onCancel={onClose} className="m-auto w-[min(95vw,48rem)] rounded-3xl bg-paper p-6 text-ink shadow-xl backdrop:bg-black/60"
      onKeyDown={(e) => {
        if (e.key === 'ArrowRight') setIndex((i) => Math.min(steps.length - 1, i + 1))
        if (e.key === 'ArrowLeft') setIndex((i) => Math.max(0, i - 1))
      }}>
      <div className="flex items-center justify-between gap-3">
        <p className="font-semibold">{title}</p>
        <Button variant="ghost" onClick={onClose}>Close</Button>
      </div>
      <div className="my-5 h-2 overflow-hidden rounded-full bg-sand">
        <div className="h-full bg-ember-bright" style={{ width: `${100 * (index + 1) / steps.length}%` }} />
      </div>
      <p className="text-sm text-stone-500">Step {index + 1} of {steps.length}</p>
      <h2 className="mt-3 font-display text-3xl font-bold">{step?.title || 'Cooking step'}</h2>
      <p aria-live="polite" className="my-5 min-h-32 whitespace-pre-line text-xl leading-relaxed">{step?.text}</p>
      {'speechSynthesis' in window && (
        <label className="mb-5 flex items-center gap-2">
          <input type="checkbox" checked={reading} onChange={(e) => setReading(e.target.checked)} />
          Read steps aloud
        </label>
      )}
      {speech.available && <div className="mb-4">
        <Button variant="ghost" onClick={speech.toggle}>{speech.listening ? 'Stop voice control' : 'Enable voice control'}</Button>
        <p className="text-xs text-stone-500">Say “next step”, “previous step” or “repeat”.</p>
        <p className="text-xs text-stone-500">Your browser may send speech to its recognition provider.</p>
        {speech.error && <p role="alert">{speech.error}</p>}
      </div>}
      <div className="grid grid-cols-2 gap-3">
        <Button variant="ghost" disabled={index === 0} onClick={() => setIndex((i) => i - 1)}>Previous</Button>
        <Button variant="accent" onClick={() => index === steps.length - 1 ? onClose() : setIndex((i) => i + 1)}>
          {index === steps.length - 1 ? 'Finish' : 'Next step'}
        </Button>
      </div>
    </dialog>
  )
}
