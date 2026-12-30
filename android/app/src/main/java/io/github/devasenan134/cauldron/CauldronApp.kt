package io.github.devasenan134.cauldron

import android.app.Application
import android.widget.Toast
import io.github.devasenan134.cauldron.data.Api
import io.github.devasenan134.cauldron.data.CloudSync
import io.github.devasenan134.cauldron.data.GroceryRepo
import io.github.devasenan134.cauldron.data.Kitchen
import io.github.devasenan134.cauldron.data.Outbox
import io.github.devasenan134.cauldron.data.SendWorker
import io.github.devasenan134.cauldron.data.Store
import io.github.devasenan134.cauldron.data.Session
import io.github.devasenan134.cauldron.data.Updates
import io.github.devasenan134.cauldron.data.KitchenReminders
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CauldronApp : Application() {
    /**
     * "Import to Cauldron" as a direct-share shortcut, so the share sheet in YouTube, Instagram or a
     * browser shows Cauldron in its top row (as it does WhatsApp chats), not only in the app list.
     */
    private fun publishShareShortcut() = runCatching {
        val shortcut = androidx.core.content.pm.ShortcutInfoCompat.Builder(this, "import")
            .setShortLabel("Import to Cauldron")
            .setLongLabel("Import the recipe into Cauldron")
            .setIcon(androidx.core.graphics.drawable.IconCompat.createWithResource(this, R.mipmap.ic_launcher))
            .setIntent(android.content.Intent(this, MainActivity::class.java).setAction(android.content.Intent.ACTION_SEND).setType("text/plain"))
            .setCategories(setOf("io.github.devasenan134.cauldron.category.IMPORT_RECIPE"))
            .setLongLived(true)
            .build()
        androidx.core.content.pm.ShortcutManagerCompat.pushDynamicShortcut(this, shortcut)
    }

    /** Lives as long as the app process; for work that must outlast a screen. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    lateinit var session: Session
        private set
    lateinit var api: Api
        private set
    lateinit var grocery: GroceryRepo
        private set
    lateinit var outbox: Outbox
        private set
    lateinit var updates: Updates
        private set
    lateinit var store: Store
        private set
    lateinit var sync: CloudSync
        private set
    lateinit var kitchen: Kitchen
        private set

    /** A shopping notification was tapped: show the grocery list. */
    val openGrocery = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** A link shared to Cauldron from another app (YouTube, Instagram), waiting to be imported. */
    val sharedLink = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** A file shared to Cauldron (a PDF, a photo of a recipe, a YAML/JSON recipe), waiting to be imported. */
    val sharedFile = kotlinx.coroutines.flow.MutableStateFlow<android.net.Uri?>(null)

    override fun onCreate() {
        super.onCreate()
        session = Session(this)
        api = Api(BuildConfig.API_URL, token = { session.token }, onSignedOut = { scope.launch { signOutLocally() } })
        grocery = GroceryRepo(api, filesDir)
        updates = Updates(this, api)
        outbox = Outbox(scope, filesDir, api::send)
        store = Store(api, outbox, filesDir)
        sync = CloudSync(api, store, grocery, session, outbox)
        kitchen = Kitchen(api, grocery, outbox, filesDir)
        publishShareShortcut()
        scope.launch {
            withContext(Dispatchers.IO) { store.restore(); kitchen.restore() } // before the first screen
            session.load()
            keepCopies()
            // Pick up a changed name or owner status; offline is fine, the saved copy stays.
            if (session.state.value is Session.State.SignedIn) {
                runCatching { session.updateMe(api.me()) }
                runCatching { outbox.flush() }
                runCatching { grocery.sync() } // also sends changes made offline last time
                updates.checkNowAndThen()
            }
        }
    }

    /** Saves what the screens show, and sees to it that changes made offline get sent. */
    private fun keepCopies() {
        fun copy(changes: Flow<Unit>, save: () -> Unit) = scope.launch {
            changes.collectLatest {
                delay(300) // several at once: save the last
                if (session.state.value is Session.State.SignedIn) withContext(Dispatchers.IO) { runCatching(save) }
            }
        }
        copy(store.changes) { store.save() }
        copy(kitchen.changes) { kitchen.save() }
        scope.launch {
            combine(outbox.held, grocery.online, grocery.pending) { held, online, pending -> held || (!online && pending > 0) }
                .distinctUntilChanged().collect { if (it) SendWorker.schedule(this@CauldronApp) }
        }
        scope.launch {
            outbox.refused.collect {
                Toast.makeText(this@CauldronApp, "Couldn't save $it", Toast.LENGTH_LONG).show()
                store.refreshPlans(); kitchen.load()
            }
        }
    }

    /** The daily calorie goal is saved on the server, so the website shows the same one. */
    suspend fun setKcalGoal(kcal: Int) = session.updateMe(api.setKcalGoal(kcal))

    /** "system", "light" or "dark"; saved on the account so the website follows too. Shown at once. */
    suspend fun setTheme(theme: String) {
        (session.state.value as? Session.State.SignedIn)?.me?.let { session.updateMe(it.copy(theme = theme)) }
        runCatching { session.updateMe(api.setTheme(theme)) }
    }

    /** Grid or list in Profile → Catalog; kept on the server, like the website's. */
    suspend fun setCatalogView(view: String) {
        (session.state.value as? Session.State.SignedIn)?.me?.let { session.updateMe(it.copy(catalogView = view)) }
        runCatching { session.updateMe(api.setCatalogView(view)) }
    }

    suspend fun signOutLocally() {
        KitchenReminders.setEnabled(this, false)
        grocery.clear()
        outbox.clear()
        store.clear()
        kitchen.clear()
        sync.clear()
        session.signedOut()
    }
}
