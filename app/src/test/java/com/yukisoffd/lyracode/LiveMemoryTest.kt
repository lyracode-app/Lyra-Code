package com.yukisoffd.lyracode

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveMemoryTest {
    @Test fun rollupCountsSharedSwapProportionallyAndFallsBackToStatus() {
        val status = "VmRSS:\t90 kB\nVmSwap:\t11 kB"
        val rollup = "Rss: 100 kB\nPss: 75 kB\nSwap: 12 kB\nSwapPss: 7 kB"
        assertEquals(MemoryUsage(82, 100, 12), childMemoryUsage(status, rollup))
        assertEquals(MemoryUsage(null, 90, 11), childMemoryUsage(status, null))
        assertEquals(MemoryUsage(null, null, null), childMemoryUsage("", null))
    }

    @Test fun supervisorOptionsStopBeforeGuestArguments() {
        val args = listOf("/lib/libproot_exec.so", "--root-id", "-r", "/linux",
            "-b", "/work/my repo:/workspace", "/usr/bin/env", "-i", "sh", "-b", "/wrong:/workspace")
        assertEquals(ProotLaunch("/linux", "/work/my repo"), parseProotLaunch(args.joinToString("\u0000")))
        assertEquals(ProotLaunch("/linux", null), parseProotLaunch(args.filterNot { "my repo" in it }.joinToString("\u0000")))
        assertNull(parseProotLaunch("/bin/sh\u0000-r\u0000/linux"))
    }

    @Test fun projectGroupsTrackDetachedServicesAndNestedProjectsWithoutDoubleCounting() {
        val usage = MemoryUsage(12, 34, 0)
        val processes = listOf(
            MemoryProcess(10, "main", usage, cwd = "/work"),
            MemoryProcess(11, "proot", usage, parent = 10, launch = ProotLaunch("/linux", "/work")),
            MemoryProcess(12, "server", usage, parent = 1, tracer = 11, cwd = "/tmp"),
            MemoryProcess(13, "cc", usage, parent = 11, tracer = 11, cwd = "/work/nested/build"),
            MemoryProcess(14, "child", usage, parent = 13),
            MemoryProcess(15, "other", usage, parent = 10, cwd = "/workshop"),
            MemoryProcess(16, "shell", usage, parent = 10, cwd = "/linux/root"),
        )
        val groups = groupMemoryProcesses(processes, 10, mapOf("/work" to "A", "/work/nested" to "B"),
            mapOf("/linux" to "Debian"), "Main", "Other")
        val byName = groups.associate { it.title to it.processes.map { p -> p.pid } }
        assertEquals(listOf(11, 12), byName["A"])
        assertEquals(listOf(13, 14), byName["B"])
        assertEquals(listOf(10), byName["Main"])
        assertEquals(listOf(15), byName["Other"])
        assertEquals(listOf(16), byName["PRoot · Debian"])
        assertEquals(MemoryUsage(84, 238, 0), groups.flatMap { it.processes }.totalUsage())
    }
}
