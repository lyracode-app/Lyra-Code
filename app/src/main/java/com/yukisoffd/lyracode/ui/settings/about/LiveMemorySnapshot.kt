package com.yukisoffd.lyracode

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Debug
import android.os.Process
import android.system.Os
import com.yukisoffd.lyracode.data.ChatProject
import com.yukisoffd.lyracode.debian.ProotLinuxManager
import com.yukisoffd.lyracode.workspace.WorkspaceManager
import java.io.File

/** All values are KiB. Missing counters must never look like measured zeroes. */
internal data class MemoryUsage(val pss: Long?, val rss: Long?, val swap: Long?)

internal data class MemoryProcess(
    val pid: Int,
    val name: String,
    val usage: MemoryUsage,
    val parent: Int = 0,
    val tracer: Int = 0,
    val cwd: String? = null,
    val launch: ProotLaunch? = null,
)

internal data class ProotLaunch(val root: String, val workspace: String?)

internal data class MemoryGroup(val key: String, val title: String, val processes: List<MemoryProcess>) {
    val usage = processes.totalUsage()
    val completeRss = usage.rss?.takeIf { processes.all { it.usage.rss != null } }
}

internal data class LiveMemorySnapshot(
    val groups: List<MemoryGroup>,
    val mainPss: Map<String, Long>,
    val available: Long,
    val capacity: Long,
    val lowMemory: Boolean,
    val scanRestricted: Boolean,
) {
    val processes = groups.flatMap { it.processes }
    val usage = processes.totalUsage()
}

internal fun List<MemoryProcess>.totalUsage(): MemoryUsage {
    fun sum(counter: (MemoryUsage) -> Long?) = mapNotNull { counter(it.usage) }.takeIf { it.isNotEmpty() }?.sum()
    return MemoryUsage(sum { it.pss }, sum { it.rss }, sum { it.swap })
}

// Match the longest directory boundary, then follow the PRoot tracer even if a server was
// reparented to init. Several chats can share one workspace, so group by path, never by name.
internal fun groupMemoryProcesses(
    processes: List<MemoryProcess>,
    mainPid: Int,
    projects: Map<String, String>,
    environments: Map<String, String>,
    mainLabel: String,
    otherLabel: String,
): List<MemoryGroup> {
    val byPid = processes.associateBy { it.pid }
    val paths = projects.keys.sortedByDescending { it.length }
    fun projectAt(path: String?) = path?.let {
        paths.firstOrNull { root -> path == root || (path.startsWith(root) && path.getOrNull(root.length) == '/') }
    }
    fun owner(process: MemoryProcess): Pair<String, String> {
        if (process.pid == mainPid) return "main" to mainLabel
        var current = process
        val seen = mutableSetOf<Int>()
        var environment: String? = null
        while (current.pid != mainPid && seen.add(current.pid)) {
            val launch = current.launch ?: byPid[current.tracer]?.launch
            val workspace = launch?.workspace
            val project = projectAt(current.cwd) ?: projectAt(workspace)
            if (project != null) return project to projects.getValue(project)
            if (workspace != null) return workspace to File(workspace).name.ifBlank { workspace }
            environment = environment ?: launch?.root
            current = byPid[current.parent] ?: break
        }
        val root = environment ?: environments.keys.firstOrNull { process.cwd?.startsWith("$it/") == true }
        if (root != null) return "proot:$root" to "PRoot · ${environments[root] ?: File(root).parentFile?.name.orEmpty()}"
        return "other" to otherLabel
    }
    return processes.groupBy(::owner).map { (owner, members) ->
        MemoryGroup(owner.first, owner.second, members.sortedByDescending { it.usage.rss })
    }.sortedByDescending { it.usage.rss }
}

internal fun resolveMemoryProjects(manager: WorkspaceManager, projects: List<ChatProject>): Map<String, String> =
    projects.mapNotNull { project ->
        val path = runCatching { manager.localRootPath(Uri.parse(project.workspaceUri)) }.getOrNull()
        path?.trimEnd('/')?.takeIf { it.isNotEmpty() }?.let { it to project.name }
    }.groupBy({ it.first }, { it.second }).mapValues { it.value.distinct().joinToString(" / ") }

