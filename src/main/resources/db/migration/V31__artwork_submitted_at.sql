ALTER TABLE artworks ADD COLUMN submitted_at DATETIME(6) NULL;

UPDATE artworks SET submitted_at = created_at WHERE exhibition_id IS NOT NULL;
