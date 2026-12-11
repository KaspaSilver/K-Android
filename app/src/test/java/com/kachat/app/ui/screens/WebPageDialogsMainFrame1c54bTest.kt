package com.kachat.app.ui.screens

import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 1c54aa68 `WebPageDialogs.mayShow`: only the main frame's dialogs. */
class WebPageDialogsMainFrame1c54bTest {
    private val script = WebPageDialogs.SUBFRAME_DIALOGS_SCRIPT

    @Test
    fun `the top frame keeps its own dialogs`() {
        assertTrue(script.startsWith("(function(){if(window.top===window)return;"))
    }

    @Test
    fun `a frame inside the page gets answers that can't be put back`() {
        assertTrue(script.contains("alert:function(){}"))
        assertTrue(script.contains("confirm:function(){return false;}"))
        assertTrue(script.contains("prompt:function(){return null;}"))
        assertTrue(script.contains("writable:false,configurable:false"))
    }

    @Test
    fun `a frame from another site already fails the host check`() {
        val log = WebPageDialogLog()
        assertTrue(log.mayShow("https://ads.example.net/frame", "https://kasshi.io/", 1_000L) == null)
        assertTrue(log.mayShow("about:srcdoc", "https://kasshi.io/", 1_000L) == null)
        assertTrue(log.mayShow("https://kasshi.io/x", "https://kasshi.io/", 1_000L) == "kasshi.io")
    }
}
