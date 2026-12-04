package app.quod.games.data

import app.quod.online.APIClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiBaseTest {
    @Test fun releaseBuildsAlwaysUseProduction() {
        assertEquals(APIClient.DEFAULT_BASE, ApiBase.resolve(debug = false, stored = "http://10.0.2.2:8787/v1"))
        assertEquals("https://api.quod.app/v1", ApiBase.resolve(debug = false, stored = null))
    }

    @Test fun debugBuildsUseTheRememberedServer() {
        assertEquals("http://10.0.2.2:8787/v1", ApiBase.resolve(debug = true, stored = "http://10.0.2.2:8787/v1/"))
        assertEquals(APIClient.DEFAULT_BASE, ApiBase.resolve(debug = true, stored = null))
        assertEquals(APIClient.DEFAULT_BASE, ApiBase.resolve(debug = true, stored = "not a url"))
        assertEquals(APIClient.DEFAULT_BASE, ApiBase.resolve(debug = true, stored = "ftp://10.0.2.2/v1"))
    }

    @Test fun aLaunchExtraSetsClearsOrLeavesTheOverride() {
        assertEquals("http://localhost:8787/v1", ApiBase.afterLaunchExtra(null, "http://localhost:8787/v1"))
        assertNull(ApiBase.afterLaunchExtra("http://localhost:8787/v1", ""))
        assertEquals("http://a/v1", ApiBase.afterLaunchExtra("http://a/v1", null))
        assertEquals("http://a/v1", ApiBase.afterLaunchExtra("http://a/v1", "javascript:alert(1)"))
    }

    @Test fun onlyHttpUrlsWithAHostAndNoQueryAreUsable() {
        assertTrue(ApiBase.isUsable("https://api.quod.app/v1"))
        assertTrue(ApiBase.isUsable("http://10.0.2.2:8787/v1"))
        assertFalse(ApiBase.isUsable("http:///v1"))
        assertFalse(ApiBase.isUsable("https://api.quod.app/v1?x=1"))
        assertFalse(ApiBase.isUsable("file:///etc/passwd"))
    }
}
