package com.mayureshraval.accessnav.protocol

/**
 * Access 125 (non-TFT) cluster variants supported by Suzuki Ride Connect,
 * keyed by the cluster's 12-character BLE name (e.g. "SAS01...", "SBS4...").
 *
 *  - Family A (SAS01, SAS02, SAS21): checksum is 255 minus sum; Status layout A.
 *  - Family B (SBS4...): plain-sum checksum; Status layout B (with weather/temp).
 */
data class ClusterModel(
    /** Characters from index 1 of the BLE name that identify the model. */
    val code: String,
    val displayName: String,
    val type: Type,
    val family: Family,
    /** Uses the Access artwork for left off-ramps and the first CCW roundabout exit. */
    val accessIcons: Boolean = true,
    /** Number of fuel gauge bars on the physical Access LCD. */
    val maxFuelBars: Int = 5,
) {
    enum class Type { SCOOTER }
    enum class Family { A, B }
    enum class StatusLayout { A, B, NONE }

    val checksum: SuzukiFrames.Checksum
        get() = if (family == Family.A) SuzukiFrames.Checksum.INVERTED else SuzukiFrames.Checksum.SUM

    val statusLayout: StatusLayout
        get() = if (family == Family.A) StatusLayout.A else StatusLayout.B

    val etaLeadingSpace: Boolean get() = false

    fun adjustIcon(id: Int): Int = if (!accessIcons) id else when (id) {
        ClusterIcon.OFF_RAMP_LEFT.id -> ClusterIcon.TAKE_RAMP.id
        ClusterIcon.RAB_CCW_45.id -> ClusterIcon.OFF_RAMP_LEFT.id
        else -> id
    }
}

object ClusterModels {

    private val S = ClusterModel.Type.SCOOTER
    private val A = ClusterModel.Family.A
    private val B = ClusterModel.Family.B

    /** Access 125 non-TFT cluster variants (most specific codes first). */
    val ALL: List<ClusterModel> = listOf(
        ClusterModel("BS4", "Access 125 ABS", S, B, accessIcons = true, maxFuelBars = 5),
        ClusterModel("AS21", "Access 125", S, A, accessIcons = true, maxFuelBars = 5),
        ClusterModel("AS01", "Access 125", S, A, accessIcons = false, maxFuelBars = 5),
        ClusterModel("AS02", "Access 125", S, A, accessIcons = false, maxFuelBars = 5),
    )

    /**
     * The model for a cluster's BLE name. Unknown Access codes fall back by
     * family letter ('A' vs 'B') with 5 fuel bars.
     */
    fun fromBleName(name: String?): ClusterModel {
        val n = name?.trim().orEmpty()
        if (n.length >= 2) {
            val rest = n.substring(1)
            ALL.firstOrNull { rest.startsWith(it.code) }?.let { return it }
        }
        val family = if (n.getOrNull(1) == 'A') ClusterModel.Family.A else ClusterModel.Family.B
        val label = if (n.isEmpty()) "Access 125" else "Access ${n.take(5)}"
        return ClusterModel(n.drop(1).take(4), label, S, family, accessIcons = true, maxFuelBars = 5)
    }

    /** True for Access / Suzuki Ride Connect non-TFT BLE names. */
    fun looksLikeCluster(name: String?): Boolean =
        name != null && name.length == 12 && (name.contains("SA") || name.contains("SB"))

    /** Distinct model names, for UI. */
    val supportedNames: List<String> get() = ALL.map { it.displayName }.distinct()
}
