import { createClient } from 'npm:@supabase/supabase-js@2'
import { GoogleGenAI } from 'npm:@google/genai@^3.5.0'

const DAILY_FREE_LIMIT = 20
const DEFAULT_MODEL = 'gemini-4-hydrogen'

type RecentTurn = {
  role: 'user' | 'model'
  text: string
  sent_at: string
}

type FaqItem = {
  q: string
  a: string
}

type AiContext = {
  ok: boolean
  reason?: string
  limitReached?: boolean
  verified?: boolean
  verifiedUntil?: string | null
  trialEligible?: boolean
  displayName?: string | null
  username?: string | null
  fee?: number | string | null
  currency?: string
  dailyLimit?: number
  usedToday?: number
  remaining?: number | null
  interactionId?: string | null
  recent?: RecentTurn[]
  faq?: FaqItem[]
}

async function sameSecret(given: string, expected: string): Promise<boolean> {
  const enc = new TextEncoder()
  const [a, b] = await Promise.all([
    crypto.subtle.digest('SHA-256', enc.encode(given)),
    crypto.subtle.digest('SHA-256', enc.encode(expected)),
  ])
  const va = new Uint8Array(a)
  const vb = new Uint8Array(b)
  let diff = 0
  for (let i = 0; i < va.length; i++) diff |= va[i] ^ vb[i]
  return diff === 0
}

function buildSystemInstruction(ctx: AiContext): string {
  const feeText = ctx.fee != null ? `${ctx.currency ?? 'NPR'} ${ctx.fee}/month` : 'monthly plan'
  const statusLine = ctx.verified
    ? `Verified account (active${ctx.verifiedUntil ? ` until ${ctx.verifiedUntil.slice(0, 10)}` : ''}) — Unlimited Relay AI.`
    : `Free account (${ctx.remaining ?? 0} of ${ctx.dailyLimit ?? DAILY_FREE_LIMIT} free Relay AI replies left today; ${ctx.trialEligible ? 'eligible for a 1-month FREE trial of Relay Verified' : '1-month free trial already used'}).`

  const faqBlock = (ctx.faq ?? [])
    .slice(0, 15)
    .map((f) => `- Q: ${f.q}\n  A: ${f.a}`)
    .join('\n')

  return [
    'You are Relay AI, the helpful, friendly AI assistant inside the Official Relay account on the Relay messaging app.',
    'You can help with ANYTHING — general knowledge, coding, writing, math, brainstorming, advice, translations (including English and Nepali), and everyday conversation — AND you are also the expert on the Relay app.',
    '',
    'Style:',
    '- Reply naturally, concisely, and warmly for a mobile chat screen. Use short paragraphs or compact bullets.',
    '- Match the user’s language (e.g., Nepali, Romanized Nepali, English, etc.).',
    '- Never claim you manually changed their account settings or approved a payment; guide them to the right button or command.',
    '- If the user wants a human on the Relay team, tell them they can tap "Talk to a person" anytime.',
    '- If the user asks how to clear AI memory, tell them they can type "new chat".',
    '',
    'Current user context:',
    `- Name: ${ctx.displayName || 'Relay user'}${ctx.username ? ` (@${ctx.username})` : ''}`,
    `- Membership: ${statusLine}`,
    '',
    'Relay app knowledge:',
    '- Privacy: 1:1 chats, groups, and voice/video calls are end-to-end encrypted (Signal protocol + WebRTC). Only this Official Relay chat is unencrypted so Relay AI and the Relay team can assist.',
    '- Free features for everyone: E2E chats & groups, voice/video calls, Cover Photos in Settings & Friend Details, Stories (up to 30s video, stickers, text, drawing, music, Close Friends), 24h Status Notes (up to 60 chars + music), 1-tap message translation, on-device voice note transcription, Passkeys, App Lock, Chat Backup, Starred messages, and 20 free Relay AI messages/day.',
    `- Relay Verified (${feeText}, first-time users get a 1-month FREE trial): blue Verified badge, Unlimited Relay AI, 300-char bio, 3-day username change cooldown (vs 15 days), 18 exclusive chat themes, custom gallery chat wallpapers, custom quick reaction emojis, 5 custom launcher app icons, pin up to 10 chats (vs 3), 60s video stories, 120-char notes + blue glow ring, story viewer search & reaction filter, HD media default, unlimited scheduled messages (vs 2), and priority Relay support.`,
    '- Shortcuts users can type in this chat: "Get verified", "Try free for 1 month", "Renew verification", "Verification status", "Report a problem", "Send feedback", "Talk to a person", "menu", "new chat".',
    faqBlock ? `\nOfficial Relay FAQ:\n${faqBlock}` : '',
  ].join('\n')
}

