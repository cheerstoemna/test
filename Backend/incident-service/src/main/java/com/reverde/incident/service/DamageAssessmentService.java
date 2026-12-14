package com.reverde.incident.service;

import com.reverde.incident.security.Caller;

import com.reverde.incident.dto.DamageAssessmentRequest;
import com.reverde.incident.entity.DamageAssessment;
import com.reverde.incident.entity.IncidentEventType;
import com.reverde.incident.repository.DamageAssessmentRepository;
import com.reverde.incident.repository.FireIncidentRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
@Transactional
public class DamageAssessmentService {

    private final DamageAssessmentRepository damageAssessmentRepository;
    private final FireIncidentRepository fireIncidentRepository;
    private final IncidentHistory history;

    public DamageAssessmentService(
            DamageAssessmentRepository damageAssessmentRepository,
            FireIncidentRepository fireIncidentRepository,
            IncidentHistory history) {

        this.history = history;
        this.damageAssessmentRepository = damageAssessmentRepository;
        this.fireIncidentRepository = fireIncidentRepository;
    }

    // CREATE
    public DamageAssessment createAssessment(
            DamageAssessmentRequest request) {

        validateIncident(request.incidentId());

        DamageAssessment assessment = new DamageAssessment(
                request.incidentId(),
                request.burnedAreaHa(),
                request.severity(),
                request.notes()
        );

        DamageAssessment saved = damageAssessmentRepository.save(assessment);
        history.record(saved.getIncidentId(), IncidentEventType.ASSESSMENT_ADDED, describe(saved));
        return saved;
    }

    private static String describe(DamageAssessment a) {
        return "Assessment #" + a.getId() + ": " + a.getBurnedAreaHa() + " ha burned, severity " + a.getSeverity();
    }

    // READ ALL
    @Transactional(readOnly = true)
    public List<DamageAssessment> getAllAssessments() {

        Caller caller = Caller.current();
        if (caller.isReporter()) { // only the assessments of their own reports
            java.util.Set<Long> own = fireIncidentRepository.findAll().stream()
                    .filter(incident -> caller.userId().equals(incident.getReportedBy()))
                    .map(com.reverde.incident.entity.FireIncident::getId)
                    .collect(java.util.stream.Collectors.toSet());
            return damageAssessmentRepository.findAll().stream().filter(a -> own.contains(a.getIncidentId())).toList();
        }
        return damageAssessmentRepository.findAll();
    }

    // READ BY ID
    @Transactional(readOnly = true)
    public DamageAssessment getAssessmentById(Long id) {

        return damageAssessmentRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Damage assessment not found with ID: " + id
                ));
    }

    // READ BY INCIDENT ID
    @Transactional(readOnly = true)
    public List<DamageAssessment> getAssessmentsByIncidentId(
            Long incidentId) {

        validateIncident(incidentId);

        return damageAssessmentRepository.findByIncidentId(incidentId);
    }

    // UPDATE
    public DamageAssessment updateAssessment(
            Long id, DamageAssessmentRequest request) {

        DamageAssessment assessment = getAssessmentById(id);

        validateIncident(request.incidentId());
        Long previousIncident = assessment.getIncidentId();

        assessment.setIncidentId(request.incidentId());
        assessment.setBurnedAreaHa(request.burnedAreaHa());
        assessment.setSeverity(request.severity());
        assessment.setNotes(request.notes());

        DamageAssessment saved = damageAssessmentRepository.save(assessment);
        history.record(saved.getIncidentId(), IncidentEventType.ASSESSMENT_EDITED, describe(saved));
        if (!previousIncident.equals(saved.getIncidentId())) {
            history.record(previousIncident, IncidentEventType.ASSESSMENT_DELETED,
                    "Assessment #" + saved.getId() + " moved to incident #" + saved.getIncidentId());
        }
        return saved;
    }

    // DELETE
    public void deleteAssessment(Long id) {

        DamageAssessment assessment = getAssessmentById(id);

        damageAssessmentRepository.delete(assessment);
        history.record(assessment.getIncidentId(), IncidentEventType.ASSESSMENT_DELETED, describe(assessment));
    }

    // VALIDATE INCIDENT
    private void validateIncident(Long incidentId) {

        if (!fireIncidentRepository.existsById(incidentId)) {

            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Fire incident not found with ID: " + incidentId
            );
        }
    }
}