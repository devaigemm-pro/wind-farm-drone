-- Migration: Optional "Laminación interior" stage group
-- Adds an optional stage group (main stage + 4 sub-stages) that the technician
-- activates with a toggle. Optional stages are always seeded but only shown/counted
-- when enabled=true. Placed right after "Saneado" (sort_order 3).
--
-- Toggling the group off sets enabled=false (rows and photos are preserved — no delete).

-- ─── Flags on catalog + stage tables ─────────────────────────────
ALTER TABLE repair_stage_catalog ADD COLUMN IF NOT EXISTS optional BOOLEAN DEFAULT false;
ALTER TABLE repair_stage         ADD COLUMN IF NOT EXISTS optional BOOLEAN DEFAULT false;
ALTER TABLE repair_stage         ADD COLUMN IF NOT EXISTS enabled  BOOLEAN DEFAULT true;

-- ─── Renumber existing mandatory stages 4..11 → 9..16 ────────────
-- (makes room for the optional group at 4..8; matches the Kotlin catalog order)
UPDATE repair_stage_catalog SET sort_order = 16 WHERE code = 'pintura_primera_mano';
UPDATE repair_stage_catalog SET sort_order = 15 WHERE code = 'ajuste_post_filler';
UPDATE repair_stage_catalog SET sort_order = 14 WHERE code = 'aplicacion_filler';
UPDATE repair_stage_catalog SET sort_order = 13 WHERE code = 'ajuste_post_laminado';
UPDATE repair_stage_catalog SET sort_order = 12 WHERE code = 'resultado_laminacion';
UPDATE repair_stage_catalog SET sort_order = 11 WHERE code = 'manta_termica';
UPDATE repair_stage_catalog SET sort_order = 10 WHERE code = 'sistema_vacio';
UPDATE repair_stage_catalog SET sort_order = 9  WHERE code = 'laminacion';

-- ─── Insert the optional "Laminación interior" group (sort_order 4..8) ───
INSERT INTO repair_stage_catalog (code, label, sort_order, optional) VALUES
  ('lam_int',           'Laminación interior',             4, true),
  ('lam_int_vacio',     'Sistema de vacío',                5, true),
  ('lam_int_manta',     'Manta térmica inicio postcurado', 6, true),
  ('lam_int_resultado', 'Resultado postcurado laminación', 7, true),
  ('lam_int_ajuste',    'Ajuste de laminación interior',   8, true)
ON CONFLICT (code) DO NOTHING;

-- NOTE: The app seeds a repair's stages ONCE at creation (if none exist). Repairs
-- created BEFORE this migration will not have the optional stages. Only new repairs
-- get them. (No retroactive reconciliation is performed here.)
