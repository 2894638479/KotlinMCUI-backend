package io.github.u2894638479.kotlinmcuibackend

import io.github.u2894638479.kotlinmcui.backend.DslPreview
import io.github.u2894638479.kotlinmcui.container.DslRoot

/** Keep verifyClient's short page names, but let Core own frame timing, capture and exit. */
internal object Verify {
    fun start(root: DslRoot) {
        val spec = System.getProperty("kotlinmcui.verify")
        if (spec != null && System.getProperty("kotlinmcui.preview") == null) {
            val page = when (spec) {
                "transform" -> "test.TestTransformPage"
                "translate" -> "test.TestTranslationPage"
                "polygon" -> "test.TestPolygonPage"
                "color" -> "test.TestColorPage"
                "debug" -> "test.TestEntry\$DebugOverlay#overlay"
                "entrypage" -> "entry.DslEntryPage"
                else -> "test.TestEntry\$TestPage#gui"
            }
            System.setProperty("kotlinmcui.preview", "io.github.u2894638479.kotlinmcui.$page")
            System.setProperty("kotlinmcui.preview.capture", "true")
        }
        DslPreview.start(root)
    }
}
