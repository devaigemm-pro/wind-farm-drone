-- Migration: RLS policies for inspection_photo table
-- Ensures the drone app (authenticated as inspector/admin) can INSERT photos
-- while maintaining data isolation per campaign ownership.

-- Enable RLS if not already enabled
ALTER TABLE inspection_photo ENABLE ROW LEVEL SECURITY;

-- ═══════════════════════════════════════════════════════════════════
-- SELECT: Inspectors/admins can read photos from campaigns they own or are assigned to
-- ═══════════════════════════════════════════════════════════════════

CREATE POLICY "Users can read photos from their campaigns"
  ON inspection_photo
  FOR SELECT
  TO authenticated
  USING (
    EXISTS (
      SELECT 1 FROM campaign c
      WHERE c.id = inspection_photo.campaign_id
      AND (
        c.created_by = auth.uid()
        OR EXISTS (
          SELECT 1 FROM inspection i
          WHERE i.campaign_id = c.id
          AND i.inspector_id = auth.uid()
        )
      )
    )
  );

-- ═══════════════════════════════════════════════════════════════════
-- INSERT: Inspectors and admins can insert photos into their campaigns
-- This is the critical policy for the drone app upload flow.
-- ═══════════════════════════════════════════════════════════════════

CREATE POLICY "Inspectors can insert photos into their campaigns"
  ON inspection_photo
  FOR INSERT
  TO authenticated
  WITH CHECK (
    -- User must be inspector or admin
    EXISTS (
      SELECT 1 FROM profiles p
      WHERE p.id = auth.uid()
      AND p.role IN ('inspector', 'admin')
    )
    AND
    -- User must own the campaign or be assigned as inspector
    EXISTS (
      SELECT 1 FROM campaign c
      WHERE c.id = inspection_photo.campaign_id
      AND (
        c.created_by = auth.uid()
        OR EXISTS (
          SELECT 1 FROM inspection i
          WHERE i.campaign_id = c.id
          AND i.inspector_id = auth.uid()
        )
      )
    )
  );

-- ═══════════════════════════════════════════════════════════════════
-- UPDATE: Users can update their own photos (e.g., mark as analyzed)
-- ═══════════════════════════════════════════════════════════════════

CREATE POLICY "Users can update photos in their campaigns"
  ON inspection_photo
  FOR UPDATE
  TO authenticated
  USING (
    EXISTS (
      SELECT 1 FROM campaign c
      WHERE c.id = inspection_photo.campaign_id
      AND (
        c.created_by = auth.uid()
        OR EXISTS (
          SELECT 1 FROM inspection i
          WHERE i.campaign_id = c.id
          AND i.inspector_id = auth.uid()
        )
      )
    )
  )
  WITH CHECK (
    EXISTS (
      SELECT 1 FROM campaign c
      WHERE c.id = inspection_photo.campaign_id
      AND (
        c.created_by = auth.uid()
        OR EXISTS (
          SELECT 1 FROM inspection i
          WHERE i.campaign_id = c.id
          AND i.inspector_id = auth.uid()
        )
      )
    )
  );

-- ═══════════════════════════════════════════════════════════════════
-- DELETE: Only admins can delete photos
-- ═══════════════════════════════════════════════════════════════════

CREATE POLICY "Only admins can delete photos"
  ON inspection_photo
  FOR DELETE
  TO authenticated
  USING (
    EXISTS (
      SELECT 1 FROM profiles p
      WHERE p.id = auth.uid()
      AND p.role = 'admin'
    )
  );

-- ═══════════════════════════════════════════════════════════════════
-- Storage bucket policy: inspection-photos
-- Ensure the bucket allows uploads from authenticated users
-- ═══════════════════════════════════════════════════════════════════

-- Insert storage policy for uploading photos
INSERT INTO storage.policies (name, bucket_id, operation, definition)
VALUES (
  'Inspectors can upload inspection photos',
  'inspection-photos',
  'INSERT',
  '(auth.role() = ''authenticated'' AND EXISTS (SELECT 1 FROM profiles p WHERE p.id = auth.uid() AND p.role IN (''inspector'', ''admin'')))'
)
ON CONFLICT DO NOTHING;

-- Select storage policy for reading photos
INSERT INTO storage.policies (name, bucket_id, operation, definition)
VALUES (
  'Authenticated users can read inspection photos',
  'inspection-photos',
  'SELECT',
  '(auth.role() = ''authenticated'')'
)
ON CONFLICT DO NOTHING;
