package com.example.cybersos.evidencevault.ui

import android.content.Context
import android.content.res.ColorStateList
import android.widget.ImageView
import android.widget.TextView
import android.view.View
import com.example.cybersos.R
import com.example.cybersos.evidencevault.model.CustodyActionType
import com.example.cybersos.evidencevault.model.EvidenceFileType
import com.example.cybersos.evidencevault.model.VerificationStatus

internal object EvidenceVaultExtras {
    const val EXTRA_EVIDENCE_ID = "extra_ev_evidence_id"
    const val EXTRA_INCIDENT_ID = "extra_ev_incident_id"
    const val EXTRA_FILTER_EVIDENCE_ID = "extra_ev_filter_evidence_id"
}

internal object EvidenceUiHelpers {

    fun bindFileTypeIcon(
        context: Context,
        container: View,
        iconView: ImageView,
        fileType: EvidenceFileType
    ) {
        val (iconRes, tintRes, bgRes) = when (fileType) {
            EvidenceFileType.IMAGE -> Triple(
                R.drawable.ic_ev_file_image,
                R.color.ev_primary_blue,
                R.color.ev_light_blue
            )
            EvidenceFileType.PDF -> Triple(
                R.drawable.ic_ev_file_pdf,
                R.color.ev_danger_red,
                R.color.ev_danger_soft
            )
            EvidenceFileType.DOC -> Triple(
                R.drawable.ic_ev_file_doc,
                R.color.ev_purple_accent,
                R.color.ev_purple_soft
            )
            EvidenceFileType.TEXT -> Triple(
                R.drawable.ic_ev_file_text,
                R.color.ev_success_green,
                R.color.ev_success_soft
            )
            EvidenceFileType.OTHER -> Triple(
                R.drawable.ic_ev_file_other,
                R.color.ev_text_secondary,
                R.color.ev_neutral_soft
            )
        }
        iconView.setImageResource(iconRes)
        iconView.imageTintList = ColorStateList.valueOf(context.getColor(tintRes))
        container.backgroundTintList = ColorStateList.valueOf(context.getColor(bgRes))
    }

    fun fileTypeLabel(context: Context, fileType: EvidenceFileType): String {
        return when (fileType) {
            EvidenceFileType.IMAGE -> context.getString(R.string.ev_type_image)
            EvidenceFileType.PDF -> context.getString(R.string.ev_type_pdf)
            EvidenceFileType.DOC -> context.getString(R.string.ev_type_doc)
            EvidenceFileType.TEXT -> context.getString(R.string.ev_type_text)
            EvidenceFileType.OTHER -> context.getString(R.string.ev_type_other)
        }
    }

    fun bindVerificationBadge(
        context: Context,
        badge: TextView,
        status: VerificationStatus
    ) {
        val (textRes, textColorRes, bgColorRes) = when (status) {
            VerificationStatus.MATCH -> Triple(
                R.string.ev_status_match,
                R.color.ev_success_green,
                R.color.ev_success_soft
            )
            VerificationStatus.MISMATCH -> Triple(
                R.string.ev_status_mismatch,
                R.color.ev_danger_red,
                R.color.ev_danger_soft
            )
            VerificationStatus.UNAVAILABLE -> Triple(
                R.string.ev_status_unavailable,
                R.color.ev_warning_orange,
                R.color.ev_warning_soft
            )
            VerificationStatus.NOT_VERIFIED -> Triple(
                R.string.ev_status_not_verified,
                R.color.ev_text_secondary,
                R.color.ev_neutral_soft
            )
        }
        badge.setText(textRes)
        badge.setTextColor(context.getColor(textColorRes))
        badge.backgroundTintList = ColorStateList.valueOf(context.getColor(bgColorRes))
    }

    fun custodyActionLabel(context: Context, action: CustodyActionType): String {
        return when (action) {
            CustodyActionType.EVIDENCE_ADDED -> context.getString(R.string.ev_custody_action_added)
            CustodyActionType.EVIDENCE_UPDATED -> context.getString(R.string.ev_custody_action_updated)
            CustodyActionType.EVIDENCE_VIEWED -> context.getString(R.string.ev_custody_action_viewed)
            CustodyActionType.INTEGRITY_VERIFIED -> context.getString(R.string.ev_custody_action_verified)
            CustodyActionType.EVIDENCE_EXPORTED -> context.getString(R.string.ev_custody_action_exported)
            CustodyActionType.EVIDENCE_DELETED -> context.getString(R.string.ev_custody_action_deleted)
            CustodyActionType.INCIDENT_ASSOCIATION_CHANGED ->
                context.getString(R.string.ev_custody_action_incident_changed)
        }
    }

    fun custodyDotColor(context: Context, action: CustodyActionType): Int {
        val colorRes = when (action) {
            CustodyActionType.EVIDENCE_ADDED -> R.color.ev_primary_blue
            CustodyActionType.EVIDENCE_UPDATED -> R.color.ev_sky_blue
            CustodyActionType.EVIDENCE_VIEWED -> R.color.ev_sky_blue
            CustodyActionType.INTEGRITY_VERIFIED -> R.color.ev_success_green
            CustodyActionType.EVIDENCE_EXPORTED -> R.color.ev_warning_orange
            CustodyActionType.EVIDENCE_DELETED -> R.color.ev_danger_red
            CustodyActionType.INCIDENT_ASSOCIATION_CHANGED -> R.color.ev_purple_accent
        }
        return context.getColor(colorRes)
    }

    fun custodyNodeBgColor(context: Context, action: CustodyActionType): Int {
        val colorRes = when (action) {
            CustodyActionType.EVIDENCE_ADDED -> R.color.ev_light_blue
            CustodyActionType.EVIDENCE_UPDATED -> R.color.ev_light_blue
            CustodyActionType.EVIDENCE_VIEWED -> R.color.ev_light_blue
            CustodyActionType.INTEGRITY_VERIFIED -> R.color.ev_success_soft
            CustodyActionType.EVIDENCE_EXPORTED -> R.color.ev_warning_soft
            CustodyActionType.EVIDENCE_DELETED -> R.color.ev_danger_soft
            CustodyActionType.INCIDENT_ASSOCIATION_CHANGED -> R.color.ev_purple_soft
        }
        return context.getColor(colorRes)
    }

    fun custodyActionIcon(action: CustodyActionType): Int {
        return when (action) {
            CustodyActionType.EVIDENCE_ADDED -> R.drawable.ic_ev_upload
            CustodyActionType.EVIDENCE_UPDATED -> R.drawable.ic_ev_info
            CustodyActionType.EVIDENCE_VIEWED -> R.drawable.ic_ev_eye
            CustodyActionType.INTEGRITY_VERIFIED -> R.drawable.ic_ev_verify
            CustodyActionType.EVIDENCE_EXPORTED -> R.drawable.ic_ev_export
            CustodyActionType.EVIDENCE_DELETED -> R.drawable.ic_delete
            CustodyActionType.INCIDENT_ASSOCIATION_CHANGED -> R.drawable.ic_ev_folder
        }
    }
}
