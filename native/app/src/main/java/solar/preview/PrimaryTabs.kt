package solar.preview

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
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
                LocalLifecycleOwner provides rememberTabOwner(visible),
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

// LocalLifecycleOwner is a static composition local. Replacing it on each tap
// would recompose every descendant of both pages, including all text and charts.
// Keep one owner per visited tab and cap hidden pages at CREATED instead.
@Composable
private fun rememberTabOwner(visible: Boolean): LifecycleOwner {
    val parent = LocalLifecycleOwner.current.lifecycle
    val owner = remember(parent) {
        object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
            var active = false
            fun sync() {
                val state = parent.currentState
                lifecycle.currentState = if (active) state else minOf(state, Lifecycle.State.CREATED)
            }
        }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ -> owner.sync() }
        parent.addObserver(observer)
        onDispose {
            parent.removeObserver(observer)
            if (owner.lifecycle.currentState != Lifecycle.State.INITIALIZED)
                owner.lifecycle.currentState = Lifecycle.State.DESTROYED
        }
    }
    SideEffect {
        if (owner.active != visible) {
            owner.active = visible
            owner.sync()
        }
    }
    return owner
}
