(() => {
  const parts = location.pathname.split('/').filter(Boolean);
  const raw = (parts[1] || new URLSearchParams(location.search).get('u') || '').replace(/^@/, '').toLowerCase();
  const valid = /^[a-z0-9_]{3,20}$/.test(raw);
  const handle = document.getElementById('handle');
  const openBtn = document.getElementById('openBtn');
  if (valid) {
    handle.textContent = '@' + raw;
    openBtn.href = 'relay://add/' + encodeURIComponent(raw);
    document.title = '@' + raw + ' on Relay';
  } else {
    handle.textContent = 'Relay';
    openBtn.href = '/';
    openBtn.textContent = 'Download Relay';
  }
})();
