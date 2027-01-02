package com.dshlite.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RuntimeSpecTest {
    private val sha = "a".repeat(64)

    private fun spec(
        abi: String = "arm64-v8a",
        rootfs: String = "rootfs-arm64-v8a.tar.xz",
        hash: String = sha,
    ) = RuntimeSpec(
        schema = 1,
        runtimeVersion = "test",
        abi = abi,
        dshVersion = "0.4.0-rc.2",
        nodeVersion = "24.22.3",
        ubuntuVersion = "24.04.5",
        prootVersion = "5.1.107.107",
        rootfs = rootfs,
        rootfsSha256 = hash,
        rootfsBytes = 12345,
    )

    @Test
    fun validSpecPasses() {
        assertNull(spec().validate("arm64-v8a"))
        assertNull(spec(abi = "x86_64", rootfs = "rootfs-x86_64.tar.xz").validate("x86_64"))
    }

    @Test
    fun rejectsWrongAbiAndBadNames() {
        assertNotNull(spec().validate("x86_64"))
        assertNotNull(spec(rootfs = "../rootfs.tar.xz").validate("arm64-v8a"))
        assertNotNull(spec(rootfs = "rootfs.tar").validate("arm64-v8a"))
        assertNotNull(spec(hash = "not-sha").validate("arm64-v8a"))
    }

    @Test
    fun rejectsWrongSchemaAndEmptyVersions() {
        assertNotNull(spec().copy(schema = 2).validate("arm64-v8a"))
        assertNotNull(spec().copy(dshVersion = "").validate("arm64-v8a"))
        assertNotNull(spec().copy(runtimeVersion = "").validate("arm64-v8a"))
        assertNotNull(spec().copy(rootfsBytes = 0).validate("arm64-v8a"))
    }

    @Test
    fun validationAcceptsUppercaseHashBeforeParseLowercases() {
        assertEquals(64, sha.length)
        assertNull(spec(hash = "A".repeat(64)).validate("arm64-v8a"))
    }
}
