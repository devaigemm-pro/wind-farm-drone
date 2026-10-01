-- Migration: defect.defect_identifier
-- New column loaded from the defect sheet (web side). Used, together with the defect
-- type and defect_number, to compose the visible defect name: "{type} {number} {identifier}".

ALTER TABLE defect ADD COLUMN IF NOT EXISTS defect_identifier TEXT;

COMMENT ON COLUMN defect.defect_identifier IS 'Identifier loaded from the defect sheet; part of the composed defect name.';
