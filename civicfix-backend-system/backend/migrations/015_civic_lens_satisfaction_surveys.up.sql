CREATE TABLE IF NOT EXISTS locality_satisfaction_surveys (
  id BIGSERIAL PRIMARY KEY,
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  latitude NUMERIC(10,7) NOT NULL CHECK (latitude BETWEEN -90 AND 90),
  longitude NUMERIC(10,7) NOT NULL CHECK (longitude BETWEEN -180 AND 180),
  service_rating SMALLINT NOT NULL CHECK (service_rating BETWEEN 1 AND 5),
  response_rating SMALLINT CHECK (response_rating BETWEEN 1 AND 5),
  work_quality_rating SMALLINT CHECK (work_quality_rating BETWEEN 1 AND 5),
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE (user_id, latitude, longitude)
);
CREATE INDEX IF NOT EXISTS idx_locality_surveys_geo ON locality_satisfaction_surveys (latitude, longitude, created_at DESC);
