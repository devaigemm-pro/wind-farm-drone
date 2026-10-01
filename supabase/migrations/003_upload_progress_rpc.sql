-- Migration: RPC function to get campaign upload progress
-- Returns photo count and analyzed count grouped by blade and face.
-- Used by droneUploadService.getUploadProgress(campaignId) in the web platform
-- and by the drone app to show progress per blade/face.

CREATE OR REPLACE FUNCTION get_campaign_upload_progress(campaign_id_param UUID)
RETURNS TABLE (
  blade_id UUID,
  blade_position INTEGER,
  face TEXT,
  photo_count BIGINT,
  analyzed_count BIGINT
)
LANGUAGE plpgsql
SECURITY DEFINER
AS $$
BEGIN
  RETURN QUERY
  SELECT
    ip.blade_id,
    b.position AS blade_position,
    ip.face,
    COUNT(*)::BIGINT AS photo_count,
    COUNT(*) FILTER (WHERE ip.analyzed = true)::BIGINT AS analyzed_count
  FROM inspection_photo ip
  JOIN blade b ON b.id = ip.blade_id
  WHERE ip.campaign_id = campaign_id_param
  GROUP BY ip.blade_id, b.position, ip.face
  ORDER BY b.position, ip.face;
END;
$$;

-- Grant execute to authenticated users
GRANT EXECUTE ON FUNCTION get_campaign_upload_progress(UUID) TO authenticated;

-- ═══════════════════════════════════════════════════════════════════
-- Additional utility: function to get total mission stats
-- ═══════════════════════════════════════════════════════════════════

CREATE OR REPLACE FUNCTION get_campaign_photo_stats(campaign_id_param UUID)
RETURNS TABLE (
  total_photos BIGINT,
  total_analyzed BIGINT,
  blades_with_photos BIGINT,
  faces_with_photos BIGINT,
  earliest_capture TIMESTAMPTZ,
  latest_capture TIMESTAMPTZ
)
LANGUAGE plpgsql
SECURITY DEFINER
AS $$
BEGIN
  RETURN QUERY
  SELECT
    COUNT(*)::BIGINT AS total_photos,
    COUNT(*) FILTER (WHERE ip.analyzed = true)::BIGINT AS total_analyzed,
    COUNT(DISTINCT ip.blade_id)::BIGINT AS blades_with_photos,
    COUNT(DISTINCT (ip.blade_id, ip.face))::BIGINT AS faces_with_photos,
    MIN(ip.captured_at) AS earliest_capture,
    MAX(ip.captured_at) AS latest_capture
  FROM inspection_photo ip
  WHERE ip.campaign_id = campaign_id_param;
END;
$$;

GRANT EXECUTE ON FUNCTION get_campaign_photo_stats(UUID) TO authenticated;
