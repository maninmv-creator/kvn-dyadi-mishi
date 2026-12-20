package app.vpn.client.data

import app.vpn.core.SubscriptionCompatibility
import app.vpn.core.SubscriptionParser
import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.concurrent.TimeUnit

internal fun Response.subscriptionPayload(client: OkHttpClient, allowProbe: Boolean): Pair<String, app.vpn.core.ParsedSubscription> {
    val original = body?.string().orEmpty()
    val parsed = SubscriptionParser.parse(original)
    val standard = original to parsed
    val policy = SubscriptionCompatibility
    val providerHeaders = listOf("subscription-userinfo", "profile-title", "profile-update-interval", "x-remnawave-user-id")
    if (providerHeaders.none { header(it) != null }) return standard
    if (!allowProbe || !request.url.isHttps || request.header("User-Agent") == policy.AGENT ||
        !policy.probe(request.url.host, parsed.nodes)) return standard
    val next = request.newBuilder().header("User-Agent", policy.AGENT).build()
    val call = client.newBuilder().followRedirects(false).retryOnConnectionFailure(false).build().newCall(next)
    call.timeout().timeout(4, TimeUnit.SECONDS)
    return try {
        call.execute().use { candidate ->
            if (!candidate.isSuccessful || candidate.header("x-hwid-max-devices-reached").equals("true", true)) return standard
            val raw = candidate.body?.string().orEmpty()
            val alternate = SubscriptionParser.parse(raw)
            if (policy.improves(parsed.nodes, alternate.nodes)) raw to alternate else standard
        }
    } catch (_: java.io.IOException) { standard }
}
