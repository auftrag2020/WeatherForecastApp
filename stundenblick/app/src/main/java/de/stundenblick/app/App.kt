package de.stundenblick.app

import android.app.Application
import android.content.Context
import de.stundenblick.app.data.KeystoreSecretStore
import de.stundenblick.app.data.Repository
import de.stundenblick.app.data.Settings
import de.stundenblick.app.notify.Notifier

open class App : Application() {
    val settings by lazy { Settings(this) }
    open val repository by lazy { Repository(this, settings, KeystoreSecretStore(this)) }

    override fun onCreate() {
        super.onCreate()
        Notifier.createChannels(this)
    }

    companion object {
        fun of(context: Context) = context.applicationContext as App
    }
}
