package me.thenano.yamibo.yamibo_app.repository

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.repository.chineseconversion.ChineseConversionMode
import platform.CoreFoundation.CFRangeMake
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringAppendCharacters
import platform.CoreFoundation.CFStringCreateMutable
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFStringGetCharacters
import platform.CoreFoundation.CFStringGetLength
import platform.CoreFoundation.CFStringTransform
import platform.CoreFoundation.kCFStringEncodingUTF8

class IOSChineseConversionRepository : ChineseConversionRepository {
    private val modeFlow = MutableStateFlow<ChineseConversionMode?>(null)
    override val currentMode: StateFlow<ChineseConversionMode?> = modeFlow.asStateFlow()

    override fun setConversionMode(mode: ChineseConversionMode?) {
        modeFlow.value = mode
    }

    override fun isModeAvailable(mode: ChineseConversionMode): Boolean = true

    override suspend fun convert(text: String, mode: ChineseConversionMode?): String {
        if (text.isEmpty() || mode == null) return text
        return withContext(Dispatchers.Default) {
            transform(text, if (mode == ChineseConversionMode.Traditional) "Hans-Hant" else "Hant-Hans")
        }
    }

    /** Use UTF-16 lengths throughout, including embedded separators and surrogate pairs. */
    @OptIn(ExperimentalForeignApi::class)
    private fun transform(text: String, id: String): String {
        val transform = CFStringCreateWithCString(null, id, kCFStringEncodingUTF8) ?: return text
        try {
            val buffer = CFStringCreateMutable(null, 0) ?: return text
            try {
                val input = text.toCharArray()
                input.usePinned {
                    CFStringAppendCharacters(buffer, it.addressOf(0).reinterpret(), input.size.toLong())
                }
                if (!CFStringTransform(buffer, null, transform, false)) return text
                val length = CFStringGetLength(buffer)
                if (length <= 0 || length > Int.MAX_VALUE) return text
                val output = if (length.toInt() == input.size) input else CharArray(length.toInt())
                output.usePinned {
                    CFStringGetCharacters(buffer, CFRangeMake(0, length), it.addressOf(0).reinterpret())
                }
                return output.concatToString()
            } finally {
                CFRelease(buffer)
            }
        } finally {
            CFRelease(transform)
        }
    }
}
