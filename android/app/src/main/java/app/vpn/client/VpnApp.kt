package app.vpn.client

import android.app.Application
import app.vpn.client.data.Cabinet
import app.vpn.client.data.ConfigRepository
import app.vpn.client.data.PostsClient
import app.vpn.client.data.SecureStore
import app.vpn.client.notify.AdminPostNotifications
import app.vpn.client.data.SubscriptionRepository
import app.vpn.client.data.UpdateRepository
import app.vpn.client.notify.ExpiryNotifications
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient

class VpnApp : Application() {
    val newsForeground = MutableStateFlow(false)
    lateinit var store: SecureStore
        private set
    lateinit var config: ConfigRepository
        private set
    lateinit var cabinet: Cabinet
        private set
    lateinit var subscriptions: SubscriptionRepository
        private set
    lateinit var expiry: ExpiryNotifications
        private set
    lateinit var updates: UpdateRepository
        private set
    lateinit var posts: PostsClient
        private set

    override fun onCreate() {
        super.onCreate()
        val http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()
        store = SecureStore(this)
        config = ConfigRepository(this, http, store)
        cabinet = Cabinet(http, store) { config.current.value }
        subscriptions = SubscriptionRepository(http, store) { node, request, fetch ->
            app.vpn.client.vpn.SubscriptionRoute.fetch(this, node, request, http, fetch)
        }
        app.vpn.client.vpn.HomeVpnControls.initialize(this)
        expiry = ExpiryNotifications(this, store) { config.current.value }
        updates = UpdateRepository(this, http)
        posts = PostsClient(http, store, BuildConfig.CONFIG_URL)
        expiry.schedule()
        AdminPostNotifications.schedule(this)
    }
}
