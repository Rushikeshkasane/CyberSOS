package com.example.cybersos.urlscanner

import com.example.cybersos.urlscanner.ui.WebShareReceiverActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlShareExtractorTest {

    @Test
    fun validDirectUrlExtraction() {
        val url = "https://example.com/path"
        val extracted = WebShareReceiverActivity.extractUrlFromSharedText(url)
        assertEquals("https://example.com/path", extracted)
        assertTrue(WebShareReceiverActivity.isValidWebUrl(extracted))
    }

    @Test
    fun urlExtractedFromSharedTextSnippet() {
        val text = "Check out this link: https://phishing-site.com/login?id=123 for details."
        val extracted = WebShareReceiverActivity.extractUrlFromSharedText(text)
        assertEquals("https://phishing-site.com/login?id=123", extracted)
        assertTrue(WebShareReceiverActivity.isValidWebUrl(extracted))
    }

    @Test
    fun malformedUrlReturnsNullOrInvalid() {
        val malformed = "ht!tp://invalid url with spaces"
        val extracted = WebShareReceiverActivity.extractUrlFromSharedText(malformed)
        if (extracted != null) {
            assertFalse(WebShareReceiverActivity.isValidWebUrl(extracted))
        } else {
            assertNull(extracted)
        }
    }

    @Test
    fun unsupportedSchemesAreRejected() {
        val ftpUrl = "ftp://example.com/file.zip"
        val fileUrl = "file:///etc/passwd"
        val contentUrl = "content://media/external/images/media/123"
        val javascriptUrl = "javascript:alert(1)"

        assertFalse(WebShareReceiverActivity.isValidWebUrl(ftpUrl))
        assertFalse(WebShareReceiverActivity.isValidWebUrl(fileUrl))
        assertFalse(WebShareReceiverActivity.isValidWebUrl(contentUrl))
        assertFalse(WebShareReceiverActivity.isValidWebUrl(javascriptUrl))
    }

    @Test
    fun emptyOrBlankInputReturnsNull() {
        assertNull(WebShareReceiverActivity.extractUrlFromSharedText(null))
        assertNull(WebShareReceiverActivity.extractUrlFromSharedText(""))
        assertNull(WebShareReceiverActivity.extractUrlFromSharedText("   "))
        assertFalse(WebShareReceiverActivity.isValidWebUrl(""))
        assertFalse(WebShareReceiverActivity.isValidWebUrl(null))
    }
}
