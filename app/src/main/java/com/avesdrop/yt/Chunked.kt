@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.avesdrop.yt

import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException

private const val CHUNK = 1L shl 20

/** Fetches a file as a series of 1 MB ranges, as one long download may be throttled. */
class ChunkedDataSource(private val upstream: HttpDataSource) : DataSource {
    private lateinit var spec: DataSpec
    private var position = 0L
    private var end = Long.MAX_VALUE
    private var chunkLeft = 0L

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        position = dataSpec.position
        end = if (dataSpec.length >= 0) position + dataSpec.length else Long.MAX_VALUE
        openChunk()
        val total = upstream.responseHeaders.entries
            .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
            ?.value?.firstOrNull()?.substringAfter('/')?.toLongOrNull()
            ?: throw IOException("No Content-Range from server")
        end = minOf(end, total)
        chunkLeft = minOf(chunkLeft, end - position)
        return end - position
    }

    private fun openChunk() {
        chunkLeft = minOf(CHUNK, end - position)
        upstream.open(spec.buildUpon().setPosition(position).setLength(chunkLeft).build())
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position >= end) return -1
        if (chunkLeft == 0L) {
            upstream.close()
            openChunk()
        }
        val count = upstream.read(buffer, offset, minOf(length.toLong(), chunkLeft).toInt())
        if (count == -1) throw IOException("Chunk ended early")
        position += count
        chunkLeft -= count
        return count
    }

    override fun getUri() = upstream.uri
    override fun getResponseHeaders() = upstream.responseHeaders
    override fun close() = upstream.close()
}
