package com.vizvag.shieldvideo.playback

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMuxer
import androidx.media3.transformer.Transformer
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Media3 [Transformer] encode → MP4 using [InAppMuxer] (no framework MPEG4Writer).
 * Call only from the isolated `:mp4remux` process.
 */
@OptIn(UnstableApi::class)
object Mp4TransformHelper {
    private const val TIMEOUT_MS = 15 * 60 * 1000L

    fun transform(context: Context, source: File, output: File) {
        require(source.exists() && source.length() > 0L) { "Empty source" }
        output.parentFile?.mkdirs()
        if (output.exists()) output.delete()

        val error = AtomicReference<Throwable?>(null)
        val done = CountDownLatch(1)
        val main = Handler(Looper.getMainLooper())

        main.post {
            val transformer = Transformer.Builder(context.applicationContext)
                .setMuxerFactory(InAppMuxer.Factory.Builder().build())
                .addListener(
                    object : Transformer.Listener {
                        override fun onCompleted(
                            composition: Composition,
                            exportResult: ExportResult,
                        ) {
                            done.countDown()
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) {
                            error.set(exportException)
                            done.countDown()
                        }
                    },
                )
                .build()
            val edited = EditedMediaItem.Builder(
                MediaItem.fromUri(Uri.fromFile(source)),
            ).build()
            val composition = Composition.Builder(
                EditedMediaItemSequence.Builder(edited).build(),
            ).build()
            runCatching {
                transformer.start(composition, output.absolutePath)
            }.onFailure {
                error.set(it)
                done.countDown()
            }
        }

        val finished = done.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
        check(finished) { "MP4 transform timed out" }
        error.get()?.let { throw it }
        check(output.exists() && output.length() > 0L) { "Empty MP4 after transform" }
    }
}
