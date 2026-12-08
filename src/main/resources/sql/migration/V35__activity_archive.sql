-- Non-destructive activity archive. Apply manually after V34.
USE ainexus;
ALTER TABLE activity ADD COLUMN archived_at DATETIME NULL;
