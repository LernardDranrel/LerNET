package app.lernet.vpn

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TelephonyNetworkSpecifier
import android.net.wifi.WifiInfo
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.SubscriptionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowSubscriptionManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class PhysicalUnderlayReaderTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private fun capabilities(transport: Int) = ShadowNetworkCapabilities.newInstance().also { shadowOf(it).addTransportType(transport) }

    @Test fun wifiIdentityIsBoundToCurrentCallbackAndPermissionAndTunnelIsNeverTheUnderlay() {
        val reader = AndroidConnectionNetworks(app, Handler(Looper.getMainLooper()), { false }) {}
        val network = ShadowNetwork.newInstance(21)
        val caps = capabilities(NetworkCapabilities.TRANSPORT_WIFI)
        val office = WifiInfo.Builder().setSsid("CompanyOffice".toByteArray()).build()
        shadowOf(caps).setTransportInfo(office)
        val location = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        shadowOf(location).setLocationEnabled(true)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertEquals("CompanyOffice", reader.read(network, caps, "wlan0", true).current.ssid)
        val unreadable = WifiInfo.Builder().setSsid(byteArrayOf(0xff.toByte(), 0xfe.toByte())).build()
        shadowOf(caps).setTransportInfo(unreadable)
        assertEquals("", reader.read(network, caps, "wlan0", true).current.ssid)
        val hexName = WifiInfo.Builder().setSsid("fffe".toByteArray()).build()
        shadowOf(caps).setTransportInfo(hexName)
        assertEquals("fffe", reader.read(network, caps, "wlan0", true).current.ssid)
        shadowOf(caps).setTransportInfo(office)
        assertEquals("", reader.read(network, caps, "wlan0", false).current.ssid)
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val privateWifi = reader.read(network, caps, "wlan0", true)
        assertEquals("wifi", privateWifi.current.transport)
        assertEquals("", privateWifi.current.ssid)
        assertTrue("wifi" in privateWifi.accessHints)
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_VPN)
        assertEquals("", reader.read(network, caps, "tun0", true).current.transport)
        assertEquals("", reader.read(null, caps, "wlan0", true).current.transport)
    }

    @Test fun ethernetUsesThePhysicalInterfaceNameAndCellularWithoutPermissionHasNoSimFacts() {
        val reader = AndroidConnectionNetworks(app, Handler(Looper.getMainLooper()), { false }) {}
        val network = ShadowNetwork.newInstance(8)
        val ethernet = reader.read(network, capabilities(NetworkCapabilities.TRANSPORT_ETHERNET), "eth1", false)
        assertEquals("eth1", ethernet.current.adapter)
        assertEquals("eth1", ethernet.adapters.single().id)
        val mobile = reader.read(network, capabilities(NetworkCapabilities.TRANSPORT_CELLULAR), "rmnet2", false)
        assertEquals("cellular", mobile.current.transport)
        assertNull(mobile.current.simSlot)
        assertTrue(mobile.current.subscription.isEmpty())
    }

    @Test
    @Suppress("DEPRECATION")
    fun dataSimFollowsActiveDataAndUsesALinkScopedIdForSimultaneousCellularLinks() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_TELEPHONY, true)
        shadowOf(app).grantPermissions(Manifest.permission.READ_PHONE_STATE)
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ANDROID_ID, "0123456789abcdef")
        val subscriptions = shadowOf(app.getSystemService(SubscriptionManager::class.java))
        subscriptions.setReadPhoneStatePermission(true)
        fun sim(id: Int, slot: Int, name: String, embedded: Boolean) = ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder()
            .setId(id).setSimSlotIndex(slot).setDisplayName(name).setIsEmbedded(embedded).buildSubscriptionInfo()
        subscriptions.setActiveSubscriptionInfos(sim(3, 0, "Личная", false), sim(10, 1, "Рабочая", true))

        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        val manager = shadowOf(connectivity)
        val handler = Handler(Looper.getMainLooper())
        val original = manager.networkCallbacks.toSet()
        var changes = 0
        val physical = PhysicalLinks { changes++ }
        physical.start(connectivity, handler)
        physical.start(connectivity, handler)
        val callback = (manager.networkCallbacks - original).single()
        val caps = capabilities(NetworkCapabilities.TRANSPORT_CELLULAR)
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
        fun attach(handle: Int) = ShadowNetwork.newInstance(handle).also {
            callback.onAvailable(it)
            callback.onCapabilitiesChanged(it, caps)
        }
        val selected = attach(10)
        val reader = AndroidConnectionNetworks(app, handler, physical::isOnlyCellular) {}
        fun read() = reader.read(selected, caps, "rmnet2", true)
        ShadowSubscriptionManager.setActiveDataSubscriptionId(10)
        val work = read()
        assertEquals(2, work.current.simSlot)
        assertEquals("Рабочая · eSIM", work.current.subscriptionName)
        assertEquals(work.current.subscription, work.subscriptions.single { it.label.startsWith("Рабочая") }.id)
        subscriptions.setActiveSubscriptionInfos(sim(3, 1, "Личная", false), sim(10, 0, "Рабочая", true))
        val moved = read()
        assertEquals(1, moved.current.simSlot)
        assertEquals(work.current.subscriptionName, moved.current.subscriptionName)
        assertEquals(work.current.subscription, moved.current.subscription)
        subscriptions.setActiveSubscriptionInfos(sim(3, 0, "Личная", false), sim(10, 1, "Рабочая", true))
        ShadowSubscriptionManager.setActiveDataSubscriptionId(3)
        assertEquals(1, read().current.simSlot)
        val other = attach(11)
        assertEquals(2, changes)
        assertEquals("", read().current.subscription)
        shadowOf(caps).setNetworkSpecifier(TelephonyNetworkSpecifier.Builder().setSubscriptionId(10).build())
        assertEquals(work.current.subscription, read().current.subscription)
        callback.onLost(other)
        assertEquals(3, changes)
        assertTrue(physical.isOnlyCellular(selected))
        callback.onCapabilitiesChanged(other, caps)
        assertTrue(physical.isOnlyCellular(selected))
        callback.onLost(selected)
        assertFalse(physical.isOnlyCellular(selected))
        connectivity.unregisterNetworkCallback(callback)
        val mixed = capabilities(NetworkCapabilities.TRANSPORT_CELLULAR)
        shadowOf(mixed).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        assertEquals("", reader.read(selected, mixed, "rmnet2", true).current.transport)
    }
}
