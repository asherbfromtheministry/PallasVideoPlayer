package com.vizvag.shieldvideo.playback

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.muxer.AnnexBToAvccConverter
import androidx.media3.muxer.Mp4Muxer
import androidx.media3.muxer.Muxer
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.Locale

/**
 * Copy-remux into MP4 via Media3 [Mp4Muxer] (in-process, no framework MPEG4Writer).
 *
 * IPTV captures are MPEG-TS with Annex-B HEVC; framework [android.media.MediaMuxer]
 * frequently SIGABRTs on truncated 4K HDR samples. Media3 converts Annex-B → length-prefixed
 * NALs and writes MP4 without that native abort path.
 *
 * Still run from `:mp4remux` so any unexpected native fault cannot kill the UI process.
 */
@OptIn(UnstableApi::class)
object Mp4RemuxHelper {
    private const val BUFFER_BYTES = 16 * 1024 * 1024

    enum class Mode { AUDIO_VIDEO, AUDIO_ONLY, VIDEO_ONLY }

    fun remux(source: File, output: File, mode: Mode = Mode.AUDIO_VIDEO) {
        require(source.exists() && source.length() > 0L) { "Empty source" }
        output.parentFile?.mkdirs()
        if (output.exists()) output.delete()

        val aligned = alignMpegTs(source)
        try {
            remuxAligned(aligned, output, mode)
        } catch (first: Throwable) {
            if (mode == Mode.AUDIO_VIDEO) {
                // AC-3 / odd audio often blocks mux; try video-only before failing.
                output.delete()
                remuxAligned(aligned, output, Mode.VIDEO_ONLY)
            } else {
                throw first
            }
        } finally {
            if (aligned != source) aligned.delete()
        }
        check(output.exists() && output.length() > 0L) { "Empty MP4 after remux" }
    }

    private fun remuxAligned(source: File, output: File, mode: Mode) {
        val extractor = MediaExtractor()
        var muxer: Mp4Muxer? = null
        try {
            extractor.setDataSource(source.absolutePath)
            val trackMap = linkedMapOf<Int, Muxer.TrackToken>()

            for (index in 0 until extractor.trackCount) {
                val mediaFormat = extractor.getTrackFormat(index)
                val mime = mediaFormat.getString(MediaFormat.KEY_MIME).orEmpty().lowercase(Locale.US)
                val include = when (mode) {
                    Mode.AUDIO_ONLY -> mime.startsWith("audio/") && isMuxableAudio(mime)
                    Mode.VIDEO_ONLY -> mime.startsWith("video/") && isMuxableVideo(mime)
                    Mode.AUDIO_VIDEO ->
                        (mime.startsWith("video/") && isMuxableVideo(mime)) ||
                            (mime.startsWith("audio/") && isMuxableAudio(mime))
                }
                if (!include) continue
                val format = ensureCodecSpecificData(
                    mediaFormatToMuxerFormat(mediaFormat, mime),
                    source,
                    index,
                    mime,
                )
                val active = ensureMuxer(output, muxer).also { muxer = it }
                trackMap[index] = active.addTrack(format)
                extractor.selectTrack(index)
            }
            check(trackMap.isNotEmpty()) { "No MP4-compatible tracks (mode=$mode)" }

            val probe = probeReadableSamples(source, trackMap.keys)
            check(probe.validSamples > 0) {
                "No readable samples (capture too short or truncated)"
            }

            val activeMuxer = muxer ?: error("muxer")
            val buffer = ByteBuffer.allocateDirect(BUFFER_BYTES)
            val info = MediaCodec.BufferInfo()
            var firstPts = -1L
            var written = 0
            var skipped = 0

            while (true) {
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                if (size == 0 || size > buffer.capacity()) {
                    skipped++
                    extractor.advance()
                    continue
                }
                val muxerTrack = trackMap[extractor.sampleTrackIndex]
                if (muxerTrack == null) {
                    extractor.advance()
                    continue
                }
                val pts = extractor.sampleTime
                if (firstPts < 0L && pts >= 0L) firstPts = pts
                val outPts =
                    if (pts >= 0L && firstPts >= 0L) (pts - firstPts).coerceAtLeast(0L) else 0L
                val flags = sampleFlags(extractor.sampleFlags)

                buffer.position(0)
                buffer.limit(size)
                // Muxer may need a heap buffer; copy so position/limit are stable.
                val sample = ByteBuffer.allocate(size)
                sample.put(buffer)
                sample.flip()
                info.set(/* offset= */ 0, sample.remaining(), outPts, flags)
                try {
                    activeMuxer.writeSampleData(muxerTrack, sample, info)
                    written++
                } catch (_: Exception) {
                    skipped++
                }
                extractor.advance()
            }
            check(written > 0) { "Wrote zero samples (skipped=$skipped)" }
            activeMuxer.close()
            muxer = null
        } finally {
            extractor.release()
            runCatching { muxer?.close() }
        }
    }

