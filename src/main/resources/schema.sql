CREATE TABLE IF NOT EXISTS car_stream (
                                          car_id UUID PRIMARY KEY,
                                          last_arrival_order BIGINT NOT NULL DEFAULT 0 CHECK (last_arrival_order >= 0)
    );

CREATE TABLE IF NOT EXISTS telemetry_sample (
                                                car_id UUID NOT NULL REFERENCES car_stream (car_id),
    sample_id UUID NOT NULL,
    event_time_ms BIGINT NOT NULL CHECK (event_time_ms >= 0),
    speed_kph INTEGER NOT NULL CHECK (speed_kph >= 0),
    brake_percent INTEGER NOT NULL CHECK (brake_percent BETWEEN 0 AND 100),
    arrival_order BIGINT NOT NULL CHECK (arrival_order > 0),
    PRIMARY KEY (car_id, sample_id),
    UNIQUE (car_id, arrival_order)
    );

CREATE INDEX IF NOT EXISTS telemetry_sample_replay_idx
    ON telemetry_sample (car_id, event_time_ms, arrival_order);

CREATE TABLE IF NOT EXISTS pit_call (
                                        car_id UUID NOT NULL REFERENCES car_stream (car_id),
    call_id UUID NOT NULL,
    event_time_ms BIGINT NOT NULL CHECK (event_time_ms >= 0),
    arrival_cutoff BIGINT NOT NULL CHECK (arrival_cutoff >= 0),
    PRIMARY KEY (car_id, call_id)
    );