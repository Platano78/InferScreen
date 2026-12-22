package app.inferscreen.ui.firstrun

import app.inferscreen.net.llamacpp.DirectKind
import app.inferscreen.net.llamacpp.LlamaEndpoints
import java.net.Inet4Address
import java.net.NetworkInterface

/** Pure first-run rules: when it shows, which addresses a scan may touch, what CONTINUE stores, what a row says. */

object FirstRunDecision {
    /** First run = the public build with no stored servers and no stored choice of the demo. Never in `echo`/`phone`. */
    fun isFirstRun(publicBuild: Boolean, hasStoredServers: Boolean, storedSourceIsDemo: Boolean): Boolean =
        publicBuild && !hasStoredServers && !storedSourceIsDemo
}

object AddressPlan {
    private fun octets(ip: String): IntArray? {
        val p = ip.split('.')
        if (p.size != 4) return null
        val o = IntArray(4)
        for (i in 0..3) {
            if (p[i].isEmpty() || p[i].length > 3 || !p[i].all { it in '0'..'9' }) return null
            o[i] = p[i].toInt()
            if (o[i] > 255) return null
        }
        return o
    }

    /** 10/8, 172.16/12, 192.168/16. Nothing else is ever scanned. */
    fun isPrivate(ip: String): Boolean {
        val o = octets(ip) ?: return false
        return o[0] == 10 || (o[0] == 172 && o[1] in 16..31) || (o[0] == 192 && o[1] == 168)
    }

    /** The hosts to look at: for each private address of this device, the other 253 hosts of its /24 (.1 to .254),
     *  whatever the real prefix is. A subnet shared by two addresses is listed once; the device's own addresses are skipped. */
    fun hosts(deviceAddresses: List<String>): List<String> {
        val own = deviceAddresses.toSet()
        val subnets = LinkedHashSet<String>()
        for (a in deviceAddresses) if (isPrivate(a)) { val o = octets(a)!!; subnets += "${o[0]}.${o[1]}.${o[2]}" }
        val out = ArrayList<String>()
        for (s in subnets) for (i in 1..254) { val h = "$s.$i"; if (h !in own) out += h }
        return out
    }

    /** This device's IPv4 addresses on interfaces that are up and not loopback. Empty when the lookup fails. */
    fun deviceIpv4(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
    } catch (e: Exception) { emptyList() }
}

object FirstRunContinue {
    sealed class Result {
        /** Raw `url[=label],...` text for ConfigStore.setLlamaEndpoints. */
        data class Ready(val raw: String) : Result()
        object Nothing : Result()
        /** More than [LlamaEndpoints.MAX] after merging and deduplicating: refused, never truncated. */
        object TooMany : Result()
        data class Rejected(val message: String) : Result()
    }

    /** Typed entries first, then the selected rows (base URLs); deduplicated. More than [LlamaEndpoints.MAX] is refused
     *  ([Result.TooMany]), never cut. A bad typed entry rejects. */
    fun resolve(selected: List<String>, typed: String): Result {
        val parsed = LlamaEndpoints.parse(typed)
        if (parsed.rejected.isNotEmpty()) return Result.Rejected(parsed.rejected.joinToString("; ") { "${it.entry}: ${it.reason}" })
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        for (e in parsed.endpoints) if (seen.add(e.baseUrl)) out += if (e.label != null) "${e.baseUrl}=${e.label}" else e.baseUrl
        for (u in selected) if (seen.add(u)) out += u
        if (out.isEmpty()) return Result.Nothing
        if (out.size > LlamaEndpoints.MAX) return Result.TooMany
        return Result.Ready(out.joinToString(","))
    }
}

/** How the results screen is entered. [SCAN_NOW] is FIND MY SERVERS; [ADDRESS_ONLY] is ADD BY ADDRESS and must not
 *  touch the network until the user presses the scan button on that screen. */
enum class ResultsEntry { SCAN_NOW, ADDRESS_ONLY }

/** The one rule of the results screen's front door: a scan starts only from [open] with [ResultsEntry.SCAN_NOW] or from
 *  [pressScan]. [beginScan] is the screen's scan; [scanPressed] says whether it has ever been started for this visit
 *  (the button reads SCAN MY NETWORK until then, SCAN AGAIN after). */
class ResultsSession(private val beginScan: () -> Unit) {
    var scanPressed = false
        private set

    fun open(entry: ResultsEntry) {
        scanPressed = false
        if (entry == ResultsEntry.SCAN_NOW) pressScan()
    }

    fun pressScan() {
        scanPressed = true
        beginScan()
    }
}

/** What the results screen's two controls do while a scan runs. CONTINUE waits for the scan (nothing can be added to
 *  the selection after the user has looked at it); the scan button turns into STOP SCAN. */
object ScanControls {
    enum class ScanButton { SCAN_FIRST, STOP, RESCAN }

    fun scanButton(scanning: Boolean, scanPressed: Boolean): ScanButton =
        if (scanning) ScanButton.STOP else if (scanPressed) ScanButton.RESCAN else ScanButton.SCAN_FIRST

    fun continueEnabled(scanning: Boolean, selection: FirstRunContinue.Result): Boolean =
        !scanning && selection is FirstRunContinue.Result.Ready
}

object FirstRunText {
    fun chip(kind: DirectKind): String = when (kind) {
        DirectKind.LLAMA_CPP -> "llama.cpp"
        DirectKind.OLLAMA -> "Ollama"
        DirectKind.LLAMA_SWAP -> "llama-swap"
        DirectKind.LM_STUDIO -> "LM Studio"
    }
}
