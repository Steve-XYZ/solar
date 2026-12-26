package solar.preview

/** UTC epoch milliseconds. Missing sensor slots are retained in place. */
data class Reading(
    val device: String,
    val time: Long,
    val soc: Double? = null,
    val soh: Double? = null,
    val volts: Double? = null,
    val amps: Double? = null,
    val watts: Double? = if (volts != null && amps != null) volts * amps else null,
    val remaining: Double? = null,
    val full: Double? = null,
    val design: Double? = null,
    val cycles: Int? = null,
    val cells: List<Double> = emptyList(),
    val sensors: List<Double?> = emptyList(),
    val cellsTime: Long? = null,
    val packs: Int? = null,
    val minTemp: Double? = null,
    val maxTemp: Double? = null,
    val delta: Double? = if (cells.isEmpty()) null else (cells.max() - cells.min()) * 1000
)
