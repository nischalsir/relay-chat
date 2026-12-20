export type ChatMessage = { role: 'system' | 'user' | 'assistant'; content: string }
export type RecentTurn = { role: 'user' | 'model'; text: string; sent_at: string }

const RESET = /^\W*(new chat|reset chat|reset ai|clear ai|reset)\W*$/i
const FAILURE = /^(Sorry, Relay AI had trouble|Relay AI is being set up|I couldn't come up with an answer)/
const HOUR = 3_600_000

/** "(3 days later) " before a message that came after a long break; nothing within the same talk. */
function pause(from: string | undefined, to: string): string {
  const gap = from ? Date.parse(to) - Date.parse(from) : 0
  if (!(gap >= 6 * HOUR)) return ''
  const days = Math.round(gap / (24 * HOUR))
  return days < 1 ? '(some hours later) ' : `(${days} day${days === 1 ? '' : 's'} later) `
}

/**
 * The earlier messages of this chat for the model: the last 30 since "new chat", without the message being answered and
 * without Relay AI's own error messages. Messages in a row from one side become one, as some models need.
 */
export function historyMessages(recent: RecentTurn[], userText: string): ChatMessage[] {
  const turns = recent.filter((t) => t.text?.trim())
  const last = turns.at(-1)
  if (last && last.role !== 'model' && last.text.trim() === userText.trim()) turns.pop()
  const reset = turns.findLastIndex((t) => t.role !== 'model' && RESET.test(t.text.trim()))
  const out: ChatMessage[] = []
  let before: string | undefined
  for (const t of turns.slice(reset + 1).filter((t) => !(t.role === 'model' && FAILURE.test(t.text.trim()))).slice(-30)) {
    const role = t.role === 'model' ? 'assistant' : 'user'
    const content = (role === 'user' ? pause(before, t.sent_at) : '') + t.text.trim().slice(0, 2000)
    const prev = out.at(-1)
    if (prev?.role === role) prev.content += `\n${content}`
    else out.push({ role, content })
    before = t.sent_at
  }
  return out
}

/** Asks the models in order until one answers. A refused key (401, 403) would be refused again, so that stops at once. */
export async function askWithBackup(models: string[], ask: (model: string) => Promise<string>): Promise<{ text: string; model: string }> {
  let failure: unknown = null
  const order = [...new Set(models)]
  for (const model of order) {
    try {
      const text = await ask(model)
      if (text.trim()) return { text, model }
      console.warn(`relay-ai: ${model} gave an empty answer`)
    } catch (err) {
      failure = err
      console.error(`relay-ai: ${model} failed`, err)
      if (/model_http_40[13]\b/.test(String(err))) break
    }
  }
  if (failure) throw failure
  return { text: '', model: order[0] }
}

/** What Relay AI is told about getting Verified by watching ads. */
export function adsLine(open: boolean | undefined): string | null {
  if (open === undefined) return null
  return open
    ? '- Watching ads for Relay Verified: available now in Settings → Free Verified.'
    : "- Watching ads for Relay Verified: NOT available yet. Never tell anyone to watch ads now; say it isn't available yet and that inviting a friend works today."
}
