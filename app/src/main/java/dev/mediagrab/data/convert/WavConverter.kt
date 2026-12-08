package dev.mediagrab.data.convert

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodes any audio track the platform can handle into 16-bit PCM and wraps it in a WAV
 * container. Needed because Media3 Transformer only muxes AAC into MP4/M4A.
 */
class WavConverter {

    fun convert(source: File, destination: File, spec: ConvertSpec): ConvertResult {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(source.absolutePath)

            var trackIndex = -1
            var inputFormat: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(index)
                val mime = candidate.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = index
                    inputFormat = candidate
                    break
                }
            }
            if (trackIndex < 0 || inputFormat == null) {
                return ConvertResult.Failure("That file has no audio track.")
            }
            extractor.selectTrack(trackIndex)

            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: "audio/raw"
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            destination.parentFile?.mkdirs()
            RandomAccessFile(destination, "rw").use { raf ->
                raf.setLength(0)
                raf.seek(WAV_HEADER_BYTES.toLong())

                var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                var headerWritten = false
                var dataBytes = 0L

                val startUs = spec.trimStartMs * 1000L
                val endUs = spec.trimEndMs?.let { it * 1000L } ?: Long.MAX_VALUE

                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false

                while (!outputDone) {
                    if (!inputDone) {
                        val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                        if (inIndex >= 0) {
                            val buffer = codec.getInputBuffer(inIndex)
                            val sampleSize = if (buffer == null) -1 else extractor.readSampleData(buffer, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    when (val outIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)) {
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outputFormat = codec.outputFormat
                            sampleRate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        else -> {
                            if (outIndex >= 0) {
                                val presentationUs = info.presentationTimeUs
                                val shouldStop = presentationUs > endUs
                                val accepted = presentationUs >= startUs && info.size > 0 && !shouldStop
                                if (accepted) {
                                    val outputBuffer = codec.getOutputBuffer(outIndex)
                                    if (outputBuffer != null) {
                                        if (!headerWritten) {
                                            writeHeader(raf, sampleRate, channels, 0L)
                                            raf.seek(WAV_HEADER_BYTES.toLong())
                                            headerWritten = true
                                        }
                                        val chunk = ByteArray(info.size)
                                        outputBuffer.position(info.offset)
                                        outputBuffer.limit(info.offset + info.size)
                                        outputBuffer.get(chunk)
                                        raf.write(chunk)
                                        dataBytes += chunk.size
                                    }
                                }
                                codec.releaseOutputBuffer(outIndex, false)
                                if (shouldStop || info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                    outputDone = true
                                }
                            }
                        }
                    }
                }

                if (!headerWritten || dataBytes <= 0L) {
                    return ConvertResult.Failure("No audio samples were decoded.")
                }
                writeHeader(raf, sampleRate, channels, dataBytes)
                return ConvertResult.Success(destination, "audio/wav", "$dataBytes bytes")
            }
        } catch (error: Exception) {
            return ConvertResult.Failure(error.message ?: "WAV conversion failed.")
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun writeHeader(raf: RandomAccessFile, sampleRate: Int, channels: Int, dataBytes: Long) {
        val byteRate = sampleRate * channels * 2
        val header = ByteBuffer.allocate(WAV_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt((36 + dataBytes).toInt())
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1) // PCM
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort((channels * 2).toShort())
        header.putShort(16) // bits per sample
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataBytes.toInt())

        val position = raf.getFilePointer()
        raf.seek(0)
        raf.write(header.array())
        if (position > WAV_HEADER_BYTES) raf.seek(position)
    }

    private companion object {
        const val WAV_HEADER_BYTES = 44
        const val TIMEOUT_US = 10_000L
    }
}
