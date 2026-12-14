-- Safe, additive transition from the old forest_zone text columns.
-- Run once against fire_risk_db before starting the new application version.
-- Existing names are retained for historical rows; new application writes use forest_zone_id only.
ALTER TABLE IF EXISTS weather_records
    ADD COLUMN IF NOT EXISTS forest_zone_id BIGINT;

ALTER TABLE IF EXISTS risk_assessments
    ADD COLUMN IF NOT EXISTS forest_zone_id BIGINT;

DO $migration$
BEGIN
    IF to_regclass('weather_records') IS NOT NULL
       AND EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema = current_schema()
                     AND table_name = 'weather_records'
                     AND column_name = 'forest_zone') THEN
        ALTER TABLE weather_records ALTER COLUMN forest_zone DROP NOT NULL;
    END IF;

    IF to_regclass('risk_assessments') IS NOT NULL
       AND EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema = current_schema()
                     AND table_name = 'risk_assessments'
                     AND column_name = 'forest_zone') THEN
        ALTER TABLE risk_assessments ALTER COLUMN forest_zone DROP NOT NULL;
    END IF;

    IF to_regclass('risk_assessments') IS NOT NULL THEN
        EXECUTE 'CREATE INDEX IF NOT EXISTS idx_risk_assessments_zone_assessed ON risk_assessments (forest_zone_id, assessed_at DESC, id DESC)';
    END IF;
END
$migration$;
