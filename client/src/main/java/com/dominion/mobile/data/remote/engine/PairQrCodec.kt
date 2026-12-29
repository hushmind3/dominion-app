package com.dominion.mobile.data.remote.engine

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.dominion.mobile.platform.ContactQr

/** Setup QR codec: reuses [ContactQr] ZXing matrix/bitmap/decode primitives. */
object PairQrCodec {
    fun encode(payload: PairPayload): String = payload.encode()

    fun parse(text: String): Result<PairPayload> = PairPayload.parse(text.trim())

    fun matrix(payload: PairPayload) = ContactQr.matrix(encode(payload))

    fun bitmap(payload: PairPayload): Bitmap = ContactQr.bitmap(encode(payload))

    fun decode(bitmap: Bitmap): Result<PairPayload> = runCatching {
        parse(ContactQr.decode(bitmap)).getOrThrow()
    }

    suspend fun decodeImage(context: Context, uri: Uri): Result<PairPayload> = try {
        parse(ContactQr.readImage(context, uri))
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }
}
