-- Migration: Repair Technician module
-- Adds repair tracking tied to work orders: repair sessions, stages, and stage photos.
-- A technician opens a work order, moves through repair stages, captures photos and
-- notes per stage, and finalizes the repair.

-- ─── Catalog of repair stages (fixed, ordered) ───────────────────
CREATE TABLE IF NOT EXISTS repair_stage_catalog (
  id            SERIAL PRIMARY KEY,
  code          TEXT NOT NULL UNIQUE,
  label         TEXT NOT NULL,
  sort_order    INTEGER NOT NULL
);

INSERT INTO repair_stage_catalog (code, label, sort_order) VALUES
  ('etiqueta',                'Etiqueta',                              1),
  ('analisis_falla',          'Análisis de falla',                     2),
  ('saneado',                 'Saneado',                               3),
  ('laminacion',              'Laminación',                            4),
  ('sistema_vacio',           'Sistema de vacío',                      5),
  ('manta_termica',           'Manta térmica inicio postcurado',       6),
  ('resultado_laminacion',    'Resultado de laminación',               7),
  ('ajuste_post_laminado',    'Ajustado de superficie post laminado',  8),
  ('aplicacion_filler',       'Aplicación de filler',                  9),
  ('ajuste_post_filler',      'Ajustado de superficie post filler',   10),
  ('pintura_primera_mano',    'Aplicación de pintura primera mano',   11)
ON CONFLICT (code) DO NOTHING;

-- ─── Repair session: one per work order being repaired ───────────
CREATE TABLE IF NOT EXISTS repair (
  id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  work_order_id  UUID NOT NULL REFERENCES work_order(id) ON DELETE CASCADE,
  defect_id      UUID REFERENCES defect(id),
  turbine_id     UUID REFERENCES turbine(id),
  technician_id  UUID REFERENCES profiles(id),   -- who performs the repair
  status         TEXT NOT NULL DEFAULT 'in_progress', -- 'in_progress' | 'completed'
  current_stage  TEXT,                            -- code of the stage the tech is on
  started_at     TIMESTAMPTZ DEFAULT now(),
  completed_at   TIMESTAMPTZ,
  created_at     TIMESTAMPTZ DEFAULT now(),
  updated_at     TIMESTAMPTZ DEFAULT now(),
  UNIQUE (work_order_id)
);

-- ─── Per-stage record within a repair ────────────────────────────
CREATE TABLE IF NOT EXISTS repair_stage (
  id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  repair_id      UUID NOT NULL REFERENCES repair(id) ON DELETE CASCADE,
  stage_code     TEXT NOT NULL,       -- references repair_stage_catalog.code
  stage_label    TEXT NOT NULL,
  sort_order     INTEGER NOT NULL,
  note           TEXT,                -- optional technician note
  status         TEXT NOT NULL DEFAULT 'pending', -- 'pending' | 'in_progress' | 'done'
  started_at     TIMESTAMPTZ,
  completed_at   TIMESTAMPTZ,
  created_at     TIMESTAMPTZ DEFAULT now(),
  updated_at     TIMESTAMPTZ DEFAULT now(),
  UNIQUE (repair_id, stage_code)
);

-- ─── Photos captured per stage (unlimited per stage) ─────────────
CREATE TABLE IF NOT EXISTS repair_photo (
  id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  repair_id         UUID NOT NULL REFERENCES repair(id) ON DELETE CASCADE,
  repair_stage_id   UUID NOT NULL REFERENCES repair_stage(id) ON DELETE CASCADE,
  stage_code        TEXT NOT NULL,
  storage_path      TEXT NOT NULL,
  thumbnail_path    TEXT,
  filename          TEXT NOT NULL,
  capture_order     INTEGER NOT NULL DEFAULT 1, -- order within the stage
  captured_at       TIMESTAMPTZ,
  uploaded_at       TIMESTAMPTZ DEFAULT now(),
  metadata          JSONB,
  created_at        TIMESTAMPTZ DEFAULT now()
);

-- Indexes
CREATE INDEX IF NOT EXISTS idx_repair_work_order ON repair(work_order_id);
CREATE INDEX IF NOT EXISTS idx_repair_technician ON repair(technician_id);
CREATE INDEX IF NOT EXISTS idx_repair_stage_repair ON repair_stage(repair_id);
CREATE INDEX IF NOT EXISTS idx_repair_photo_stage ON repair_photo(repair_stage_id);
CREATE INDEX IF NOT EXISTS idx_repair_photo_repair ON repair_photo(repair_id);

-- updated_at triggers
CREATE OR REPLACE FUNCTION touch_updated_at()
RETURNS TRIGGER AS $$
BEGIN NEW.updated_at = now(); RETURN NEW; END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_repair_touch ON repair;
CREATE TRIGGER trg_repair_touch BEFORE UPDATE ON repair
  FOR EACH ROW EXECUTE FUNCTION touch_updated_at();

DROP TRIGGER IF EXISTS trg_repair_stage_touch ON repair_stage;
CREATE TRIGGER trg_repair_stage_touch BEFORE UPDATE ON repair_stage
  FOR EACH ROW EXECUTE FUNCTION touch_updated_at();

-- ═══════════════════════════════════════════════════════════════════
-- RLS
-- ═══════════════════════════════════════════════════════════════════
ALTER TABLE repair            ENABLE ROW LEVEL SECURITY;
ALTER TABLE repair_stage      ENABLE ROW LEVEL SECURITY;
ALTER TABLE repair_photo      ENABLE ROW LEVEL SECURITY;
ALTER TABLE repair_stage_catalog ENABLE ROW LEVEL SECURITY;

-- Catalog: read for all authenticated
CREATE POLICY "read repair stage catalog" ON repair_stage_catalog
  FOR SELECT TO authenticated USING (true);

-- Repairs: technicians/admins can read and manage
CREATE POLICY "techs read repairs" ON repair
  FOR SELECT TO authenticated USING (true);
CREATE POLICY "techs manage repairs" ON repair
  FOR ALL TO authenticated
  USING (get_user_role() = ANY (ARRAY['technician','inspector','admin','supervisor']))
  WITH CHECK (get_user_role() = ANY (ARRAY['technician','inspector','admin','supervisor']));

CREATE POLICY "techs read repair stages" ON repair_stage
  FOR SELECT TO authenticated USING (true);
CREATE POLICY "techs manage repair stages" ON repair_stage
  FOR ALL TO authenticated
  USING (get_user_role() = ANY (ARRAY['technician','inspector','admin','supervisor']))
  WITH CHECK (get_user_role() = ANY (ARRAY['technician','inspector','admin','supervisor']));

CREATE POLICY "techs read repair photos" ON repair_photo
  FOR SELECT TO authenticated USING (true);
CREATE POLICY "techs manage repair photos" ON repair_photo
  FOR ALL TO authenticated
  USING (get_user_role() = ANY (ARRAY['technician','inspector','admin','supervisor']))
  WITH CHECK (get_user_role() = ANY (ARRAY['technician','inspector','admin','supervisor']));

-- Storage policy for repair photos (reuse inspection-photos bucket under repairs/ prefix)
DO $$ BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_policies WHERE tablename = 'objects' AND schemaname = 'storage'
    AND policyname = 'Techs can upload repair photos'
  ) THEN
    CREATE POLICY "Techs can upload repair photos"
      ON storage.objects FOR INSERT TO authenticated
      WITH CHECK (bucket_id = 'inspection-photos');
  END IF;
END $$;
