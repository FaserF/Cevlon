// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * Wraps an upstream [DataSource] so playback can begin immediately from cached opening bytes
 * and lazily resolve a refreshed signed URL only when an uncached tail byte misses cache.
 */
@UnstableApi
class LazyResolvingDataSource(
    private val delegate: DataSource,
    private val urlRefresher: ((expiredUri: Uri) -> Uri?)? = null,
) : DataSource {
    private var refreshedOnce = false

    override fun addTransferListener(transferListener: TransferListener) = delegate.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        return try {
            delegate.open(dataSpec)
        } catch (error: Exception) {
            val statusCode = (error as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.responseCode
            if (!isRetryableExpiry(statusCode)) throw error
            val refresher = urlRefresher ?: throw error
            if (refreshedOnce) throw error
            refreshedOnce = true
            runCatching { delegate.close() }
            val nextUri = refresher(dataSpec.uri) ?: throw error
            delegate.open(dataSpec.buildUpon().setUri(nextUri).build())
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = delegate.read(buffer, offset, length)
    override fun getUri(): Uri? = delegate.uri
    override fun close() {
        refreshedOnce = false
        delegate.close()
    }

    override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders

    class Factory(
        private val upstreamFactory: DataSource.Factory,
        private val urlRefresher: ((expiredUri: Uri) -> Uri?)? = null,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            LazyResolvingDataSource(upstreamFactory.createDataSource(), urlRefresher)
    }

    companion object {
        fun isRetryableExpiry(statusCode: Int?): Boolean = statusCode == 403 || statusCode == 410 || statusCode == C.LENGTH_UNSET
    }
}
