package tw.nekomimi.nekogram.utils

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.telegram.messenger.FileLog
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.utils.proxy.ProxySettings
import org.xbill.DNS.AAAARecord
import org.xbill.DNS.ARecord
import org.xbill.DNS.Cache
import org.xbill.DNS.DClass
import org.xbill.DNS.Message
import org.xbill.DNS.Name
import org.xbill.DNS.Rcode
import org.xbill.DNS.Record
import org.xbill.DNS.SetResponse
import org.xbill.DNS.TXTRecord
import org.xbill.DNS.Type
import tw.nekomimi.nekogram.NekoConfig
import java.io.EOFException
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory
import kotlin.coroutines.resume

object DnsFactory {

    private const val USE_IPV4_ONLY: Byte = 0
    private const val USE_IPV6_ONLY: Byte = 1
    private const val USE_IPV4_IPV6_RANDOM: Byte = 2

    private val httpClient = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()

    @JvmStatic
    fun resetIpStrategy() {
        ipStrategy = -1
    }

    @Volatile
    private var ipStrategy: Byte = -1

    @Volatile
    private var hasIPv4: Boolean = false

    @Volatile
    private var hasStrangeIPv4: Boolean = false

    @Volatile
    private var hasIPv6: Boolean = false

    private var forceIPv6 = ConnectionsManager.getInstance(UserConfig.selectedAccount).forceTryIPv6

    private val cache = Cache()

    private val DEFAULT_DOH_PROVIDERS = arrayOf(
        "https://1.1.1.1/dns-query",
        "https://1.0.0.1/dns-query",
        "https://8.8.8.8/dns-query",
        "https://8.8.4.4/dns-query",
        "https://[2606:4700:4700::1001]/dns-query", // Cloudflare IPv6
        "https://[2001:4860:4860::8844]/dns-query", // Google IPv6
    )

    private fun providers(): Array<String> {
        if (NekoConfig.dnsType.Int() != NekoConfig.DNS_TYPE_CUSTOM_DOH) {
            return DEFAULT_DOH_PROVIDERS
        }

        val validCustomProviders = NekoConfig.customDoH.String()
            .split(",")
            .map { it.trim() }
            .filter { url ->
                url.toHttpUrlOrNull()?.isHttps == true
            }

        return if (validCustomProviders.isNotEmpty()) {
            validCustomProviders.toTypedArray()
        } else {
            DEFAULT_DOH_PROVIDERS
        }
    }

    class CustomException(message: String) : Exception(message)

    @JvmStatic
    @JvmOverloads
    fun lookup(domain: String, fallback: Boolean = false): List<InetAddress> {
        if (NekoConfig.dnsType.Int() != NekoConfig.DNS_TYPE_SYSTEM) {
            FileLog.d("Lookup for '$domain' requested (fallback=$fallback)")

            val type = getDnsQueryType(fallback)
            val dc = DClass.IN
            val name = Name(domain, Name.root)

            val sr = cache.lookupRecords(name, type, dc)
            val cachedResult = srToAddresses(sr, domain, isCache = true, fallback = fallback)
            if (cachedResult != null) {
                FileLog.d("Cache hit for '$domain'. Returning cached result: ${cachedResult.map { it.hostAddress }}")
                return cachedResult
            }
            FileLog.d("Cache miss for '$domain' (type: ${Type.string(type)}). Performing DoH query.")

            val message = Message.newQuery(Record.newRecord(name, type, dc)).toWire()
            val usedProviders = providers()
            FileLog.d("Querying ${usedProviders.size} DoH providers: ${usedProviders.joinToString()}")

            val ret: List<InetAddress>? = queryWithFallback(domain, message, usedProviders) { resultMessage ->
                srToAddresses(cache.addMessage(resultMessage), domain, isCache = false, fallback = fallback)
            }

            if (ret != null) {
                FileLog.d("DoH lookup for '$domain' succeeded.")
                return ret
            } else {
                FileLog.w("All DoH providers failed or timed out for '$domain'.")
            }
        }

        FileLog.d("Using system DNS for '$domain'.")
        try {
            val addresses = InetAddress.getAllByName(domain).toList()
            FileLog.d("System DNS resolved '$domain' to: ${addresses.map { it.hostAddress }}")
            return addresses
        } catch (e: Exception) {
            FileLog.e("System DNS lookup for '$domain' failed: ${e.message ?: e.javaClass.simpleName}")
        }

        FileLog.e("All DNS resolution methods failed for '$domain'.")
        return listOf()
    }

