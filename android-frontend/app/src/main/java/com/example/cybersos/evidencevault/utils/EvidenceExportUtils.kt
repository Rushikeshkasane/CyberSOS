package com.example.cybersos.evidencevault.utils

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import com.example.cybersos.evidencevault.model.CustodyEvent
import com.example.cybersos.evidencevault.model.EvidenceRecord
import com.example.cybersos.evidencevault.model.ExportFormat
import com.example.cybersos.evidencevault.model.ExportOutcome
import com.example.cybersos.evidencevault.model.IncidentRecord
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Performs honest, local, unsigned exports using Android's Storage Access Framework destination URI.
 * Does NOT claim encryption, Ed25519 signing, or tamper-proof server verification.
 */
object EvidenceExportUtils {

    private const val BUFFER_SIZE = 8192

    fun exportToUri(
        context: Context,
        destinationUri: Uri,
        format: ExportFormat,
        evidenceItems: List<EvidenceRecord>,
        incidents: List<IncidentRecord>,
        custodyEvents: List<CustodyEvent>
    ): ExportOutcome {
        return try {
            when (format) {
                ExportFormat.JSON -> writeJson(context, destinationUri, evidenceItems, incidents, custodyEvents)
                ExportFormat.ZIP -> writeZip(context, destinationUri, evidenceItems, incidents, custodyEvents)
                ExportFormat.PDF -> writePdf(context, destinationUri, evidenceItems, incidents, custodyEvents)
            }
        } catch (e: Exception) {
            ExportOutcome(
                success = false,
                exportedCount = 0,
                format = format,
                message = e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Export failed while writing the selected file."
            )
        }
    }

    private fun writeJson(
        context: Context,
        destinationUri: Uri,
        evidenceItems: List<EvidenceRecord>,
        incidents: List<IncidentRecord>,
        custodyEvents: List<CustodyEvent>
    ): ExportOutcome {
        val manifest = buildManifestJson(evidenceItems, incidents, custodyEvents).toString(2)
        val out = context.contentResolver.openOutputStream(destinationUri)
            ?: return ExportOutcome(false, 0, ExportFormat.JSON, "Could not open destination file for writing.")
        out.use { stream ->
            stream.write(manifest.toByteArray(Charsets.UTF_8))
            stream.flush()
        }
        return ExportOutcome(
            success = true,
            exportedCount = evidenceItems.size,
            format = ExportFormat.JSON,
            message = "JSON manifest exported locally (${evidenceItems.size} evidence record(s)). Unsigned local export."
        )
    }

    private fun writeZip(
        context: Context,
        destinationUri: Uri,
        evidenceItems: List<EvidenceRecord>,
        incidents: List<IncidentRecord>,
        custodyEvents: List<CustodyEvent>
    ): ExportOutcome {
        val out = context.contentResolver.openOutputStream(destinationUri)
            ?: return ExportOutcome(false, 0, ExportFormat.ZIP, "Could not open destination archive for writing.")

        var includedOriginals = 0
        var missingOriginals = 0

        out.use { rawOut ->
            ZipOutputStream(rawOut).use { zip ->
                val manifestBytes = buildManifestJson(evidenceItems, incidents, custodyEvents)
                    .toString(2)
                    .toByteArray(Charsets.UTF_8)
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(manifestBytes)
                zip.closeEntry()

                val readme = buildString {
                    appendLine("CYBERSOS 360 - Digital Evidence Vault (Local Export Package)")
                    appendLine("Generated: ${EvidenceHashUtils.formatTimestamp(System.currentTimeMillis())}")
                    appendLine("Notice: This archive is generated locally on device without server-side encryption or Ed25519 signing.")
                    appendLine("SHA-256 hashes confirm byte consistency with recorded snapshots only; they do not prove source authenticity.")
                }.toByteArray(Charsets.UTF_8)
                zip.putNextEntry(ZipEntry("README.txt"))
                zip.write(readme)
                zip.closeEntry()

                val usedNames = mutableSetOf<String>()
                evidenceItems.forEach { record ->
                    val sourceFile = File(record.storedFilePath)
                    if (sourceFile.exists() && sourceFile.isFile && sourceFile.canRead()) {
                        val safeName = sanitizeEntryName(record.originalFileName)
                        var entryName = "originals/${record.evidenceId}_$safeName"
                        var counter = 1
                        while (!usedNames.add(entryName)) {
                            entryName = "originals/${record.evidenceId}_${counter}_$safeName"
                            counter++
                        }
                        zip.putNextEntry(ZipEntry(entryName))
                        FileInputStream(sourceFile).use { input ->
                            val buffer = ByteArray(BUFFER_SIZE)
                            var read = input.read(buffer)
                            while (read != -1) {
                                zip.write(buffer, 0, read)
                                read = input.read(buffer)
                            }
                        }
                        zip.closeEntry()
                        includedOriginals++
                    } else {
                        missingOriginals++
                    }
                }
            }
        }

        val detail = buildString {
            append("ZIP package exported locally ($includedOriginals original file(s) bundled")
            if (missingOriginals > 0) {
                append(", $missingOriginals file(s) unavailable locally")
            }
            append("). Unsigned local export.")
        }
        return ExportOutcome(
            success = true,
            exportedCount = evidenceItems.size,
            format = ExportFormat.ZIP,
            message = detail
        )
    }

