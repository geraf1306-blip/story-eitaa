package ir.storytoeitaa.app

import android.annotation.SuppressLint
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.os.Build
import android.view.Surface
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class InternalScreenRecorder {

    private var videoCodec: MediaCodec? = null
    private var audioCodec: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var inputSurface: Surface? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var muxer: MediaMuxer? = null

    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var muxerStarted = false
    private var expectAudio = false
    private val muxerLock = Any()

    private val running = AtomicBoolean(false)
    private var videoThread: Thread? = null
    private var audioThread: Thread? = null

    @SuppressLint("MissingPermission")
    fun start(
        mediaProjection: MediaProjection,
        rawWidth: Int,
        rawHeight: Int,
        dpi: Int,
        outFile: File,
        tryInternalAudio: Boolean
    ): Boolean {
        val scale = if (rawWidth > 720) 720f / rawWidth else 1f
        val width = (((rawWidth * scale).toInt() / 16) * 16).coerceAtLeast(320)
        val height = (((rawHeight * scale).toInt() / 16) * 16).coerceAtLeast(320)

        val vFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 3_500_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val vc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        vc.configure(vFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = vc.createInputSurface()
        vc.start()
        videoCodec = vc
        inputSurface = surface

        expectAudio = false
        if (tryInternalAudio && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val sampleRate = 44100
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)

                val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .build()

                val ar = AudioRecord.Builder()
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setAudioPlaybackCaptureConfig(captureConfig)
                    .build()

                if (ar.state == AudioRecord.STATE_INITIALIZED) {
                    val aFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
                        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                        setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, minBuf * 2)
                    }
                    val ac = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                    ac.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    ac.start()
                    ar.startRecording()
                    audioRecord = ar
                    audioCodec = ac
                    expectAudio = true
                } else {
                    try { ar.release() } catch (_: Exception) {}
                }
            } catch (_: Exception) {
                releaseAudioOnly()
                expectAudio = false
            }
        }

        muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

        virtualDisplay = mediaProjection.createVirtualDisplay(
            "StoryInternalRec",
            width, height, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface, null, null
        )

        running.set(true)

        videoThread = Thread({ drainVideoLoop() }, "StoryVideoEncoder").apply { start() }
        if (expectAudio) {
            audioThread = Thread({ drainAudioLoop() }, "StoryAudioEncoder").apply { start() }
        }

        return expectAudio
    }

    private fun tryStartMuxerLocked() {
        if (!muxerStarted && videoTrackIndex >= 0 && (!expectAudio || audioTrackIndex >= 0)) {
            muxer?.start()
            muxerStarted = true
        }
    }

    private fun drainVideoLoop() {
        val vc = videoCodec ?: return
        val info = MediaCodec.BufferInfo()
        var lastPts = -1L

        while (running.get()) {
            try {
                val outIdx = vc.dequeueOutputBuffer(info, 25_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        synchronized(muxerLock) {
                            if (videoTrackIndex < 0) {
                                videoTrackIndex = muxer?.addTrack(vc.outputFormat) ?: -1
                                tryStartMuxerLocked()
                            }
                        }
                    }
                    outIdx >= 0 -> {
                        val buf = vc.getOutputBuffer(outIdx)
                        val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        if (buf != null && info.size > 0 && !isConfig) {
                            synchronized(muxerLock) {
                                if (muxerStarted) {
                                    if (info.presentationTimeUs <= lastPts) {
                                        info.presentationTimeUs = lastPts + 1
                                    }
                                    lastPts = info.presentationTimeUs
                                    buf.position(info.offset)
                                    buf.limit(info.offset + info.size)
                                    muxer?.writeSampleData(videoTrackIndex, buf, info)
                                }
                            }
                        }
                        vc.releaseOutputBuffer(outIdx, false)
                    }
                }
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun drainAudioLoop() {
        val ar = audioRecord ?: return
        val ac = audioCodec ?: return
        val pcm = ByteArray(4096)
        val info = MediaCodec.BufferInfo()
        var lastPts = -1L

        while (running.get()) {
            try {
                val read = ar.read(pcm, 0, pcm.size)
                if (read > 0) {
                    val inIdx = ac.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = ac.getInputBuffer(inIdx)
                        inBuf?.clear()
                        inBuf?.put(pcm, 0, read)
                        val pts = System.nanoTime() / 1000L
                        ac.queueInputBuffer(inIdx, 0, read, pts, 0)
                    }
                }

                while (true) {
                    val outIdx = ac.dequeueOutputBuffer(info, 0)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            synchronized(muxerLock) {
                                if (audioTrackIndex < 0) {
                                    audioTrackIndex = muxer?.addTrack(ac.outputFormat) ?: -1
                                    tryStartMuxerLocked()
                                }
                            }
                        }
                        outIdx >= 0 -> {
                            val buf = ac.getOutputBuffer(outIdx)
                            val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (buf != null && info.size > 0 && !isConfig) {
                                synchronized(muxerLock) {
                                    if (muxerStarted) {
                                        if (info.presentationTimeUs <= lastPts) {
                                            info.presentationTimeUs = lastPts + 1
                                        }
                                        lastPts = info.presentationTimeUs
                                        buf.position(info.offset)
                                        buf.limit(info.offset + info.size)
                                        muxer?.writeSampleData(audioTrackIndex, buf, info)
                                    }
                                }
                            }
                            ac.releaseOutputBuffer(outIdx, false)
                        }
                        else -> break
                    }
                }
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun releaseAudioOnly() {
        try { audioRecord?.stop() } catch (_: Exception) {}
        try { audioRecord?.release() } catch (_: Exception) {}
        audioRecord = null
        try { audioCodec?.stop() } catch (_: Exception) {}
        try { audioCodec?.release() } catch (_: Exception) {}
        audioCodec = null
    }

    fun stop() {
        running.set(false)
        try { videoCodec?.signalEndOfInputStream() } catch (_: Exception) {}
        try { videoThread?.join(2000) } catch (_: Exception) {}
        try { audioThread?.join(2000) } catch (_: Exception) {}
        videoThread = null
        audioThread = null

        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        try { inputSurface?.release() } catch (_: Exception) {}
        inputSurface = null
        try { videoCodec?.stop() } catch (_: Exception) {}
        try { videoCodec?.release() } catch (_: Exception) {}
        videoCodec = null

        releaseAudioOnly()

        synchronized(muxerLock) {
            if (muxerStarted) {
                try { muxer?.stop() } catch (_: Exception) {}
            }
            try { muxer?.release() } catch (_: Exception) {}
            muxer = null
            muxerStarted = false
            videoTrackIndex = -1
            audioTrackIndex = -1
        }
    }
}
