package club.happycupcake.commerce.support

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** OTLP/HTTP 수신기 흉내. 받은 요청을 그대로 모으고, 실제 수신기처럼 요청과 같은 Content-Type의 200으로 답한다(빈 본문은 모두 받았다는 protobuf 응답이다). 본문은 protobuf라 문자열과 바이트가 들어 있는지만 본다. */
class FakeOtlpReceiver : AutoCloseable {

    class Received(val path: String, val authorization: String?, val body: ByteArray) {
        val text: String get() = String(body, Charsets.ISO_8859_1)
    }

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    val received: MutableList<Received> = CopyOnWriteArrayList()

    val baseUrl: String
        get() = "http://127.0.0.1:${server.address.port}"

    init {
        server.executor = Executors.newVirtualThreadPerTaskExecutor()
        server.createContext("/") { exchange ->
            exchange.use {
                received += Received(it.requestURI.path, it.requestHeaders.getFirst("Authorization"), it.requestBody.readAllBytes())
                it.requestHeaders.getFirst("Content-Type")?.let { type -> it.responseHeaders.add("Content-Type", type) }
                it.sendResponseHeaders(200, -1)
            }
        }
        server.start()
    }

    /** [path]로 받은 본문을 이어 붙인 것. ISO-8859-1이라 바이트 하나가 글자 하나다. */
    fun text(path: String): String = received.filter { it.path == path }.joinToString("") { it.text }

    override fun close() = server.stop(0)
}
