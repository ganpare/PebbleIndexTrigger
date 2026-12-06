package com.pebbleindex.trigger.webhook

import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * 設定された Webhook URL へ、そのままの URL に対して生トリガーを JSON で POST する。
 * パスはハードコードせず、URL 自体を設定値とする。受け側の解釈は自由
 * （例: 自前のコントロールサーバー、IFTTT、Home Assistant 等）。
 */
class WebhookClient {
    private val executor = Executors.newSingleThreadExecutor()

    fun send(webhookUrl: String, bodyJson: String, onResult: (Int?, String?) -> Unit) {
        executor.execute {
            var status: Int? = null
            var error: String? = null
            try {
                val endpoint = URL(webhookUrl.trim())
                val connection = endpoint.openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.connectTimeout = 3500
                connection.readTimeout = 3500
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(bodyJson) }
                status = connection.responseCode
                connection.disconnect()
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            }
            onResult(status, error)
        }
    }
}
