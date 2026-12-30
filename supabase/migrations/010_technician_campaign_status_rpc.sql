-- Migration: technician can advance cleaning / hoist-certification campaign status.
-- RLS on campaign only lets inspector/supervisor/admin UPDATE, so the app's PATCH from a
-- technician fails ("new row violates row-level security policy"). Instead of widening the
-- table policy, expose a narrow SECURITY DEFINER RPC: only these two campaign types, only
-- their own status values, only for technician/inspector/supervisor/admin.
CREATE OR REPLACE FUNCTION public.set_field_campaign_status(p_campaign_id uuid, p_status text)
RETURNS text
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_type text;
BEGIN
  IF auth.uid() IS NULL
     OR public.get_user_role() IS NULL
     OR public.get_user_role() NOT IN ('technician', 'inspector', 'supervisor', 'admin') THEN
    RAISE EXCEPTION 'not allowed' USING ERRCODE = '42501';
  END IF;

  SELECT type INTO v_type FROM public.campaign WHERE id = p_campaign_id;
  IF v_type IS NULL THEN
    RAISE EXCEPTION 'campaign not found' USING ERRCODE = 'P0002';
  END IF;

  IF NOT (
    (v_type = 'cleaning' AND p_status IN ('cleaning_in_progress', 'cleaning_done'))
    OR (v_type = 'hoist_certification' AND p_status IN ('hoist_in_progress', 'hoist_done'))
  ) THEN
    RAISE EXCEPTION 'status % not allowed for campaign type %', p_status, v_type USING ERRCODE = '22023';
  END IF;

  UPDATE public.campaign SET status = p_status WHERE id = p_campaign_id;
  RETURN p_status;
END;
$$;

REVOKE ALL ON FUNCTION public.set_field_campaign_status(uuid, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.set_field_campaign_status(uuid, text) TO authenticated;
