package com.dshlite.preview

import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * ECDSA P-256 signature verification for runtime update packs.
 *
 * The pack contains manifest.json and manifest.sig; manifest.sig is Base64
 * SHA256withECDSA over the exact bytes of manifest.json. The public key below
 * is the trust anchor; the private key stays in the local build environment.
 */
object RuntimeSignature {
    const val SIGNATURE_ENTRY = "manifest.sig"
    private const val ALGORITHM = "SHA256withECDSA"
    private const val BUILT_IN_PUBLIC_KEY =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEnHMCVlrxmHGyWy0WziaLhP88K2BUgLJtyperP0MiIUVCyaCHVr1w1HLV5QtkHbFYWITcfVcEM+4gB3ohOlD7Xw=="

    private val builtInKey: PublicKey by lazy {
        decodePublicKey(BUILT_IN_PUBLIC_KEY, Base64.getDecoder())
    }

    fun builtInPublicKey(): PublicKey = builtInKey

    fun decodePublicKey(base64: String, decoder: Base64.Decoder = Base64.getDecoder()): PublicKey {
        val bytes = decoder.decode(base64)
        return KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))
    }

    fun verify(manifestBytes: ByteArray, signatureBase64: String, publicKey: PublicKey = builtInKey): Boolean {
        if (signatureBase64.isBlank()) return false
        val signature = runCatching { Base64.getDecoder().decode(signatureBase64.trim()) }.getOrNull()
            ?: return false
        return runCatching {
            val verifier = Signature.getInstance(ALGORITHM)
            verifier.initVerify(publicKey)
            verifier.update(manifestBytes)
            verifier.verify(signature)
        }.getOrDefault(false)
    }
}
