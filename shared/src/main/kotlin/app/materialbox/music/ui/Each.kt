package app.materialbox.music.ui

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.runtime.Composable

/**
 * Compose stops the app when two rows of a list have the same key. Names from addons and catalogues can repeat, so
 * a second one gets a key of its own.
 */
internal fun <T> apart(all: List<T>, key: (T) -> Any): List<Any> {
    val seen = HashSet<Any>()
    return all.mapIndexed { i, x -> key(x).let { if (seen.add(it)) it else "$it again $i" } }
}

/** Like items() with a key, except that keys may repeat. */
internal fun <T> LazyListScope.each(all: List<T>, key: (T) -> Any, row: @Composable LazyItemScope.(T) -> Unit) = eachIndexed(all, key) { _, x -> row(x) }

/** Like itemsIndexed() with a key, except that keys may repeat. */
internal fun <T> LazyListScope.eachIndexed(all: List<T>, key: (T) -> Any, row: @Composable LazyItemScope.(Int, T) -> Unit) {
    val keys = apart(all, key)
    items(all.size, { keys[it] }) { row(it, all[it]) }
}

/** Like items() with a key, except that keys may repeat. */
internal fun <T> LazyGridScope.each(all: List<T>, key: (T) -> Any, span: (LazyGridItemSpanScope.(T) -> GridItemSpan)? = null, cell: @Composable LazyGridItemScope.(T) -> Unit) = eachIndexed(all, key, span) { _, x -> cell(x) }

/** Like itemsIndexed() with a key, except that keys may repeat. */
internal fun <T> LazyGridScope.eachIndexed(all: List<T>, key: (T) -> Any, span: (LazyGridItemSpanScope.(T) -> GridItemSpan)? = null, cell: @Composable LazyGridItemScope.(Int, T) -> Unit) {
    val keys = apart(all, key)
    items(all.size, { keys[it] }, if (span == null) null else { i -> span(all[i]) }) { cell(it, all[it]) }
}
