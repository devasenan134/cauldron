import { useState } from 'react'
import { needsHomeScreen, pushOn } from '../push'
import { setReminders, useRemindersOn } from '../reminders'

/** Turns this browser's kitchen notifications on or off. */
export default function ReminderToggle() {
  const on = useRemindersOn()
  const [message, setMessage] = useState('')
  const [closed, setClosed] = useState(pushOn) // also when the site is closed
  async function toggle() {
    setMessage('')
    if (on) { void setReminders(false); return }
    if (needsHomeScreen()) { setMessage('Add Cauldron to your Home Screen first (Share, then Add to Home Screen). Open it from there and turn this on.'); return }
    if (!('Notification' in window)) { setMessage('This browser has no notifications.'); return }
    if (await Notification.requestPermission() !== 'granted') { setMessage('Notifications are blocked for this site in your browser.'); return }
    setClosed(await setReminders(true))
  }
  return (
    <div>
      <button type="button" className="text-sm font-semibold text-ember hover:underline" onClick={() => void toggle()}>
        {on ? 'Turn off notifications' : 'Notify me about shopping and expiry'}
      </button>
      {on && <p className="text-xs text-stone-500">{closed ? 'Once a day from 9 in the morning, even when Cauldron is closed.' : 'Shown while Cauldron is open in this browser. The Android app also checks in the background.'}</p>}
      {message && <p role="status" className="text-xs text-stone-500">{message}</p>}
    </div>
  )
}
