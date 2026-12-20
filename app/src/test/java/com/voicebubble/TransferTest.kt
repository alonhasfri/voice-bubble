package com.voicebubble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransferTest {
    @Test fun codeRoundTrip() {
        val c = Transfer.newCode(byteArrayOf(192.toByte(), 168.toByte(), 1, 23))
        assertEquals(19, c.text.length)   // 16 letters + 3 dashes
        val back = Transfer.parse(c.text.lowercase().replace("-", " "))!!
        assertEquals("192.168.1.23", back.host)
        assertArrayEquals(c.secret, back.secret)
    }

    @Test fun badCodes() {
        assertNull(Transfer.parse("hello"))
        assertNull(Transfer.parse("K7QD-2XMB-9FHT"))
    }

    @Test fun encryptRoundTrip() {
        val secret = byteArrayOf(1, 2, 3, 4, 5, 6)
        val data = Transfer.gzip("{\"v\":1}".toByteArray())
        assertEquals("{\"v\":1}", String(Transfer.gunzip(Transfer.decrypt(Transfer.encrypt(data, secret), secret))))
    }
}

class CloudWavTest {
    @org.junit.Test fun wavHeader() {
        val w = Cloud.wav(FloatArray(16000) { 0.5f })
        org.junit.Assert.assertEquals(44 + 32000, w.size)
        org.junit.Assert.assertEquals("RIFF", String(w, 0, 4))
        org.junit.Assert.assertEquals("WAVE", String(w, 8, 4))
        org.junit.Assert.assertEquals("en-US", GoogleSpeech.locale("en"))
        org.junit.Assert.assertNull(GoogleSpeech.locale("auto"))
    }
}

class MegaChooseTest {
    @org.junit.Test fun sameWordsKeepsFirst() {
        // No context needed when they agree or one is missing.
        org.junit.Assert.assertEquals("Hello there.", Mega.choose(android.content.ContextWrapper(null), "Hello there.", "hello there"))
        org.junit.Assert.assertEquals("hi", Mega.choose(android.content.ContextWrapper(null), null, "hi"))
        org.junit.Assert.assertEquals("hi", Mega.choose(android.content.ContextWrapper(null), "hi", null))
    }
}
