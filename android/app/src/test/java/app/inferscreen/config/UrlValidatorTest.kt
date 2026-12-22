package app.inferscreen.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UrlValidatorTest {

    @Test
    fun `accepts a plain http host-port`() {
        assertEquals("http://example.local:8096", UrlValidator.validate("http://example.local:8096"))
    }

    @Test
    fun `strips a trailing slash from an otherwise valid URL`() {
        assertEquals("http://example.local:8096", UrlValidator.validate("http://example.local:8096/"))
    }

    @Test
    fun `rejects blank input rather than guessing`() {
        assertNull(UrlValidator.validate(""))
        assertNull(UrlValidator.validate("   "))
    }

    @Test
    fun `rejects a scheme-less host -- never silently prepends http`() {
        assertNull(UrlValidator.validate("example.local:8096"))
    }

    @Test
    fun `rejects an unsupported scheme`() {
        assertNull(UrlValidator.validate("ftp://example.local:8096"))
    }

    @Test
    fun `rejects garbage rather than repairing it`() {
        assertNull(UrlValidator.validate("not a url at all"))
    }

    @Test
    fun `accepts https`() {
        assertEquals("https://example.local:443", UrlValidator.validate("https://example.local:443"))
    }
}
