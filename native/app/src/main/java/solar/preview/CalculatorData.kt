package solar.preview

private val decimal = Regex("""(?:[0-9]+(?:[.,][0-9]+)?|[.,][0-9]+)""")
internal fun parseDecimal(input: String): Double? =
    input.trim().takeIf { decimal.matches(it) }?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it.isFinite() }

internal data class Scenario(
    val capacity: String, val load: String, val charge: Int, val reserve: Int, val ac: Boolean, val efficiency: Int,
) {
    val watts = parseDecimal(load)?.takeIf { it >= 1.0 }
    val kwh = parseDecimal(capacity)?.takeIf { it in 0.1..100.0 }
    val hours: Double? = if (watts == null || kwh == null) null else
        10.0 * kwh * maxOf(0, charge - reserve) * (if (ac) efficiency / 100.0 else 1.0) / watts
}
