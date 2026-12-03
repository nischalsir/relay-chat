// Fills in the newest release from GitHub. Without it the button still goes to the latest release page.
(async () => {
  try {
    const response = await fetch('https://api.github.com/repos/nischalsir/relay-chat/releases/latest', {
      headers: { Accept: 'application/vnd.github+json' },
    })
    if (!response.ok) return
    const release = await response.json()
    const version = String(release.tag_name || '').replace(/^v/, '')
    const apk = (abi) => (release.assets || []).find((a) => a.name.endsWith(`-${abi}.apk`))
    const main = apk('arm64')
    const old = apk('arm32')
    if (main) {
      document.getElementById('download').href = main.browser_download_url
      const size = (main.size / 1048576).toFixed(0)
      document.getElementById('meta').textContent = `Version ${version} · ${size} MB · Android 8 or newer`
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
