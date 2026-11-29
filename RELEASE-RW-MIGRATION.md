# RW client migration (Android and Windows)

The native clients use RW's `/api/client/auth/email/password`, email registration and confirmation, `/api/client/auth/telegram` and status polling, `/api/client/auth/totp`, `/api/client/me`, `/api/client/subscriptions`, catalog, quote, checkout, top-up and device endpoints. The shared adapter is selected for the owned `unclemisha.ru` service and explicit `botType=rw`. Other providers retain their adapters.

RW account sessions are separate from legacy sessions. Upgrading requires signing in again. Expired sessions are cleared; subscription links are never exchanged for account privileges. Importing a subscription link is an account-less VPN mode and cannot read balances or mutate account data. Keystore/DPAPI protection remains in place. No client authentication or payment is forwarded to the old database.

Referral links come from RW's authenticated `/api/client/m/referral/me` endpoint. The website invitation has the same `/?ref=CODE` format as the cabinet; the Telegram link is used exactly as RW returns it. Both display QR codes inside the application so another phone can scan them. Personal subscription sharing shows the selected subscription URL as an on-screen QR code. QR dialogs have a Close button and do not start a share sheet.

The RW adapter is not ready for a general rollout: native roulette, support, options, trial challenge and email-linking flows still need migration. Those legacy operations are deliberately not called. Keep this change isolated until the remaining client features have been ported. This work does not restart or switch the production RW container.

Checks: `./gradlew -PwithDesktop=true :core:coreChecks :desktop:compileKotlin :desktop:rwChecks`. `rwChecks` exercises the real shared adapter over a local HTTPS server with a test certificate, including native bearer sessions, expired-session handling, 2FA and isolated subscription imports. It creates no production accounts or payments. Normal Android compilation and signed release checks remain in the build workflow. Device login and VPN smoke checks remain necessary before a rollout.
