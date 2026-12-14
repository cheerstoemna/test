package com.reverde.incident.repository;

import com.reverde.incident.entity.IncidentPhoto;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IncidentPhotoRepository extends JpaRepository<IncidentPhoto, Long> {
    List<IncidentPhoto> findByIncidentIdOrderByIdAsc(Long incidentId);

    Optional<IncidentPhoto> findByIdAndIncidentId(Long id, Long incidentId);

    long countByIncidentId(Long incidentId);

    boolean existsByIncidentId(Long incidentId);

    List<IncidentPhoto> findBySha256AndIdNot(String sha256, Long id);

    List<IncidentPhoto> findByFingerprintIsNotNull();
}
