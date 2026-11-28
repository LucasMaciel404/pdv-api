ALTER TABLE migration_probe ADD COLUMN created_at TIMESTAMP NOT NULL DEFAULT now();
