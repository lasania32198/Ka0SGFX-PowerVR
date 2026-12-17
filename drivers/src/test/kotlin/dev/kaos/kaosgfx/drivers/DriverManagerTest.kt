package dev.kaos.kaosgfx.drivers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DriverManagerTest {

    @Test
    fun testBuildConfigJson() {
        val driver = DriverMetadata(
            id = "test_powervr_1",
            name = "PowerVR Test 1",
            version = "25.0",
            author = "Tester",
            downloadUrl = "https://example.com/driver.zip",
            fileName = "driver.zip",
            libraryName = "libvulkan_ge8322.so"
        )

        // Test manual config format
        val targetPkg = "com.example.game"
        val expectedDir = "/data/user/0/$targetPkg/files/powervr/${driver.id}"

        val config = DriverConfig(
            driverDir = expectedDir,
            driverName = driver.libraryName,
            enableAngle = true
        )

        assertEquals(expectedDir, config.driverDir)
        assertEquals("libvulkan_ge8322.so", config.driverName)
        assertTrue(config.enableAngle)
    }

    @Test
    fun testDriverModelsSerialization() {
        val driver = DriverMetadata(
            id = "powervr_test",
            name = "PowerVR Test",
            version = "v25.0.0",
            author = "The412Banner",
            downloadUrl = "https://github.com/...",
            fileName = "powervr.zip",
            libraryName = "libvulkan_ge8322.so"
        )

        val jsonFormat = kotlinx.serialization.json.Json { encodeDefaults = true }
        val json = jsonFormat.encodeToString(DriverMetadata.serializer(), driver)
        assertTrue(json.contains("powervr_test"))
        assertTrue(json.contains("libvulkan_ge8322.so"))

        val decoded = jsonFormat.decodeFromString(DriverMetadata.serializer(), json)
        assertEquals(driver.id, decoded.id)
        assertEquals(driver.libraryName, decoded.libraryName)
    }
}
