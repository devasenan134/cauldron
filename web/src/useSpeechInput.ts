import { useEffect, useRef, useState } from 'react'

type SpeechResult = { isFinal: boolean; 0: { transcript: string } }
type SpeechEvent = { resultIndex: number; results: ArrayLike<SpeechResult> }
type Recognition = {
  lang: string
  continuous: boolean
  interimResults: boolean
  onresult: ((event: SpeechEvent) => void) | null
  onerror: (() => void) | null
  onend: (() => void) | null
  start: () => void
  stop: () => void
}
type SpeechWindow = Window & {
  SpeechRecognition?: new () => Recognition
  webkitSpeechRecognition?: new () => Recognition
}

export function useSpeechInput(onText: (text: string) => void, continuous = false) {
  const callback = useRef(onText)
  useEffect(() => { callback.current = onText }, [onText])
  const recognition = useRef<Recognition | null>(null)
  const [listening, setListening] = useState(false)
  const [error, setError] = useState('')
  const Speech = (window as SpeechWindow).SpeechRecognition ?? (window as SpeechWindow).webkitSpeechRecognition
  useEffect(() => () => { recognition.current?.stop() }, [])
  function toggle() {
    if (listening) { recognition.current?.stop(); setListening(false); return }
    if (!Speech) { setError('Speech input is unavailable in this browser.'); return }
    const instance = new Speech()
    instance.lang = navigator.language
    instance.continuous = continuous
    instance.interimResults = false
    instance.onresult = (event) => {
      for (let i = event.resultIndex; i < event.results.length; i++) {
        if (event.results[i].isFinal) callback.current(event.results[i][0].transcript.trim())
      }
    }
    instance.onerror = () => { setError('Speech input failed or microphone access was declined.'); setListening(false) }
    instance.onend = () => setListening(false)
    recognition.current = instance
    try { instance.start(); setError(''); setListening(true) }
    catch { setError('Could not start speech input.'); setListening(false) }
  }
  return { available: !!Speech, listening, error, toggle }
}
