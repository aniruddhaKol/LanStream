package app.adc.dlnatv

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URL

/**
 * DLNA (UPnP) media servers on the home network: find them, browse their folders, and list the photos in them.
 * Every call here is blocking: run it off the main thread.
 */
object Dlna {

    /** [udn] is the server's stable ID, so a server that gets a new IP address is still found. */
    data class Server(val name: String, val controlUrl: String, val location: String, val udn: String)

    data class Folder(val id: String, val title: String)

    /** A photo: its link, name, date, size in bytes (0 if unknown) and type ("image/jpeg"). */
    data class Photo(
        val url: String,
        val title: String,
        val date: String,
        val bytes: Long = 0,
        val mime: String = "",
    )

    private const val TAG = "DlnaTV"
    private const val SSDP_HOST = "239.255.255.250"
    private const val SSDP_PORT = 1900
    private const val MEDIA_SERVER = "urn:schemas-upnp-org:device:MediaServer:1"
    private const val CONTENT_DIRECTORY = "urn:schemas-upnp-org:service:ContentDirectory:1"

    // ------------------------------------------------------------ discovery

    /**
     * Media servers answering on this network within [waitMs]. The search is sent several times because Wi-Fi drops
     * some multicast; servers answer with unicast, so no multicast lock is needed.
     */
    fun discover(context: Context, waitMs: Long = 3000): List<Server> {
        val locations = LinkedHashMap<String, String>() // description URL -> address it answered from
        try {
            DatagramSocket(null).use { socket ->
                socket.reuseAddress = true
                bindToLan(context, socket)
                socket.soTimeout = 100
                val search = (
                    "M-SEARCH * HTTP/1.1\r\nHOST: $SSDP_HOST:$SSDP_PORT\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\n" +
                        "ST: $MEDIA_SERVER\r\nUSER-AGENT: Android UPnP/1.0 DlnaTV/1\r\n\r\n"
                    ).toByteArray()
                val group = InetAddress.getByName(SSDP_HOST)
                val start = System.currentTimeMillis()
                val sendAt = mutableListOf(0L, 150L, 300L, 1000L, 1500L)
                val buffer = ByteArray(4096)
                while (System.currentTimeMillis() < start + waitMs) {
                    while (sendAt.isNotEmpty() && System.currentTimeMillis() - start >= sendAt.first()) {
                        sendAt.removeAt(0)
                        socket.send(DatagramPacket(search, search.size, group, SSDP_PORT))
                    }
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (e: SocketTimeoutException) {
                        continue
                    }
                    val reply = String(packet.data, 0, packet.length)
                    val location = header(reply, "LOCATION") ?: continue
                    locations.putIfAbsent(location, packet.address.hostAddress ?: "")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "DLNA discovery failed", e)
        }
        if (isEmulator()) {
            // The emulator's network can't pass multicast to the computer it runs on; ask PriKosh there directly.
            locations.putIfAbsent("http://$EMULATOR_HOST:8000/dlna/description.xml", EMULATOR_HOST)
        }
        val servers = ArrayList<Server>()
        for ((location, from) in locations) {
            val server = runCatching { describe(fixLoopback(location, from)) }.getOrNull() ?: continue
            // One server can answer more than once: keep the first.
            if (servers.none { it.udn == server.udn || it.controlUrl == server.controlUrl }) {
                servers += server
            }
        }
        return servers.sortedBy { it.name.lowercase() }
    }

    /**
     * The saved server: first asked directly at its last known address (fast), otherwise searched for by its ID,
     * so a new IP address still works. Null when it isn't on the network now.
     */
    fun find(context: Context, udn: String, location: String): Server? {
        if (location.isNotEmpty()) {
            val direct = runCatching { describe(location) }.getOrNull()
            if (direct != null && direct.udn == udn) {
                return direct
            }
        }
        return discover(context).firstOrNull { it.udn == udn }
    }

    /**
     * Sends the search from this device's IPv4 address on the Wi-Fi (or wired) network, so it can't go out on another
     * network. Without one it falls back to any address.
     */
    private fun bindToLan(context: Context, socket: DatagramSocket) {
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        val lan = cm?.allNetworks?.firstOrNull {
            val caps = cm.getNetworkCapabilities(it)
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
        }
        val address = lan?.let { network ->
            cm.getLinkProperties(network)?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address }
        }
        socket.bind(InetSocketAddress(address ?: InetAddress.getByName("0.0.0.0"), 0))
        if (lan != null) {
            runCatching { lan.bindSocket(socket) }
        }
    }

    private const val EMULATOR_HOST = "10.0.2.2"

    private fun isEmulator() =
        Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish") || Build.FINGERPRINT.startsWith("generic")

    /** A server that names itself on 127.0.0.1 is reached at the address it answered from. */
    private fun fixLoopback(location: String, from: String): String {
        val url = URL(location)
        if (!(url.host.startsWith("127.") || url.host == "localhost") || from.isBlank()) {
            return location
        }
        return URL(url.protocol, from, url.port, url.file).toString()
    }

    private fun header(reply: String, name: String): String? = reply.split("\r\n")
        .firstOrNull { it.substringBefore(':').trim().equals(name, ignoreCase = true) }
        ?.substringAfter(':')?.trim()?.ifBlank { null }

