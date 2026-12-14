package com.reverde.incident.repository;

import com.reverde.incident.entity.IncidentEvent;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IncidentEventRepository extends JpaRepository<IncidentEvent, Long> {
    List<IncidentEvent> findByIncidentIdOrderByOccurredAtAscIdAsc(Long incidentId);

    void deleteByIncidentId(Long incidentId);
}
