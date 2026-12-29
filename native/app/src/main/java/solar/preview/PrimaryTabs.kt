package solar.preview

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner

internal val LocalTabVisible = compositionLocalOf { true }

/**
 * Keep at most the four visited root pages. The parent Box centers the visible page.
 * Hidden children are neither measured nor placed, so they cannot cover another
 * tab, intercept a touch or appear as a second set of accessibility actions.
 * Secondary routes still use the normal save/restore path and release the deck.
 */
@Composable
internal fun PrimaryTabs(
    selected: Page, snapshot: Snapshot, content: @Composable (Page, Snapshot) -> Unit
) {
    if (selected.ordinal >= 4) {
        content(selected, snapshot)
        return
    }
    val parent = LocalLifecycleOwner.current
    val paused = remember {
        object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.CREATED }
        }
    }
    val visited = remember { mutableSetOf<Page>() }
    SideEffect { visited.add(selected) }
    for (page in Page.entries.take(4)) {
        val visible = page == selected
        if (!visible && page !in visited) continue
        key(page) {
            // Only the selected page consumes new samples. Publish the last committed
            // snapshot after composition so an abandoned frame never updates a slot.
            val last = remember { mutableStateOf(snapshot) }
            if (visible) SideEffect { last.value = snapshot }
            val shown = if (visible) snapshot else last.value
            CompositionLocalProvider(
                LocalTabVisible provides visible,
                LocalLifecycleOwner provides if (visible) parent else paused,
            ) {
                Layout(
                    content = { content(page, shown) },
                    modifier = if (visible) Modifier else Modifier.clearAndSetSemantics {}
                ) { children, constraints ->
                    if (visible) {
                        val child = children.single().measure(constraints)
                        layout(child.width, child.height) { child.place(0, 0) }
                    } else layout(0, 0) {}
                }
            }
        }
    }
}
