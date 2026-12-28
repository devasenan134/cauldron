import { useEffect, useRef, useState } from 'react'
import { request } from '../api'
import { loadGoogle } from '../auth'

/** Browser sign-in for the Android app. Only a short-lived code returns to the app. */
export default function MobileSignIn() {
  const button = useRef<HTMLDivElement>(null)
  const [error, setError] = useState('')
  const [returnUrl, setReturnUrl] = useState('')
  const [attempt, setAttempt] = useState(0)
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    const flow = new URLSearchParams(window.location.search).get('flow') || ''
    if (!/^[A-Za-z0-9_-]{43}$/.test(flow)) {
      setError('Open sign-in from the Cauldron app to continue.')
      return
    }
    const meta = document.createElement('meta')
    meta.name = 'referrer'
    meta.content = 'no-referrer'
    document.head.append(meta)
    let active = true
    let submitting = false
    setError('')
    async function initialize() {
      try {
        const [config, google] = await Promise.all([
          request<{ client_id: string; nonce: string }>('GET', `/auth/mobile/${flow}`), loadGoogle(),
        ])
        if (!active || !button.current) return
        if (!config.client_id) throw new Error('Google sign-in unavailable')
        google.initialize({
          client_id: config.client_id,
          nonce: config.nonce,
          callback: async ({ credential }) => {
            if (!active || submitting) return
            submitting = true
            setBusy(true)
            setError('')
            try {
              const { code } = await request<{ code: string }>('POST', '/auth/mobile/complete', { flow_id: flow, credential })
              if (active) {
                const target = new URL('io.github.devasenan134.cauldron.auth://callback')
                target.searchParams.set('flow', flow)
                target.searchParams.set('code', code)
                setReturnUrl(target.toString())
              }
            } catch {
              if (active) setError('Sign-in could not be completed. Check that this Google account has access to Cauldron, or start again in the app.')
            } finally {
              submitting = false
              if (active) setBusy(false)
            }
          },
        })
        google.renderButton(button.current, { type: 'standard', theme: 'outline', size: 'large', text: 'continue_with' })
      } catch {
        if (active) setError('Could not load sign-in. Check your connection or start again in the app.')
      }
    }
    void initialize()
    return () => { active = false; meta.remove(); if (button.current) button.current.replaceChildren() }
  }, [attempt])

  return <main style={{ maxWidth: 480, margin: '12vh auto', padding: 24 }}>
    <h1>Sign in to Cauldron</h1>
    <p>Continue only if you started sign-in in the Cauldron app on this device.</p>
    {returnUrl ? <a href={returnUrl}>Return to Cauldron</a> : <div ref={button} />}
    {busy && <p role="status">Completing sign-in…</p>}
    {error && <p role="alert">{error}</p>}
    {error && /^[A-Za-z0-9_-]{43}$/.test(new URLSearchParams(window.location.search).get('flow') || '') &&
      <button onClick={() => setAttempt(n => n + 1)}>Retry</button>}
  </main>
}
