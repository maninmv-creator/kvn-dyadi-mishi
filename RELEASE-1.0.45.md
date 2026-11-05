# Release 1.0.45 (46)

Published 5 November 2026 at https://app.unclemisha.ru. Live configuration remains version 10 and keeps the working v2rayNG/2.0.9 subscription User-Agent.

Changes:

- Balance button has a centred «Баланс» caption above the amount followed by «рублей».
- Windows home has equal left/right service and server panels, with a larger bear connection control in the centre. A transparent round bear is bundled in Android and Windows; it also provides the immediate/offline image fallback.
- Cabinet uses a dashboard-grid icon; Profile uses a person icon. Tooltips explain navigation, ping and password visibility actions (hover on Windows, long press where supported on Android).
- «Приложения без VPN» is available directly under the Windows traffic mode selector.
- Contacts opens four described buttons: service Telegram bot, news group, website cabinet and Mikhail Manin.
- TUN is the default for a new Windows configuration. An explicitly saved prior proxy preference is retained.
- Windows registers its installed executable for current-user startup with --background. On subsequent Windows sign-in it stays in the tray, refreshes the saved account's subscription, probes the selected server, starts other pings and requests connection. It retries loading a subscription up to four 45-second waits. A user can disable startup in More; that choice survives logout.
- The window close button always hides to tray. Quit is available from the tray menu. An embedded cabinet window is hidden together with the parent. Automatic update dialogs do not open while the main window is hidden.
- Location changes reconnect an active tunnel, including when the previous connection is still starting.

System boundaries:

- Startup registration occurs when the new installed Windows application is first run. A prior application account sign-in and active subscription are required for automatic VPN connection.
- TUN can still require Windows UAC consent. The release does not bypass UAC or install a privileged service. Quiet application-window startup does not imply suppressing operating-system permission prompts.
- Windows MSI/EXE are not Authenticode-signed: no trusted publisher certificate is available. Play Protect may still request a scan for a newly encountered APK. No claim of zero security warnings or malware certification is made.
- Android/Windows interactive account and VPN acceptance tests still require the user's actual device/subscription. CI compilation and startup checks do not establish those results.

| Platform | Bytes | SHA-256 |
| --- | ---: | --- |
| Android | 54,389,439 | `a9ffa51b7493db6b2bcd2f3ca8d94fc40777a8f27c9cde8670abfd194947bd3d` |
| Windows x64 | 110,553,047 | `8cf9bf18a597a403a28e2ed71d41eb3e13de78c6ca30ae23199b2af1b297e94d` |

GitHub Actions run 41980873094 passed all jobs. It includes backend tests, Kotlin core checks, desktop compilation, real Xray configuration validation, Android builds, Windows packaging and packaged startup verification. Startup verification additionally checks TUN defaults, quoted startup arguments, bundled transparent logo decoding, encrypted storage and non-ASCII Windows temporary paths. Android release certificate matches the permanent signing certificate: `8c7bd4b1c6e0494cd1b6b443a4a8a4fbfe054c4c473629ce47fc5cc291f77705`.

Separately, the existing STEALTHNET dashboard tour's 13 placeholder rows were backed up and updated in place, preserving their IDs. Public /api/client/tour-steps was checked for all texts, routes, targets and order. No account, subscription or device records were changed by that operation. See deploy/stealthnet-tour-configured.json for the configured text.

The preview has a 30 fps cap, DPR 1, visibility/offscreen suspension, static reduced-motion rendering and inline confirmation instead of a blocking browser confirm dialog. Browser QA verified rendering, VPN on/off and confirmation dismissal. The original embedded MCP sandbox RPC timeout's service-level cause is not established by this browser check.

The preview uses illustrative account/server values; it is not a live VPN connection test.

Both stable download URLs were fully downloaded and matched their platform-specific update manifests. Read-only Windows Installer metadata confirmed ProductName KVN by Uncle Misha, version 1.0.45 and stable UpgradeCode {C93297B6-FDEC-46C2-ABC2-75E3701271BE}. An administrative extraction into the task workspace followed by --startup-check exited 0 on the user's Windows machine, with LOCALAPPDATA overridden to an isolated QA directory. This avoids touching the installed client's credentials and saved proxy state.
