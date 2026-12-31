package com.pm.analyticsservice.domain;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TraceEventRepository extends JpaRepository<TraceEvent, UUID> {

  List<TraceEvent> findByTraceIdOrderByCreatedAtAsc(UUID traceId);
}
