package com.example.pitwall;

import java.net.URI;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.pitwall.ReplayService.PitCall;
import com.example.pitwall.ReplayService.PitCallInput;
import com.example.pitwall.ReplayService.Replay;
import com.example.pitwall.ReplayService.Sample;
import com.example.pitwall.ReplayService.SampleInput;
import com.example.pitwall.ReplayService.WriteResult;

@RestController
@RequestMapping("/api/cars/{carId}")
public class ReplayController {

    private final ReplayService service;

    public ReplayController(ReplayService service) {
        this.service = service;
    }

    @PutMapping("/telemetry/{sampleId}")
    public ResponseEntity<Sample> putSample(
            @PathVariable UUID carId,
            @PathVariable UUID sampleId,
            @Valid @RequestBody SampleInput input) {
        WriteResult<Sample> result = service.putSample(carId, sampleId, input);
        URI location = URI.create("/api/cars/" + carId + "/telemetry/" + sampleId);
        return writeResponse(result, location);
    }

    @PutMapping("/pit-calls/{callId}")
    public ResponseEntity<PitCall> putPitCall(
            @PathVariable UUID carId,
            @PathVariable UUID callId,
            @Valid @RequestBody PitCallInput input) {
        WriteResult<PitCall> result = service.putPitCall(carId, callId, input);
        URI replayLocation = URI.create("/api/cars/" + carId + "/pit-calls/" + callId + "/replay");
        return writeResponse(result, replayLocation);
    }

    @GetMapping("/pit-calls/{callId}/replay")
    public Replay replay(@PathVariable UUID carId, @PathVariable UUID callId) {
        return service.replay(carId, callId);
    }

    private static <T> ResponseEntity<T> writeResponse(WriteResult<T> result, URI location) {
        if (result.created()) {
            return ResponseEntity.created(location).body(result.value());
        }
        return ResponseEntity.ok(result.value());
    }
}