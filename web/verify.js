// Opened by the Relay app when someone creates an account. The app watches for relay:// and closes this page.
(() => {
  let settled = false
  const fail = () => {
    if (settled) return
    settled = true
    window.location.href = 'relay://failed'
  }
  const loadTimer = setTimeout(fail, 45000)

  const script = document.getElementById('turnstile-script')
  if (script) script.addEventListener('error', fail)

  window.relayCheck = () => {
    clearTimeout(loadTimer)
    if (!window.turnstile || typeof window.turnstile.render !== 'function') return fail()
    try {
      window.turnstile.render('#check', {
        sitekey: '0x4AAAAAAGdssVNNiRrd7kXm',
        action: 'signup',
        theme: 'auto',
        callback: (token) => {
          if (settled) return
          settled = true
          window.location.href = 'relay://verified?token=' + encodeURIComponent(token)
        },
        'error-callback': fail,
        'expired-callback': fail,
        'timeout-callback': fail,
        'unsupported-callback': fail,
      })
    } catch {
      fail()
    }
  }
})()
