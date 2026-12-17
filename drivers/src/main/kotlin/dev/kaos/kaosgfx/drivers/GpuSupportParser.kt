package dev.kaos.kaosgfx.drivers

import kotlinx.serialization.Serializable

@Serializable
enum class SupportConfidence {
    EXPLICIT,
    TENTATIVE,
    UNVERIFIED
}

@Serializable
enum class DriverType(val label: String) {
    POWERVR("PowerVR HAL"),
    UNKNOWN("Driver")
}

enum class CompatibilityStatus {
    COMPATIBLE,
    TENTATIVE,
    UNVERIFIED,
    INCOMPATIBLE
}

@Serializable
data class GpuSupport(
    val supportedGens: Set<GpuGen> = emptySet(),
    val tentativeGens: Set<GpuGen> = emptySet(),
    val specificModels: Set<Int> = emptySet(),
    val confidence: SupportConfidence = SupportConfidence.UNVERIFIED,
    val note: String = ""
) {
    fun isCompatibleWith(gpu: PowerVrGpu): CompatibilityStatus {
        if (gpu.gen == GpuGen.UNKNOWN) return CompatibilityStatus.UNVERIFIED
        if (confidence == SupportConfidence.UNVERIFIED ||
            (supportedGens.isEmpty() && tentativeGens.isEmpty())
        ) {
            return CompatibilityStatus.UNVERIFIED
        }
        if (gpu.gen in supportedGens) return CompatibilityStatus.COMPATIBLE
        if (gpu.gen in tentativeGens) return CompatibilityStatus.TENTATIVE
        return CompatibilityStatus.INCOMPATIBLE
    }

    val badgeLabels: List<String>
        get() {
            if (confidence == SupportConfidence.UNVERIFIED ||
                (supportedGens.isEmpty() && tentativeGens.isEmpty())
            ) {
                return listOf("Unverified GPU")
            }
            val labels = mutableListOf<String>()
            for (gen in listOf(GpuGen.ROGUE)) {
                if (gen in supportedGens) {
                    labels.add(gen.label)
                } else if (gen in tentativeGens) {
                    labels.add("${gen.label} (?)")
                }
            }
            return labels
        }
}

object GpuSupportParser {

    private val POWERVR_REGEX = Regex("""(?i)ge\d{4}|powervr|rogue""")

    fun inferDriverType(
        assetName: String,
        releaseName: String,
        bodyText: String,
        libraryName: String = ""
    ): DriverType {
        val combined = "$assetName $releaseName $libraryName $bodyText"
        return if (POWERVR_REGEX.containsMatchIn(combined)) DriverType.POWERVR else DriverType.UNKNOWN
    }

    /** A driver package is marked as PowerVR Rogue compatible when its name or title says so. */
    fun parse(
        assetName: String,
        releaseName: String = "",
        tagName: String = "",
        bodyText: String = "",
        sourceRepo: String = "",
        siblingAssetNames: List<String> = emptyList()
    ): GpuSupport {
        val text = "$assetName $releaseName $tagName $bodyText"
        if (!POWERVR_REGEX.containsMatchIn(text)) {
            return GpuSupport(
                confidence = SupportConfidence.UNVERIFIED,
                note = "GPU not specified in release metadata"
            )
        }
        return GpuSupport(
            supportedGens = setOf(GpuGen.ROGUE),
            confidence = SupportConfidence.EXPLICIT,
            note = "PowerVR Rogue GE8322 patched HAL"
        )
    }
}