    @JvmStatic
    fun getTxtRecords(domain: String): List<String> {
        FileLog.d("TXT lookup for '$domain' requested")

        val type = Type.TXT
        val dc = DClass.IN
        val name = Name(domain, Name.root)

        fun srToTxtRecords(sr: SetResponse?): List<String>? {
            if (sr != null && sr.isSuccessful) {
                return sr.answers()
                    .flatMap { it.rrs(true) }
                    .filterIsInstance<TXTRecord>()
                    .flatMap { it.strings }
            }
            return null
        }

        val sr = cache.lookupRecords(name, type, dc)
        val cachedResult = srToTxtRecords(sr)
        if (cachedResult != null) {
            FileLog.d("Cache hit for '$domain' (TXT). Returning cached result: $cachedResult")
            return cachedResult
        }
        FileLog.d("Cache miss for '$domain' (TXT). Performing DoH query.")

        val message = Message.newQuery(Record.newRecord(name, type, dc)).toWire()
        val usedProviders = providers()
        FileLog.d("Querying ${usedProviders.size} DoH providers for TXT records: ${usedProviders.joinToString()}")

        val ret: List<String>? = queryWithFallback(domain, message, usedProviders) { resultMessage ->
            srToTxtRecords(cache.addMessage(resultMessage))
        }

        if (ret != null) {
            FileLog.d("DoH TXT lookup for '$domain' succeeded.")
            return ret
        } else {
            FileLog.w("All DoH providers failed or timed out for '$domain' (TXT).")
            return listOf()
        }
    }

    private fun <T> queryWithFallback(
        domain: String,
        message: ByteArray,
        usedProviders: Array<String>,
        parse: (Message) -> T?
    ): T? {
        queryDoh(domain, message, usedProviders, httpClient, 4000L, parse)?.let { return it }
        val socksClient = activeSocksClient(domain) ?: return null
        FileLog.d("['$domain'] Retrying DoH via active SOCKS5 proxy.")
        val fallbackProviders = if (NekoConfig.dnsType.Int() == NekoConfig.DNS_TYPE_CUSTOM_DOH) {
            DEFAULT_DOH_PROVIDERS
        } else {
            usedProviders
        }
        return queryDoh(domain, message, fallbackProviders, socksClient, 5000L, parse)
    }

