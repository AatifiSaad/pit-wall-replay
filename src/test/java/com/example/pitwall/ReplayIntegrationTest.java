package com.example.pitwall;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ReplayIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private MockMvc mvc;

    @Test
    void delayedBrakingChangesCompletedReplayAndPreservesSavedView() throws Exception {
        UUID carId = UUID.randomUUID();
        UUID callId = UUID.randomUUID();

        putSample(carId, UUID.randomUUID(), 1000, 288, 0)
                .andExpect(status().isCreated());
        putSample(carId, UUID.randomUUID(), 3000, 164, 35)
                .andExpect(status().isCreated());
        putSample(carId, UUID.randomUUID(), 4000, 140, 100)
                .andExpect(status().isCreated());

        putCall(carId, callId, 3500)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.arrivalCutoff").value(3));

        readReplay(carId, callId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asKnown.samples[*].eventTimeMs", contains(1000, 3000)))
                .andExpect(jsonPath("$.completed.samples[*].eventTimeMs", contains(1000, 3000)))
                .andExpect(jsonPath("$.completed.peakBrakePercent").value(35));

        putSample(carId, UUID.randomUUID(), 2000, 232, 95)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.arrivalOrder").value(4));

        putCall(carId, callId, 3500)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.arrivalCutoff").value(3));
        putCall(carId, callId, 3600)
                .andExpect(status().isConflict());

        readReplay(carId, callId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pitCall.eventTimeMs").value(3500))
                .andExpect(jsonPath("$.asKnown.samples[*].eventTimeMs", contains(1000, 3000)))
                .andExpect(jsonPath("$.asKnown.peakBrakePercent").value(35))
                .andExpect(jsonPath("$.completed.samples[*].eventTimeMs", contains(1000, 2000, 3000)))
                .andExpect(jsonPath("$.completed.samples[*].arrivalOrder", contains(1, 4, 2)))
                .andExpect(jsonPath("$.completed.peakBrakePercent").value(95));
    }

    @Test
    void retriesPreserveSampleAndArrivalOrderAndRejectChangesToAnyField() throws Exception {
        UUID carId = UUID.randomUUID();
        UUID sampleId = UUID.randomUUID();
        UUID callId = UUID.randomUUID();

        putSample(carId, sampleId, 1000, 200, 40)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.arrivalOrder").value(1));
        putSample(carId, sampleId, 1000, 200, 40)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.arrivalOrder").value(1));

        putSample(carId, sampleId, 1001, 200, 40).andExpect(status().isConflict());
        putSample(carId, sampleId, 1000, 201, 40).andExpect(status().isConflict());
        putSample(carId, sampleId, 1000, 200, 41).andExpect(status().isConflict());

        putSample(carId, UUID.randomUUID(), 1000, 198, 10)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.arrivalOrder").value(2));

        putCall(carId, callId, 1000)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.arrivalCutoff").value(2));

        readReplay(carId, callId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asKnown.samples", hasSize(2)))
                .andExpect(jsonPath("$.asKnown.samples[*].arrivalOrder", contains(1, 2)))
                .andExpect(jsonPath("$.asKnown.samples[0].sampleId").value(sampleId.toString()))
                .andExpect(jsonPath("$.asKnown.samples[0].eventTimeMs").value(1000))
                .andExpect(jsonPath("$.asKnown.samples[0].speedKph").value(200))
                .andExpect(jsonPath("$.asKnown.samples[0].brakePercent").value(40));
    }

    @Test
    void replayHandlesEmptySnapshotAndKeepsCarsIsolated() throws Exception {
        UUID carId = UUID.randomUUID();
        UUID otherCarId = UUID.randomUUID();
        UUID callId = UUID.randomUUID();
        UUID sampleId = UUID.randomUUID();

        readReplay(carId, callId).andExpect(status().isNotFound());
        putCall(carId, callId, 500)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.arrivalCutoff").value(0));

        putSample(otherCarId, sampleId, 500, 100, 100)
                .andExpect(status().isCreated());
        putSample(carId, sampleId, 500, 150, 20)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.arrivalOrder").value(1));

        readReplay(otherCarId, callId).andExpect(status().isNotFound());
        readReplay(carId, callId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asKnown.samples", hasSize(0)))
                .andExpect(jsonPath("$.asKnown.peakBrakePercent", nullValue()))
                .andExpect(jsonPath("$.completed.samples", hasSize(1)))
                .andExpect(jsonPath("$.completed.peakBrakePercent").value(20));
    }

    @Test
    void rejectsInvalidTelemetryAndMissingPitCallEventTime() throws Exception {
        UUID carId = UUID.randomUUID();
        UUID sampleId = UUID.randomUUID();

        putSample(carId, sampleId, -1, 200, 50).andExpect(status().isBadRequest());
        putSample(carId, sampleId, 1000, -1, 50).andExpect(status().isBadRequest());
        putSample(carId, sampleId, 1000, 200, 101).andExpect(status().isBadRequest());

        mvc.perform(put("/api/cars/{carId}/pit-calls/{callId}", carId, UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        putSample(carId, sampleId, 1000, 200, 50)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.arrivalOrder").value(1));
    }

    private ResultActions putSample(
            UUID carId, UUID sampleId, long eventTimeMs, int speedKph, int brakePercent)
            throws Exception {
        return mvc.perform(put("/api/cars/{carId}/telemetry/{sampleId}", carId, sampleId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"eventTimeMs":%d,"speedKph":%d,"brakePercent":%d}
                        """.formatted(eventTimeMs, speedKph, brakePercent)));
    }

    private ResultActions putCall(UUID carId, UUID callId, long eventTimeMs) throws Exception {
        return mvc.perform(put("/api/cars/{carId}/pit-calls/{callId}", carId, callId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"eventTimeMs":%d}
                        """.formatted(eventTimeMs)));
    }

    private ResultActions readReplay(UUID carId, UUID callId) throws Exception {
        return mvc.perform(get("/api/cars/{carId}/pit-calls/{callId}/replay", carId, callId));
    }
}