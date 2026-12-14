package com.reverde.incident.service;

import com.reverde.incident.security.Caller;

import com.reverde.incident.dto.FireIncidentRequest;
import com.reverde.incident.entity.FireIncident;
import com.reverde.incident.entity.IncidentPhoto;
import com.reverde.incident.entity.IncidentStatus;
import com.reverde.incident.entity.IncidentEventType;
import com.reverde.incident.repository.FireIncidentRepository;
import com.reverde.incident.repository.DamageAssessmentRepository;
import com.reverde.incident.repository.IncidentPhotoRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import java.util.List;

@Service
@Transactional
public class FireIncidentService {

    private final FireIncidentRepository fireIncidentRepository;
    private final DamageAssessmentRepository damageAssessmentRepository;
    private final ForestZoneLookup forestZones;
    private final IncidentPhotoRepository photoRepository;
    private final PhotoStorage photoStorage;
    private final IncidentHistory history;
    private final FireRiskLookup fireRisk;

    public FireIncidentService(
            FireIncidentRepository fireIncidentRepository,
            DamageAssessmentRepository damageAssessmentRepository,
            ForestZoneLookup forestZones,
            IncidentPhotoRepository photoRepository,
            PhotoStorage photoStorage,
            IncidentHistory history,
            FireRiskLookup fireRisk) {

        this.fireIncidentRepository = fireIncidentRepository;
        this.damageAssessmentRepository = damageAssessmentRepository;
        this.forestZones = forestZones;
        this.photoRepository = photoRepository;
        this.photoStorage = photoStorage;
        this.history = history;
        this.fireRisk = fireRisk;
    }

    // CREATE
    public FireIncident createIncident(FireIncidentRequest request) {

        forestZones.requireZone(request.forestZoneId());

        FireIncident incident = new FireIncident(
                request.forestZoneId(),
                request.fireDate(),
                request.latitude(),
                request.longitude()
        );

        incident.setStatus(IncidentStatus.REPORTED);

        Caller caller = Caller.current();
        if (caller.userId() != null) {
            incident.setReportedBy(caller.userId());
            incident.setReporterName(caller.name());
        }

        FireIncident saved = fireIncidentRepository.save(incident);
        history.record(saved.getId(), IncidentEventType.REPORTED, "Forest zone " + saved.getForestZoneId()
                + ", fire on " + saved.getFireDate() + ", at " + saved.getLatitude() + ", " + saved.getLongitude());
        // What Fire Risk said about the zone when the fire was reported (kept even if the risk changes later).
        com.reverde.incident.dto.FireRiskContext risk = fireRisk.forZone(saved.getForestZoneId(), saved.getFireDate());
        history.record(saved.getId(), IncidentEventType.FIRE_RISK_AT_REPORT, risk.hasRisk()
                ? risk.riskLevel() + " (" + risk.riskScore() + "/100), assessed " + risk.assessedAt()
                        + (risk.status() == com.reverde.incident.dto.FireRiskContext.Status.STALE ? " (old assessment)" : "")
                : risk.message());
        return saved;
    }

    // READ ALL
    @Transactional(readOnly = true)
    public List<FireIncident> getAllIncidents() {

        return fireIncidentRepository.findAll();
    }