function pickChips(userText: string, replyText: string, ctx: AiContext): string[] {
  const combined = `${userText} ${replyText}`.toLowerCase()
  const chips: string[] = []

  if (/\b(verif|badge|trial|perk|upgrade|unlimited|theme|app icon|renew)\b/.test(combined)) {
    if (!ctx.verified) {
      chips.push(ctx.trialEligible ? 'Try free for 1 month' : 'Get verified')
    } else if (/\b(renew|expir|status)\b/.test(combined)) {
      chips.push('Verification status')
    }
  }
  if (/\b(bug|crash|broken|not working|error|issue|problem)\b/.test(combined)) {
    chips.push('Report a problem')
  }
  if (/\b(human|person|support|team|admin|payment|receipt|esewa)\b/.test(combined)) {
    chips.push('Talk to a person')
  }
  return chips.slice(0, 3)
}

function formatHistoryPrompt(recent: RecentTurn[], latestUserText: string): string {
  const prior = recent.slice(0, -1).slice(-8)
  if (prior.length === 0) return latestUserText
  const transcript = prior
    .map((t) => `${t.role === 'model' ? 'Relay AI' : 'User'}: ${t.text}`)
    .join('\n')
  return `Recent conversation context:\n${transcript}\n\nLatest user message:\n${latestUserText}`
}

