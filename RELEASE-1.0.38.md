# Release 1.0.38 (39)

Published on 5 November 2026 at https://app.unclemisha.ru, configuration 10.

The Android and Windows home screens use an animated cybersecurity network centred on the round bear logo. Idle motion is subdued; a connected tunnel activates green pulses and a sparkling rim. Roulette uses a contrasting gold button. Devices show the actual loaded count out of the subscription limit (a dash while loading, infinity for an unlimited plan). The balance button shows the amount followed by «рублей», with no separate label. Windows places the server panel at the right edge with the same width as the left panel.

The subscription User-Agent remains v2rayNG/2.0.9, which the user confirmed restored Android automatic selection. Remnawave response rules were not changed by the agent.

| Platform | Bytes | SHA-256 |
| --- | ---: | --- |
| Android | 53,671,291 | `66e483f4fd7edeb8319419b25ce30c8f08ac6fc56af931578761cc8f97119b2a` |
| Windows x64 | 110,094,296 | `62a916d1912a98daeedfce58233ca10917c60484117d705455e4ba4aae469e52` |

GitHub Actions run 41957134950 passed backend tests, Kotlin core checks, desktop compilation, real Xray configuration validation, Android builds, MSI packaging and packaged Windows startup verification. Android release certificate matched the existing signing certificate: `8c7bd4b1c6e0494cd1b6b443a4a8a4fbfe054c4c473629ce47fc5cc291f77705`.

Automatic download requires installation confirmation where the operating system requests it. The release is not mandatory. Windows MSI has no Authenticode publisher certificate. Live VPN traffic and account actions in this new release have not been tested with a customer subscription; CI checks do not replace those device checks.

The updated preview uses illustrative account and server values. Real clients obtain counts, balance and server data from the connected service. iOS source defaults are aligned, but this release publishes Android and Windows only.
