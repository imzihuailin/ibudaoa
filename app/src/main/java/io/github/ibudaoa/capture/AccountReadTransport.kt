package io.github.ibudaoa.capture

import java.io.ByteArrayOutputStream

/** One cancellation owner over system-verified HTTPS. Never enables platform movement paths. */
internal class AccountReadTransport(private val maintenance:Boolean=false, trace:(CaptureTrace)->Unit={}):AccountReadConnection {
    private val transport=CaptureHttpTransport(trace)
    override fun send(request:LocalRequest):ByteArray {
        require(request.target==ReadOnlyPolicy.USER_PROFILE || maintenance && request.target in setOf(ReadOnlyPolicy.BEFORE_RUN,AccountProtocol.REFRESH))
        val stage = when (request.target) {
            ReadOnlyPolicy.USER_PROFILE -> "PROFILE"
            ReadOnlyPolicy.BEFORE_RUN -> "PREPARATION"
            else -> "REFRESH"
        }
        val started = System.nanoTime()
        fun report(result: String) {
            val millis = (System.nanoTime() - started) / 1_000_000
            android.util.Log.i("AccountReadDiagnosis", "stage=$stage result=$result ms=$millis")
        }
        val reply = try {
            transport.execute(request, maintenance)
        } catch (error: Exception) {
            report(when (error) {
                is java.net.UnknownHostException -> "DNS"
                is java.net.SocketTimeoutException -> "TIMEOUT"
                is javax.net.ssl.SSLException -> "TLS"
                is java.net.ConnectException -> "CONNECT"
                else -> "TRANSPORT_FAILURE"
            })
            throw error
        }
        report("HTTP_${reply.status}")
        try {
            if(reply.status!=200)throw AccountReadProbe.HttpFailure()
            return CaptureHttpTransport.decoded(reply)
        } finally { reply.body.fill(0) }
    }
    override fun close()=transport.close()
}
internal class SecretByteOutput:ByteArrayOutputStream() { fun wipe(){buf.fill(0);reset()} }
