package com.technologic.glow3d

import android.content.Context
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class MusicChoice(val label: String) {
    NONE("🔇 بدون صوت"),
    CALM("🎵 موسيقى هادية"),
    PHONE("📱 من الموبايل")
}

/** Makes an MP4 video (H.264 + AAC) of the 3D effect. */
object VideoMaker {

    private const val FPS = 30
    private const val LOOP_FRAMES = 96          // 3.2 s, same as the live preview
    private const val LOOPS = 3                  // ~9.6 s video

    private class Sample(val data: ByteArray, val ptsUs: Long, val flags: Int)

    /**
     * Writes the video to [out]. [progress] gets 0..100.
     * Must run on a background thread.
     */
    fun make(
        ctx: Context, renderer: GlowRenderer, music: MusicChoice, musicUri: Uri?,
        out: File, progress: (Int) -> Unit
    ) {
        val frames = LOOP_FRAMES * LOOPS
        val seconds = frames.toDouble() / FPS

        // ---------- audio first (kept in memory) ----------
        var audioFormat: MediaFormat? = null
        val audioSamples = ArrayList<Sample>()
        if (music != MusicChoice.NONE) {
            try {
                val pcm: ShortArray
                val rate: Int
                val channels: Int
                if (music == MusicChoice.PHONE && musicUri != null) {
                    val d = decodeAudio(ctx, musicUri, seconds)
                    pcm = d.first; rate = d.second; channels = d.third
                } else {
                    rate = 44100; channels = 1
                    pcm = calmMusic(rate, seconds)
                }
                fade(pcm, rate, channels)
                audioFormat = encodeAac(pcm, rate, channels, audioSamples)
            } catch (e: Throwable) {
                audioFormat = null
                audioSamples.clear()
            }
        }
        progress(5)

        // ---------- video ----------
        val maxSide = 1080
        val sc = maxSide.toFloat() / max(renderer.width, renderer.height)
        val w = max(16, ((renderer.width * sc).toInt() / 16) * 16)
        val h = max(16, ((renderer.height * sc).toInt() / 16) * 16)

        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, 12_000_000)
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)

        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = enc.createInputSurface()
        enc.start()

        if (out.exists()) out.delete()
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var videoTrack = -1
        var muxerStarted = false
        var written = 0
        val info = MediaCodec.BufferInfo()

        fun startMuxer(videoFormat: MediaFormat) {
            videoTrack = muxer.addTrack(videoFormat)
            val af = audioFormat
            val audioTrack = if (af != null) muxer.addTrack(af) else -1
            muxer.start()
            muxerStarted = true
            if (audioTrack >= 0) {
                val ai = MediaCodec.BufferInfo()
                for (s in audioSamples) {
                    ai.set(0, s.data.size, s.ptsUs, s.flags)
                    muxer.writeSampleData(audioTrack, ByteBuffer.wrap(s.data), ai)
                }
            }
        }

        fun drain(endOfStream: Boolean) {
            var idle = 0
            while (true) {
                val idx = enc.dequeueOutputBuffer(info, 10_000)
                if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (!endOfStream) return
                    idle++
                    if (idle > 300) return
                } else if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxerStarted) startMuxer(enc.outputFormat)
                } else if (idx >= 0) {
                    val buf = enc.getOutputBuffer(idx)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && buf != null && muxerStarted) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        // our own clean timestamps: frame n at n/FPS
                        info.presentationTimeUs = written * 1_000_000L / FPS
                        muxer.writeSampleData(videoTrack, buf, info)
                        written++
                    }
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    enc.releaseOutputBuffer(idx, false)
                    if (eos) return
                }
            }
        }

        try {
            for (i in 0 until frames) {
                val a = 2.0 * PI * i / LOOP_FRAMES
                val tx = (sin(a) * 0.85).toFloat()
                val ty = (cos(a) * 0.25).toFloat()
                val phase = (i % LOOP_FRAMES).toFloat() / LOOP_FRAMES
                val canvas = surface.lockHardwareCanvas()
                try {
                    canvas.drawColor(Color.rgb(10, 10, 18))
                    renderer.draw(canvas, w.toFloat(), h.toFloat(), tx, ty, phase, exportMode = true)
                } finally {
                    surface.unlockCanvasAndPost(canvas)
                }
                drain(false)
                if (i % 10 == 0) progress(5 + i * 90 / frames)
            }
            enc.signalEndOfInputStream()
            drain(true)
        } finally {
            try { enc.stop() } catch (ignored: Throwable) {}
            enc.release()
            surface.release()
            try { if (muxerStarted) muxer.stop() } catch (ignored: Throwable) {}
            muxer.release()
        }
        if (written == 0) throw IllegalStateException("no video frames")
        progress(100)
    }

    // ---------------- audio ----------------

    /** Soft ambient music made in code: Am – F – C – G pad + arpeggio. */
    private fun calmMusic(rate: Int, seconds: Double): ShortArray {
        val n = (rate * seconds).toInt()
        val out = FloatArray(n)
        val chords = arrayOf(
            floatArrayOf(220.00f, 261.63f, 329.63f),  // Am
            floatArrayOf(174.61f, 220.00f, 261.63f),  // F
            floatArrayOf(196.00f, 261.63f, 329.63f),  // C
            floatArrayOf(196.00f, 246.94f, 293.66f)   // G
        )
        val chordLen = 2.4
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            val ci = ((t / chordLen).toInt()) % chords.size
            val local = t % chordLen
            val env = min(1.0, local / 0.6) * min(1.0, (chordLen - local) / 0.6 + 0.3)
            var v = 0.0
            for (f in chords[ci]) {
                v += sin(2 * PI * f * t) * 0.16 + sin(2 * PI * f * 2 * t) * 0.04
            }
            v *= env
            // arpeggio: a pluck every 0.3 s, one octave up
            val step = (t / 0.3).toInt()
            val pt = t - step * 0.3
            val note = chords[ci][step % 3] * 2
            v += sin(2 * PI * note * pt) * exp(-pt * 7.0) * 0.22
            out[i] = v.toFloat()
        }
        var peak = 0.0001f
        for (x in out) peak = max(peak, kotlin.math.abs(x))
        val g = 0.8f / peak
        return ShortArray(n) { (out[it] * g * 32767f).toInt().coerceIn(-32768, 32767).toShort() }
    }

    private fun fade(pcm: ShortArray, rate: Int, ch: Int) {
        val frames = pcm.size / ch
        val fin = (rate * 0.3).toInt()
        val fout = (rate * 1.0).toInt()
        for (f in 0 until frames) {
            val g = min(1f, min(f.toFloat() / fin, (frames - f).toFloat() / fout))
            if (g < 1f) for (c in 0 until ch) {
                val i = f * ch + c
                pcm[i] = (pcm[i] * g).toInt().toShort()
            }
        }
    }

    /** Decode the start of an audio file to 16-bit PCM. Returns (pcm, sampleRate, channels). */
    private fun decodeAudio(ctx: Context, uri: Uri, seconds: Double): Triple<ShortArray, Int, Int> {
        val ex = MediaExtractor()
        ex.setDataSource(ctx, uri, null)
        var track = -1
        for (i in 0 until ex.trackCount) {
            val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) { track = i; break }
        }
        if (track < 0) { ex.release(); throw IllegalArgumentException("no audio") }
        ex.selectTrack(track)
        val inFmt = ex.getTrackFormat(track)
        var rate = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val dec = MediaCodec.createDecoderByType(inFmt.getString(MediaFormat.KEY_MIME)!!)
        dec.configure(inFmt, null, null, 0)
        dec.start()
        val chunks = ArrayList<ShortArray>()
        var total = 0
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var guard = 0
        try {
            while (guard++ < 100_000) {
                val need = (rate * seconds).toInt() * channels
                if (total >= need) break
                if (!inputDone) {
                    val ii = dec.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val ib = dec.getInputBuffer(ii)!!
                        val size = ex.readSampleData(ib, 0)
                        if (size < 0) {
                            dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(ii, 0, size, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val oi = dec.dequeueOutputBuffer(info, 10_000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = dec.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else if (oi >= 0) {
                    val ob = dec.getOutputBuffer(oi)
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        val sb = ob.order(ByteOrder.nativeOrder()).asShortBuffer()
                        val arr = ShortArray(sb.remaining())
                        sb.get(arr)
                        chunks.add(arr)
                        total += arr.size
                    }
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    dec.releaseOutputBuffer(oi, false)
                    if (eos) break
                }
            }
        } finally {
            try { dec.stop() } catch (ignored: Throwable) {}
            dec.release()
            ex.release()
        }
        val need = min(total, (rate * seconds).toInt() * channels)
        val pcm = ShortArray(need)
        var pos = 0
        for (c in chunks) {
            val n = min(c.size, need - pos)
            if (n <= 0) break
            System.arraycopy(c, 0, pcm, pos, n)
            pos += n
        }
        if (pcm.isEmpty()) throw IllegalStateException("empty audio")
        return Triple(pcm, rate, channels)
    }

    /** Encode PCM to AAC samples; returns the track format. */
    private fun encodeAac(pcm: ShortArray, rate: Int, channels: Int, outSamples: MutableList<Sample>): MediaFormat {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels)
        fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
        fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        enc.start()

        val bytes = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asShortBuffer().put(pcm)
        val all = bytes.array()
        var offset = 0
        var inputDone = false
        var outFormat: MediaFormat? = null
        val info = MediaCodec.BufferInfo()
        var guard = 0
        try {
            while (guard++ < 200_000) {
                if (!inputDone) {
                    val ii = enc.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val ib = enc.getInputBuffer(ii)!!
                        ib.clear()
                        var n = min(ib.remaining(), all.size - offset)
                        n -= n % (2 * channels)
                        val pts = (offset / (2L * channels)) * 1_000_000L / rate
                        if (n <= 0) {
                            enc.queueInputBuffer(ii, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            ib.put(all, offset, n)
                            enc.queueInputBuffer(ii, 0, n, pts, 0)
                            offset += n
                        }
                    }
                }
                val oi = enc.dequeueOutputBuffer(info, 10_000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    outFormat = enc.outputFormat
                } else if (oi >= 0) {
                    val ob = enc.getOutputBuffer(oi)
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (ob != null && info.size > 0 && !isConfig) {
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        val d = ByteArray(info.size)
                        ob.get(d)
                        outSamples.add(Sample(d, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME))
                    }
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    enc.releaseOutputBuffer(oi, false)
                    if (eos) break
                }
            }
        } finally {
            try { enc.stop() } catch (ignored: Throwable) {}
            enc.release()
        }
        return outFormat ?: throw IllegalStateException("no audio format")
    }
}
