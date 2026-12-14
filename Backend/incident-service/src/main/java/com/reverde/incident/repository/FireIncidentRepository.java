package com.reverde.incident.repository;

import com.reverde.incident.entity.FireIncident;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface FireIncidentRepository extends JpaRepository<FireIncident, Long>, JpaSpecificationExecutor<FireIncident> {
    List<FireIncident> findByFireDateBetweenOrderByIdAsc(LocalDate from, LocalDate to);
}
