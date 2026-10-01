-- Migration: Create turbine_model_flight_config table
-- This table stores flight parameters per turbine model for the drone app.
-- The drone app reads this to generate optimized waypoint missions.

CREATE TABLE IF NOT EXISTS turbine_model_flight_config (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  model_name TEXT NOT NULL UNIQUE,
  hub_height_m NUMERIC NOT NULL,
  rotor_diameter_m NUMERIC NOT NULL,
  blade_length_m NUMERIC NOT NULL,
  capture_distance_m NUMERIC DEFAULT 4,
  overlap_percent NUMERIC DEFAULT 75,
  photos_per_face INTEGER DEFAULT 20,
  preferred_camera TEXT DEFAULT 'tele_70mm',
  flight_speed_ms NUMERIC DEFAULT 2,
  gimbal_pitch_le NUMERIC DEFAULT -90,
  gimbal_pitch_te NUMERIC DEFAULT -90,
  gimbal_pitch_ss NUMERIC DEFAULT 0,
  gimbal_pitch_ps NUMERIC DEFAULT 0,
  notes TEXT,
  created_at TIMESTAMPTZ DEFAULT now(),
  updated_at TIMESTAMPTZ DEFAULT now()
);

-- Index for quick lookups by model name
CREATE INDEX IF NOT EXISTS idx_flight_config_model_name ON turbine_model_flight_config(model_name);

-- Enable RLS
ALTER TABLE turbine_model_flight_config ENABLE ROW LEVEL SECURITY;

-- All authenticated users can read flight configs
CREATE POLICY "Authenticated users can read flight configs"
  ON turbine_model_flight_config
  FOR SELECT
  TO authenticated
  USING (true);

-- Only admins can modify flight configs
CREATE POLICY "Admins can manage flight configs"
  ON turbine_model_flight_config
  FOR ALL
  TO authenticated
  USING (
    EXISTS (
      SELECT 1 FROM profiles
      WHERE profiles.id = auth.uid()
      AND profiles.role = 'admin'
    )
  );

-- Trigger to update updated_at on changes
CREATE OR REPLACE FUNCTION update_flight_config_updated_at()
RETURNS TRIGGER AS $$
BEGIN
  NEW.updated_at = now();
  RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trigger_update_flight_config_timestamp
  BEFORE UPDATE ON turbine_model_flight_config
  FOR EACH ROW
  EXECUTE FUNCTION update_flight_config_updated_at();

-- ═══════════════════════════════════════════════════════════════════
-- SEED DATA: Common wind turbine models
-- ═══════════════════════════════════════════════════════════════════

