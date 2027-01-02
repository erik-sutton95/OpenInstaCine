package com.opencapture.openinstacine.monitor

import android.app.Application
import android.content.Context
import com.opencapture.opencine.insta360.luna.LunaBackend
import com.opencapture.opencine.insta360.luna.LunaConnectPort
import com.opencapture.opencine.insta360.luna.LunaMediaCatalogRecordSource
import com.opencapture.opencine.insta360.shell.CameraBackend
import com.opencapture.opencine.insta360.shell.CameraControls
import com.opencapture.opencine.insta360.shell.CoreSessionSource
import com.opencapture.opencine.platform.CameraWifiCredentialStore
import com.opencapture.openinstacine.monitor.pairing.StationNetworkStorage
import com.opencapture.openinstacine.monitor.pairing.cameraWifiStorage

/** The library APK has its own saved cameras and no brand launcher. Open it once to pair. */
class MonitorTestApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        MonitorConfiguration.install(MonitorConfiguration.identity, backend = ::testLuna)
    }
}

internal fun testLuna(context: Context): LunaBackend {
    val wifi = CameraWifiCredentialStore(context, cameraWifiStorage)
    val stations = StationNetworkStorage(context)
    return LunaBackend(context, savedWifi = wifi::load, saveWifi = wifi::save, forgetWifi = wifi::remove,
        savedStations = stations::load, keepStation = stations::save,
        stationPath = MonitorConfiguration.stationPath(context), appName = MonitorConfiguration.identity.appName)
}

/** Keep the same Luna connection, commands and lifecycle. Only the decoder's input loses frames. */
internal class FeedStressBackend(private val luna: LunaBackend, loss: FeedStressLoss) :
    CameraBackend by luna, CameraControls by luna, LunaConnectPort by luna, CoreSessionSource by luna,
    LunaMediaCatalogRecordSource by luna {
    override val frames = loss.filter(luna.frames) { luna.frameConnectionGeneration }
    override val phase = luna.phase
    override val found = luna.found
    override val joinedSSID = luna.joinedSSID
    override fun startScan() = luna.startScan()
    override fun connect(id: String) = luna.connect(id)
    override fun disconnect() = luna.disconnect()
    override fun openSession() = luna.openSession()
}
