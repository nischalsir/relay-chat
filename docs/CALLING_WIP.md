# Calling: work in progress (2026-12-01)

- Server side done and tested locally: `20261201160144_calls.sql`, `ice-servers`, `push-dispatch`. Not deployed.
- `core/calling/` has RtcSession, CallServer and CallController. **Never compiled, not in settings.gradle.kts.**
- `CallController.first(...)` is a placeholder to replace with `platform.visible.first()`.
- Still needed: build file, `CallHint`/`CallHints` from SyncEngine (and a public `attempt`), CallAudio, CallPlatform
  (service, notifications), video surfaces, Hilt wiring, manifest permissions, accept permission prompt, in-app audio
  banner, lock-screen flags, device tests with two clients, then `Features.calls = true`.
- Map the server codes in_call, call_over, invalid_call in Errors.kt.
- Media needs `push`, `media` and `calls` migrations and `storage-cleanup` deployed before any release build.
