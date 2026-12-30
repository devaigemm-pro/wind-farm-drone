package com.coreinsight.drone.domain.progress

import com.coreinsight.drone.data.repository.effective
import com.coreinsight.drone.data.repository.hasValue
import com.coreinsight.drone.data.repository.parseInstant
import com.coreinsight.drone.domain.progress.ProgressRules.HoistItemRow
import com.coreinsight.drone.domain.progress.ProgressRules.PhotoRow
import com.coreinsight.drone.domain.progress.ProgressRules.StageRow
import com.google.gson.JsonNull
import com.google.gson.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class ProgressCalculatorTest {

    private val utc = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 10, 20)

    private fun at(day: String, time: String = "12:00:00") = Instant.parse("${day}T${time}Z")

    private fun unit(id: String, total: Int, vararg doneAt: Instant, completedAt: Instant? = null) =
        ProgressUnit(id, id, total, doneAt.toList(), completedAt)

    // ─── Fórmulas ───────────────────────────────────────────────────────────

    @Test
    fun `ejemplo Mogote - 7 turbinas x 10 zonas con 7 zonas hechas = 10 por ciento`() {
        val units = (1..7).map { i ->
            // 7 zonas con foto repartidas: una sola turbina con 7 zonas hechas, las demás 0
            val photos = if (i == 1) CLEANING_7_ZONES.map { PhotoRow(it, at("2026-10-18")) } else emptyList()
            val items = ProgressRules.cleaningUnit(photos)
            ProgressUnit("t$i", "T$i", items.total, items.doneAt)
        }
        assertEquals(70, units.sumOf { it.total })
        assertEquals(7, units.sumOf { it.doneAt.size })
        // Por unidad: (0.7 + 0*6) / 7 = 10%
        assertEquals(10.0, ProgressCalculator.progressAt(units, today, utc), 0.0)
    }

    @Test
    fun `ejemplo Mogote - 7 zonas repartidas en 7 turbinas (1 cada una) tambien da 10 por ciento`() {
        val units = (1..7).map { i ->
            val items = ProgressRules.cleaningUnit(listOf(PhotoRow("hub", at("2026-10-18"))))
            ProgressUnit("t$i", "T$i", items.total, items.doneAt)
        }
        assertEquals(10.0, ProgressCalculator.progressAt(units, today, utc), 0.0)
    }

    @Test
    fun `progressAt promedia por unidad y redondea a 1 decimal`() {
        // u1: 1/3 = 33.33%, u2: 0/3 -> promedio 16.67% -> 16.7
        val units = listOf(unit("a", 3, at("2026-10-10")), unit("b", 3))
        assertEquals(16.7, ProgressCalculator.progressAt(units, today, utc), 0.0)
    }

    @Test
    fun `progressAt - unidad con total 0 aporta 0 pero cuenta en el divisor`() {
        val units = listOf(unit("a", 2, at("2026-10-10"), at("2026-10-11")), unit("vacia", 0))
        assertEquals(50.0, ProgressCalculator.progressAt(units, today, utc), 0.0)
    }

    @Test
    fun `progressAt - avance de unidad se limita a 100 por ciento`() {
        val units = listOf(unit("a", 1, at("2026-10-10"), at("2026-10-11")))
        assertEquals(100.0, ProgressCalculator.progressAt(units, today, utc), 0.0)
    }

    @Test
    fun `progressAt - sin unidades es 0`() {
        assertEquals(0.0, ProgressCalculator.progressAt(emptyList(), today, utc), 0.0)
    }

    @Test
    fun `progressAt cuenta solo items con fecha local menor o igual al dia`() {
        val u = listOf(unit("a", 4, at("2026-10-10"), at("2026-10-12"), at("2026-10-15")))
        assertEquals(25.0, ProgressCalculator.progressAt(u, LocalDate.of(2026, 10, 10), utc), 0.0)
        assertEquals(25.0, ProgressCalculator.progressAt(u, LocalDate.of(2026, 10, 11), utc), 0.0)
        assertEquals(50.0, ProgressCalculator.progressAt(u, LocalDate.of(2026, 10, 12), utc), 0.0)
        assertEquals(75.0, ProgressCalculator.progressAt(u, today, utc), 0.0)
    }

    @Test
    fun `dia es la fecha LOCAL del dispositivo, no UTC`() {
        val chile = ZoneOffset.ofHours(-3)
        // 02:30Z del 11 = 23:30 del 10 en UTC-3
        val u = listOf(unit("a", 1, Instant.parse("2026-10-11T02:30:00Z")))
        assertEquals(1, ProgressCalculator.itemsOn(u, LocalDate.of(2026, 10, 10), chile))
        assertEquals(0, ProgressCalculator.itemsOn(u, LocalDate.of(2026, 10, 11), chile))
        assertEquals(1, ProgressCalculator.itemsOn(u, LocalDate.of(2026, 10, 11), utc))
    }

    @Test
    fun `itemsOn cuenta solo los items de ese dia`() {
        val u = listOf(
            unit("a", 5, at("2026-10-20", "01:00:00"), at("2026-10-20", "23:00:00"), at("2026-10-19")),
            unit("b", 5, at("2026-10-20"))
        )
        assertEquals(3, ProgressCalculator.itemsOn(u, today, utc))
        assertEquals(1, ProgressCalculator.itemsOn(u, today.minusDays(1), utc))
    }

    @Test
    fun `variacion 7 dias es avance hoy menos avance de hace 7 dias en pp`() {
        // total 10: 2 items hasta hoy-7, 5 items hasta hoy
        val dates = listOf("2026-10-10", "2026-10-12", "2026-10-15", "2026-10-18", "2026-10-20")
        val u = listOf(ProgressUnit("a", "a", 10, dates.map { at(it) } + listOf(at("2026-10-20"))))
        // hoy: 6/10 = 60.0 ; hoy-7 = 13/10: items <= 13 -> 2 -> 20.0
        assertEquals(40.0, ProgressCalculator.variation(u, today, utc), 0.0)
    }

    @Test
    fun `variacion 7 dias redondea a 1 decimal`() {
        val u = listOf(unit("a", 3, at("2026-10-19")))
        assertEquals(33.3, ProgressCalculator.variation(u, today, utc), 0.0)
    }

    @Test
    fun `completadas cuenta unidades cuyo ultimo doneAt es menor o igual al dia`() {
        val units = listOf(
            unit("a", 2, at("2026-10-10"), at("2026-10-12")),
            unit("b", 2, at("2026-10-10"), at("2026-10-15")),
            unit("c", 2, at("2026-10-10"))
        )
        assertEquals(0, ProgressCalculator.completedAt(units, LocalDate.of(2026, 10, 11), utc))
        assertEquals(1, ProgressCalculator.completedAt(units, LocalDate.of(2026, 10, 12), utc))
        assertEquals(2, ProgressCalculator.completedAt(units, today, utc))
    }

    @Test
    fun `ultima actividad es el doneAt mas reciente`() {
        val units = listOf(unit("a", 2, at("2026-10-10"), at("2026-10-12")), unit("b", 2, at("2026-10-15")))
        assertEquals(at("2026-10-15"), ProgressCalculator.lastActivity(units))
        assertNull(ProgressCalculator.lastActivity(listOf(unit("x", 1))))
    }

    @Test
    fun `eje X va de la fecha mas antigua (created_at o doneAt) hasta hoy y respeta el periodo`() {
        val c = ProgressCampaign("c", "c", at("2026-10-01"), listOf(unit("a", 2, at("2026-10-05"))))
        val all = ProgressCalculator.axis(listOf(c), ProgressPeriod.ALL, today, utc)
        assertEquals(LocalDate.of(2026, 10, 1), all.first())
        assertEquals(today, all.last())
        assertEquals(20, all.size)

        // 30 dias no recortan una campania de 20 dias
        assertEquals(20, ProgressCalculator.axis(listOf(c), ProgressPeriod.LAST_30, today, utc).size)
        val seven = ProgressCalculator.axis(listOf(c), ProgressPeriod.LAST_7, today, utc)
        assertEquals(7, seven.size)
        assertEquals(today.minusDays(6), seven.first())

        val earlyDone = ProgressCampaign("c", "c", at("2026-10-10"), listOf(unit("a", 2, at("2026-10-03"))))
        assertEquals(LocalDate.of(2026, 10, 3), ProgressCalculator.axis(listOf(earlyDone), ProgressPeriod.ALL, today, utc).first())
    }

    @Test
    fun `computeSection arma indicadores, series, total y barras`() {
        val c1 = ProgressCampaign("c1", "Uno", at("2026-10-18"), listOf(unit("a", 2, at("2026-10-18"), at("2026-10-20"))))
        val c2 = ProgressCampaign("c2", "Dos", at("2026-10-19"), listOf(unit("b", 2, at("2026-10-20"))))
        val s = ProgressCalculator.computeSection(
            ProgressSection(CampaignKind.CLEANING, listOf(c1, c2)), ProgressPeriod.ALL, today, utc
        )
        assertEquals(2, s.campaignCount)
        assertEquals(
            listOf(LocalDate.of(2026, 10, 18), LocalDate.of(2026, 10, 19), LocalDate.of(2026, 10, 20)),
            s.days
        )
        assertEquals(1, s.unitsCompleted)
        assertEquals(2, s.unitsTotal)
        assertEquals(75.0, s.progressPct, 0.0)           // (1.0 + 0.5)/2
        assertEquals(2, s.itemsToday)
        assertEquals(listOf(25.0, 25.0, 75.0), s.totalSeries)
        assertEquals(listOf(50.0, 50.0, 100.0), s.campaigns[0].series)
        assertEquals(listOf(1, 0, 1), s.campaigns[0].itemsPerDay)
        assertEquals(listOf(0, 0, 1), s.campaigns[1].itemsPerDay)
        assertEquals(at("2026-10-20"), s.campaigns[0].lastActivity)
        assertTrue(s.campaigns[0].units[0].completed)
    }

    // ─── Limpieza ───────────────────────────────────────────────────────────

    @Test
    fun `limpieza - son SIEMPRE 10 zonas`() {
        assertEquals(10, ProgressRules.cleaningUnit(emptyList()).total)
        assertEquals(10, ProgressRules.CLEANING_ZONES.toSet().size)
    }

    @Test
    fun `limpieza - zona hecha con 1 foto o mas, doneAt es la foto mas antigua`() {
        val r = ProgressRules.cleaningUnit(listOf(
            PhotoRow("hub", at("2026-10-12")),
            PhotoRow("hub", at("2026-10-10")),
            PhotoRow("torre", at("2026-10-11"))
        ))
        assertEquals(2, r.doneAt.size)
        assertTrue(r.doneAt.contains(at("2026-10-10")))
        assertTrue(r.doneAt.contains(at("2026-10-11")))
    }

    @Test
    fun `limpieza - zona desconocida o foto sin fecha no cuenta`() {
        val r = ProgressRules.cleaningUnit(listOf(PhotoRow("otra_zona", at("2026-10-10")), PhotoRow("hub", null)))
        assertTrue(r.doneAt.isEmpty())
    }

    @Test
    fun `limpieza - turbina completada con las 10 zonas`() {
        val r = ProgressRules.cleaningUnit(ProgressRules.CLEANING_ZONES.map { PhotoRow(it, at("2026-10-10")) })
        val u = ProgressUnit("t", "t", r.total, r.doneAt)
        assertEquals(1, ProgressCalculator.completedAt(listOf(u), today, utc))
        assertEquals(100.0, ProgressCalculator.progressAt(listOf(u), today, utc), 0.0)
    }

    @Test
    fun `foto usa captured_at y si es null created_at`() {
        assertEquals(at("2026-10-01"), effective("2026-10-01T12:00:00+00:00", "2026-10-05T12:00:00+00:00"))
        assertEquals(at("2026-10-05"), effective(null, "2026-10-05T12:00:00+00:00"))
        assertNull(effective(null, null))
    }

    // ─── Polipastos ─────────────────────────────────────────────────────────

    private fun item(code: String, passed: Boolean? = null, value: Boolean = false, day: String = "2026-10-10") =
        HoistItemRow(code, passed, value, at(day))

    @Test
    fun `polipastos - son 25 items`() {
        assertEquals(25, ProgressRules.HOIST_TOTAL_ITEMS)
        assertEquals(25, ProgressRules.hoistUnit(emptyList(), emptyList()).total)
    }

    @Test
    fun `polipastos - photo hecho con foto, doneAt la mas antigua`() {
        val r = ProgressRules.hoistUnit(emptyList(), listOf(
            PhotoRow("prep_viento", at("2026-10-12")), PhotoRow("prep_viento", at("2026-10-11"))
        ))
        assertEquals(listOf(at("2026-10-11")), r.doneAt)
    }

    @Test
    fun `polipastos - prep_certificado_peso ya no existe y se ignora aunque tenga fotos`() {
        val r = ProgressRules.hoistUnit(emptyList(), listOf(PhotoRow("prep_certificado_peso", at("2026-10-12"))))
        assertTrue(r.doneAt.isEmpty())
    }

    @Test
    fun `polipastos - check hecho si passed no es null (cumple o no cumple)`() {
        val r = ProgressRules.hoistUnit(listOf(
            item("visual_gancho", passed = true),
            item("visual_caja_cadena", passed = false),
            item("visual_sin_ruido", passed = null)
        ), emptyList())
        assertEquals(2, r.doneAt.size)
    }

    @Test
    fun `polipastos - measurement hecho solo si hay valor`() {
        val r = ProgressRules.hoistUnit(listOf(
            item("embrague_pruebas_iniciales", value = true),
            item("embrague_pruebas_finales", value = false)
        ), emptyList())
        assertEquals(1, r.doneAt.size)
    }

    @Test
    fun `polipastos - freno son alternativos y cuentan como UN solo item`() {
        val ambos = ProgressRules.hoistUnit(listOf(
            item("freno_holgura_020_050", value = true, day = "2026-10-12"),
            item("freno_holgura_050_100", value = true, day = "2026-10-11")
        ), emptyList())
        assertEquals(1, ambos.doneAt.size)
        assertEquals(at("2026-10-11"), ambos.doneAt[0])   // el mas antiguo
        assertEquals(25, ambos.total)

        val uno = ProgressRules.hoistUnit(listOf(item("freno_holgura_050_100", value = true)), emptyList())
        assertEquals(1, uno.doneAt.size)

        val ninguno = ProgressRules.hoistUnit(listOf(item("freno_holgura_020_050", value = false)), emptyList())
        assertTrue(ninguno.doneAt.isEmpty())
    }

    @Test
    fun `polipastos - turbina completada con 25 items hechos`() {
        val items = ProgressRules.HOIST_CHECK_ITEMS.map { item(it, passed = true) } +
            listOf(item("freno_holgura_020_050", value = true),
                item("embrague_pruebas_iniciales", value = true),
                item("embrague_pruebas_finales", value = true))
        val photos = ProgressRules.HOIST_PHOTO_ITEMS.map { PhotoRow(it, at("2026-10-10")) }
        val r = ProgressRules.hoistUnit(items, photos)
        assertEquals(25, r.doneAt.size)
        val u = ProgressUnit("t", "t", r.total, r.doneAt)
        assertEquals(1, ProgressCalculator.completedAt(listOf(u), today, utc))
    }

    @Test
    fun `hasValue - null y vacio no cuentan`() {
        assertFalse(hasValue(null))
        assertFalse(hasValue(JsonNull.INSTANCE))
        assertFalse(hasValue(JsonPrimitive("")))
        assertFalse(hasValue(JsonPrimitive("  ")))
        assertTrue(hasValue(JsonPrimitive(1.5)))
        assertTrue(hasValue(JsonPrimitive("0.3")))
        assertTrue(hasValue(JsonPrimitive(0)))
    }

    // ─── Reparaciones ───────────────────────────────────────────────────────

    private fun stages(vararg s: StageRow) = s.toList()

    @Test
    fun `reparacion - sin repair cuenta 0 de 11 etapas`() {
        val r = ProgressRules.repairUnitWithoutRepair()
        assertEquals(11, r.total)
        assertTrue(r.doneAt.isEmpty())
    }

    @Test
    fun `reparacion - opcionales bloqueadas no cuentan, opcionales activadas si`() {
        val st = stages(
            StageRow("1", optional = false, enabled = true),
            StageRow("2", optional = false, enabled = false),   // obligatoria siempre visible
            StageRow("3", optional = true, enabled = false),    // bloqueada: no cuenta
            StageRow("4", optional = true, enabled = true)      // activada: cuenta
        )
        assertEquals(listOf("1", "2", "4"), ProgressRules.visibleStages(st).map { it.id })
        val r = ProgressRules.repairUnit(
            st, mapOf("1" to at("2026-10-10"), "3" to at("2026-10-11"), "4" to at("2026-10-12")),
            completed = false, completedAt = null
        )
        assertEquals(3, r.items.total)
        assertEquals(listOf(at("2026-10-10"), at("2026-10-12")), r.items.doneAt)   // la foto de la bloqueada no cuenta
        assertNull(r.forcedCompletedAt)
    }

    @Test
    fun `reparacion - etapa hecha con foto, etapa sin foto no`() {
        val st = stages(StageRow("1", false, true), StageRow("2", false, true))
        val r = ProgressRules.repairUnit(st, mapOf("1" to at("2026-10-10")), false, null)
        val u = ProgressUnit("w", "w", r.items.total, r.items.doneAt, r.forcedCompletedAt)
        assertEquals(50.0, ProgressCalculator.progressAt(listOf(u), today, utc), 0.0)
        assertEquals(0, ProgressCalculator.completedAt(listOf(u), today, utc))
    }

    @Test
    fun `reparacion completed vale 100 por ciento y las etapas sin foto se cuentan en completed_at`() {
        val st = stages(StageRow("1", false, true), StageRow("2", false, true), StageRow("3", false, true))
        val done = at("2026-10-15")
        val r = ProgressRules.repairUnit(st, mapOf("1" to at("2026-10-10")), completed = true, completedAt = done)
        assertEquals(3, r.items.doneAt.size)
        assertEquals(2, r.items.doneAt.count { it == done })
        val u = ProgressUnit("w", "w", r.items.total, r.items.doneAt, r.forcedCompletedAt)
        // antes de completed_at avanza por fotos (1/3)
        assertEquals(33.3, ProgressCalculator.progressAt(listOf(u), LocalDate.of(2026, 10, 14), utc), 0.0)
        // desde completed_at vale 100%
        assertEquals(100.0, ProgressCalculator.progressAt(listOf(u), LocalDate.of(2026, 10, 15), utc), 0.0)
        assertEquals(100.0, ProgressCalculator.progressAt(listOf(u), today, utc), 0.0)
        assertEquals(0, ProgressCalculator.completedAt(listOf(u), LocalDate.of(2026, 10, 14), utc))
        assertEquals(1, ProgressCalculator.completedAt(listOf(u), today, utc))
        // items del dia de completado incluyen las etapas rellenadas
        assertEquals(2, ProgressCalculator.itemsOn(listOf(u), LocalDate.of(2026, 10, 15), utc))
    }

    @Test
    fun `reparacion completed sin etapas sembradas igual vale 100 por ciento`() {
        val r = ProgressRules.repairUnit(emptyList(), emptyMap(), true, at("2026-10-15"))
        val u = ProgressUnit("w", "w", r.items.total, r.items.doneAt, r.forcedCompletedAt)
        assertEquals(100.0, ProgressCalculator.progressAt(listOf(u), today, utc), 0.0)
    }

    @Test
    fun `reparacion completada por todas las etapas hechas sin status completed`() {
        val st = stages(StageRow("1", false, true), StageRow("2", false, true))
        val r = ProgressRules.repairUnit(st, mapOf("1" to at("2026-10-10"), "2" to at("2026-10-11")), false, null)
        val u = ProgressUnit("w", "w", r.items.total, r.items.doneAt, r.forcedCompletedAt)
        assertEquals(1, ProgressCalculator.completedAt(listOf(u), today, utc))
        assertEquals(0, ProgressCalculator.completedAt(listOf(u), LocalDate.of(2026, 10, 10), utc))
    }

    // ─── Parseo ─────────────────────────────────────────────────────────────

    @Test
    fun `parseInstant acepta formatos de PostgREST`() {
        assertEquals(at("2026-10-01", "10:00:00"), parseInstant("2026-10-01T10:00:00+00:00"))
        assertEquals(at("2026-10-01", "10:00:00"), parseInstant("2026-10-01T07:00:00-03:00"))
        assertEquals(Instant.parse("2026-10-01T10:00:00.123456Z"), parseInstant("2026-10-01T10:00:00.123456+00:00"))
        assertEquals(at("2026-10-01", "10:00:00"), parseInstant("2026-10-01T10:00:00"))
        assertEquals(at("2026-10-01", "00:00:00"), parseInstant("2026-10-01"))
        assertNull(parseInstant(null))
        assertNull(parseInstant(""))
        assertNull(parseInstant("no es fecha"))
    }

    private companion object {
        val CLEANING_7_ZONES = ProgressRules.CLEANING_ZONES.take(7)
    }
}
