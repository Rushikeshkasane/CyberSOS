package com.example.cybersos.evidencevault.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.cybersos.R
import com.example.cybersos.evidencevault.model.CustodyEvent
import com.example.cybersos.evidencevault.model.EvidenceRecord
import com.example.cybersos.evidencevault.model.ExportPackageItem
import com.example.cybersos.evidencevault.model.IncidentWithCount
import com.example.cybersos.evidencevault.utils.EvidenceHashUtils

internal class EvidenceListAdapter(
    private val onClick: (EvidenceRecord) -> Unit
) : RecyclerView.Adapter<EvidenceListAdapter.EvidenceViewHolder>() {

    private var items: List<EvidenceRecord> = emptyList()

    fun submitList(newItems: List<EvidenceRecord>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EvidenceViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_ev_evidence_card, parent, false)
        return EvidenceViewHolder(view)
    }

    override fun onBindViewHolder(holder: EvidenceViewHolder, position: Int) {
        holder.bind(items[position], onClick)
    }

    override fun getItemCount(): Int = items.size

    class EvidenceViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val iconContainer: View = itemView.findViewById(R.id.evItemIconContainer)
        private val iconView: ImageView = itemView.findViewById(R.id.ivEvItemTypeIcon)
        private val tvFileName: TextView = itemView.findViewById(R.id.tvEvItemFileName)
        private val tvId: TextView = itemView.findViewById(R.id.tvEvItemId)
        private val tvStatus: TextView = itemView.findViewById(R.id.tvEvItemStatus)
        private val tvMeta: TextView = itemView.findViewById(R.id.tvEvItemMeta)

        fun bind(record: EvidenceRecord, onClick: (EvidenceRecord) -> Unit) {
            val ctx = itemView.context
            EvidenceUiHelpers.bindFileTypeIcon(ctx, iconContainer, iconView, record.fileType)
            EvidenceUiHelpers.bindVerificationBadge(ctx, tvStatus, record.verificationStatus)

            tvFileName.text = record.displayTitle
            tvId.text = record.evidenceId
            val typeLabel = EvidenceUiHelpers.fileTypeLabel(ctx, record.fileType)
            val sizeLabel = EvidenceHashUtils.formatFileSize(record.fileSizeBytes)
            val dateLabel = EvidenceHashUtils.formatDateOnly(record.collectedAtMillis)
            tvMeta.text = "$typeLabel • $sizeLabel • $dateLabel"

            itemView.setOnClickListener { onClick(record) }
        }
    }
}

internal class IncidentListAdapter(
    private val onClick: (IncidentWithCount) -> Unit
) : RecyclerView.Adapter<IncidentListAdapter.IncidentViewHolder>() {

    private var items: List<IncidentWithCount> = emptyList()

    fun submitList(newItems: List<IncidentWithCount>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): IncidentViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_ev_incident_card, parent, false)
        return IncidentViewHolder(view)
    }

    override fun onBindViewHolder(holder: IncidentViewHolder, position: Int) {
        holder.bind(items[position], onClick)
    }

    override fun getItemCount(): Int = items.size

    class IncidentViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvId: TextView = itemView.findViewById(R.id.tvEvIncidentItemId)
        private val tvDate: TextView = itemView.findViewById(R.id.tvEvIncidentItemDate)
        private val tvTitle: TextView = itemView.findViewById(R.id.tvEvIncidentItemTitle)
        private val tvDesc: TextView = itemView.findViewById(R.id.tvEvIncidentItemDesc)
        private val tvCount: TextView = itemView.findViewById(R.id.tvEvIncidentItemCount)

        fun bind(item: IncidentWithCount, onClick: (IncidentWithCount) -> Unit) {
            val ctx = itemView.context
            tvId.text = item.incident.incidentId
            tvDate.text = EvidenceHashUtils.formatDateOnly(item.incident.incidentDateMillis)
            tvTitle.text = item.incident.title
            tvDesc.text = item.incident.description.ifBlank {
                ctx.getString(R.string.ev_details_no_description)
            }
            tvCount.text = ctx.getString(R.string.ev_incident_evidence_count, item.evidenceCount)
            itemView.setOnClickListener { onClick(item) }
        }
    }
}

internal class CustodyTimelineAdapter : RecyclerView.Adapter<CustodyTimelineAdapter.CustodyViewHolder>() {

    private var items: List<CustodyEvent> = emptyList()

