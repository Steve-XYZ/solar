"""Inject identical low-volume markers in both disposable diagnostic source copies only."""
from pathlib import Path
import sys

root = Path(sys.argv[1]) / "app/src/main/java/solar/master"
def patch(name, replacements):
    p = root / name
    s = p.read_text()
    for key, change in replacements:
        assert s.count(key) == 1, key
        s = s.replace(key,change)
    p.write_text(s)

patch("EnergyScreen.kt", [
    ("    val energy = selectedCell == null", """    val energy = selectedCell == null
    fun mark(step: String) {
        android.util.Log.i("SolarTabs", "WORK ${android.os.SystemClock.uptimeMillis()} ${android.os.SystemClock.currentThreadTimeMillis()} ${if (energy) 1 else 2} $step")
    }"""),
    ("                    val requested = range","                    mark(\"query\")\n                    val requested = range"),
    ("                } catch (e: CancellationException) {", """                    mark("published")
                } catch (e: CancellationException) {
                    mark("cancelled")"""),
    ("            HistoryChart(data, selectedCell, inspection)", """            mark("compose-plot")
            HistoryChart(data, selectedCell, inspection)
            mark("composed-plot")"""),
])
patch("PrimaryTabs.kt", [
    ("                Layout(","""                fun mark(step: String) {
                    android.util.Log.i("SolarTabs", "PAGE ${android.os.SystemClock.uptimeMillis()} ${android.os.SystemClock.currentThreadTimeMillis()} ${page.ordinal} $visible $step")
                }
                Layout("""),
    ("content = { content(page, shown) }","content = { mark(\"compose\"); content(page, shown); mark(\"composed\") }"),
    ("                        val child = children.single().measure(constraints)", """                        mark("measure")
                        val child = children.single().measure(constraints)
                        mark("measured")""")
])
