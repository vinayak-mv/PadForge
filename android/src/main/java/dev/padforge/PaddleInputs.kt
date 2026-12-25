package dev.padforge

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.MicrophoneInfo
import android.os.Build

internal class PaddleInputs(private val audio: AudioManager) {
    data class Format(val source: Int, val count: Int, val indexMask: Int = 0)
    data class Capture(val recorder: AudioRecord, val format: Format)
    data class Route(val identity: String, val deviceId: Int, val format: Format, val systemDefault: Boolean)

    enum class Source(val audioSource: Int) {
        STANDARD(MediaRecorder.AudioSource.DEFAULT),
        RAW(MediaRecorder.AudioSource.UNPROCESSED),
        MIC(MediaRecorder.AudioSource.MIC),
        CAMCORDER(MediaRecorder.AudioSource.CAMCORDER);

        companion object {
            fun fromAudioSource(value: Int?) = entries.firstOrNull { it.audioSource == value } ?: RAW
        }
    }

    enum class Channels { AUTO, STEREO, INDEXED_2, INDEXED_4 }

    fun devices(): List<AudioDeviceInfo> =
        audio.getDevices(AudioManager.GET_DEVICES_INPUTS).asList()

    fun identity(device: AudioDeviceInfo): String {
        val address = if (Build.VERSION.SDK_INT >= 28) device.address else ""
        return "${device.type}|${device.productName}|$address"
    }

    fun label(device: AudioDeviceInfo): String {
        fun baseLabel(input: AudioDeviceInfo) =
            if (input.type == AudioDeviceInfo.TYPE_BUILTIN_MIC) "Built-in microphone"
            else input.productName.toString().ifBlank { "Audio input" }
        val name = baseLabel(device)
        return if (devices().count { baseLabel(it) == name } > 1) "$name · input ${device.id}" else name
    }

    fun resolve(route: Route): AudioDeviceInfo? {
        val matching = devices().filter { identity(it) == route.identity }
        return matching.firstOrNull { it.id == route.deviceId } ?: matching.singleOrNull()
    }

    fun format(source: Source, channels: Channels, dual: Boolean): Format? {
        val audioSource = source.audioSource
        if (dual) return Format(audioSource, 1)
        return when (channels) {
            Channels.AUTO -> null
            Channels.STEREO -> Format(audioSource, 2)
            Channels.INDEXED_2 -> Format(audioSource, 2, 0b11)
            Channels.INDEXED_4 -> Format(audioSource, 4, 0b1111)
        }
    }

    fun isSilenced(recorder: AudioRecord): Boolean =
        Build.VERSION.SDK_INT >= 29 && recorder.activeRecordingConfiguration?.isClientSilenced == true

    @SuppressLint("MissingPermission")
    fun open(device: AudioDeviceInfo?, previous: Format?, source: Source): Capture {
        val formats = previous?.let(::listOf) ?: candidates(device, source.audioSource)
        for (format in formats) {
            val recorder = runCatching { build(format) }.getOrNull() ?: continue
            val ready = runCatching {
                check(recorder.state == AudioRecord.STATE_INITIALIZED && recorder.channelCount == format.count)
                check(device == null || recorder.setPreferredDevice(device))
                recorder.startRecording()
                check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            }.isSuccess
            if (ready) return Capture(recorder, format)
            recorder.release()
        }
        error("No usable recording format")
    }

    fun channelLabels(recorder: AudioRecord): List<String> {
        val ids = Array(recorder.channelCount) { mutableListOf<String>() }
        if (Build.VERSION.SDK_INT >= 28) {
            val microphones = runCatching { recorder.activeMicrophones }.getOrDefault(emptyList())
            for (microphone in microphones) {
                for (mapping in microphone.channelMapping) {
                    if (mapping.second != MicrophoneInfo.CHANNEL_MAPPING_DIRECT) continue
                    ids.getOrNull(mapping.first)?.add(microphone.description)
                }
            }
        }
        // Duplicate, processed and undocumented microphone labels are not physical identities.
        val unique = ids.map { it.distinct().singleOrNull() }
        return unique.mapIndexed { channel, id ->
            val label = id?.takeIf { value -> value.isNotBlank() && unique.count { it == value } == 1 }
            if (label == null) "Channel ${channel + 1}" else "Channel ${channel + 1} · $label"
        }
    }

    fun describe(capture: Capture): String {
        val format = capture.format
        val kind = when {
            format.indexMask != 0 -> "${format.count} indexed channels"
            format.count == 2 -> "stereo"
            else -> "mono"
        }
        val configured = if (Build.VERSION.SDK_INT >= 29) capture.recorder.activeRecordingConfiguration?.format else null
        val hardware = configured?.channelCount?.takeIf { it > 0 }
        return if (hardware == null) kind else "$kind · Android input: $hardware ch"
    }

    private fun candidates(device: AudioDeviceInfo?, source: Int): List<Format> {
        val available = device ?: devices().firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        val indexMasks = linkedSetOf<Int>()
        if (available != null) {
            for (mask in available.channelIndexMasks) {
                if (Integer.bitCount(mask) in 2..8) indexMasks.add(mask)
            }
            for (count in available.channelCounts) {
                if (count in 3..8) indexMasks.add((1 shl count) - 1)
            }
        }
        return buildList {
            for (mask in indexMasks.sortedByDescending { Integer.bitCount(it) }) {
                if (Integer.bitCount(mask) > 2) add(Format(source, Integer.bitCount(mask), mask))
            }
            add(Format(source, 2))
            for (mask in indexMasks.filter { Integer.bitCount(it) == 2 }) add(Format(source, 2, mask))
            add(Format(source, 1))
        }
    }

    @SuppressLint("MissingPermission")
    private fun build(format: Format): AudioRecord {
        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(48000)
        if (format.indexMask != 0) audioFormat.setChannelIndexMask(format.indexMask)
        else audioFormat.setChannelMask(if (format.count == 1) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO)
        return AudioRecord.Builder()
            .setAudioSource(format.source)
            .setAudioFormat(audioFormat.build())
            .setBufferSizeInBytes(384 * format.count * 2 * 4)
            .build()
    }
}
