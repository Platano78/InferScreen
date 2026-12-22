package app.inferscreen.owner

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/** Thin Android side of owner presence: an UNFILTERED LE scan (a hardware address filter's
 *  behaviour with resolved private addresses is unverified on this stack), matching
 *  `result.device.address` against [ownerAddress] in the callback and forwarding only the RSSI.
 *  Foreground-only: MainActivity starts it in onStart and stops it in onStop. Adapter off, no
 *  location permission or a scan failure is logged and retried every [RETRY_MS]; never a crash,
 *  never UI. All callbacks arrive on the main looper. Android demotes a scan that runs about 30
 *  minutes to opportunistic (results only while another app scans, so the owner goes unheard);
 *  the scan is therefore restarted every [REFRESH_MS], well before that. The scan can also go deaf to the
 *  owner while still running (the phone rotates its private address and the stack stops resolving it to the
 *  bonded one: the Sony XZ2C heard 114 reports/min, then 1/min, with 25k results from other devices, until a
 *  restart), so a watchdog restarts it when the owner is unheard, per [SilenceRefreshPolicy].
 *  Calibration: every matching raw report can be logged as `OwnerRaw rssi=<n>` (off by default);
 *  enable at runtime with `adb shell setprop log.tag.OwnerRaw DEBUG`. */
