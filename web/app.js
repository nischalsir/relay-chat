// Fills in the newest release from GitHub. Without it the button still goes to the latest release page.
(async () => {
  // Preserve ?ref=<username> invite link across APK download so friends can 1-tap open Relay & both get the invite reward.
  const rawRef = (new URLSearchParams(location.search).get('ref') || '').replace(/^@/, '').trim().toLowerCase()
  const ref = /^[a-z0-9_]{3,20}$/.test(rawRef) ? rawRef : null
  if (ref) {
    const banner = document.getElementById('ref-banner')
    const refText = document.getElementById('ref-text')
    const refOpen = document.getElementById('ref-open')
    const step3 = document.getElementById('install-step-3')
    if (refText) refText.textContent = `@${ref} invited you to Relay — install Relay and you both get 3 days of Relay Verified.`
    if (banner) banner.hidden = false
    if (refOpen) {
      refOpen.href = `relay://add/${encodeURIComponent(ref)}?ref=${encodeURIComponent(ref)}`
      refOpen.textContent = `After installing, tap here to open Relay with the invite`
      refOpen.hidden = false
    }
    if (step3) {
      step3.textContent = `Tap Install, then come back and tap the invite button above so you and @${ref} both get 3 days of Relay Verified.`
    }
  }

  try {
    const response = await fetch('https://api.github.com/repos/nischalsir/relay-chat/releases/latest', {
      headers: { Accept: 'application/vnd.github+json' },
    })
    if (!response.ok) return
    const release = await response.json()
    if (release.draft || release.prerelease) return
    const version = String(release.tag_name || '').replace(/^v/, '')
    const safeUrl = (u) => typeof u === 'string' && u.startsWith('https://github.com/nischalsir/relay-chat/releases/download/')
    const apk = (suffixes) => (release.assets || []).find((a) =>
      typeof a?.name === 'string' && suffixes.some((s) => a.name.endsWith(s)) && safeUrl(a.browser_download_url))
    const main = apk(['-arm64.apk', 'arm64-v8a-release.apk', 'arm64-v8a.apk'])
    const old = apk(['-arm32.apk', 'armeabi-v7a-release.apk', 'armeabi-v7a.apk'])
    if (main) {
      document.getElementById('download').href = main.browser_download_url
      const sizeText = Number.isFinite(main.size) && main.size > 0 ? `${(main.size / 1048576).toFixed(0)} MB · ` : ''
      document.getElementById('meta').textContent = `Version ${version} · ${sizeText}Android 8 or newer`
    }
    if (old) {
      document.getElementById('arm32').href = old.browser_download_url
      document.getElementById('other').hidden = false
    }
    if (release.body) {
      document.getElementById('whats-new-title').textContent = `What's new in ${version}`
      document.getElementById('notes').textContent = release.body.replace(/\r/g, '')
      document.getElementById('whats-new').hidden = false
    }
  } catch (_) {
    // Offline or rate-limited: the plain link to the latest release still works.
  }
})()
