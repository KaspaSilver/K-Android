package com.kachat.app.util

import org.junit.Assume.assumeTrue
import java.io.File

/**
 * KasSigner's own test data, read from its repo checked out beside K's (`KASSIGNER_VECTORS` names another
 * place). It isn't copied into K, as on the iPhone. Without it the tests that need it are skipped, not passed.
 */
object KasSignerVectors {
    private val folder: File? by lazy {
        val asked = System.getenv("KASSIGNER_VECTORS")?.let { File(it) }
        generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "KasSigner/spec/vectors/v110") }
            .let { near -> listOfNotNull(asked) + near }
            .firstOrNull { it.isDirectory }
    }

    fun file(name: String): ByteArray {
        val found = folder?.let { root -> listOf("multisig", "sdk").map { File(root, "$it/$name") } }?.firstOrNull { it.isFile }
        assumeTrue("KasSigner's spec/vectors/v110/$name isn't on this computer", found != null)
        return found!!.readBytes()
    }
}
