package com.reverde.firerisk.repository;

import com.reverde.firerisk.entity.RiskAssessment;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RiskAssessmentRepository extends JpaRepository<RiskAssessment, Long> {
    Optional<RiskAssessment> findFirstByForestZoneIdOrderByAssessedAtDescIdDesc(Long forestZoneId);
}