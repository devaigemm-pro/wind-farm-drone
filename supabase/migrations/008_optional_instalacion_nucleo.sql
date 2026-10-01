-- Migration: Optional "Instalación de núcleo" stage group
-- Second optional group (main stage + 4 sub-stages), toggled by the technician.
-- Placed right after the "Laminación interior" group (sort_order 4..8), so it takes
-- 9..13 and the mandatory stages shift to 14..21. Same pattern as migration 007.

-- ─── Renumber existing mandatory stages 9..16 → 14..21 (make room for núcleo at 9..13) ───
UPDATE repair_stage_catalog SET sort_order = 21 WHERE code = 'pintura_primera_mano';
UPDATE repair_stage_catalog SET sort_order = 20 WHERE code = 'ajuste_post_filler';
UPDATE repair_stage_catalog SET sort_order = 19 WHERE code = 'aplicacion_filler';
UPDATE repair_stage_catalog SET sort_order = 18 WHERE code = 'ajuste_post_laminado';
UPDATE repair_stage_catalog SET sort_order = 17 WHERE code = 'resultado_laminacion';
UPDATE repair_stage_catalog SET sort_order = 16 WHERE code = 'manta_termica';
UPDATE repair_stage_catalog SET sort_order = 15 WHERE code = 'sistema_vacio';
UPDATE repair_stage_catalog SET sort_order = 14 WHERE code = 'laminacion';

-- ─── Insert the optional "Instalación de núcleo" group (sort_order 9..13) ───
INSERT INTO repair_stage_catalog (code, label, sort_order, optional) VALUES
  ('nucleo',           'Instalación de núcleo',              9, true),
  ('nucleo_vacio',     'Sistema de vacío',                  10, true),
  ('nucleo_manta',     'Manta térmica inicio post-curado',  11, true),
  ('nucleo_resultado', 'Resultado post-curado núcleo',      12, true),
  ('nucleo_ajuste',    'Ajuste de núcleo',                  13, true)
ON CONFLICT (code) DO NOTHING;

-- NOTE: The app seeds a repair's stages once at creation. Existing repairs are
-- reconciled separately (INSERT ... SELECT) so they also get this optional group.
