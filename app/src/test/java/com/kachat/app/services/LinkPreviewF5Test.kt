package com.kachat.app.services

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/** Link previews as the iPhone judges an address (iOS f5def5c8 `isPublicIPv4`, `isPublicIPv6`). */
class LinkPreviewF5Test {

    private fun ip(literal: String): ByteArray = InetAddress.getByName(literal).address

    @Test
    fun `the IETF block and the IPv4-compatible range are never public`() {
        assertFalse(LinkPreviewService.isPublicIp(ip("192.0.0.1")))
        assertTrue(LinkPreviewService.isPublicIp(ip("192.0.1.1")))
        // ::/96 whole, whatever IPv4 address it carries
        assertFalse(LinkPreviewService.isPublicIp(ByteArray(12) + ip("8.8.8.8")))
        // mapped and NAT64 still judged by the IPv4 address inside
        assertTrue(LinkPreviewService.isPublicIp(ByteArray(10) + byteArrayOf(-1, -1) + ip("8.8.8.8")))
        assertFalse(LinkPreviewService.isPublicIp(ByteArray(10) + byteArrayOf(-1, -1) + ip("192.168.0.1")))
        assertFalse(LinkPreviewService.isPublicIp(byteArrayOf(0, 0x64, -1, -101) + ByteArray(8) + ip("100.64.0.1")))
    }
}