    private fun <T> queryDoh(
        domain: String,
        message: ByteArray,
        usedProviders: Array<String>,
        client: OkHttpClient,
        timeoutMs: Long,
        parse: (Message) -> T?
    ): T? = runBlocking {
        val result = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { continuation ->
                val callTag = "dns-lookup-$domain-${System.nanoTime()}"
                val counterAll = AtomicInteger(0)
                val counterGood = AtomicInteger(0)

                continuation.invokeOnCancellation {
                    FileLog.d("['$domain'] Coroutine cancelled, cleaning up OkHttp calls.")
                    for (call in client.dispatcher.runningCalls()) {
                        if (call.request().tag() == callTag) call.cancel()
                    }
                    for (call in client.dispatcher.queuedCalls()) {
                        if (call.request().tag() == callTag) call.cancel()
                    }
                }

                for (provider in usedProviders) {
                    launch(Dispatchers.IO) {
                        if (!continuation.isActive) return@launch

                        try {
                            FileLog.d("['$domain'] Querying provider: $provider")
                            val request = Request.Builder().url(provider).tag(callTag)
                                .header("accept", "application/dns-message")
                                .post(message.toRequestBody("application/dns-message".toMediaTypeOrNull()))
                                .build()
                            client.newCall(request).execute().use { response ->
                                if (!response.isSuccessful) {
                                    throw CustomException("HTTP ${response.code} from $provider")
                                }

                                val responseBody = response.body.bytes()
                                val resultMessage = Message(responseBody)
                                val rcode = resultMessage.header.rcode
                                if (rcode != Rcode.NOERROR && rcode != Rcode.NXDOMAIN && rcode != Rcode.NXRRSET) {
                                    throw CustomException("DNS error from $provider: ${Rcode.string(rcode)}")
                                }

                                val parsed = parse(resultMessage)
                                if (parsed != null && continuation.isActive && counterGood.incrementAndGet() == 1) {
                                    FileLog.d("['$domain'] First successful DoH response from $provider.")
                                    continuation.resume(parsed)
                                } else if (parsed == null) {
                                    FileLog.d("['$domain'] Provider $provider returned a non-conclusive answer.")
                                }
                            }
                        } catch (e: Exception) {
                            if (continuation.isActive) {
                                FileLog.e("['$domain'] DoH query to $provider failed: ${e.message ?: e.javaClass.simpleName}")
                            }
                        } finally {
                            if (counterAll.incrementAndGet() == usedProviders.size && counterGood.get() == 0) {
                                if (continuation.isActive) {
                                    continuation.resume(null)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (result == null) {
            FileLog.d("['$domain'] DoH query timed out after ${timeoutMs}ms.")
        }
        result
    }

    private fun activeSocksClient(targetDomain: String): OkHttpClient? {
        if (!SharedConfig.isProxyEnabled()) return null
        val proxy = SharedConfig.currentProxy ?: return null
        val settings = proxy.settings
        if (settings.type != ProxySettings.Type.SOCKS5 || !settings.isValid) return null
        val host = settings.address
        if (host.equals(targetDomain, ignoreCase = true)) return null
        return httpClient.newBuilder()
            .proxy(Proxy.NO_PROXY)
            .socketFactory(Socks5SocketFactory(host, settings.port, settings.user, settings.password))
            .callTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    private class Socks5SocketFactory(
        private val proxyHost: String,
        private val proxyPort: Int,
        private val user: String,
        private val password: String
    ) : SocketFactory() {
        override fun createSocket(): Socket = Socks5Socket(proxyHost, proxyPort, user, password)

        override fun createSocket(host: String, port: Int): Socket =
            createSocket().apply { connect(InetSocketAddress(host, port)) }

        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
            createSocket().apply {
                bind(InetSocketAddress(localHost, localPort))
                connect(InetSocketAddress(host, port))
            }

        override fun createSocket(host: InetAddress, port: Int): Socket =
            createSocket().apply { connect(InetSocketAddress(host, port)) }

        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
            createSocket().apply {
                bind(InetSocketAddress(localAddress, localPort))
                connect(InetSocketAddress(address, port))
            }
    }

    private class Socks5Socket(
        private val proxyHost: String,
        private val proxyPort: Int,
        private val user: String,
        private val password: String
    ) : Socket() {
        override fun connect(endpoint: SocketAddress) {
            connect(endpoint, 0)
        }

        override fun connect(endpoint: SocketAddress, timeout: Int) {
            val target = endpoint as? InetSocketAddress ?: throw IOException("Unsupported endpoint: $endpoint")
            val connectTimeout = if (timeout > 0) timeout else 5000
            super.connect(InetSocketAddress(proxyHost, proxyPort), connectTimeout)
            val prevTimeout = soTimeout
            try {
                soTimeout = connectTimeout.coerceAtLeast(3000)
                val out = getOutputStream()
                val input = getInputStream()

                val userBytes = user.toByteArray(Charsets.UTF_8)
                val passBytes = password.toByteArray(Charsets.UTF_8)
                val hasAuth = (userBytes.isNotEmpty() || passBytes.isNotEmpty())
                        && userBytes.size <= 255 && passBytes.size <= 255
                if (hasAuth) {
                    out.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
                } else {
                    out.write(byteArrayOf(0x05, 0x01, 0x00))
                }
                out.flush()

                val greet = ByteArray(2)
                readFully(input, greet)
                if (greet[0] != 0x05.toByte()) throw IOException("Invalid SOCKS5 version")
                when (greet[1]) {
                    0x00.toByte() -> Unit
                    0x02.toByte() -> {
                        if (!hasAuth) throw IOException("SOCKS5 auth required")
                        val auth = ByteArray(3 + userBytes.size + passBytes.size)
                        auth[0] = 0x01
                        auth[1] = userBytes.size.toByte()
                        System.arraycopy(userBytes, 0, auth, 2, userBytes.size)
                        auth[2 + userBytes.size] = passBytes.size.toByte()
                        System.arraycopy(passBytes, 0, auth, 3 + userBytes.size, passBytes.size)
                        out.write(auth)
                        out.flush()
                        val authReply = ByteArray(2)
                        readFully(input, authReply)
                        if (authReply[1] != 0x00.toByte()) throw IOException("SOCKS5 auth failed")
                    }
                    else -> throw IOException("Unsupported SOCKS5 auth method: ${greet[1].toInt() and 0xff}")
                }

                val addrPacket: ByteArray
                if (!target.isUnresolved && target.address != null) {
                    val raw = target.address.address
                    val atyp: Byte = if (raw.size == 4) 0x01 else 0x04
                    addrPacket = ByteArray(4 + raw.size + 2)
                    addrPacket[0] = 0x05
                    addrPacket[1] = 0x01
                    addrPacket[2] = 0x00
                    addrPacket[3] = atyp
                    System.arraycopy(raw, 0, addrPacket, 4, raw.size)
                    addrPacket[4 + raw.size] = ((target.port ushr 8) and 0xff).toByte()
                    addrPacket[5 + raw.size] = (target.port and 0xff).toByte()
                } else {
                    val hostBytes = target.hostString.toByteArray(Charsets.UTF_8)
                    if (hostBytes.size > 255) throw IOException("Hostname too long")
                    addrPacket = ByteArray(5 + hostBytes.size + 2)
                    addrPacket[0] = 0x05
                    addrPacket[1] = 0x01
                    addrPacket[2] = 0x00
                    addrPacket[3] = 0x03
                    addrPacket[4] = hostBytes.size.toByte()
                    System.arraycopy(hostBytes, 0, addrPacket, 5, hostBytes.size)
                    addrPacket[5 + hostBytes.size] = ((target.port ushr 8) and 0xff).toByte()
                    addrPacket[6 + hostBytes.size] = (target.port and 0xff).toByte()
                }
                out.write(addrPacket)
                out.flush()

                val rep = ByteArray(4)
                readFully(input, rep)
                if (rep[0] != 0x05.toByte() || rep[1] != 0x00.toByte()) {
                    throw IOException("SOCKS5 connect failed: ${rep[1].toInt() and 0xff}")
                }
                val skip = when (rep[3].toInt() and 0xff) {
                    0x01 -> 4 + 2
                    0x04 -> 16 + 2
                    0x03 -> {
                        val len = input.read()
                        if (len < 0) throw EOFException()
                        len + 2
                    }
                    else -> throw IOException("Invalid SOCKS5 address type")
                }
                if (skip > 0) readFully(input, ByteArray(skip))
                soTimeout = prevTimeout
            } catch (e: IOException) {
                runCatching { close() }
                throw e
            } catch (e: Exception) {
                runCatching { close() }
                throw IOException("SOCKS5 proxy error", e)
            }
        }

        private fun readFully(input: java.io.InputStream, buf: ByteArray) {
            var offset = 0
            while (offset < buf.size) {
                val read = input.read(buf, offset, buf.size - offset)
                if (read < 0) throw EOFException("Unexpected EOF from SOCKS5 proxy")
                offset += read
            }
        }
    }

    private fun srToAddresses(
        sr: SetResponse?, domain: String, isCache: Boolean, fallback: Boolean
    ): List<InetAddress>? {
        if (sr == null) return null

        val source = if (isCache) "Cache" else "DoH Response"

        if (sr.isSuccessful) {
            val records = sr.answers().flatMap { it.rrs(true) }
            val addresses = records.mapNotNull {
                (it as? ARecord)?.address ?: (it as? AAAARecord)?.address
            }
            if (addresses.isNotEmpty()) {
                FileLog.d("[$source] Successfully found ${addresses.size} records for '$domain'.")
                return addresses
            }
        }

        if (sr.isCNAME) {
            val cname = sr.cname.target.toString(true)
            FileLog.d("[$source] '$domain' is a CNAME pointing to '$cname'. Following redirection.")
            return lookup(cname, false) // Start a new lookup for the CNAME target
        }

        val noFallbackAvailable = !hasIPv4 || !hasIPv6
        if (sr.isNXRRSET && !noFallbackAvailable && !fallback) {
            FileLog.d("[$source] for '$domain' resulted in NXRRSET. Trying fallback IP version.")
            return lookup(domain, true) // Retry with the other IP version
        }

        return null
    }

    private fun getIpStrategy(): Byte {
        if (ipStrategy.toInt() != -1) return ipStrategy

        hasIPv4 = false
        hasStrangeIPv4 = false
        hasIPv6 = false

        FileLog.d("Determining IP strategy...")

        try {
            val networkInterfaces = NetworkInterface.getNetworkInterfaces()
            while (networkInterfaces.hasMoreElements()) {
                val networkInterface = networkInterfaces.nextElement()
                if (!networkInterface.isUp || networkInterface.isLoopback) {
                    continue
                }
                for (address in networkInterface.interfaceAddresses) {
                    val inetAddress = address.address
                    if (inetAddress.isLinkLocalAddress || inetAddress.isLoopbackAddress || inetAddress.isMulticastAddress) {
                        continue
                    }
                    when (inetAddress) {
                        is Inet6Address -> hasIPv6 = true
                        is Inet4Address -> {
                            if (inetAddress.hostAddress?.startsWith("192.0.0.") == false) {
                                hasIPv4 = true
                            } else {
                                hasStrangeIPv4 = true
                            }
                        }
                    }
                }
            }

            val determinedStrategy = when {
                hasIPv6 -> when {
                    !hasIPv4 -> USE_IPV6_ONLY
                    forceIPv6 -> USE_IPV6_ONLY
                    NekoConfig.useIPv6.Bool() -> USE_IPV6_ONLY
                    hasStrangeIPv4 -> USE_IPV4_IPV6_RANDOM
                    else -> USE_IPV4_ONLY
                }

                else -> USE_IPV4_ONLY
            }
            ipStrategy = determinedStrategy

            val strategyName = when (determinedStrategy) {
                USE_IPV4_ONLY -> "IPv4 Only"
                USE_IPV6_ONLY -> "IPv6 Only"
                USE_IPV4_IPV6_RANDOM -> "IPv4 & IPv6 Random"
                else -> "Unknown"
            }
            FileLog.d("IP strategy set to: $strategyName. (hasIPv4=$hasIPv4, hasIPv6=$hasIPv6, forceIPv6=$forceIPv6)")
        } catch (e: Throwable) {
            FileLog.e("Failed to determine IP strategy. Defaulting to IPv4 only.", e)
            ipStrategy = USE_IPV4_ONLY
        }

        return ipStrategy
    }

    private fun getDnsQueryType(fallback: Boolean): Int {
        val strategy = getIpStrategy()
        val noFallback = !hasIPv4 || !hasIPv6

        return if (noFallback) {
            if (hasIPv4) Type.A else Type.AAAA
        } else {
            when (strategy) {
                USE_IPV6_ONLY -> Type.AAAA
                USE_IPV4_ONLY -> Type.A
                USE_IPV4_IPV6_RANDOM -> if (NekoConfig.useIPv6.Bool() xor !fallback) Type.A else Type.AAAA
                else -> Type.A
            }
        }
    }
}