INSERT INTO turbine_model_flight_config (model_name, hub_height_m, rotor_diameter_m, blade_length_m, capture_distance_m, overlap_percent, photos_per_face, preferred_camera, flight_speed_ms, gimbal_pitch_le, gimbal_pitch_te, gimbal_pitch_ss, gimbal_pitch_ps, notes)
VALUES
  -- Vestas
  ('Vestas V90-2.0', 80, 90, 44, 4, 75, 20, 'tele_70mm', 2, -90, -90, 0, 0, 'Vestas 2MW platform. Very common in older wind farms.'),
  ('Vestas V110-2.0', 80, 110, 54, 4, 75, 24, 'tele_70mm', 2, -90, -90, 0, 0, 'Vestas 2MW with longer blades for low wind sites.'),
  ('Vestas V117-4.2', 92, 117, 57, 4.5, 75, 25, 'tele_70mm', 2, -90, -90, 0, 0, 'Vestas 4MW class. Medium hub height.'),
  ('Vestas V136-4.2', 112, 136, 67, 5, 80, 30, 'tele_70mm', 1.5, -90, -90, 0, 0, 'Vestas 4MW with large rotor. Longer blades need more photos.'),
  ('Vestas V150-4.2', 105, 150, 74, 5, 80, 33, 'tele_70mm', 1.5, -90, -90, 0, 0, 'Vestas largest 4MW rotor. Extra capture distance recommended.'),
  ('Vestas V162-6.2', 119, 162, 80, 5, 80, 36, 'tele_70mm', 1.5, -90, -90, 0, 0, 'Vestas 6MW EnVentus platform.'),

  -- Siemens Gamesa
  ('SG 2.6-114', 80, 114, 56, 4, 75, 25, 'tele_70mm', 2, -90, -90, 0, 0, 'Siemens Gamesa 2.6MW.'),
  ('SG 3.4-132', 84, 132, 65, 4.5, 75, 29, 'tele_70mm', 2, -90, -90, 0, 0, 'Siemens Gamesa 3.4MW. Common in recent installations.'),
  ('SG 4.5-145', 90, 145, 71, 5, 80, 32, 'tele_70mm', 1.5, -90, -90, 0, 0, 'Siemens Gamesa 4.5MW onshore.'),
  ('SG 5.8-155', 100, 155, 76, 5, 80, 34, 'tele_70mm', 1.5, -90, -90, 0, 0, 'Siemens Gamesa 5.8MW for high-wind sites.'),
  ('SG 6.6-170', 115, 170, 84, 5, 80, 38, 'tele_70mm', 1.5, -90, -90, 0, 0, 'Siemens Gamesa largest onshore platform.'),

  -- GE
  ('GE 1.5sle', 65, 77, 37, 3.5, 70, 16, 'tele_70mm', 2, -90, -90, 0, 0, 'GE 1.5MW legacy turbine. Short blades.'),
  ('GE 2.5-120', 85, 120, 59, 4, 75, 26, 'tele_70mm', 2, -90, -90, 0, 0, 'GE 2.5MW Brilliant series.'),
  ('GE 2.75-120', 85, 120, 59, 4, 75, 26, 'tele_70mm', 2, -90, -90, 0, 0, 'GE 2.75MW platform.'),
  ('GE 5.3-158', 101, 158, 78, 5, 80, 35, 'tele_70mm', 1.5, -90, -90, 0, 0, 'GE Cypress platform 5.3MW.'),

  -- Nordex
  ('Nordex N100-2.5', 75, 100, 49, 4, 75, 22, 'tele_70mm', 2, -90, -90, 0, 0, 'Nordex 2.5MW.'),
  ('Nordex N131-3.9', 84, 131, 64.5, 4.5, 75, 29, 'tele_70mm', 2, -90, -90, 0, 0, 'Nordex Delta4000 series.'),
  ('Nordex N149-5.X', 105, 149, 73.5, 5, 80, 33, 'tele_70mm', 1.5, -90, -90, 0, 0, 'Nordex Delta4000 5MW class.'),
  ('Nordex N163-5.X', 118, 163, 80, 5, 80, 36, 'tele_70mm', 1.5, -90, -90, 0, 0, 'Nordex largest onshore.'),

  -- Goldwind
  ('Goldwind GW136-4.8', 100, 136, 67, 4.5, 75, 30, 'tele_70mm', 2, -90, -90, 0, 0, 'Goldwind PMDD 4.8MW.'),
  ('Goldwind GW155-6.7', 110, 155, 76, 5, 80, 34, 'tele_70mm', 1.5, -90, -90, 0, 0, 'Goldwind 6.7MW platform.'),

  -- Enercon
  ('Enercon E-82 E2', 78, 82, 40, 3.5, 70, 18, 'tele_70mm', 2, -90, -90, 0, 0, 'Enercon 2MW direct-drive. Distinctive shape.'),
  ('Enercon E-126 EP4', 135, 127, 62, 4.5, 75, 28, 'tele_70mm', 2, -90, -90, 0, 0, 'Enercon 4.2MW. Very tall hub height.'),
  ('Enercon E-160 EP5', 120, 160, 79, 5, 80, 35, 'tele_70mm', 1.5, -90, -90, 0, 0, 'Enercon 5MW latest platform.')

ON CONFLICT (model_name) DO NOTHING;
