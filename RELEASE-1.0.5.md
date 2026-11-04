# Release 1.0.5 (6)

Published on 4 November 2026 at https://app.unclemisha.ru.

| Platform | File size | SHA-256 |
| --- | ---: | --- |
| Android | 53,653,659 bytes | `922ff77b463e8bbc1c916f6cf187c08f61a02d554912a272f724f2b477d8ef71` |
| Windows x64 | 110,049,238 bytes | `f7aa3059e6c7cac5b993d85098cb40ac5494dbd97a1b8ee2f8f785cd1a9f9757` |

Download Android: https://app.unclemisha.ru/download/android.apk

Download Windows: https://app.unclemisha.ru/download/windows.msi

Android release signature verified with apksigner and matched the saved release certificate. Certificate SHA-256: `8c7bd4b1c6e0494cd1b6b443a4a8a4fbfe054c4c473629ce47fc5cc291f77705`.

Windows MSI built successfully in GitHub Actions run 41844440567. Read-only Windows Installer inspection confirmed ProductName `KVN by Uncle Misha`, ProductVersion `1.0.5`, and stable UpgradeCode `{C93297B6-FDEC-46C2-ABC2-75E3701271BE}`. This MSI has no Authenticode publisher signature.

Both stable download URLs were fully downloaded and hashed against the platform-specific update manifests. Both manifests advertise versionCode 6 and mandatory=false. Configuration, cabinet API, and updates use the configured production domains.

Backend tests, Kotlin core checks, desktop compilation, and Xray configuration fixtures passed in CI. Device login, registration, Telegram handoff, payments, actual VPN traffic, and subscription reminders still require acceptance testing with an active user subscription on Android and Windows. No claim of those device checks is made by these build results.

iOS sources are included and compile unsigned; signed iOS distribution is separate from this Android/Windows release.