    /** Reads a server's description: its name, ID and where to send Browse requests. */
    private fun describe(location: String): Server? {
        val parser = parser(get(location))
        var name = ""
        var urlBase = ""
        var udn = ""
        var serviceType = ""
        var controlUrl = ""
        var found: String? = null
        var tag = ""
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> tag = parser.name
                XmlPullParser.TEXT -> {
                    val text = parser.text.trim()
                    when (tag) {
                        "friendlyName" -> if (name.isEmpty()) name = text
                        "URLBase" -> urlBase = text
                        "UDN" -> if (udn.isEmpty()) udn = text
                        "serviceType" -> serviceType = text
                        "controlURL" -> controlUrl = text
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "service") {
                        if (serviceType.startsWith(CONTENT_DIRECTORY.substringBeforeLast(':'))) {
                            found = controlUrl
                        }
                        serviceType = ""
                        controlUrl = ""
                    }
                    tag = ""
                }
            }
            parser.next()
        }
        val control = found ?: return null
        val base = URL(urlBase.ifBlank { location })
        return Server(name.ifBlank { base.host }, URL(base, control).toString(), location, udn.ifBlank { location })
    }

    // ------------------------------------------------------------ browsing

    /** Folders and photos directly inside a folder ("0" is the top of the server). */
    fun browse(server: Server, folderId: String): Pair<List<Folder>, List<Photo>> {
        val folders = ArrayList<Folder>()
        val photos = ArrayList<Photo>()
        var start = 0
        while (true) {
            val (didl, returned, total) = browsePage(server, folderId, start, 200)
            parseDidl(didl, folders, photos)
            start += returned
            if (returned == 0 || start >= total) {
                break
            }
        }
        return folders to photos
    }

    /** Photos in a folder and its subfolders (up to [depth] levels down, at most [limit] photos). */
    fun photosUnder(server: Server, folderId: String, depth: Int = 3, limit: Int = 2000): List<Photo> {
        val out = ArrayList<Photo>()
        fun walk(id: String, level: Int) {
            if (out.size >= limit) {
                return
            }
            val (folders, photos) = browse(server, id)
            out += photos.take(limit - out.size)
            if (level < depth) {
                for (folder in folders) {
                    walk(folder.id, level + 1)
                }
            }
        }
        walk(folderId, 0)
        return out
    }

    private fun browsePage(server: Server, id: String, start: Int, count: Int): Triple<String, Int, Int> {
        val body = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body>
<u:Browse xmlns:u="$CONTENT_DIRECTORY"><ObjectID>${escape(id)}</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag>
<Filter>*</Filter><StartingIndex>$start</StartingIndex><RequestedCount>$count</RequestedCount><SortCriteria></SortCriteria>
</u:Browse></s:Body></s:Envelope>"""
        val connection = URL(server.controlUrl).openConnection() as HttpURLConnection
        connection.connectTimeout = 6000
        connection.readTimeout = 15000
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
        connection.setRequestProperty("SOAPACTION", "\"$CONTENT_DIRECTORY#Browse\"")
        connection.outputStream.use { it.write(body.toByteArray()) }
        val reply = connection.inputStream.bufferedReader().use { it.readText() }
        connection.disconnect()
        val parser = parser(reply)
        var result = ""
        var returned = 0
        var total = 0
        var tag = ""
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> tag = parser.name
                XmlPullParser.TEXT -> when (tag) {
                    "Result" -> result += parser.text
                    "NumberReturned" -> returned = parser.text.trim().toIntOrNull() ?: 0
                    "TotalMatches" -> total = parser.text.trim().toIntOrNull() ?: 0
                }
                XmlPullParser.END_TAG -> tag = ""
            }
            parser.next()
        }
        return Triple(result, returned, total)
    }

    /**
     * Folders and photos from a Browse result. A photo can come in several versions (PriKosh lists a JPEG copy of
     * HEIC/WebP first); the first image version that isn't a thumbnail is used.
     */
    private fun parseDidl(didl: String, folders: MutableList<Folder>, photos: MutableList<Photo>) {
        if (didl.isBlank()) {
            return
        }
        val parser = parser(didl)
        var id = ""
        var title = ""
        var upnpClass = ""
        var url = ""
        var date = ""
        var resMime = ""
        var resSize = 0L
        var size = 0L
        var mime = ""
        var tag = ""
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    tag = parser.name
                    when (tag) {
                        "container", "item" -> {
                            id = parser.getAttributeValue(null, "id") ?: ""
                            title = ""
                            upnpClass = ""
                            url = ""
                            date = ""
                            size = 0
                            mime = ""
                        }
                        "res" -> {
                            resMime = parser.getAttributeValue(null, "protocolInfo")?.split(':')?.getOrNull(2) ?: ""
                            resSize = parser.getAttributeValue(null, "size")?.toLongOrNull() ?: 0
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    val text = parser.text
                    when (tag) {
                        "title" -> title += text
                        "class" -> upnpClass += text.trim()
                        "date" -> date += text.trim()
                        "res" -> if (url.isEmpty() && resMime.startsWith("image/") && !text.contains("thumb", ignoreCase = true)) {
                            url = text.trim()
                            size = resSize
                            mime = resMime
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "container" -> folders += Folder(id, title.trim())
                        "item" -> if (url.isNotEmpty() && upnpClass.startsWith("object.item.imageItem")) {
                            photos += Photo(url, title.trim(), date, size, mime)
                        }
                    }
                    tag = ""
                }
            }
            parser.next()
        }
    }

    // ------------------------------------------------------------ helpers

    private fun parser(xml: String): XmlPullParser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        setInput(StringReader(xml))
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 4000
        c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "DlnaTV/0.1 UPnP/1.0")
        return c.inputStream.bufferedReader().use { it.readText() }.also { c.disconnect() }
    }
}
