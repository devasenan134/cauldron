import { useState } from 'react'
import { setReminders, useRemindersOn } from '../reminders'

/** Turns this browser's kitchen notifications on or off. */
export default function ReminderToggle() {
  const on = useRemindersOn()
  const [message, setMessage] = useState('')
  async function toggle() {
    setMessage('')
    if (on) { setReminders(false); return }
    if (!('Notification' in window)) { setMessage('This browser has no notifications.'); return }
    if (await Notification.requestPermission() !== 'granted') { setMessage('Notifications are blocked for this site in your browser.'); return }
    setReminders(true)
  }
  return (
    <div>
      <button type="button" className="text-sm font-semibold text-ember hover:underline" onClick={() => void toggle()}>
        {on ? 'Turn off notifications' : 'Notify me about shopping and expiry'}
      </button>
      {on && <p className="text-xs text-stone-500">Shown while Cauldron is open in this browser. The Android app also checks in the background.</p>}
      {message && <p role="status" className="text-xs text-stone-500">{message}</p>}
    </div>
  )
}
