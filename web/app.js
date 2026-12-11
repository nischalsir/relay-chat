// Fills in the newest release from GitHub. Without it the button still goes to the latest release page.
(async () => {
  try {
    const response = await fetch('https://api.github.com/repos/nischalsir/relay-chat/releases/latest', {
      headers: { Accept: 'application/vnd.github+json' },
    })
    if (!response.ok) return
    const release = await response.json()
    if (release.draft || release.prerelease) return
    const version = String(release.tag_name || '').replace(/^v/, '')
    const safeUrl = (u) => typeof u === 'string' && u.startsWith('https://github.com/nischalsir/relay-chat/releases/download/')
    const apk = (abi) => (release.assets || []).find((a) => typeof a?.name === 'string' && a.name.endsWith(`-${abi}.apk`) && safeUrl(a.browser_download_url))
    const main = apk('arm64')
    const old = apk('arm32')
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
