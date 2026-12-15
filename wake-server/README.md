# wake-server – budík s úkolem

Small companion server for the Hodiny launcher (runs on the home Raspberry Pi, separate from the printer server).
When an alarm with **Úkol** enabled rings, the clock registers it here. The alarm can be muted once for a minute;
it stops for good only after you scan a QR code hung in another room (kitchen) – the phone then opens a page with
3 quick math problems, and solving them finishes the alarm on the clock (morning print, light, radio).

Python standard library + `qrcode` for the printable page. State survives restarts (`./data`).

## Run on the RPi

```bash
cd wake-server
echo "WAKE_TOKEN=$(openssl rand -hex 16)" > .env
echo "PUBLIC_URL=http://192.168.0.101:8640" >> .env   # how the phone reaches the RPi
docker compose up -d --build
cat .env                                              # token → clock: Settings → Budík
```

Then on a PC open `http://192.168.0.101:8640/qr?t=<WAKE_TOKEN>`, print the QR code and hang it in the kitchen.
(The page can also generate a new code – the old one stops working.)

## API

| | |
|---|---|
| `POST /api/start` (Bearer) | alarm started `{"alarm": id}` |
| `GET /api/status` (Bearer) | `{"active", "scanned", "solved"}` – the clock polls every 2 s |
| `POST /api/cancel` (Bearer) | emergency stop from the clock (server was unreachable) |
| `GET /w/<key>` | opened by the QR code: marks scanned, shows the problems |
| `GET /qr?t=<token>` | printable QR page |

If the clock can't reach the server for 45 s while ringing, it offers an emergency stop, so a dead RPi never
leaves the alarm ringing for good.
