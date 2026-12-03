// Opened by the Relay app when someone creates an account. The app watches for relay:// and closes this page.
window.relayCheck = () => {
  window.turnstile.render('#check', {
    sitekey: '0x4AAAAAAGdssVNNiRrd7kXm',
    action: 'signup',
    theme: 'auto',
    callback: (token) => { window.location.href = 'relay://verified?token=' + encodeURIComponent(token) },
    'error-callback': () => { window.location.href = 'relay://failed' },
    'expired-callback': () => { window.location.href = 'relay://failed' },
  })
}
