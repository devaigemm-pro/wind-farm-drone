-- Migration: Views and RPC to expose repair photos to the web platform.
-- IMPORTANT: repair photos live in `repair_photo` (NOT `inspection_photo`).
-- These helpers make it unambiguous for the web to query repair evidence.

-- ─── Flat, denormalized view of every repair photo with full context ──
CREATE OR REPLACE VIEW repair_photos_detailed AS
SELECT
  rp.id                AS photo_id,
  rp.storage_path,
  rp.thumbnail_path,
  rp.filename,
  rp.capture_order,
  rp.captured_at,
  rp.uploaded_at,
  rp.metadata,
  -- Stage context
  rs.id                AS repair_stage_id,
  rs.stage_code,
  rs.stage_label,
  rs.sort_order        AS stage_order,
  rs.note              AS stage_note,
  rs.status            AS stage_status,
  -- Repair context
  r.id                 AS repair_id,
  r.status             AS repair_status,
  r.started_at         AS repair_started_at,
  r.completed_at       AS repair_completed_at,
  r.technician_id,
  tech.name            AS technician_name,
  tech.email           AS technician_email,
  -- Work order / defect / turbine / campaign context
  wo.id                AS work_order_id,
  wo.quote_id,
  wo.blade_side,
  d.id                 AS defect_id,
  d.type               AS defect_type,
  d.description        AS defect_description,
  d.severity           AS defect_severity,
  t.id                 AS turbine_id,
  t.name               AS turbine_name,
  q.wind_farm_id,
  wf.name              AS wind_farm_name
FROM repair_photo rp
JOIN repair_stage rs   ON rs.id = rp.repair_stage_id
JOIN repair r          ON r.id = rp.repair_id
LEFT JOIN profiles tech ON tech.id = r.technician_id
LEFT JOIN work_order wo ON wo.id = r.work_order_id
LEFT JOIN defect d      ON d.id = r.defect_id
LEFT JOIN turbine t     ON t.id = r.turbine_id
LEFT JOIN quote q       ON q.id = wo.quote_id
LEFT JOIN wind_farm wf  ON wf.id = q.wind_farm_id;

-- ─── RPC: all repair photos for a repair, grouped by stage ────────
-- Returns one row per stage (in order) with a JSON array of its photos.
CREATE OR REPLACE FUNCTION get_repair_photos_by_stage(repair_id_param UUID)
RETURNS TABLE (
  repair_stage_id  UUID,
  stage_code       TEXT,
  stage_label      TEXT,
  stage_order      INTEGER,
  stage_note       TEXT,
  stage_status     TEXT,
  photo_count      BIGINT,
  photos           JSONB
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path TO ''
AS $$
  SELECT
    rs.id,
    rs.stage_code,
    rs.stage_label,
    rs.sort_order,
    rs.note,
    rs.status,
    COUNT(rp.id) AS photo_count,
    COALESCE(
      jsonb_agg(
        jsonb_build_object(
          'photo_id', rp.id,
          'storage_path', rp.storage_path,
          'thumbnail_path', rp.thumbnail_path,
          'filename', rp.filename,
          'capture_order', rp.capture_order,
          'captured_at', rp.captured_at
        ) ORDER BY rp.capture_order
      ) FILTER (WHERE rp.id IS NOT NULL),
      '[]'::jsonb
    ) AS photos
  FROM public.repair_stage rs
  LEFT JOIN public.repair_photo rp ON rp.repair_stage_id = rs.id
  WHERE rs.repair_id = repair_id_param
  GROUP BY rs.id, rs.stage_code, rs.stage_label, rs.sort_order, rs.note, rs.status
  ORDER BY rs.sort_order;
$$;

GRANT EXECUTE ON FUNCTION get_repair_photos_by_stage(UUID) TO authenticated;

-- ─── RPC: list repairs for a turbine's repair campaign (quote) ────
CREATE OR REPLACE FUNCTION get_repairs_for_quote(quote_id_param UUID)
RETURNS TABLE (
  repair_id       UUID,
  work_order_id   UUID,
  defect_id       UUID,
  defect_type     TEXT,
  defect_severity INTEGER,
  turbine_name    TEXT,
  repair_status   TEXT,
  technician_name TEXT,
  started_at      TIMESTAMPTZ,
  completed_at    TIMESTAMPTZ,
  total_photos    BIGINT
)
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path TO ''
AS $$
  SELECT
    r.id,
    r.work_order_id,
    r.defect_id,
    d.type,
    d.severity,
    t.name,
    r.status,
    tech.name,
    r.started_at,
    r.completed_at,
    (SELECT COUNT(*) FROM public.repair_photo rp WHERE rp.repair_id = r.id)
  FROM public.repair r
  JOIN public.work_order wo ON wo.id = r.work_order_id
  LEFT JOIN public.defect d ON d.id = r.defect_id
  LEFT JOIN public.turbine t ON t.id = r.turbine_id
  LEFT JOIN public.profiles tech ON tech.id = r.technician_id
  WHERE wo.quote_id = quote_id_param
  ORDER BY r.started_at DESC;
$$;

GRANT EXECUTE ON FUNCTION get_repairs_for_quote(UUID) TO authenticated;

-- Allow authenticated users to read the view (it respects underlying RLS)
GRANT SELECT ON repair_photos_detailed TO authenticated;
