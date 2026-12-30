package com.coreinsight.drone.ui.progress

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.GridLayout
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.coreinsight.drone.R
import com.coreinsight.drone.databinding.FragmentCampaignProgressBinding
import com.coreinsight.drone.databinding.ItemProgressCampaignBinding
import com.coreinsight.drone.databinding.ItemProgressIndicatorBinding
import com.coreinsight.drone.databinding.ItemProgressSectionBinding
import com.coreinsight.drone.databinding.ItemProgressUnitBinding
import com.coreinsight.drone.domain.progress.CampaignStats
import com.coreinsight.drone.domain.progress.ProgressPeriod
import com.coreinsight.drone.domain.progress.SectionStats
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@AndroidEntryPoint
class CampaignProgressFragment : Fragment() {

    private var _binding: FragmentCampaignProgressBinding? = null
    private val binding get() = _binding!!
    private val viewModel: CampaignProgressViewModel by viewModels()

    /** "kind:campaignId" of expanded campaign rows; survives re-renders of the same screen. */
    private val expanded = HashSet<String>()
    private var suppressSelection = false
    private var shownFarmIds: List<String> = emptyList()
    private var started = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, s: Bundle?): View {
        _binding = FragmentCampaignProgressBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.btnBack.setOnClickListener { requireActivity().finish() }
        binding.btnRetry.setOnClickListener { viewModel.refresh() }
        binding.pullRefresh.onRefresh = { viewModel.refresh() }

        binding.spPeriod.adapter = spinnerAdapter(ProgressPeriod.values().map { it.label })
        binding.spPeriod.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (!suppressSelection) viewModel.selectPeriod(ProgressPeriod.values()[pos])
            }
            override fun onNothingSelected(p: AdapterView<*>?) = Unit
        }
        binding.spFarm.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (suppressSelection) return
                shownFarmIds.getOrNull(pos)?.let(viewModel::selectFarm)
            }
            override fun onNothingSelected(p: AdapterView<*>?) = Unit
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Back from background: data may be old, re-read (never show stale data).
                if (started) viewModel.refresh()
                started = true

                launch {
                    viewModel.uiState.collect { st ->
                        renderSelectors(st)
                        binding.progressBar.visibility = if (st.isLoading) View.VISIBLE else View.INVISIBLE
                        binding.errorBox.isVisible = st.error != null
                        binding.tvError.text = st.error
                        binding.tvEmpty.isVisible =
                            st.error == null && !st.isLoading && st.loadedOnce && st.sections.isEmpty()
                        binding.pullRefresh.isVisible = st.error == null
                    }
                }
                launch {
                    viewModel.uiState.map { it.sections }.distinctUntilChanged().collect { renderSections(it) }
                }
                // Auto-reload every 5 min while the screen is visible.
                launch {
                    while (true) {
                        delay(AUTO_REFRESH_MS)
                        viewModel.refresh()
                    }
                }
            }
        }
    }

    private fun renderSelectors(st: CampaignProgressUiState) {
        suppressSelection = true
        val ids = st.windFarms.map { it.id }
        if (ids != shownFarmIds) {
            shownFarmIds = ids
            binding.spFarm.adapter = spinnerAdapter(st.windFarms.map { it.name })
        }
        val farmIdx = ids.indexOf(st.selectedFarmId)
        if (farmIdx >= 0 && binding.spFarm.selectedItemPosition != farmIdx) binding.spFarm.setSelection(farmIdx, false)
        val perIdx = st.period.ordinal
        if (binding.spPeriod.selectedItemPosition != perIdx) binding.spPeriod.setSelection(perIdx, false)
        // Release the guard after the pending selection callbacks have been dispatched.
        binding.root.post { suppressSelection = false }
    }

    private fun renderSections(sections: List<SectionStats>) {
        val container = binding.sectionsContainer
        container.removeAllViews()
        val inflater = LayoutInflater.from(requireContext())
        sections.forEach { st ->
            val sb = ItemProgressSectionBinding.inflate(inflater, container, false)
            sb.tvSectionTitle.text = st.kind.title
            addIndicators(sb.gridIndicators, st)

            val lines = st.campaigns.mapIndexed { i, c ->
                ChartSeries(c.name, PALETTE[i % PALETTE.size], c.series)
            }.toMutableList()
            if (st.campaigns.size > 1) {
                lines.add(ChartSeries(LineChartView.TOTAL_NAME, TOTAL_COLOR, st.totalSeries))
            }
            sb.lineChart.setData(st.days, lines)
            val barSeries = st.campaigns.mapIndexed { i, c ->
                ChartSeries(c.name, PALETTE[i % PALETTE.size], c.itemsPerDay.map { it.toDouble() })
            }
            sb.barChart.setData(st.days, barSeries)

            // Legends: Total first, then by current % (line) / items done (bars), descending.
            val totalLine = lines.firstOrNull { it.name == LineChartView.TOTAL_NAME && it.color == TOTAL_COLOR }
            val lineEntries = (listOfNotNull(totalLine) +
                lines.filter { it !== totalLine }.sortedByDescending { it.values.lastOrNull() ?: 0.0 })
                .map { SeriesLegendView.Entry(it.name, it.color, pct(it.values.lastOrNull() ?: 0.0)) }
            sb.legendLine.setEntries(lineEntries)
            sb.legendLine.onSelect = { sb.lineChart.highlighted = it }
            sb.legendBar.setEntries(
                barSeries.sortedByDescending { it.values.sum() }
                    .map { SeriesLegendView.Entry(it.name, it.color, String.format(ES, "%.0f", it.values.sum())) }
            )
            sb.legendBar.onSelect = { sb.barChart.highlighted = it }

            st.campaigns.forEach { c -> addCampaignRow(sb.campaignsContainer, st, c, inflater) }
            container.addView(sb.root)
        }
    }

    private fun addIndicators(grid: GridLayout, st: SectionStats) {
        val inflater = LayoutInflater.from(requireContext())
        listOf(
            st.campaignCount.toString() to "Campañas",
            "${st.unitsCompleted}/${st.unitsTotal}" to "Unidades completadas",
            pct(st.progressPct) to "Avance actual",
            pp(st.variation7d) to "Variación 7 días",
            st.itemsToday.toString() to "Ítems hechos hoy"
        ).forEach { (value, label) ->
            val b = ItemProgressIndicatorBinding.inflate(inflater, grid, false)
            b.tvValue.text = value
            b.tvLabel.text = label
            grid.addView(b.root)
        }
    }

    private fun addCampaignRow(
        parent: LinearLayout, st: SectionStats, c: CampaignStats, inflater: LayoutInflater
    ) {
        val b = ItemProgressCampaignBinding.inflate(inflater, parent, false)
        val key = "${st.kind.name}:${c.id}"
        b.tvName.text = c.name
        b.tvSummary.text = "${c.unitsCompleted}/${c.unitsTotal} unidades · ${pct(c.progressPct)} · ${pp(c.variation7d)} (7 d)"
        b.tvLast.text = "Última actividad: " + (c.lastActivity?.let { formatInstant(it) } ?: "sin actividad")

        c.units.forEach { u ->
            val ub = ItemProgressUnitBinding.inflate(inflater, b.unitsContainer, false)
            ub.tvUnitLabel.text = u.label
            ub.tvUnitValue.text =
                "${u.itemsDone}/${u.itemsTotal} · ${pct(u.progressPct)}" + if (u.completed) " ✓" else ""
            b.unitsContainer.addView(ub.root)
        }

        fun apply() {
            val open = key in expanded
            b.unitsContainer.isVisible = open
            b.tvChevron.text = if (open) "▴" else "▾"
        }
        apply()
        b.rowHeader.setOnClickListener {
            if (!expanded.add(key)) expanded.remove(key)
            apply()
        }
        parent.addView(b.root)
    }

    /** Black-text items for the selected value and the dropdown list. */
    private fun spinnerAdapter(items: List<String>) =
        ArrayAdapter(requireContext(), R.layout.item_progress_spinner, items).also {
            it.setDropDownViewResource(R.layout.item_progress_spinner_dropdown)
        }

    private fun pct(v: Double) = String.format(ES, "%.1f%%", v)
    private fun pp(v: Double) = String.format(ES, "%+.1f pp", v)
    private fun formatInstant(i: Instant): String = DATE_FMT.format(i.atZone(ZoneId.systemDefault()))

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private companion object {
        const val AUTO_REFRESH_MS = 5 * 60 * 1000L
        val ES: Locale = Locale("es")
        val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
        val TOTAL_COLOR = 0xFF151A17.toInt()
        val PALETTE = intArrayOf(
            0xFF4F8A68.toInt(), 0xFF4F7FA0.toInt(), 0xFFC4954A.toInt(), 0xFFB5574D.toInt(),
            0xFF8470A3.toInt(), 0xFF4E9494.toInt(), 0xFF93795A.toInt(), 0xFFB16A8A.toInt()
        )
    }
}
