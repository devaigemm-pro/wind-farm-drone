-- Migration: Rename repair stage 2 + add damage-span fields (Z1/Z2)
-- Stage 2 changes its label from "Análisis de falla" to "Análisis de daño"
-- (the stage_code stays "analisis_falla"). Adds z1/z2 numeric columns to
-- repair_stage: the damage location is the midpoint (z1 + z2) / 2, consumed
-- by the report on the web side.

-- ─── Rename stage 2 in the catalog (affects new repairs) ─────────
UPDATE repair_stage_catalog
   SET label = 'Análisis de daño'
 WHERE code = 'analisis_falla';

-- ─── Rename stage 2 in existing repairs ──────────────────────────
UPDATE repair_stage
   SET stage_label = 'Análisis de daño'
 WHERE stage_code = 'analisis_falla';

-- ─── Damage-span fields (stage 2 / "analisis_falla" only) ────────
ALTER TABLE repair_stage ADD COLUMN IF NOT EXISTS z1 NUMERIC;
ALTER TABLE repair_stage ADD COLUMN IF NOT EXISTS z2 NUMERIC;

COMMENT ON COLUMN repair_stage.z1 IS 'Damage span start (stage 2). Midpoint (z1+z2)/2 = damage location.';
COMMENT ON COLUMN repair_stage.z2 IS 'Damage span end (stage 2). Midpoint (z1+z2)/2 = damage location.';
