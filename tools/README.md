# Debug event server

Tiny local sink for MediaGrab **debug** builds. The app posts one JSON line per event; this
server prints them, appends them to `events.jsonl` and serves a live dashboard. Stdlib only —
nothing to install.

```bash
python3 tools/event-server.py --host 0.0.0.0 --port 8787
```

On start it prints the URLs to use:

```
  app endpoint : http://192.168.18.81:8787
  dashboard    : http://192.168.18.81:8787/
  health check : http://192.168.18.81:8787/health   <- open this on the phone first
```

## Connect a phone

1. Phone and computer on the **same Wi-Fi / same subnet**.
2. Open `http://<that-ip>:8787/health` in the **phone's browser**. `{"ok":true,...}` means the
   network path works; if it fails, see Troubleshooting.
3. Point the app at it — either:
   * **no rebuild:** Settings → *Developer · event log* → paste the URL → **Save**, or
   * **baked in:** `./gradlew :app:installDebug -PdebugLogUrl=http://192.168.18.81:8787`
4. Tap **Send test event**. It should appear in the terminal and on the dashboard.

USB instead of Wi-Fi: `adb reverse tcp:8787 tcp:8787` and use `http://127.0.0.1:8787`.
(The app still needs adb to install — USB cable or `adb pair` for wireless debugging.)

## Endpoints

| Method | Path | Purpose |
| --- | --- | --- |
| POST | `/events` | NDJSON body (one event per line) or a JSON array; replies `202 {"accepted":n}` |
| GET | `/events?since=N` | events after index N, plus `next` for polling |
| GET | `/health` | `{"ok":true,"events":N,"token_required":bool}` |
| GET | `/` | auto-refreshing dashboard |

## Options

```
--host 0.0.0.0     bind address (0.0.0.0 = reachable from the LAN)
--port 8787
--out events.jsonl where to append (default: next to this script)
--token SECRET     require `X-Debug-Token: SECRET` (use on shared Wi-Fi)
--quiet            write to the file only
--no-color         plain output (also automatic when piped)
```

## Events you will see

`app_start` · `intent_received` · `resolve_started` / `resolve_ok` / `resolve_failed` ·
`format_selected` · `download_enqueued` · `download_started` · `download_progress`
(throttled to ~10% or 2s) · `conversion_started` / `conversion_failed` · `download_completed` /
`download_failed` / `download_cancelled` · `publish_ok` / `publish_failed` · `worker_result` ·
`permission_result` · `projection_consent` · `bubble_started` / `bubble_stopped` ·
`session_listener_connected` / `now_playing` · `record_started` / `record_stopped` · `test_event` ·
`app_crash`

Every event carries `event`, `ts` (epoch ms) and `session` (6 hex chars per app launch); the
server adds `_recv` and `_remote`.

## Privacy

URLs are redacted **in the app** before they leave it (query string and fragment stripped, path
truncated to 120 chars). Nothing is sent at all from release builds — `Telemetry.disabled()` is
used there, so no socket is ever opened. `events.jsonl` is git-ignored.

## Troubleshooting

| Symptom | Cause / fix |
| --- | --- |
| browser can't open `/health` | different subnet, guest SSID with client isolation, or a firewall: `sudo ufw allow 8787/tcp` |
| worked earlier, stopped | DHCP gave the machine a new IP — re-read the startup banner and update Settings |
| nothing arrives, app fine | Settings → *Developer* → *Send events* is off, or the URL has no scheme (`http://…`) |
| `event POST failed` in logcat | server not running / wrong port; the app drops events and keeps going, by design |
| no events in a build you installed before | the first fix needs a reinstall (new code); afterwards the URL is editable at runtime |
