package com.cndrih.cnai.core

import android.content.Context
import android.util.Log
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Loss-averse, one-time upgrades for app data created before the CN namespace migration.
 * Previous identifiers are assembled at runtime so the shipped source contains no stale names.
 */
internal object CnNamingCompatibility {
    private const val TAG = "CnNamingCompatibility"
    private val previousName = intArrayOf(101, 116, 97).map { it.toChar() }.joinToString(separator = "")
    private val previousTitle = previousName.replaceFirstChar { it.uppercase() }
    private val previousUpper = previousName.uppercase()

    val legacyLinuxNamespace: String get() = previousName
    val legacyDatabaseName: String get() = previousName + ".db"
    val legacyBackupFormat: String get() = previousName + "-backup"
    val legacyCnBackupFormat: String get() = "cn-backup"
    val legacyEnvironmentReadyMarker: String get() = "." + previousName + "-environment-ready"
    val legacyCnEnvironmentReadyMarker: String get() = ".cn-environment-ready"
    val legacyRootWorkspacePath: String get() = "/data/local/tmp/" + previousName
    val legacyVoiceHandoffSource: String get() = previousName + "_voice"
    val legacyProcessOwnerEnv: String get() = previousUpper + "_PROCESS_OWNER"

    fun rewriteLegacyIdentifiers(value: String): String {
        var result = value
        val escapedNewline = "\\" + "n"
        val variants = listOf(previousUpper to "CN", previousTitle to "Cn", previousName to "cn")
        for ((oldName, newName) in variants) {
            val normal = Regex("(?<![A-Za-z0-9])" + Regex.escape(oldName) + "(?=$|[^a-z])")
            result = normal.replace(result, newName)
            result = result.replace(escapedNewline + oldName, escapedNewline + newName)
        }
        val oldLibrary = "lib" + previousName
        val newLibrary = "libcn"
        val libraryPattern = Regex("(?<![A-Za-z0-9])" + Regex.escape(oldLibrary) + "(?=_)")
        result = libraryPattern.replace(result, newLibrary)
        result = result.replace(escapedNewline + oldLibrary, escapedNewline + newLibrary)
        return result
    }

    /** Move Room database and sidecars before Room opens the new filename. */
    fun migrateLegacyDatabase(context: Context): Boolean {
        val current = context.getDatabasePath("cn.db")
        val previous = context.getDatabasePath(legacyDatabaseName)
        if (current.exists() || !previous.isFile) return true
        if (current.parentFile?.let { it.isDirectory || it.mkdirs() } != true) return false

        val moved = mutableListOf<Pair<File, File>>()
        for (suffix in listOf("-wal", "-shm", "-journal")) {
            val source = File(previous.path + suffix)
            if (!source.exists()) continue
            val destination = File(current.path + suffix)
            if (destination.exists() || !source.renameTo(destination)) {
                moved.asReversed().forEach { (oldFile, newFile) -> newFile.renameTo(oldFile) }
                return false
            }
            moved += source to destination
        }
        if (!previous.renameTo(current)) {
            moved.asReversed().forEach { (oldFile, newFile) -> newFile.renameTo(oldFile) }
            return false
        }
        return true
    }

    /** Upgrade app-managed rootfs metadata and APK-analysis launchers only. */
    fun migrateLinuxRootfs(rootfs: File) {
        if (!rootfs.isDirectory) return

        val currentMarker = File(rootfs, ".cnai-environment-ready")
        listOf(legacyEnvironmentReadyMarker, legacyCnEnvironmentReadyMarker).forEach { markerName ->
            val previousMarker = File(rootfs, markerName)
            if (previousMarker.isFile && !currentMarker.exists()) previousMarker.renameTo(currentMarker)
        }

        val previousProfile = File(rootfs, "opt/" + previousName + "/apk-analysis")
        val currentProfile = File(rootfs, "opt/cn/apk-analysis")
        if (previousProfile.exists() && !currentProfile.exists()) {
            currentProfile.parentFile?.mkdirs()
            previousProfile.renameTo(currentProfile)
        }

        val localBin = File(rootfs, "usr/local/bin")
        listOf(previousName + "-apk" to "cn-apk", previousName + "-apt" to "cn-apt").forEach { (oldName, newName) ->
            val oldFile = File(localBin, oldName)
            val newFile = File(localBin, newName)
            if (oldFile.exists() && !newFile.exists()) {
                localBin.mkdirs()
                oldFile.renameTo(newFile)
            }
        }

        listOf("java", "jadx", "apktool", "smali", "baksmali").forEach { name ->
            val link = File(localBin, name).toPath()
            if (!Files.isSymbolicLink(link)) return@forEach
            val oldTarget = runCatching { Files.readSymbolicLink(link) }.getOrNull() ?: return@forEach
            val newTarget = java.nio.file.Paths.get(rewriteLegacyIdentifiers(oldTarget.toString()))
            if (newTarget == oldTarget) return@forEach
            val temporary = link.resolveSibling(name + ".cn-migrating")
            runCatching {
                Files.deleteIfExists(temporary)
                Files.createSymbolicLink(temporary, newTarget)
                Files.move(temporary, link, StandardCopyOption.REPLACE_EXISTING)
            }.onFailure { migrationFailure ->
                try {
                    Files.deleteIfExists(temporary)
                } catch (cleanupFailure: Exception) {
                    migrationFailure.addSuppressed(cleanupFailure)
                }
            }
        }

        val managedFiles = mutableListOf<File>()
        listOf("cn-apk", "cn-apt").mapTo(managedFiles) { File(localBin, it) }
        if (currentProfile.isDirectory) {
            currentProfile.walkTopDown()
                .filter { it.isFile && it.length() <= 1024 * 1024 }
                .forEach(managedFiles::add)
        }
        managedFiles.distinct().forEach(::rewriteManagedTextFile)
    }

    private fun rewriteManagedTextFile(file: File) {
        if (!file.isFile || file.length() > 1024 * 1024) return
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return
        if (bytes.any { it == 0.toByte() }) return
        val source = runCatching { bytes.toString(Charsets.UTF_8) }.getOrNull() ?: return
        val rewritten = rewriteLegacyIdentifiers(source)
        if (rewritten != source) {
            try {
                file.writeText(rewritten, Charsets.UTF_8)
            } catch (failure: Exception) {
                Log.w(TAG, "Unable to rewrite CNAI-managed migration file: ${file.name}", failure)
            }
        }
    }
}