// Only use the manager's PRoot options preceding /usr/bin/env. Never display guest arguments.
internal fun parseProotLaunch(prefix: String): ProotLaunch? {
    val args = prefix.substringBefore("\u0000/usr/bin/env\u0000").split('\u0000')
    if (args.first().substringAfterLast('/') != "libproot_exec.so") return null
    val options = args.zipWithNext()
    val root = options.firstOrNull { it.first == "-r" }?.second ?: return null
    val bind = options.firstOrNull { it.first == "-b" && it.second.endsWith(":/workspace") }
    return ProotLaunch(root, bind?.second?.removeSuffix(":/workspace"))
}

private fun String.field(name: String): String? {
    val prefix = "$name:"
    return lineSequence().firstOrNull { it.startsWith(prefix) }?.substringAfter(':')?.trim()
}
private fun String.counter(name: String) = field(name)?.substringBefore(' ')?.toLongOrNull()

internal fun childMemoryUsage(status: String, rollup: String?): MemoryUsage = MemoryUsage(
    pss = rollup?.counter("Pss")?.let { it + (rollup.counter("SwapPss") ?: 0L) },
    rss = rollup?.counter("Rss") ?: status.counter("VmRSS"),
    swap = rollup?.counter("Swap") ?: status.counter("VmSwap"),
)

private fun File.readProcText() = runCatching { readText() }.getOrNull()

private fun readChild(pid: Int, uid: Int): MemoryProcess? {
    val dir = File("/proc/$pid")
    val statusFile = File(dir, "status")
    // Some kernels list inaccessible PIDs. Avoid opening a stream and throwing for each one.
    if (!statusFile.canRead()) return null
    val status = statusFile.readProcText() ?: return null
    if (status.field("Uid")?.substringBefore('\t')?.toIntOrNull() != uid) return null
    if (status.field("State")?.startsWith("Z") == true) return null
    val name = status.field("Name") ?: return null
    val launch = if (name.startsWith("libproot_exec") || name == "proot") {
        runCatching {
            File(dir, "cmdline").inputStream().use { input ->
                val bytes = ByteArray(4096)
                val count = input.read(bytes)
                if (count > 0) parseProotLaunch(String(bytes, 0, count, Charsets.UTF_8)) else null
            }
        }.getOrNull()
    } else null
    return MemoryProcess(
        pid, name, childMemoryUsage(status, File(dir, "smaps_rollup").readProcText()),
        parent = status.field("PPid")?.toIntOrNull() ?: 0,
        tracer = status.field("TracerPid")?.toIntOrNull() ?: 0,
        cwd = runCatching { Os.readlink("/proc/$pid/cwd") }.getOrNull(),
        launch = launch,
    )
}

internal fun sampleLiveMemory(context: Context, projects: Map<String, String>): LiveMemorySnapshot {
    val system = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java).getMemoryInfo(system)
    val info = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
    val stats = info.memoryStats.mapNotNull { (key, value) -> value.toLongOrNull()?.let { key to it } }.toMap()
    val status = File("/proc/self/status").readProcText().orEmpty()
    val pid = Process.myPid()
    val uid = Process.myUid()
    val main = MemoryProcess(
        pid, "Lyra Code", MemoryUsage(info.totalPss.toLong(), status.counter("VmRSS"),
            status.counter("VmSwap") ?: stats["summary.total-swap"]),
    )
    val pids = runCatching { File("/proc").list() }.getOrNull()
    val children = pids.orEmpty().mapNotNull { entry ->
        val child = entry.toIntOrNull() ?: return@mapNotNull null
        if (child == pid) null else readChild(child, uid)
    }
    val environments = ProotLinuxManager.getInstance(context).state.value.instances.associate {
        it.rootfsDir.absolutePath to it.name
    }
    return LiveMemorySnapshot(
        groups = groupMemoryProcesses(children + main, pid, projects, environments,
            uiText(R.string.live_memory_main), uiText(R.string.live_memory_other)),
        mainPss = stats,
        available = system.availMem / 1024,
        capacity = system.totalMem / 1024,
        lowMemory = system.lowMemory,
        scanRestricted = pids == null || pid.toString() !in pids,
    )
}
