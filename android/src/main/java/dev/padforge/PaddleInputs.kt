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
    data class Route(val identity: String, val deviceId: Int, val format: Format)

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

    fun monoFormat(raw: Boolean) = Format(source(raw), 1)
    fun indexedFormat(raw: Boolean, count: Int) = Format(source(raw), count, (1 shl count) - 1)

    fun isSilenced(recorder: AudioRecord): Boolean =
        Build.VERSION.SDK_INT >= 29 && recorder.activeRecordingConfiguration?.isClientSilenced == true

    @SuppressLint("MissingPermission")
    fun open(device: AudioDeviceInfo?, previous: Format?, raw: Boolean): Capture {
        val formats = previous?.let(::listOf) ?: candidates(device, raw)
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

    private fun candidates(device: AudioDeviceInfo?, raw: Boolean): List<Format> {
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
        val source = source(raw)
        return buildList {
            for (mask in indexMasks.sortedByDescending { Integer.bitCount(it) }) {
                if (Integer.bitCount(mask) > 2) add(Format(source, Integer.bitCount(mask), mask))
            }
            add(Format(source, 2))
            for (mask in indexMasks.filter { Integer.bitCount(it) == 2 }) add(Format(source, 2, mask))
            add(Format(source, 1))
        }
    }

    private fun source(raw: Boolean) =
        if (raw) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.DEFAULT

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
