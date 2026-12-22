package com.kachat.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The 1:1 chess board took no moves (2026-12-22): it was handed `onSquareTap = ::handleTap`, and
 * two references to one local function are equal whatever they captured, so Compose kept each
 * square's first tap action, with the turn and legal moves of that moment. A lambda is its own.
 */
class LocalFunctionReferenceTest {
    private fun reference(turn: Int): () -> Int {
        fun tap() = turn
        return ::tap
    }

    private fun lambda(turn: Int): () -> Int {
        fun tap() = turn
        return { tap() }
    }

    @Test
    fun `references to a local function are equal whatever they captured, lambdas are not`() {
        assertEquals(reference(1), reference(2))
        assertNotEquals(reference(1)(), reference(2)())
        assertNotEquals(lambda(1), lambda(2))
    }

    @Test
    fun `no screen is handed a function reference as a callback`() {
        val root = listOf("src/main/java/com/kachat/app/ui", "app/src/main/java/com/kachat/app/ui").map(::File).first { it.isDirectory }
        val callback = Regex("""\w+ = ::[a-z]\w*""")
        val files = root.walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue(files.size > 50)
        val found = files.flatMap { file ->
            file.readLines().mapIndexedNotNull { i, line ->
                if (!line.trimStart().startsWith("//") && callback.containsMatchIn(line)) "${file.name}:${i + 1} ${line.trim()}" else null
            }
        }
        assertEquals("Pass a lambda ({ tap(it) }) instead", emptyList<String>(), found)
    }
}
