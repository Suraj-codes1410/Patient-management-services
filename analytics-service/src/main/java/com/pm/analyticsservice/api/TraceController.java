package com.pm.analyticsservice.api;

import com.pm.analyticsservice.domain.TraceEventRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/traces")
public class TraceController {

  private final TraceEventRepository traceEventRepository;

  public record TraceHopResponse(
      UUID jobId,
      UUID patientId,
      String service,
      String hop,
      String status,
      long durationMs,
      Instant createdAt) {
  }

  public TraceController(TraceEventRepository traceEventRepository) {
    this.traceEventRepository = traceEventRepository;
  }

  @GetMapping("/{correlationId}")
  public List<TraceHopResponse> getTrace(@PathVariable UUID correlationId) {
    return traceEventRepository.findByTraceIdOrderByCreatedAtAsc(correlationId)
        .stream()
        .map(event -> new TraceHopResponse(
            event.getJobId(),
            event.getPatientId(),
            event.getService(),
            event.getHop(),
            event.getStatus(),
            event.getDurationMs(),
            event.getCreatedAt()))
        .toList();
  }
}