    private fun ensureMuxer(output: File, existing: Mp4Muxer?): Mp4Muxer {
        if (existing != null) return existing
        return Mp4Muxer.Builder(FileOutputStream(output))
            .setAnnexBToAvccConverter(AnnexBToAvccConverter.DEFAULT)
            .build()
    }

    private fun mediaFormatToMuxerFormat(mediaFormat: MediaFormat, mime: String): Format {
        val base = MediaFormatUtil.createFormatFromMediaFormat(mediaFormat)
        return if (base.sampleMimeType.isNullOrBlank()) {
            base.buildUpon().setSampleMimeType(normalizeMime(mime)).build()
        } else {
            base
        }
    }

    /**
     * MPEG-TS via [MediaExtractor] often omits csd-0 (VPS/SPS/PPS). Media3's hvcC/avcC
     * builders require it — pull parameter sets from the first keyframes.
     */
    private fun ensureCodecSpecificData(
        format: Format,
        source: File,
        trackIndex: Int,
        mime: String,
    ): Format {
        if (format.initializationData.isNotEmpty()) return format
        val hevc = mime.contains("hevc") || mime.contains("h265") ||
            format.sampleMimeType == MimeTypes.VIDEO_H265
        val avc = mime.contains("avc") || mime.contains("h264") ||
            format.sampleMimeType == MimeTypes.VIDEO_H264
        if (!hevc && !avc) return format
        val csd = extractParameterSetsAnnexB(source, trackIndex, hevc) ?: return format
        return format.buildUpon().setInitializationData(listOf(csd)).build()
    }

