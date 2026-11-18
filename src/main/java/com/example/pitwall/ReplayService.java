package com.example.pitwall;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ReplayService {

    private final JdbcClient jdbc;

    public ReplayService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public WriteResult<Sample> putSample(UUID carId, UUID sampleId, SampleInput input) {
        lockCar(carId);

        Optional<Sample> existing = jdbc.sql("""
                SELECT sample_id, event_time_ms, speed_kph, brake_percent, arrival_order
                FROM telemetry_sample
                WHERE car_id = :carId AND sample_id = :sampleId
                """)
                .param("carId", carId)
                .param("sampleId", sampleId)
                .query(ReplayService::mapSample)
                .optional();

        if (existing.isPresent()) {
            Sample sample = existing.get();
            if (sample.eventTimeMs() != input.eventTimeMs()
                    || sample.speedKph() != input.speedKph()
                    || sample.brakePercent() != input.brakePercent()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Sample ID already exists with different telemetry.");
            }
            return new WriteResult<>(sample, false);
        }

        long arrivalOrder = jdbc.sql("""
                UPDATE car_stream
                SET last_arrival_order = last_arrival_order + 1
                WHERE car_id = :carId
                RETURNING last_arrival_order
                """)
                .param("carId", carId)
                .query(Long.class)
                .single();

        jdbc.sql("""
                INSERT INTO telemetry_sample
                    (car_id, sample_id, event_time_ms, speed_kph, brake_percent, arrival_order)
                VALUES (:carId, :sampleId, :eventTimeMs, :speedKph, :brakePercent, :arrivalOrder)
                """)
                .param("carId", carId)
                .param("sampleId", sampleId)
                .param("eventTimeMs", input.eventTimeMs())
                .param("speedKph", input.speedKph())
                .param("brakePercent", input.brakePercent())
                .param("arrivalOrder", arrivalOrder)
                .update();

        Sample sample = new Sample(sampleId, input.eventTimeMs(), input.speedKph(),
                input.brakePercent(), arrivalOrder);
        return new WriteResult<>(sample, true);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public WriteResult<PitCall> putPitCall(UUID carId, UUID callId, PitCallInput input) {
        long arrivalCutoff = lockCar(carId);
        Optional<PitCall> existing = findPitCall(carId, callId);

        if (existing.isPresent()) {
            PitCall call = existing.get();
            if (call.eventTimeMs() != input.eventTimeMs()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Pit call ID already exists with a different event time.");
            }
            return new WriteResult<>(call, false);
        }

        jdbc.sql("""
                INSERT INTO pit_call (car_id, call_id, event_time_ms, arrival_cutoff)
                VALUES (:carId, :callId, :eventTimeMs, :arrivalCutoff)
                """)
                .param("carId", carId)
                .param("callId", callId)
                .param("eventTimeMs", input.eventTimeMs())
                .param("arrivalCutoff", arrivalCutoff)
                .update();

        return new WriteResult<>(new PitCall(callId, input.eventTimeMs(), arrivalCutoff), true);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Replay replay(UUID carId, UUID callId) {
        PitCall call = findPitCall(carId, callId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Pit call was not found for this car."));

        List<Sample> completed = jdbc.sql("""
                SELECT sample_id, event_time_ms, speed_kph, brake_percent, arrival_order
                FROM telemetry_sample
                WHERE car_id = :carId AND event_time_ms <= :eventTimeMs
                ORDER BY event_time_ms, arrival_order
                """)
                .param("carId", carId)
                .param("eventTimeMs", call.eventTimeMs())
                .query(ReplayService::mapSample)
                .list();

        List<Sample> asKnown = completed.stream()
                .filter(sample -> sample.arrivalOrder() <= call.arrivalCutoff())
                .toList();

        return new Replay(call, telemetryView(asKnown), telemetryView(completed));
    }

    private long lockCar(UUID carId) {
        jdbc.sql("""
                INSERT INTO car_stream (car_id)
                VALUES (:carId)
                ON CONFLICT (car_id) DO NOTHING
                """)
                .param("carId", carId)
                .update();

        return jdbc.sql("""
                SELECT last_arrival_order
                FROM car_stream
                WHERE car_id = :carId
                FOR UPDATE
                """)
                .param("carId", carId)
                .query(Long.class)
                .single();
    }

    private Optional<PitCall> findPitCall(UUID carId, UUID callId) {
        return jdbc.sql("""
                SELECT call_id, event_time_ms, arrival_cutoff
                FROM pit_call
                WHERE car_id = :carId AND call_id = :callId
                """)
                .param("carId", carId)
                .param("callId", callId)
                .query((rs, rowNum) -> new PitCall(
                        rs.getObject("call_id", UUID.class),
                        rs.getLong("event_time_ms"),
                        rs.getLong("arrival_cutoff")))
                .optional();
    }

    private static Sample mapSample(ResultSet rs, int rowNum) throws SQLException {
        return new Sample(
                rs.getObject("sample_id", UUID.class),
                rs.getLong("event_time_ms"),
                rs.getInt("speed_kph"),
                rs.getInt("brake_percent"),
                rs.getLong("arrival_order"));
    }

    private static TelemetryView telemetryView(List<Sample> samples) {
        Integer peak = samples.stream()
                .map(Sample::brakePercent)
                .max(Integer::compareTo)
                .orElse(null);
        return new TelemetryView(List.copyOf(samples), peak);
    }

    public record SampleInput(
            @NotNull @PositiveOrZero Long eventTimeMs,
            @NotNull @PositiveOrZero Integer speedKph,
            @NotNull @PositiveOrZero @Max(100) Integer brakePercent) {
    }

    public record PitCallInput(@NotNull @PositiveOrZero Long eventTimeMs) {
    }

    public record Sample(
            UUID sampleId,
            long eventTimeMs,
            int speedKph,
            int brakePercent,
            long arrivalOrder) {
    }

    public record PitCall(UUID callId, long eventTimeMs, long arrivalCutoff) {
    }

    public record TelemetryView(List<Sample> samples, Integer peakBrakePercent) {
    }

    public record Replay(PitCall pitCall, TelemetryView asKnown, TelemetryView completed) {
    }

    public record WriteResult<T>(T value, boolean created) {
    }
}