    private fun writePdf(
        context: Context,
        destinationUri: Uri,
        evidenceItems: List<EvidenceRecord>,
        incidents: List<IncidentRecord>,
        custodyEvents: List<CustodyEvent>
    ): ExportOutcome {
        val out = context.contentResolver.openOutputStream(destinationUri)
            ?: return ExportOutcome(false, 0, ExportFormat.PDF, "Could not open destination PDF file for writing.")

        val document = PdfDocument()
        val pageWidth = 595 // A4 points
        val pageHeight = 842
        val margin = 40f
        val maxTextWidth = pageWidth - margin * 2

        val titlePaint = Paint().apply {
            color = android.graphics.Color.rgb(25, 59, 101)
            textSize = 18f
            isFakeBoldText = true
        }
        val headingPaint = Paint().apply {
            color = android.graphics.Color.rgb(8, 127, 245)
            textSize = 13f
            isFakeBoldText = true
        }
        val bodyPaint = Paint().apply {
            color = android.graphics.Color.rgb(25, 59, 101)
            textSize = 10f
        }
        val mutedPaint = Paint().apply {
            color = android.graphics.Color.rgb(113, 131, 155)
            textSize = 9f
        }

        var pageNumber = 1
        var pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
        var page = document.startPage(pageInfo)
        var canvas: Canvas = page.canvas
        var y = margin + 12f

        fun ensureSpace(needed: Float) {
            if (y + needed > pageHeight - margin) {
                document.finishPage(page)
                pageNumber++
                pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
                page = document.startPage(pageInfo)
                canvas = page.canvas
                y = margin + 12f
            }
        }

        fun drawWrapped(text: String, paint: Paint, lineHeight: Float = 14f) {
            val words = text.split(" ")
            val line = StringBuilder()
            words.forEach { word ->
                val candidate = if (line.isEmpty()) word else "$line $word"
                if (paint.measureText(candidate) > maxTextWidth) {
                    ensureSpace(lineHeight)
                    canvas.drawText(line.toString(), margin, y, paint)
                    y += lineHeight
                    line.clear()
                    line.append(word)
                } else {
                    if (line.isNotEmpty()) line.append(" ")
                    line.append(word)
                }
            }
            if (line.isNotEmpty()) {
                ensureSpace(lineHeight)
                canvas.drawText(line.toString(), margin, y, paint)
                y += lineHeight
            }
        }

        canvas.drawText("CYBERSOS 360 — Digital Evidence Vault Report", margin, y, titlePaint)
        y += 18f
        drawWrapped(
            "Generated locally on ${EvidenceHashUtils.formatTimestamp(System.currentTimeMillis())} • Unsigned local summary report (no server encryption or Ed25519 signature).",
            mutedPaint,
            13f
        )
        y += 10f
        drawWrapped(
            "Note: A matching SHA-256 hash confirms byte consistency with the recorded snapshot only. It does not prove source authenticity or legal admissibility.",
            mutedPaint,
            13f
        )
        y += 14f

        ensureSpace(24f)
        canvas.drawText("Summary", margin, y, headingPaint)
        y += 16f
        drawWrapped(
            "Evidence Records: ${evidenceItems.size}   |   Incidents: ${incidents.size}   |   Recorded Activity Events: ${custodyEvents.size}",
            bodyPaint
        )
        y += 14f

        if (incidents.isNotEmpty()) {
            ensureSpace(24f)
            canvas.drawText("Incidents", margin, y, headingPaint)
            y += 16f
            incidents.forEach { incident ->
                ensureSpace(32f)
                drawWrapped("${incident.incidentId} — ${incident.title} (${EvidenceHashUtils.formatDateOnly(incident.incidentDateMillis)})", bodyPaint)
                if (incident.description.isNotBlank()) {
                    drawWrapped(incident.description, mutedPaint, 12f)
                }
                y += 6f
            }
            y += 10f
        }

        ensureSpace(24f)
        canvas.drawText("Evidence Records", margin, y, headingPaint)
        y += 16f
        if (evidenceItems.isEmpty()) {
            drawWrapped("No evidence records included in this scope.", mutedPaint)
        } else {
            evidenceItems.forEach { item ->
                ensureSpace(58f)
                drawWrapped("${item.displayTitle} [${item.evidenceId}]", bodyPaint)
                drawWrapped(
                    "File: ${item.originalFileName} | Type: ${item.mimeType} | Size: ${EvidenceHashUtils.formatFileSize(item.fileSizeBytes)}",
                    mutedPaint,
                    12f
                )
                drawWrapped(
                    "Collected: ${EvidenceHashUtils.formatTimestamp(item.collectedAtMillis)} | Source: ${item.source} | Incident: ${item.incidentId ?: "Unassigned"} | Status: ${item.verificationStatus.name}",
                    mutedPaint,
                    12f
                )
                drawWrapped("SHA-256: ${item.sha256Hash}", mutedPaint, 12f)
                y += 8f
            }
        }

        if (custodyEvents.isNotEmpty()) {
            y += 8f
            ensureSpace(24f)
            canvas.drawText("Recorded Chain of Custody (Local Log — Not Tamper-Proof)", margin, y, headingPaint)
            y += 16f
            custodyEvents.take(100).forEach { event ->
                ensureSpace(24f)
                drawWrapped(
                    "${EvidenceHashUtils.formatTimestamp(event.timestampMillis)} | ${event.action.name} | ${event.evidenceId} — ${event.details}",
                    mutedPaint,
                    12f
                )
            }
        }

        document.finishPage(page)
        try {
            out.use { stream ->
                document.writeTo(stream)
                stream.flush()
            }
        } finally {
            document.close()
        }

        return ExportOutcome(
            success = true,
            exportedCount = evidenceItems.size,
            format = ExportFormat.PDF,
            message = "PDF summary report exported locally (${evidenceItems.size} evidence record(s)). Unsigned local report."
        )
    }