    @Transactional(readOnly = true)
    public List<FireIncident> getIncidents(Long forestZoneId, IncidentStatus status) {
        if (forestZoneId != null && forestZoneId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "forestZoneId must be positive.");
        }
        // A reporter only sees their own reports; officers and other services see all.
        Caller caller = Caller.current();
        Specification<FireIncident> filter = (root, query, cb) -> cb.and(
            forestZoneId == null ? cb.conjunction() : cb.equal(root.get("forestZoneId"), forestZoneId),
            status == null ? cb.conjunction() : cb.equal(root.get("status"), status),
            caller.isReporter() ? cb.equal(root.get("reportedBy"), caller.userId()) : cb.conjunction());
        return fireIncidentRepository.findAll(filter, Sort.by("id"));
    }

    // READ BY ID
    @Transactional(readOnly = true)
    public FireIncident getIncidentById(Long id) {

        return fireIncidentRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Fire incident not found with ID: " + id
                ));
    }

    // UPDATE
    public FireIncident updateIncident(
            Long id, FireIncidentRequest request) {

        FireIncident incident = getIncidentById(id);

        if (!request.forestZoneId().equals(incident.getForestZoneId())) {
            // Recovery projects are created from VERIFIED incidents and keep their zone; changing it later breaks them.
            if (incident.getStatus() != IncidentStatus.REPORTED) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "The forest zone is locked once an incident is " + incident.getStatus() + ".");
            }
            forestZones.requireZone(request.forestZoneId());
        }
        List<String> changes = new java.util.ArrayList<>();
        if (!request.forestZoneId().equals(incident.getForestZoneId()))
            changes.add("forest zone " + incident.getForestZoneId() + " → " + request.forestZoneId());
        if (!request.fireDate().equals(incident.getFireDate()))
            changes.add("fire date " + incident.getFireDate() + " → " + request.fireDate());
        if (!request.latitude().equals(incident.getLatitude()) || !request.longitude().equals(incident.getLongitude()))
            changes.add("location " + incident.getLatitude() + ", " + incident.getLongitude()
                    + " → " + request.latitude() + ", " + request.longitude());

        incident.setForestZoneId(request.forestZoneId());
        incident.setFireDate(request.fireDate());
        incident.setLatitude(request.latitude());
        incident.setLongitude(request.longitude());

        FireIncident saved = fireIncidentRepository.save(incident);
        if (!changes.isEmpty()) {
            String text = String.join("; ", changes);
            history.record(id, IncidentEventType.EDITED, Character.toUpperCase(text.charAt(0)) + text.substring(1));
        }
        return saved;
    }

    // DELETE
    public void deleteIncident(Long id) {

        FireIncident incident = getIncidentById(id);

        if (damageAssessmentRepository.existsByIncidentId(id)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Cannot delete an incident with damage assessments"
            );
        }

        // The photos belong to the report: they are deleted with it. Their files are removed only after
        // the database change is committed, so a failed delete never loses a photo.
        List<IncidentPhoto> photos = photoRepository.findByIncidentIdOrderByIdAsc(id);

        try {
            photoRepository.deleteAll(photos);
            photoRepository.flush();
            history.deleteFor(id);
            fireIncidentRepository.delete(incident);
            fireIncidentRepository.flush();
        } catch (DataIntegrityViolationException exception) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Cannot delete this incident because it is referenced",
                    exception
            );
        }
        List<String> files = photos.stream().map(IncidentPhoto::getStorageName).toList();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    files.forEach(photoStorage::deleteQuietly);
                }
            });
        } else {
            files.forEach(photoStorage::deleteQuietly);
        }
    }

    public FireIncident updateStatus(Long id, IncidentStatus newStatus) {

        FireIncident incident = getIncidentById(id);

        IncidentStatus currentStatus = incident.getStatus();

        // Allow repeated requests with the same status
        if (currentStatus == newStatus) {
            return incident;
        }

        boolean validTransition =
                (currentStatus == IncidentStatus.REPORTED
                        && newStatus == IncidentStatus.VERIFIED)
                        ||
                        (currentStatus == IncidentStatus.VERIFIED
                                && newStatus == IncidentStatus.CLOSED);

        if (!validTransition) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Invalid status transition from "
                            + currentStatus + " to " + newStatus
            );
        }

        incident.setStatus(newStatus);

        FireIncident saved = fireIncidentRepository.save(incident);
        history.record(id, newStatus == IncidentStatus.VERIFIED ? IncidentEventType.VERIFIED : IncidentEventType.CLOSED,
                currentStatus + " → " + newStatus);
        return saved;
    }
}
