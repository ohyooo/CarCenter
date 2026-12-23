package com.ohyooo.my16ada.preview

import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class UpdateTransportTest {
    @Test fun relativePackageOfferUsesTheRespondingServerWithoutVersionFiltering() {
        val request = UpdateTransport.endpoint(31)
        assertEquals("http://logserver.local:8080/upgrade?v=31", request.toString())
        val same = UpdateTransport.parseOffer(request, "/upgrade/apk?v=31\n")
        assertEquals(URI("http://logserver.local:8080/upgrade/apk?v=31"), same?.url)
        assertEquals(31, same?.versionCode)
        val backup = URI("http://10.0.0.5:8080/upgrade?v=31")
        val older = UpdateTransport.parseOffer(backup, "/upgrade/apk?v=30")
        assertEquals(URI("http://10.0.0.5:8080/upgrade/apk?v=30"), older?.url)
        assertEquals(30, older?.versionCode)
    }

    @Test fun onlyConfiguredDownloadAddressesAndExactVersionParametersAreAccepted() {
        val request = UpdateTransport.endpoint(31)
        val invalid = listOf("", "https://logserver.local:8080/upgrade/apk?v=31",
            "http://example.invalid:8080/upgrade/apk?v=31", "http://logserver.local/upgrade/apk?v=31",
            "http://logserver.local:8090/upgrade/apk?v=31", "/upgrade/other?v=31",
            "/upgrade/apk?version=31", "/upgrade/apk?v=31&extra=1", "/upgrade/apk?v=-31",
            "/upgrade/apk?v=2147483648", "/upgrade/apk?v=31#other")
        for (link in invalid) assertNull(link, UpdateTransport.parseOffer(request, link))
    }

    @Test fun progressDoesNotInventATotalAndUsesActualBytes() {
        assertNull(downloadPercent(10L, null))
        assertNull(downloadPercent(10L, 0L))
        assertEquals(25, downloadPercent(256L, 1_024L))
        assertEquals(100, downloadPercent(1_024L, 1_024L))
    }
}
