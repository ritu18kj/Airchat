package com.aetherweb.app.hybrid

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.aetherweb.app.swarm.SwarmManifest
import com.aetherweb.app.swarm.SwarmTransferEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class PendingSharedDrop(
    val label: String,
    val count: Int,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Zero-permission Android System Share Sheet intake (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`).
 * Lets users share photos, 4K videos, PDFs, APKs, or links directly from Gallery/Chrome/Files
 * into AirChat Drop & Swarm — streams to cacheDir so multi-GB files never blow RAM.
 */
object SharedDropIntake {
    private val _pendingDrop = MutableStateFlow<PendingSharedDrop?>(null)
    val pendingDrop: StateFlow<PendingSharedDrop?> = _pendingDrop.asStateFlow()

    fun consumePendingDrop() {
        _pendingDrop.value = null
    }

    fun normalizeSharedText(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        return trimmed.takeIf { it.isNotEmpty() }
    }

    fun handleIncomingIntent(context: Context, intent: Intent?): List<SwarmManifest> {
        if (intent == null) return emptyList()
        val action = intent.action ?: return emptyList()
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return emptyList()

        val created = ArrayList<SwarmManifest>()
        val cacheDir = File(context.cacheDir, "shared_drops").apply { mkdirs() }

        // 1. Plain text / web link drop
        val sharedText = normalizeSharedText(intent.getStringExtra(Intent.EXTRA_TEXT))
        if (sharedText != null && action == Intent.ACTION_SEND && extractSingleUri(intent) == null) {
            val fileName = if (sharedText.startsWith("http://") || sharedText.startsWith("https://")) {
                "shared_link.url.txt"
            } else {
                "shared_note.txt"
            }
            val manifest = SwarmTransferEngine.registerSharedBytes(
                data = sharedText.toByteArray(Charsets.UTF_8),
                fileName = fileName,
                mimeType = "text/plain"
            )
            created.add(manifest)
            _pendingDrop.value = PendingSharedDrop(label = fileName, count = 1)
            return created
        }

        // 2. Single or multiple content:// URIs streamed safely without broad storage permissions
        val uris = when (action) {
            Intent.ACTION_SEND -> listOfNotNull(extractSingleUri(intent))
            Intent.ACTION_SEND_MULTIPLE -> extractMultipleUris(intent)
            else -> emptyList()
        }
        for (uri in uris) {
            val manifest = copyAndRegisterUri(context, uri, cacheDir)
            if (manifest != null) created.add(manifest)
        }
        if (created.isNotEmpty()) {
            _pendingDrop.value = PendingSharedDrop(
                label = created.first().fileName,
                count = created.size
            )
        }
        return created
    }

    private fun extractSingleUri(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }

    private fun extractMultipleUris(intent: Intent): List<Uri> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) ?: emptyList()
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM) ?: emptyList()
        }

    private fun copyAndRegisterUri(context: Context, uri: Uri, dir: File): SwarmManifest? {
        return try {
            val displayName = queryDisplayName(context, uri)
                ?: uri.lastPathSegment?.substringAfterLast('/')
                ?: "shared_${System.currentTimeMillis()}.bin"
            val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(80)
            val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
            val outFile = File(dir, "${System.currentTimeMillis()}_$safeName")
            context.contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().buffered(64 * 1024).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: return null
            SwarmTransferEngine.registerSharedFile(outFile, displayName, mime)
        } catch (_: Exception) {
            null
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
