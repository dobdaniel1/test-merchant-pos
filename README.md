# test-merchant-pos

[![android](https://github.com/dobdaniel1/test-merchant-pos/actions/workflows/ci.yml/badge.svg)](https://github.com/dobdaniel1/test-merchant-pos/actions/workflows/ci.yml)

A test merchant point-of-sale app for Android that takes keyed card payments through [payment-switch-simulator](https://github.com/dobdaniel1/payment-switch-simulator). It is the system under test for [test-merchant-pos-appium](https://github.com/dobdaniel1/test-merchant-pos-appium).

Kotlin, Jetpack Compose, OkHttp and kotlinx.serialization. Unit tests on JUnit 6.

## What it does

| Screen | What happens |
|---|---|
| Terminal setup | Switch URL, terminal ID, merchant ID and the terminal key from `PUT /v1/terminals/{id}`. The app checks the key with the switch before saving it |
| Sale | Amount keypad in minor units, sale or refund |
| Card | Card number and expiry keyed on the app's own keypad, checked (length, Luhn, MM/YY) before anything is sent |
| Receipt | Approved or declined, response code, auth code, RRN and STAN. An approved sale or refund can be voided until its batch is settled |
| History | The terminal's transactions from the switch, newest first, 20 at a time; older pages load as the list scrolls. Each shows its status (approved, declined, voided, reversed). Tap one to see or void it; back returns to the same place |

## Payment behaviour

- **STAN.** Six digits, 000001 to 999999, then back to 000001. Each number is saved to disk before the request leaves, so a crash never reuses one. At setup the app carries on from the switch's latest STAN for that terminal, so a reinstall does not repeat today's numbers (the switch would answer them as duplicates).
- **No reply means reverse.** If a sale was sent but no answer came within 10 seconds, the outcome is unknown. The app reverses it by terminal, STAN and business date (`POST /v1/reversals`, the REST form of an ISO 8583 0400) and tells the merchant nothing was charged. If the reversal cannot be sent either, it is queued and sent before the next transaction.
- **Not sent means nothing to reverse.** If the connection never opened, the app says nothing was charged and keeps the amount for another try.
- **Void is not reversal.** A void is the merchant cancelling an approved sale or refund before settlement (`POST /v1/transactions/{id}/void`, status `VOIDED`). A reversal is the terminal undoing a transaction whose outcome it does not know (status `REVERSED`). Receipts and history show them apart.
- **History pages by cursor.** Each older page asks for the transactions before the last one shown (`?before=<id>`), so a sale made while scrolling never repeats a row.
- **Duplicates.** A repeated terminal and STAN returns the original result; the receipt says so.
- **Revoked key.** A 401 after setup sends the terminal back to setup and forgets the key.

## Security

- **Terminal key only.** At setup the app calls an operator-only endpoint first: if the key works there, it is the operator key, and the app refuses it. A merchant device must never hold a key that can act for every terminal. It also refuses a key that belongs to another terminal.
- **Key at rest.** The key is encrypted with AES-GCM under a key held in the Android Keystore. Backup and device transfer are turned off.
- **No keyboard app.** The card screen has its own keypad and keeps the system keyboard closed, so the card number never passes through a keyboard app, which could log or learn it. Hardware keys and accessibility text entry (used by UI automation) still work.
- **Card data.** The card number and expiry live only in memory on the card screen. They are never written to the saved instance state, never logged (`toString` leaves them out) and never stored. Receipts and history show the masked PAN from the switch.
- **Screen capture.** `FLAG_SECURE` is on while the card screen is open, so screenshots, screen recording and the recent-apps thumbnail show nothing.
- **Network.** HTTPS everywhere, except cleartext to the local switch (`10.0.2.2`, `localhost`, `127.0.0.1`) through the network security config.
- **ASCII digits.** STAN and expiry are formatted with `Locale.ROOT`. With the device language set to Arabic, `"%06d"` would otherwise send Arabic-Indic digits, which the switch rejects.

## Testability

Every control has a Compose test tag, exposed as a resource ID (`testTagsAsResourceId`), so Appium and UI Automator find elements by ID: `setup_key`, `key_5`, `sale_charge`, `card_pan`, `receipt_status`, `history_<rrn>` and so on. Debug builds add a "Use test card" button that fills in the public Visa test card.

## Run it

Start the switch, then give the app a terminal and key:

```bash
cd ../payment-switch-simulator && docker compose -p switchsim up -d --build --wait
curl -s -X PUT localhost:8000/v1/terminals/POSTERM1 \
  -H "Authorization: Bearer local-operator-key" -H "Content-Type: application/json" \
  -d '{"merchant_id": "TESTMERCHANT001"}'
```

The reply holds `api_key`, shown once. Build and install on an emulator (JDK 17 to 21):

```bash
./gradlew installDebug
```

In the app the switch URL defaults to `http://10.0.2.2:8000`, the emulator's address for the test machine. Enter `POSTERM1`, `TESTMERCHANT001` and the key.

The switch declines purchases by the last two digits of the amount: `.05` do not honour, `.51` insufficient funds, `.61` over limit, `.91` issuer down. An expiry in the past is declined `54`.

## Tests

```bash
./gradlew testDebugUnitTest lintDebug
```

70 unit tests, each named as a "Check that ..." sentence: card checks, money, STAN, the HTTP client against MockWebServer (field names, bearer key, 401, 422 details, no reply versus unreachable, stale connections) and the view model against a fake switch (setup checks, STAN handling, reversal on no reply and its queue, revoked key, void, history pages). Lint runs with warnings as errors. End-to-end UI tests on an emulator live in [test-merchant-pos-appium](https://github.com/dobdaniel1/test-merchant-pos-appium).

## Found while building

Each was reproduced first, then fixed. Unit tests guard the logic; the keyboard and the delete key's description are checked on the emulator by [test-merchant-pos-appium](https://github.com/dobdaniel1/test-merchant-pos-appium).

| Finding | Fix |
|---|---|
| A sale sent on a kept-alive connection that the switch had just closed came back as "no reply", which would have reversed a sale for nothing. Uvicorn drops idle connections after 5 seconds; OkHttp's retry had been turned off to avoid sending a sale twice | Retry left on, since the switch answers a repeated terminal and STAN with the original result. Idle connections are dropped after 4 seconds |
| `"%06d"` formats with the device language, so on an Arabic phone the STAN went out in Arabic-Indic digits | `Locale.ROOT` for everything sent to the switch |
| The void confirmation dialog had no resource IDs, so UI automation could not press Void. A Compose dialog is its own window and does not inherit `testTagsAsResourceId` | The dialog sets it too |
| One endpoint served both a merchant's void and a system reversal, so they could not be told apart | The switch gained a void with its own status |
| Entering a card number lagged on the emulator. The app took 16 typed digits in 0.2 seconds; the delay was the system keyboard, which runs in its own process and dropped frames | The card screen has its own keypad and keeps the system keyboard closed |
| History showed only the latest 50 transactions. Paging by offset would repeat a row whenever a sale arrives between two pages, and a Compose list keyed by id crashes on a repeated key | The switch gained cursor paging (`before`); the app loads pages of 20 as the list scrolls |
| Void was offered on a sale whose batch was already settled, and the switch refused it (409) | The app reads `batch_id` and offers void only before settlement |
| The delete key's "Delete" description, set on the button, never reached accessibility tools: they saw only "⌫". Found by the Appium suite | The description is set on the key's label |

## Layout

```
app/src/main/java/io/github/dobdaniel1/merchantpos/
  domain/   Card (Luhn, mask, expiry), Money, Stan
  data/     SwitchApi (OkHttp), models, PosStore with the Keystore-backed AndroidPosStore
  ui/       PosViewModel (screens and payment logic), Compose screens
app/src/test/  JUnit 6 unit tests
```