    fun submitList(newItems: List<CustodyEvent>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CustodyViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_ev_custody_event, parent, false)
        return CustodyViewHolder(view)
    }

    override fun onBindViewHolder(holder: CustodyViewHolder, position: Int) {
        holder.bind(items[position], isLast = position == items.lastIndex)
    }

    override fun getItemCount(): Int = items.size

    class CustodyViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val dot: View = itemView.findViewById(R.id.viewEvTimelineDot)
        private val icon: ImageView = itemView.findViewById(R.id.ivEvTimelineIcon)
        private val line: View = itemView.findViewById(R.id.viewEvTimelineLine)
        private val tvAction: TextView = itemView.findViewById(R.id.tvEvCustodyAction)
        private val tvBadge: TextView = itemView.findViewById(R.id.tvEvCustodySourceBadge)
        private val tvEvidenceId: TextView = itemView.findViewById(R.id.tvEvCustodyEvidenceId)
        private val tvDetails: TextView = itemView.findViewById(R.id.tvEvCustodyDetails)
        private val tvActor: TextView = itemView.findViewById(R.id.tvEvCustodyActor)
        private val tvTimestamp: TextView = itemView.findViewById(R.id.tvEvCustodyTimestamp)
        private val tvPrevHash: TextView = itemView.findViewById(R.id.tvEvCustodyPrevHash)

        fun bind(event: CustodyEvent, isLast: Boolean) {
            val ctx = itemView.context
            dot.backgroundTintList = ColorStateList.valueOf(EvidenceUiHelpers.custodyNodeBgColor(ctx, event.action))
            icon.setImageResource(EvidenceUiHelpers.custodyActionIcon(event.action))
            icon.imageTintList = ColorStateList.valueOf(EvidenceUiHelpers.custodyDotColor(ctx, event.action))
            line.visibility = if (isLast) View.INVISIBLE else View.VISIBLE

            tvAction.text = EvidenceUiHelpers.custodyActionLabel(ctx, event.action)
            if (event.isSampleData) {
                tvBadge.setText(R.string.ev_custody_badge_sample)
                tvBadge.setTextColor(ctx.getColor(R.color.ev_warning_orange))
                tvBadge.backgroundTintList = ColorStateList.valueOf(ctx.getColor(R.color.ev_warning_soft))
            } else {
                tvBadge.setText(R.string.ev_custody_badge_recorded)
                tvBadge.setTextColor(ctx.getColor(R.color.ev_success_green))
                tvBadge.backgroundTintList = ColorStateList.valueOf(ctx.getColor(R.color.ev_success_soft))
            }

            tvEvidenceId.text = event.evidenceId
            tvDetails.text = event.details
            tvActor.text = event.actor
            tvTimestamp.text = EvidenceHashUtils.formatTimestamp(event.timestampMillis)

            val prevHash = event.previousRecordHash
            tvPrevHash.text = if (prevHash.isNullOrBlank()) {
                ctx.getString(R.string.ev_custody_prev_hash_genesis)
            } else {
                ctx.getString(R.string.ev_custody_prev_hash_format, prevHash)
            }
        }
    }
}

internal class ExportContentAdapter : RecyclerView.Adapter<ExportContentAdapter.ExportViewHolder>() {

    private var items: List<ExportPackageItem> = emptyList()

    fun submitList(newItems: List<ExportPackageItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ExportViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_ev_export_content, parent, false)
        return ExportViewHolder(view)
    }

    override fun onBindViewHolder(holder: ExportViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    class ExportViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val iconView: ImageView = itemView.findViewById(R.id.ivEvExportItemIcon)
        private val tvTitle: TextView = itemView.findViewById(R.id.tvEvExportItemTitle)
        private val tvSubtitle: TextView = itemView.findViewById(R.id.tvEvExportItemSubtitle)
        private val tvStatus: TextView = itemView.findViewById(R.id.tvEvExportItemStatus)

        fun bind(item: ExportPackageItem) {
            val ctx = itemView.context
            val iconRes = when (item.id) {
                "originals" -> R.drawable.ic_ev_file_other
                "manifest" -> R.drawable.ic_ev_library
                "hashes" -> R.drawable.ic_ev_verify
                "metadata" -> R.drawable.ic_ev_info
                "custody" -> R.drawable.ic_ev_custody
                "verification" -> R.drawable.ic_ev_verify
                "incident" -> R.drawable.ic_ev_folder
                else -> R.drawable.ic_ev_export
            }
            iconView.setImageResource(iconRes)
            tvTitle.text = item.title
            tvSubtitle.text = item.subtitle
            tvStatus.text = item.statusText
            if (item.availableLocally) {
                tvStatus.setTextColor(ctx.getColor(R.color.ev_primary_blue))
                tvStatus.backgroundTintList = ColorStateList.valueOf(ctx.getColor(R.color.ev_light_blue))
            } else {
                tvStatus.setTextColor(ctx.getColor(R.color.ev_text_secondary))
                tvStatus.backgroundTintList = ColorStateList.valueOf(ctx.getColor(R.color.ev_neutral_soft))
            }
        }
    }
}
