package com.dshlite.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class RuntimeSignatureTest {
    private val keys: KeyPair = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()

    private fun sign(bytes: ByteArray, key: KeyPair = keys): String {
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(key.private)
        signer.update(bytes)
        return Base64.getEncoder().encodeToString(signer.sign())
    }

    @Test
    fun verifiesExactManifestBytesAndRejectsTampering() {
        val manifest = "{\"schema\":1,\"dshVersion\":\"test\"}".toByteArray()
        val signature = sign(manifest)
        assertTrue(RuntimeSignature.verify(manifest, signature, keys.public))

        val tampered = manifest.copyOf().also { it[it.lastIndex] = 'X'.code.toByte() }
        assertFalse(RuntimeSignature.verify(tampered, signature, keys.public))
        assertFalse(RuntimeSignature.verify(manifest, "not-base64", keys.public))
        assertFalse(RuntimeSignature.verify(manifest, "", keys.public))
    }

    @Test
    fun rejectsSignatureFromAnotherKey() {
        val manifest = "manifest bytes".toByteArray()
        val other = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        val signature = sign(manifest, other)
        assertFalse(RuntimeSignature.verify(manifest, signature, keys.public))
    }

    @Test
    fun embeddedTrustAnchorIsValidEcKey() {
        assertEquals("EC", RuntimeSignature.builtInPublicKey().algorithm)
    }

    @Test
    fun embeddedTrustAnchorVerifiesTheProductionArm64PackFixture() {
        val manifest = """
            {
              "schema": 1,
              "runtimeVersion": "preview-dsh0.4.0-rc.2-node24.22.3-ubuntu24.04.5",
              "abi": "arm64-v8a",
              "dshVersion": "0.4.0-rc.2",
              "nodeVersion": "24.22.3",
              "ubuntuVersion": "24.04.5",
              "prootVersion": "5.1.107.106",
              "rootfs": "rootfs-arm64-v8a.tar.xz",
              "rootfsSha256": "47784f71a7a45eaef81d0478069de0e7953f73103cec1dcb94b16f9eed8ec6fc",
              "rootfsBytes": 178608992
            }
        """.trimIndent() + "\n"
        val signature =
            "MEYCIQDLYUe/YsYtUx07Mu0rqr9g67nfWQZyhRV0VP8cDonxDwIhAJN9f1ZXBpCHKBtHNZQCRs7qxPUubRbwjZr4jZcodu2h"
        assertTrue(RuntimeSignature.verify(manifest.toByteArray(Charsets.UTF_8), signature))
    }
}
