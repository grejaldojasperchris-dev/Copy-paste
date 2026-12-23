package com.jasper.floatingcopy

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object PinCloudSync {
    private const val BASE_URL = "https://copy-paste-nu.vercel.app/api/pins"

    fun fetchPins(syncKey: String): List<String> {
        val encodedKey = URLEncoder.encode(syncKey, "UTF-8")
        val conn = (URL("$BASE_URL?key=$encodedKey").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
        }
        return try {
            if (conn.responseCode !in 200..299) return emptyList()
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            val arr = JSONObject(body).optJSONArray("pins") ?: JSONArray()
            List(arr.length()) { i -> arr.optString(i, "") }.filter { it.isNotEmpty() }
        } finally {
            conn.disconnect()
        }
    }

    fun savePins(syncKey: String, pins: List<String>): Boolean {
        val conn = (URL(BASE_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        val payload = JSONObject().apply {
            put("key", syncKey)
            put("pins", JSONArray(pins))
        }.toString()
        return try {
            OutputStreamWriter(conn.outputStream, "UTF-8").use { it.write(payload) }
            conn.responseCode in 200..299
        } finally {
            conn.disconnect()
        }
    }
}
