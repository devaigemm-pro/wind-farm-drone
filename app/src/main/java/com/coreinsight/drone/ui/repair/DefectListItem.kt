package com.coreinsight.drone.ui.repair

import com.coreinsight.drone.domain.model.RepairWorkOrder

/** Items for the defect list: blade headers + defect rows. */
sealed class DefectListItem {
    data class BladeHeader(
        val bladeKey: String,
        val bladeLabel: String,
        val count: Int,
        val expanded: Boolean
    ) : DefectListItem()
    data class Defect(val workOrder: RepairWorkOrder) : DefectListItem()
}

/**
 * The blade letter to group by. Prefer the letter of the web-maintained
 * defect_number (defectCode, e.g. "B19" → "B") because that is the source of
 * truth for the blade; fall back to the blade position label only when the
 * code is missing or doesn't start with A/B/C.
 */
private fun RepairWorkOrder.groupingLetter(): String {
    val first = defectCode?.trim()?.firstOrNull()?.uppercaseChar()
    return if (first == 'A' || first == 'B' || first == 'C') first.toString() else bladeLabel
}

/** Natural sort key from a defect code like "A38" → (letter, 38). */
private fun RepairWorkOrder.codeNumber(): Int =
    defectCode?.trim()?.dropWhile { !it.isDigit() }?.toIntOrNull() ?: Int.MAX_VALUE

/** Groups work orders by blade (A/B/C) into a flat header+row list. */
fun groupDefectsByBlade(
    workOrders: List<RepairWorkOrder>,
    expandedKeys: Set<String>
): List<DefectListItem> {
    val items = mutableListOf<DefectListItem>()
    // Order: A, B, C, then unknown
    val order = mapOf("A" to 0, "B" to 1, "C" to 2, "?" to 3)
    workOrders
        .groupBy { it.groupingLetter() }
        .toList()
        .sortedBy { order[it.first] ?: 99 }
        .forEach { (label, list) ->
            // "PALA Nº {serial}"  e.g. "PALA Nº 604749"
            val serial = list.firstNotNullOfOrNull { it.bladeSerial?.takeIf { s -> s.isNotBlank() } }
            val headerText = if (serial != null) "PALA Nº $serial" else "PALA $label"
            val expanded = expandedKeys.contains(label)
            items.add(DefectListItem.BladeHeader(label, headerText, list.size, expanded))
            // Only emit defects when the blade is expanded.
            if (expanded) {
                // Natural order within the blade (A2 before A10).
                list.sortedBy { it.codeNumber() }
                    .forEach { items.add(DefectListItem.Defect(it)) }
            }
        }
    return items
}