    private fun extractParameterSetsAnnexB(
        source: File,
        trackIndex: Int,
        hevc: Boolean,
    ): ByteArray? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(source.absolutePath)
            extractor.selectTrack(trackIndex)
            val buffer = ByteBuffer.allocateDirect(BUFFER_BYTES)
            var vps: ByteArray? = null
            var sps: ByteArray? = null
            var pps: ByteArray? = null
            var scanned = 0
            while (scanned < 64 && (sps == null || pps == null || (hevc && vps == null))) {
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                scanned++
                if (size in 1..buffer.capacity()) {
                    val sample = ByteArray(size)
                    buffer.position(0)
                    buffer.get(sample)
                    for (nal in splitAnnexBNals(sample)) {
                        if (nal.isEmpty()) continue
                        if (hevc) {
                            // Real VPS/SPS/PPS have forbidden_zero_bit == 0 → first byte 0x40/0x42/0x44.
                            val type = (nal[0].toInt() shr 1) and 0x3f
                            val forbidden = nal[0].toInt() and 0x80 != 0
                            if (forbidden) continue
                            when (type) {
                                32 -> if (vps == null) vps = nal
                                33 -> if (sps == null) sps = nal
                                34 -> if (pps == null) pps = nal
                            }
                        } else {
                            when (nal[0].toInt() and 0x1f) {
                                7 -> if (sps == null) sps = nal
                                8 -> if (pps == null) pps = nal
                            }
                        }
                    }
                }
                extractor.advance()
            }
            if (hevc) {
                if (vps == null || sps == null || pps == null) return null
                // Media3 hvcC expects VPS, SPS, PPS in that order inside csd-0.
                annexBPack(vps, sps, pps)
            } else {
                if (sps == null || pps == null) return null
                annexBPack(sps, pps)
            }
        } finally {
            extractor.release()
        }
    }

    private fun annexBPack(vararg nals: ByteArray): ByteArray {
        val start = byteArrayOf(0, 0, 0, 1)
        val out = ByteArray(nals.sumOf { it.size + start.size })
        var o = 0
        for (nal in nals) {
            System.arraycopy(start, 0, out, o, start.size)
            o += start.size
            System.arraycopy(nal, 0, out, o, nal.size)
            o += nal.size
        }
        return out
    }

    private fun splitAnnexBNals(sample: ByteArray): List<ByteArray> {
        val starts = ArrayList<Int>()
        var i = 0
        while (i + 3 < sample.size) {
            if (sample[i] != 0.toByte() || sample[i + 1] != 0.toByte()) {
                i++
                continue
            }
            when {
                sample[i + 2] == 1.toByte() -> {
                    starts.add(i + 3)
                    i += 3
                }
                i + 3 < sample.size &&
                    sample[i + 2] == 0.toByte() &&
                    sample[i + 3] == 1.toByte() -> {
                    starts.add(i + 4)
                    i += 4
                }
                else -> i++
            }
        }
        if (starts.isEmpty()) return emptyList()
        val nals = ArrayList<ByteArray>(starts.size)
        for (idx in starts.indices) {
            val from = starts[idx]
            val to = if (idx + 1 < starts.size) {
                var sc = starts[idx + 1]
                // Rewind over 3- or 4-byte start code preceding the next NAL.
                sc -= 3
                if (sc > from && sample[sc - 1] == 0.toByte()) sc -= 1
                sc.coerceAtLeast(from)
            } else {
                sample.size
            }
            if (to > from) nals.add(sample.copyOfRange(from, to))
        }
        return nals
    }

    private fun normalizeMime(mime: String): String = when (mime) {
        "video/hevc", "video/h265" -> MimeTypes.VIDEO_H265
        "video/avc", "video/h264" -> MimeTypes.VIDEO_H264
        "audio/mp4a-latm" -> MimeTypes.AUDIO_AAC
        "audio/mpeg" -> MimeTypes.AUDIO_MPEG
        "audio/ac3" -> MimeTypes.AUDIO_AC3
        "audio/eac3", "audio/ec-3" -> MimeTypes.AUDIO_E_AC3
        else -> mime
    }

    private fun sampleFlags(extractorFlags: Int): Int {
        var flags = 0
        if (extractorFlags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) {
            flags = flags or C.BUFFER_FLAG_KEY_FRAME
        }
        if (extractorFlags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
            flags = flags or C.BUFFER_FLAG_END_OF_STREAM
        }
        return flags
    }

    /**
     * IPTV HTTP captures often start a few bytes before the first 0x47 sync.
     * Rewriting from the sync point helps MediaExtractor find PAT/PMT.
     */
    private fun alignMpegTs(source: File): File {
        FileInputStream(source).use { input ->
            val header = ByteArray(2048)
            val n = input.read(header)
            if (n <= 0) return source
            val sync = findTsSyncOffset(header, n)
            if (sync <= 0) return source
            val aligned = File(source.parentFile, "${source.nameWithoutExtension}.aligned.ts")
            FileOutputStream(aligned).use { out ->
                out.write(header, sync, n - sync)
                input.copyTo(out)
            }
            return aligned
        }
    }

    private fun findTsSyncOffset(buf: ByteArray, len: Int): Int {
        val limit = (len - 188 * 5).coerceAtLeast(0)
        for (off in 0..minOf(188, limit)) {
            var ok = true
            for (i in 0 until 5) {
                val at = off + i * 188
                if (at >= len || buf[at] != 0x47.toByte()) {
                    ok = false
                    break
                }
            }
            if (ok) return off
        }
        return 0
    }

    private data class Probe(val validSamples: Int)

    private fun probeReadableSamples(source: File, wantedTracks: Set<Int>): Probe {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(source.absolutePath)
            for (index in wantedTracks) {
                runCatching { extractor.selectTrack(index) }
            }
            val buffer = ByteBuffer.allocateDirect(BUFFER_BYTES)
            var valid = 0
            var scanned = 0
            while (scanned < 128 && valid < 8) {
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                scanned++
                if (size in 1..buffer.capacity() && extractor.sampleTrackIndex >= 0) {
                    valid++
                }
                extractor.advance()
            }
            Probe(valid)
        } finally {
            extractor.release()
        }
    }

    private fun isMuxableVideo(mime: String): Boolean =
        mime == "video/avc" ||
            mime == "video/hevc" ||
            mime == "video/h265" ||
            mime == "video/mp4v-es" ||
            mime == MimeTypes.VIDEO_H264 ||
            mime == MimeTypes.VIDEO_H265

    private fun isMuxableAudio(mime: String): Boolean =
        // Media3 Mp4Muxer does not write AC-3/E-AC-3; IPTV often uses those — skip and
        // fall back to video-only remux (or Transformer) rather than failing close().
        mime == "audio/mp4a-latm" ||
            mime == "audio/mpeg" ||
            mime == "audio/aac" ||
            mime == MimeTypes.AUDIO_AAC ||
            mime == MimeTypes.AUDIO_MPEG
}
