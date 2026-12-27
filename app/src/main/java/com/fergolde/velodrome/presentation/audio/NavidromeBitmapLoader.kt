package com.fergolde.velodrome.presentation.audio

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.imageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * BitmapLoader for Media3 notifications that loads artwork URIs through Coil.
 *
 * [AudioPlayerService] stores an auth-less cover-art URI in [MediaMetadata.artworkUri]
 * (no rotating token/salt). This loader delegates to the app's singleton Coil
 * [coil3.ImageLoader], whose [com.fergolde.velodrome.util.NavidromeImageInterceptor]
 * injects authentication on the fly. That keeps credentials out of the metadata
 * while still allowing the system notification to fetch the image.
 *
 * La carga es asíncrona: [loadBitmap] devuelve el future sin esperar a Coil,
 * porque Media3 lo invoca en el hilo principal del servicio y una descarga en
 * frío ahí congelaría la UI al cambiar de pista. El trabajo vive en [scope];
 * quien crea el loader debe llamar a [release] al destruir el servicio.
 */
@UnstableApi
class NavidromeBitmapLoader(
    private val context: Context,
    private val imageLoader: ImageLoader = context.imageLoader,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : BitmapLoader {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    override fun supportsMimeType(mimeType: String): Boolean {
        return mimeType.startsWith("image/")
    }

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        future.setException(UnsupportedOperationException("decodeBitmap is not supported"))
        return future
    }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        val job = scope.launch {
            try {
                val request = ImageRequest.Builder(context).data(uri.toString()).build()
                // SettableFuture.set/setException devuelven false (no lanzan) si
                // el future ya fue cancelado o completado, así que la carrera con
                // la cancelación de abajo no necesita una guardia extra.
                when (val result = imageLoader.execute(request)) {
                    is SuccessResult -> (result.image as? BitmapImage)?.bitmap
                        ?.let(future::set)
                        ?: future.setException(IllegalStateException("Loaded image is not a bitmap"))
                    is ErrorResult -> future.setException(result.throwable)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                future.setException(e)
            }
        }
        job.invokeOnCompletion { if (it is CancellationException) future.cancel(false) }
        future.addListener({ if (future.isCancelled) job.cancel() }, MoreExecutors.directExecutor())
        return future
    }

    fun release() = scope.cancel()
}
