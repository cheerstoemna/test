package com.reverde.incident.service;

import com.reverde.incident.entity.IncidentEvent;
import com.reverde.incident.entity.IncidentEventType;
import com.reverde.incident.repository.IncidentEventRepository;
import com.reverde.incident.security.Caller;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records who did what to an incident, and when. Called inside the same transaction as the change itself,
 * so a change that fails leaves no history line, and a saved change always has one.
 */
@Service
@Transactional
public class IncidentHistory {
    static final int MAX_DETAILS = 500;

    private final IncidentEventRepository events;

    public IncidentHistory(IncidentEventRepository events) {
        this.events = events;
    }

    public void record(Long incidentId, IncidentEventType type, String details) {
        Caller caller = Caller.current();
        String name = caller.role() == Caller.Role.SERVICE ? "Another ReVerde service" : caller.name();
        if (details != null && details.length() > MAX_DETAILS) details = details.substring(0, MAX_DETAILS - 1) + "…";
        events.save(new IncidentEvent(incidentId, type, Instant.now(), caller.userId(), name, caller.role().name(), details));
    }

    @Transactional(readOnly = true)
    public List<IncidentEvent> of(Long incidentId) {
        return events.findByIncidentIdOrderByOccurredAtAscIdAsc(incidentId);
    }

    /** The history belongs to the incident: deleted with it. */
    public void deleteFor(Long incidentId) {
        events.deleteByIncidentId(incidentId);
        events.flush();
    }
}
