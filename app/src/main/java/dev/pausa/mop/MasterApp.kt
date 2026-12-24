package dev.pausa.mop

import android.app.Application
import dev.pausa.mop.core.AppContainer
import dev.pausa.mop.core.ContainerHost
import dev.pausa.mop.core.SecureStore
import dev.pausa.mop.service.DirectorService

class MasterApp : Application(), ContainerHost {
    override lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer.create(this, SecureStore(this))
        container.messenger.collectIncoming()
        DirectorService.start(this)
    }
}
