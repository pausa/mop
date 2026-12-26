package dev.pausa.mop

import android.app.Application
import android.os.Build
import coil.Coil
import coil.ImageLoader
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import dev.pausa.mop.core.AppContainer
import dev.pausa.mop.core.ContainerHost
import dev.pausa.mop.core.SecureStore
import dev.pausa.mop.service.DirectorService

class MasterApp : Application(), ContainerHost {
    override lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Animated GIF previews: the default singleton loader only decodes the first
        // frame (BitmapFactory) — register the animated decoders app-wide.
        Coil.setImageLoader(
            ImageLoader.Builder(this)
                .components {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        add(ImageDecoderDecoder.Factory())
                    } else {
                        add(GifDecoder.Factory())
                    }
                }
                .build(),
        )
        container = AppContainer.create(this, SecureStore(this))
        container.messenger.collectIncoming()
        DirectorService.start(this)
    }
}