class OwnerBleScanner(
    private val context: Context,
    private val ownerAddress: String,
    private val onOwnerReport: (rssi: Int) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var scanner: BluetoothLeScanner? = null
    private var running = false

    private val retry = Runnable { attempt() }
    private val refresh = Runnable { attempt(REASON_PERIODIC) }
    private val policy = SilenceRefreshPolicy()
    private val btPolicy = BtRecoveryPolicy()
    @Volatile private var recovering = false
    private var loggedNoRecovery = false
    private val watchdog = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.elapsedRealtime()
            // scanner == null means a retry is already pending; the watchdog only covers a live scan.
            if (scanner != null && policy.shouldRefresh(now)) attempt(REASON_SILENCE)
            main.postDelayed(this, WATCHDOG_MS)
        }
    }

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (running && result.device.address.equals(ownerAddress, ignoreCase = true)) {
                if (Log.isLoggable(RAW_TAG, Log.DEBUG)) Log.d(RAW_TAG, "rssi=${result.rssi}")
                policy.onReport(SystemClock.elapsedRealtime())
                btPolicy.onScanResult()
                onOwnerReport(result.rssi)
            }
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            for (r in results) onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, r)
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "scanner failure code=$errorCode, retry in ${RETRY_MS / 1000}s")
            scanner = null
            if (running && !recovering && btPolicy.onScanFailed(errorCode, SystemClock.elapsedRealtime())) {
                if (recoveryAvailable()) { recoverBluetooth(); return }
                if (!loggedNoRecovery) { loggedNoRecovery = true; Log.i(TAG, "bt recovery unavailable on this flavor") }
            }
            scheduleRetry()
        }
    }

    fun start() {
        if (running) return
        running = true
        policy.onReport(SystemClock.elapsedRealtime())
        attempt()
        main.removeCallbacks(watchdog)
        main.postDelayed(watchdog, WATCHDOG_MS)
    }

    fun stop() {
        if (!running) return
        running = false
        main.removeCallbacks(retry)
        main.removeCallbacks(refresh)
        main.removeCallbacks(watchdog)
        stopScanQuietly()
        Log.i(TAG, "scanner stop")
    }

    private fun recoveryAvailable() = app.inferscreen.BuildConfig.WALL_PANEL

    /** Echo only: bounce the adapter off then on (see [BtRecoveryPolicy]), then restart the scan through [attempt].
     *  Off the main thread (it waits on the adapter). An adapter the user left off is never touched: only a
     *  currently-enabled adapter is bounced, and if we turned it off we always try to turn it back on. */
    private fun recoverBluetooth() {
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (adapter == null || !adapter.isEnabled) { scheduleRetry(); return }
        recovering = true
        Log.i(TAG, "bt recovery start failures=${btPolicy.triggeredAt}")
        Thread({
            var reason: String? = null
            var turnedOff = false
            try {
                adapter.disable(); turnedOff = true
                if (!waitState(adapter, BluetoothAdapter.STATE_OFF)) reason = "off_timeout" else Log.i(TAG, "bt recovery off")
                adapter.enable()
                if (reason == null) {
                    if (waitState(adapter, BluetoothAdapter.STATE_ON)) Log.i(TAG, "bt recovery on") else reason = "on_timeout"
                }
            } catch (e: SecurityException) {
                reason = "security ${e.message}"
                if (turnedOff) try { adapter.enable() } catch (_: Exception) {}
            } catch (e: Exception) {
                reason = "error $e"
                if (turnedOff) try { adapter.enable() } catch (_: Exception) {}
            }
            if (reason != null) Log.w(TAG, "bt recovery failed reason=$reason")
            main.post {
                recovering = false
                if (!running) return@post
                if (reason == null) attempt() else scheduleRetry()
            }
        }, "bt-recovery").start()
    }

    private fun waitState(adapter: BluetoothAdapter, state: Int): Boolean {
        val end = SystemClock.elapsedRealtime() + RECOVERY_WAIT_MS
        while (SystemClock.elapsedRealtime() < end) {
            if (adapter.state == state) return true
            try { Thread.sleep(250) } catch (_: InterruptedException) { return false }
        }
        return adapter.state == state
    }

    private fun scheduleRetry() {
        main.removeCallbacks(retry)
        main.removeCallbacks(refresh)
        if (running) main.postDelayed(retry, RETRY_MS)
    }

    private fun stopScanQuietly() {
        try { scanner?.stopScan(callback) } catch (e: Exception) { Log.w(TAG, "stopScan: ${e.message}") }
        scanner = null
    }

    private fun attempt(reason: String? = null) {
        if (!running) return
        try {
            if (!hasScanPermission()) {
                scheduleRetry(); return
            }
            val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            if (adapter == null || !adapter.isEnabled) {
                Log.w(TAG, "scanner off: bluetooth adapter ${if (adapter == null) "missing" else "disabled"}, retry in ${RETRY_MS / 1000}s")
                scheduleRetry(); return
            }
            val s = adapter.bluetoothLeScanner
            if (s == null) {
                Log.w(TAG, "scanner off: no LE scanner, retry in ${RETRY_MS / 1000}s")
                scheduleRetry(); return
            }
            val settings = ScanSettings.Builder().setScanMode(SCAN_MODE).build()
            stopScanQuietly()
            s.startScan(null, settings, callback)
            scanner = s
            val now = SystemClock.elapsedRealtime()
            val why = when (reason) {
                null -> "scanner start"
                REASON_SILENCE -> "scanner refresh reason=silence unheard_s=${policy.unheardMs(now) / 1000}"
                else -> "scanner refresh reason=$reason"
            }
            if (reason == REASON_SILENCE) policy.onRefreshed(now)
            Log.i(TAG, "$why mode=$SCAN_MODE_NAME unfiltered")
            main.removeCallbacks(refresh)
            main.postDelayed(refresh, REFRESH_MS)
        } catch (e: Exception) {
            Log.w(TAG, "scanner failure: $e, retry in ${RETRY_MS / 1000}s")
            scheduleRetry()
        }
    }

    /** The required set comes from PermissionRows (the same rows the settings screen asks for). Not granted means log + retry, never a crash. */
    private fun hasScanPermission(): Boolean {
        val required = app.inferscreen.ui.PermissionRows.scanPermissions(Build.VERSION.SDK_INT)
        val granted = required.all {
            context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
        if (!granted) {
            Log.w(TAG, "scanner off: ${required.joinToString("+")} not granted, retry in ${RETRY_MS / 1000}s")
        }
        return granted
    }

    companion object {
        const val TAG = "Owner"
        const val RAW_TAG = "OwnerRaw"
        const val RETRY_MS = 60_000L
        const val REFRESH_MS = 20 * 60_000L
        const val WATCHDOG_MS = 5_000L
        private const val RECOVERY_WAIT_MS = 15_000L
        private const val REASON_PERIODIC = "periodic"
        private const val REASON_SILENCE = "silence"

        /** The Echo hears the owner's phone ~2 reports/s on BALANCED. The Sony (Android 14) heard 2 reports in 2 min
         *  on BALANCED with the phone beside it at -48 dBm (2026-10-05), so the phone build listens continuously; a
         *  phone used as a panel sits on its charger. */
        private val SCAN_MODE = if (app.inferscreen.BuildConfig.WALL_PANEL) ScanSettings.SCAN_MODE_BALANCED else ScanSettings.SCAN_MODE_LOW_LATENCY
        private val SCAN_MODE_NAME = if (app.inferscreen.BuildConfig.WALL_PANEL) "BALANCED" else "LOW_LATENCY"
    }
}