    private fun buildManifestJson(
        evidenceItems: List<EvidenceRecord>,
        incidents: List<IncidentRecord>,
        custodyEvents: List<CustodyEvent>
    ): JSONObject {
        val root = JSONObject()
        root.put("application", "CYBERSOS 360 - Digital Evidence Vault")
        root.put("exportType", "local_unsigned_export")
        root.put("generatedAtMillis", System.currentTimeMillis())
        root.put("generatedAtReadable", EvidenceHashUtils.formatTimestamp(System.currentTimeMillis()))
        root.put(
            "disclaimer",
            "Local unsigned export. Server-side encryption, Ed25519 signatures, and tamper-proof audit storage are not connected. Matching SHA-256 hashes confirm byte consistency only."
        )

        val incidentsArray = JSONArray()
        incidents.forEach { incident ->
            incidentsArray.put(JSONObject().apply {
                put("incidentId", incident.incidentId)
                put("title", incident.title)
                put("description", incident.description)
                put("incidentDateMillis", incident.incidentDateMillis)
                put("createdAtMillis", incident.createdAtMillis)
            })
        }
        root.put("incidents", incidentsArray)

        val evidenceArray = JSONArray()
        evidenceItems.forEach { item ->
            evidenceArray.put(JSONObject().apply {
                put("evidenceId", item.evidenceId)
                put("title", item.displayTitle)
                put("originalFileName", item.originalFileName)
                put("incidentId", item.incidentId ?: JSONObject.NULL)
                put("mimeType", item.mimeType)
                put("fileType", item.fileType.name)
                put("fileSizeBytes", item.fileSizeBytes)
                put("collectedAtMillis", item.collectedAtMillis)
                put("collectedAtReadable", EvidenceHashUtils.formatTimestamp(item.collectedAtMillis))
                put("source", item.source)
                put("description", item.description)
                put("sha256Hash", item.sha256Hash)
                put("verificationStatus", item.verificationStatus.name)
                put("lastVerifiedAtMillis", item.lastVerifiedAtMillis ?: JSONObject.NULL)
                put("lastCalculatedHash", item.lastCalculatedHash ?: JSONObject.NULL)
                put("isLocalOnly", item.isLocalOnly)
            })
        }
        root.put("evidenceRecords", evidenceArray)

        val eventsArray = JSONArray()
        custodyEvents.forEach { event ->
            eventsArray.put(JSONObject().apply {
                put("eventId", event.eventId)
                put("evidenceId", event.evidenceId)
                put("action", event.action.name)
                put("actor", event.actor)
                put("timestampMillis", event.timestampMillis)
                put("timestampReadable", EvidenceHashUtils.formatTimestamp(event.timestampMillis))
                put("details", event.details)
                put("previousRecordHash", event.previousRecordHash ?: JSONObject.NULL)
                put("isSampleData", event.isSampleData)
            })
        }
        root.put("chainOfCustody", eventsArray)
        return root
    }

    private fun sanitizeEntryName(name: String): String {
        val cleaned = name.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_')
        return cleaned.ifBlank { "evidence_file" }.take(64)
    }
}