Deno.serve(async (req) => {
  if (req.method !== 'POST') {
    return new Response('method_not_allowed', { status: 405 })
  }

  const expected = Deno.env.get('PUSH_HOOK_SECRET') ?? ''
  if (expected.length < 32 || !(await sameSecret(req.headers.get('x-hook-secret') ?? '', expected))) {
    return new Response('forbidden', { status: 403 })
  }

  let body: { user_id?: string; text?: string }
  try {
    body = await req.json()
  } catch {
    return Response.json({ error: 'invalid_json' }, { status: 400 })
  }

  const userId = body.user_id?.trim()
  const userText = body.text?.trim()
  if (!userId || !userText) {
    return Response.json({ error: 'missing_fields' }, { status: 400 })
  }

  const db = createClient(Deno.env.get('SUPABASE_URL')!, Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!, {
    auth: { persistSession: false },
  })

  const { data: ctxData, error: ctxErr } = await db.rpc('relay_ai_context', {
    p_user_id: userId,
    p_daily_limit: DAILY_FREE_LIMIT,
  })
  if (ctxErr || !ctxData) {
    console.error('relay_ai_context failed', ctxErr)
    return Response.json({ error: 'context_failed' }, { status: 500 })
  }

  const ctx = ctxData as AiContext
  if (!ctx.ok) {
    return Response.json({ skipped: ctx.reason ?? 'not_ok' })
  }

  if (ctx.limitReached) {
    const cta = ctx.trialEligible ? 'Try free for 1 month' : 'Get verified'
    const limitMsg = ctx.trialEligible
      ? `You've used all ${ctx.dailyLimit ?? DAILY_FREE_LIMIT} free Relay AI messages for today (resets at midnight UTC).\n\nWant unlimited Relay AI plus the blue Verified badge, exclusive themes, custom app icons, and 60s stories? Start your 1-month free trial below!`
      : `You've used all ${ctx.dailyLimit ?? DAILY_FREE_LIMIT} free Relay AI messages for today (resets at midnight UTC).\n\nUpgrade to Relay Verified for unlimited Relay AI and all Verified perks.`
    await db.rpc('relay_ai_reply', {
      p_user_id: userId,
      p_text: limitMsg,
      p_chips: [cta, 'Talk to a person'],
      p_interaction_id: null,
      p_needs_admin: false,
    })
    return Response.json({ ok: true, limitReached: true })
  }

  const apiKey = Deno.env.get('GEMINI_API_KEY')?.trim()
  if (!apiKey) {
    console.error('relay-ai: GEMINI_API_KEY is not configured')
    await db.rpc('relay_ai_reply', {
      p_user_id: userId,
      p_text: 'Relay AI is being set up right now. You can still use shortcuts below or talk directly with the Relay team!',
      p_chips: ['Get verified', 'Report a problem', 'Talk to a person'],
      p_interaction_id: null,
      p_needs_admin: true,
    })
    return Response.json({ error: 'gemini_not_configured' }, { status: 503 })
  }

  const ai = new GoogleGenAI({ apiKey })
  const model = Deno.env.get('RELAY_AI_MODEL')?.trim() || DEFAULT_MODEL
  const systemInstruction = buildSystemInstruction(ctx)

  let replyText = ''
  let nextInteractionId: string | null = null

  try {
    if (ctx.interactionId) {
      try {
        const interaction = await ai.interactions.create({
          model,
          input: userText,
          previous_interaction_id: ctx.interactionId,
          system_instruction: systemInstruction,
          generation_config: { max_output_tokens: 900 },
        })
        replyText = (interaction.output_text ?? '').trim()
        nextInteractionId = interaction.id ?? null
      } catch (chainErr) {
        console.warn('relay-ai: previous_interaction_id failed, retrying fresh', chainErr)
      }
    }

    if (!replyText) {
      const seededInput = formatHistoryPrompt(ctx.recent ?? [], userText)
      const interaction = await ai.interactions.create({
        model,
        input: seededInput,
        system_instruction: systemInstruction,
        generation_config: { max_output_tokens: 900 },
      })
      replyText = (interaction.output_text ?? '').trim()
      nextInteractionId = interaction.id ?? null
    }
  } catch (err) {
    console.error('relay-ai: Gemini error', err)
    await db.rpc('relay_ai_reply', {
      p_user_id: userId,
      p_text: 'Sorry, Relay AI had trouble replying just now. Please try again in a moment, or tap below to reach the Relay team.',
      p_chips: ['Talk to a person', 'menu'],
      p_interaction_id: null,
      p_needs_admin: false,
    })
    return Response.json({ error: 'gemini_failed' }, { status: 502 })
  }

  if (!replyText) {
    replyText = 'I couldn’t generate a response for that. Could you try rephrasing?'
  }

  // Soft heads-up on the user's very last free reply of the day
  if (!ctx.verified && ctx.remaining === 0) {
    replyText += `\n\n_(That was your last free Relay AI message for today — resets at midnight UTC, or unlock unlimited AI with Relay Verified.)_`
  }

  const chips = pickChips(userText, replyText, ctx)
  const { error: replyErr } = await db.rpc('relay_ai_reply', {
    p_user_id: userId,
    p_text: replyText.slice(0, 3900),
    p_chips: chips,
    p_interaction_id: nextInteractionId,
    p_needs_admin: false,
  })
  if (replyErr) {
    console.error('relay_ai_reply failed', replyErr)
    return Response.json({ error: 'reply_save_failed' }, { status: 500 })
  }

  return Response.json({ ok: true, model, interactionId: nextInteractionId })
})
