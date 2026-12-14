package com.reverde.incident.security;

import com.reverde.incident.entity.FireIncident;
import com.reverde.incident.entity.IncidentStatus;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Who may do what with incidents:
 * - REPORTER: report fires, see and photograph their own reports, edit them while still REPORTED.
 * - OFFICER / ADMIN: everything (see all, verify, close, delete, damage assessments, re-analyse photos).
 * - Other microservices (no user headers): unchanged, full read access as before.
 */
@Component
public class IncidentAccess {

    public Caller caller() {
        return Caller.current();
    }

    public void requireReviewer(String action) {
        if (!caller().canReview()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only an officer can " + action + ".");
        }
    }

    public boolean isOwner(Caller caller, FireIncident incident) {
        return caller.userId() != null && Objects.equals(caller.userId(), incident.getReportedBy());
    }

    public FireIncident requireView(FireIncident incident) {
        Caller caller = caller();
        if (!caller.canReview() && !isOwner(caller, incident)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can only open the incidents you reported.");
        }
        return incident;
    }

    public FireIncident requireEdit(FireIncident incident) {
        Caller caller = caller();
        if (caller.canReview()) return incident;
        if (!isOwner(caller, incident)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can only edit the incidents you reported.");
        }
        if (incident.getStatus() != IncidentStatus.REPORTED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "This report was already " + incident.getStatus().name().toLowerCase() + " by an officer and can no longer be edited.");
        }
        return incident;
    }
}
